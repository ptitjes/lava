package io.github.ptitjes.lava.ui.di

import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason as KtorCloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.FabricAvailability
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.Pattern
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.PeerNotConnected
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.core.SeamState
import us.tractat.kuilt.core.Swatch
import us.tractat.kuilt.core.TransportCapability
import us.tractat.kuilt.core.TransportRole
import us.tractat.kuilt.session.admit.AdmitMessage
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Embedded Ktor WebSocket server [Loom] ("Peer Host Endpoint") that binds to an ephemeral local port
 * (`ws://127.0.0.1:<port>/ws`) and demuxes incoming connections across multiple concurrently hosted
 * sessions (`Shared Root`s and `Device Pairing`), while multiplexing multiple collaborators onto
 * each hosted session's [Seam].
 */
public class PeerHostServerLoom(
    public val selfPeerId: PeerId,
    private val host: String = "127.0.0.1",
    port: Int = 0,
    public val wsPath: String = "/ws",
) : Loom, AutoCloseable {

    private val activeSessions = CopyOnWriteArrayList<HostedSessionSeam>()
    private val closed = AtomicBoolean(false)

    private val server: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration> =
        embeddedServer(CIO, host = host, port = port) {
            install(WebSockets)
            routing {
                webSocket(wsPath) {
                    handleIncomingClient(this)
                }
            }
        }.start(wait = false)

    public val boundPort: Int = runBlocking {
        server.engine.resolvedConnectors().first().port
    }

    public val wsEndpoint: String = "ws://$host:$boundPort$wsPath"

    override fun capability(): TransportCapability =
        TransportCapability(
            roles = setOf(TransportRole.ServerRelay, TransportRole.Data, TransportRole.WifiLan),
            availability = if (closed.get()) {
                FabricAvailability.Unavailable("PeerHostServerLoom closed")
            } else {
                FabricAvailability.Available
            },
        )

    override suspend fun weave(rendezvous: Rendezvous): Seam =
        when (rendezvous) {
            is Rendezvous.New -> {
                check(!closed.get()) { "PeerHostServerLoom is closed" }
                val seam = HostedSessionSeam(
                    selfId = selfPeerId,
                    pattern = rendezvous.pattern,
                    onClosed = { activeSessions.remove(it) },
                )
                activeSessions.add(seam)
                seam
            }
            is Rendezvous.Existing ->
                throw UnsupportedOperationException(
                    "PeerHostServerLoom hosts Rendezvous.New sessions; use KtorClientLoom for Rendezvous.Existing",
                )
        }

    private suspend fun handleIncomingClient(wsSession: DefaultWebSocketServerSession) {
        val queryParams = wsSession.call.request.queryParameters
        val clientPeerId = queryParams["peer"]?.takeIf { it.isNotBlank() }?.let(::PeerId)
            ?: PeerId("anon-${UUID.randomUUID()}")
        val queryRoomKey = queryParams["room"]?.takeIf { it.isNotBlank() }
        val querySessionName = queryParams["session"]?.takeIf { it.isNotBlank() }

        var firstFrameBytes: ByteArray? = null
        var targetSeam: HostedSessionSeam? = waitForSession(queryRoomKey, querySessionName)

        if (targetSeam == null && queryRoomKey == null && querySessionName == null && activeSessions.size > 1) {
            // Peek first binary frame to inspect AdmitMessage.Hello.targetRoom
            val firstFrame = withTimeoutOrNull(3000L) {
                wsSession.incoming.receiveCatching().getOrNull()
            }
            if (firstFrame is Frame.Binary) {
                val bytes = firstFrame.readBytes()
                firstFrameBytes = bytes
                if (AdmitMessage.isAdmitFrame(bytes)) {
                    val admit = AdmitMessage.decode(bytes)
                    if (admit is AdmitMessage.Hello && !admit.targetRoom.isNullOrBlank()) {
                        targetSeam = findMatchingSession(admit.targetRoom, null)
                    }
                }
            }
        }

        val resolvedSeam = targetSeam ?: activeSessions.lastOrNull()
        if (resolvedSeam == null) {
            runCatching {
                wsSession.close(KtorCloseReason(KtorCloseReason.Codes.TRY_AGAIN_LATER, "No hosted session available"))
            }
            return
        }

        resolvedSeam.attachClient(clientPeerId, wsSession, firstFrameBytes)
    }

    private suspend fun waitForSession(roomKey: String?, sessionName: String?): HostedSessionSeam? {
        repeat(100) {
            val match = findMatchingSession(roomKey, sessionName)
            if (match != null) return match
            if (roomKey == null && sessionName == null && activeSessions.size > 1) {
                return null
            }
            delay(10)
        }
        return findMatchingSession(roomKey, sessionName)
    }

    private fun findMatchingSession(roomKey: String?, sessionName: String?): HostedSessionSeam? {
        val snapshot = activeSessions.filter { !it.isClosed.get() }
        if (snapshot.isEmpty()) return null

        if (!roomKey.isNullOrBlank()) {
            val byKey = snapshot.filter { it.pattern.roomKey == roomKey }
            if (byKey.isNotEmpty()) {
                return byKey.firstOrNull { it.remoteClientCount() == 0 } ?: byKey.last()
            }
        }
        if (!sessionName.isNullOrBlank()) {
            val byName = snapshot.filter { it.pattern.sessionName == sessionName }
            if (byName.isNotEmpty()) {
                return byName.firstOrNull { it.remoteClientCount() == 0 } ?: byName.last()
            }
        }
        if (roomKey == null && sessionName == null && snapshot.size == 1) {
            return snapshot.single()
        }
        return null
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            val toClose = activeSessions.toList()
            activeSessions.clear()
            runBlocking {
                for (seam in toClose) {
                    runCatching { seam.close(CloseReason.Normal) }
                }
            }
            runCatching { server.stop(gracePeriodMillis = 10, timeoutMillis = 100) }
        }
    }
}

internal class HostedSessionSeam(
    override val selfId: PeerId,
    val pattern: Pattern,
    private val onClosed: (HostedSessionSeam) -> Unit,
) : Seam {

    private data class ClientEntry(
        val session: DefaultWebSocketServerSession,
        val sendMutex: Mutex = Mutex(),
    )

    private val clients = ConcurrentHashMap<PeerId, ClientEntry>()
    private val sequenceCounter = AtomicLong(0L)
    internal val isClosed = AtomicBoolean(false)

    private val _peers = MutableStateFlow(setOf(selfId))
    override val peers: StateFlow<Set<PeerId>> = _peers.asStateFlow()

    private val _state = MutableStateFlow<SeamState>(SeamState.Woven)
    override val state: StateFlow<SeamState> = _state.asStateFlow()

    private val incomingChannel = Channel<Swatch>(capacity = Channel.UNLIMITED)
    override val incoming: Flow<Swatch> = incomingChannel.receiveAsFlow()

    fun remoteClientCount(): Int = clients.size

    suspend fun attachClient(
        clientPeerId: PeerId,
        wsSession: DefaultWebSocketServerSession,
        firstFrameBytes: ByteArray?,
    ) {
        if (isClosed.get()) {
            runCatching { wsSession.close() }
            return
        }

        val previous = clients.put(clientPeerId, ClientEntry(wsSession))
        if (previous != null && previous.session !== wsSession) {
            // Synthesize Goodbye for prior connection so SeamRoom resets membership before re-admitting
            incomingChannel.trySend(
                Swatch(
                    payload = AdmitMessage.encode(AdmitMessage.Goodbye),
                    sender = clientPeerId,
                    sequence = sequenceCounter.incrementAndGet(),
                )
            )
            _peers.update { it - clientPeerId }
            runCatching { previous.session.close() }
        }

        _peers.update { it + clientPeerId }
        var sawAdmitFrame = false

        try {
            if (firstFrameBytes != null) {
                if (AdmitMessage.isAdmitFrame(firstFrameBytes)) {
                    sawAdmitFrame = true
                }
                incomingChannel.trySend(
                    Swatch(
                        payload = firstFrameBytes,
                        sender = clientPeerId,
                        sequence = sequenceCounter.incrementAndGet(),
                    )
                )
            }

            for (frame in wsSession.incoming) {
                if (isClosed.get()) break
                if (frame is Frame.Binary) {
                    val bytes = frame.readBytes()
                    if (AdmitMessage.isAdmitFrame(bytes)) {
                        sawAdmitFrame = true
                    }
                    incomingChannel.trySend(
                        Swatch(
                            payload = bytes,
                            sender = clientPeerId,
                            sequence = sequenceCounter.incrementAndGet(),
                        )
                    )
                }
            }
        } catch (_: CancellationException) {
            // Normal coroutine cancellation
        } catch (_: Throwable) {
            // Transport closed
        } finally {
            val current = clients[clientPeerId]
            if (current != null && current.session === wsSession) {
                clients.remove(clientPeerId, current)
                if (sawAdmitFrame && !isClosed.get()) {
                    incomingChannel.trySend(
                        Swatch(
                            payload = AdmitMessage.encode(AdmitMessage.Goodbye),
                            sender = clientPeerId,
                            sequence = sequenceCounter.incrementAndGet(),
                        )
                    )
                }
                if (!isClosed.get()) {
                    _peers.update { it - clientPeerId }
                }
            }
        }
    }

    override suspend fun broadcast(payload: ByteArray) {
        check(!isClosed.get()) { "Seam for $selfId is closed" }
        val entries = clients.values.toList()
        for (entry in entries) {
            try {
                entry.sendMutex.withLock {
                    entry.session.send(Frame.Binary(fin = true, data = payload))
                }
            } catch (_: Throwable) {
                // Best-effort broadcast
            }
        }
    }

    override suspend fun sendTo(peer: PeerId, payload: ByteArray) {
        check(!isClosed.get()) { "Seam for $selfId is closed" }
        require(peer != selfId) { "Cannot send to self" }
        val entry = clients[peer] ?: throw PeerNotConnected(peer)
        try {
            entry.sendMutex.withLock {
                entry.session.send(Frame.Binary(fin = true, data = payload))
            }
        } catch (e: Throwable) {
            throw PeerNotConnected(peer)
        }
    }

    override suspend fun close(reason: CloseReason) {
        if (isClosed.compareAndSet(false, true)) {
            onClosed(this)
            _peers.value = setOf(selfId)
            _state.value = SeamState.Torn(reason)
            incomingChannel.close()
            val snapshot = clients.values.toList()
            clients.clear()
            for (entry in snapshot) {
                try {
                    entry.session.close()
                } catch (_: Throwable) {
                }
            }
        }
    }
}
