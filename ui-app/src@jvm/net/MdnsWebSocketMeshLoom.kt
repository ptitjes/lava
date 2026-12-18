package io.github.ptitjes.lava.net

import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.url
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
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.jmdns.JmDNS
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.FabricAvailability
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.PeerNotConnected
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.core.SeamState
import us.tractat.kuilt.core.Swatch
import us.tractat.kuilt.core.TransportCapability
import us.tractat.kuilt.core.TransportRole
import us.tractat.kuilt.mdns.MDNSAdvertisement
import us.tractat.kuilt.mdns.MDNSServiceAdvertiser
import us.tractat.kuilt.mdns.MDNSServiceDiscoverer
import us.tractat.kuilt.mdns.MDNSServiceType

/**
 * Symmetric mDNS + WebSocket mesh [Loom] ply on JVM.
 *
 * Implements [weave] for [Rendezvous.New] and [Rendezvous.Existing] by simultaneously hosting an
 * embedded WebSocket listener and browsing for matching advertisements (via loopback registry and
 * local mDNS discovery), deduplicating pairwise connections deterministically by [PeerId] into a
 * single multi-peer mesh [Seam].
 */
public class MdnsWebSocketMeshLoom(
    public val selfPeerId: PeerId = PeerId("mdns-${UUID.randomUUID()}"),
    private val httpClient: HttpClient = HttpClient {
        install(io.ktor.client.plugins.websocket.WebSockets)
    },
    private val host: String = "0.0.0.0",
    port: Int = 0,
    public val wsPath: String = "/ws",
    private val useLoopbackRegistry: Boolean = true,
) : Loom, AutoCloseable {

    private val activeSeams = CopyOnWriteArrayList<MdnsWebSocketMeshSeam>()
    private val closed = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val initialPort = port
    private val jmdnsLazy: Lazy<JmDNS?> = lazy { createJmDns(selfPeerId) }

    private val serverLazy:
        Lazy<EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>> =
        lazy {
            embeddedServer(CIO, host = host, port = initialPort, watchPaths = emptyList()) {
                    install(WebSockets)
                    routing {
                        webSocket(wsPath) {
                            handleIncomingClient(this)
                        }
                    }
                }
                .start(wait = false)
        }

    @Volatile private var resolvedBoundPort: Int = port

    public val boundPort: Int
        get() = resolvedBoundPort

    private val boundPortDeferred =
        scope.async(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val p = serverLazy.value.engine.resolvedConnectors().first().port
            resolvedBoundPort = p
            p
        }

    private suspend fun ensureBoundPort(): Int {
        val _ = jmdnsLazy.value
        if (resolvedBoundPort > 0 && serverLazy.isInitialized()) return resolvedBoundPort
        return boundPortDeferred.await()
    }

    private companion object {
        private fun createJmDns(selfPeerId: PeerId): JmDNS? {
            return runCatching {
                val interfaces =
                    java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                val preferredAddress =
                    interfaces
                        .filter { it.isUp && !it.isLoopback && it.supportsMulticast() }
                        .flatMap { it.inetAddresses.toList() }
                        .firstOrNull { it is java.net.Inet4Address && !it.isLoopbackAddress }
                        ?: interfaces
                            .filter { it.isUp && it.supportsMulticast() }
                            .flatMap { it.inetAddresses.toList() }
                            .firstOrNull { it is java.net.Inet4Address }

                val instanceName = "lava-${selfPeerId.value.take(8)}"
                if (preferredAddress != null) {
                    JmDNS.create(preferredAddress, instanceName)
                } else {
                    JmDNS.create()
                }
            }
                .getOrNull()
        }
    }

    override fun capability(): TransportCapability =
        TransportCapability(
            roles = setOf(TransportRole.Discovery, TransportRole.Data, TransportRole.WifiLan),
            availability =
                if (closed.get()) FabricAvailability.Unavailable("MdnsWebSocketMeshLoom closed")
                else FabricAvailability.Available,
        )

    override suspend fun weave(rendezvous: Rendezvous): Seam {
        check(!closed.get()) { "MdnsWebSocketMeshLoom is closed" }
        val bp = ensureBoundPort()
        val (sessionName, roomKey) =
            when (rendezvous) {
                is Rendezvous.New -> rendezvous.pattern.sessionName to rendezvous.pattern.roomKey
                is Rendezvous.Existing -> rendezvous.tag.sessionName to rendezvous.tag.roomKey
            }

        val effectiveSelfId = rendezvous.selfId ?: selfPeerId
        val seam =
            MdnsWebSocketMeshSeam(
                selfId = effectiveSelfId,
                sessionName = sessionName,
                roomKey = roomKey,
                host = host,
                boundPort = bp,
                wsPath = wsPath,
                httpClient = httpClient,
                jmdns = jmdnsLazy.value,
                useLoopbackRegistry = useLoopbackRegistry,
                onClosed = { activeSeams.remove(it) },
            )
        activeSeams.add(seam)
        seam.startDiscovery()
        return seam
    }

    private suspend fun handleIncomingClient(wsSession: DefaultWebSocketServerSession) {
        val queryParams = wsSession.call.request.queryParameters
        val clientPeerId =
            queryParams["peer"]?.takeIf { it.isNotBlank() }?.let(::PeerId)
                ?: PeerId("anon-${UUID.randomUUID()}")
        val querySession = queryParams["session"]?.takeIf { it.isNotBlank() }
        val queryRoom = queryParams["room"]?.takeIf { it.isNotBlank() }
        val remoteInstanceId = queryParams["instance"]?.takeIf { it.isNotBlank() }

        val seam =
            activeSeams.firstOrNull {
                !it.isClosed.get() &&
                    (querySession == null || it.sessionName == querySession) &&
                    (queryRoom == null ||
                        it.roomKey == queryRoom ||
                        (it.roomKey.isNullOrEmpty() && queryRoom.isEmpty()))
            } ?: if (querySession == null) activeSeams.lastOrNull { !it.isClosed.get() } else null

        if (seam == null) {
            runSuspendCatching {
                wsSession.close(
                    KtorCloseReason(
                        KtorCloseReason.Codes.TRY_AGAIN_LATER,
                        "No hosted session available",
                    ),
                )
            }
            return
        }

        seam.handleIncomingConnection(clientPeerId, wsSession, remoteInstanceId)
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            val toClose = activeSeams.toList()
            activeSeams.clear()
            for (seam in toClose) {
                seam.closeSync(CloseReason.Normal)
            }
            scope.cancel()
            if (jmdnsLazy.isInitialized()) {
                val jmdnsInstance = jmdnsLazy.value
                if (jmdnsInstance != null) {
                    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                        val _ = runCatching { jmdnsInstance.close() }
                    }
                }
            }
            if (serverLazy.isInitialized()) {
                val _ = runCatching {
                    serverLazy.value.stop(gracePeriodMillis = 10, timeoutMillis = 100)
                }
            }
        }
    }
}

internal class MdnsWebSocketMeshSeam(
    override val selfId: PeerId,
    val sessionName: String,
    val roomKey: String?,
    private val host: String,
    private val boundPort: Int,
    private val wsPath: String,
    private val httpClient: HttpClient,
    private val jmdns: JmDNS?,
    private val useLoopbackRegistry: Boolean,
    private val onClosed: (MdnsWebSocketMeshSeam) -> Unit,
) : Seam {

    internal val isClosed = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sequenceCounter = AtomicLong(0L)
    private val instanceId = UUID.randomUUID().toString().take(8)

    private val advertiser: MDNSServiceAdvertiser? = jmdns?.let {
        MDNSServiceAdvertiser(
            serviceType = MDNSServiceType(LavaRendezvous.SERVICE_TYPE),
            jmdns = it,
            displayName = "$sessionName (${selfId.value})",
            port = boundPort,
            selfId = selfId,
            wsPath = wsPath,
            roomKey = roomKey,
            txtExtensions = mapOf("session" to sessionName, "instance" to instanceId),
        )
    }
    private val discoverer: MDNSServiceDiscoverer? = jmdns?.let {
        MDNSServiceDiscoverer(
            serviceType = MDNSServiceType(LavaRendezvous.SERVICE_TYPE),
            jmdns = it,
        )
    }

    private val _peers = MutableStateFlow(setOf(selfId))
    override val peers: StateFlow<Set<PeerId>> = _peers.asStateFlow()

    private val _state = MutableStateFlow<SeamState>(SeamState.Woven)
    override val state: StateFlow<SeamState> = _state.asStateFlow()

    private val incomingChannel = Channel<Swatch>(Channel.UNLIMITED)
    override val incoming: Flow<Swatch> = incomingChannel.receiveAsFlow()

    private data class PeerLink(
        val wsSession: WebSocketSession,
        val sendMutex: Mutex = Mutex(),
        val isOutgoing: Boolean,
        val remoteInstanceId: String? = null,
    )

    private val links = ConcurrentHashMap<PeerId, PeerLink>()
    private val latestAds = ConcurrentHashMap<PeerId, MDNSAdvertisement>()
    private val inFlightConnects = ConcurrentHashMap.newKeySet<PeerId>()
    private val linkMutex = Mutex()

    private val advertisement =
        MDNSAdvertisement(
            host = host,
            port = boundPort,
            serverPeerId = selfId,
            sessionName = sessionName,
            roomKey = roomKey,
            wsPath = wsPath,
            txtExtensions = mapOf("session" to sessionName, "instance" to instanceId),
        )

    @Volatile private var registerJob: kotlinx.coroutines.Job? = null

    @Suppress("CyclomaticComplexMethod", "LongMethod")
    fun startDiscovery() {
        if (useLoopbackRegistry) {
            LoopbackDiscoveryRegistry.register(advertisement)
        }
        if (advertiser != null) {
            registerJob =
                scope.launch(Dispatchers.IO) {
                    runSuspendCatching {
                        advertiser.register()
                    }
                }
        }
        scope.launch {
            val flows = mutableListOf<Flow<MDNSAdvertisement>>()
            if (useLoopbackRegistry) {
                flows.add(LoopbackDiscoveryRegistry.discoveries())
            }
            if (discoverer != null) {
                flows.add(discoverer.discoveries())
            }
            flows.merge().collect { ad ->
                if (isClosed.get()) return@collect
                val sessionMatches =
                    ad.sessionName == sessionName ||
                        ad.sessionName.startsWith("$sessionName (") ||
                        ad.txtExtensions["session"] == sessionName
                val roomMatches =
                    (roomKey.isNullOrEmpty() && ad.roomKey.isNullOrEmpty()) || ad.roomKey == roomKey
                if (ad.serverPeerId != selfId && sessionMatches && roomMatches) {
                    latestAds[ad.serverPeerId] = ad
                    val adInstance = ad.txtExtensions["instance"]
                    val existingLink = links[ad.serverPeerId]
                    val isRestartedAd =
                        existingLink != null &&
                            adInstance != null &&
                            existingLink.remoteInstanceId != null &&
                            existingLink.remoteInstanceId != adInstance
                    if (
                        (existingLink == null || isRestartedAd) &&
                            inFlightConnects.add(ad.serverPeerId)
                    ) {
                        launch {
                            try {
                                if (selfId.value > ad.serverPeerId.value) {
                                    delay(1500)
                                }
                                val currentLink = links[ad.serverPeerId]
                                val stillRestarted =
                                    currentLink != null &&
                                        adInstance != null &&
                                        currentLink.remoteInstanceId != null &&
                                        currentLink.remoteInstanceId != adInstance
                                if (currentLink == null || stillRestarted) {
                                    connectToPeer(ad)
                                }
                            } finally {
                                inFlightConnects.remove(ad.serverPeerId)
                            }
                        }
                    }
                }
            }
        }
    }

    @Suppress("CyclomaticComplexMethod")
    private suspend fun connectToPeer(ad: MDNSAdvertisement) {
        if (isClosed.get()) return
        val adInstance = ad.txtExtensions["instance"]
        val existingLink = links[ad.serverPeerId]
        if (
            existingLink != null &&
                (adInstance == null ||
                    existingLink.remoteInstanceId == null ||
                    existingLink.remoteInstanceId == adInstance)
        ) {
            return
        }
        val targetHost = if (ad.host == "0.0.0.0" || ad.host.isBlank()) "127.0.0.1" else ad.host
        val query =
            "peer=${selfId.value}&session=${sessionName}&room=${roomKey.orEmpty()}&instance=$instanceId"
        val url = "ws://$targetHost:${ad.port}${ad.wsPath}?$query"
        var attempts = 0
        while (currentCoroutineContext().isActive && !isClosed.get() && attempts < 20) {
            val activeLink = links[ad.serverPeerId]
            if (
                activeLink != null &&
                    (adInstance == null ||
                        activeLink.remoteInstanceId == null ||
                        activeLink.remoteInstanceId == adInstance)
            ) {
                break
            }
            attempts++
            try {
                val session = httpClient.webSocketSession {
                    url(url)
                }
                pumpSessionFrames(
                    ad.serverPeerId,
                    session,
                    isOutgoing = true,
                    remoteInstanceId = adInstance,
                )
                break
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                delay(100)
            }
        }
    }

    suspend fun handleIncomingConnection(
        peerId: PeerId,
        wsSession: WebSocketSession,
        remoteInstanceId: String? = null,
    ) {
        pumpSessionFrames(
            peerId,
            wsSession,
            isOutgoing = false,
            remoteInstanceId = remoteInstanceId,
        )
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private suspend fun pumpSessionFrames(
        peerId: PeerId,
        wsSession: WebSocketSession,
        isOutgoing: Boolean,
        remoteInstanceId: String? = null,
    ) {
        if (isClosed.get()) {
            runSuspendCatching {
                wsSession.close(KtorCloseReason(KtorCloseReason.Codes.NORMAL, "Seam closed"))
            }
            return
        }

        var shouldCloseSession = false
        var replacedRestartedRemote = false
        linkMutex.withLock {
            val existing = links[peerId]
            if (existing != null) {
                val isRestartedRemote =
                    remoteInstanceId != null &&
                        existing.remoteInstanceId != null &&
                        remoteInstanceId != existing.remoteInstanceId
                // If collision: prefer restarted remote, else prefer connection initiated by
                // smaller PeerId
                val preferNew =
                    isRestartedRemote ||
                        (if (selfId.value < peerId.value) isOutgoing else !isOutgoing)
                if (preferNew) {
                    replacedRestartedRemote = isRestartedRemote
                    links.remove(peerId)
                    runSuspendCatching {
                        existing.wsSession.close(
                            KtorCloseReason(KtorCloseReason.Codes.NORMAL, "Replaced"),
                        )
                    }
                    links[peerId] =
                        PeerLink(
                            wsSession = wsSession,
                            isOutgoing = isOutgoing,
                            remoteInstanceId = remoteInstanceId,
                        )
                } else {
                    shouldCloseSession = true
                }
            } else {
                links[peerId] =
                    PeerLink(
                        wsSession = wsSession,
                        isOutgoing = isOutgoing,
                        remoteInstanceId = remoteInstanceId,
                    )
            }
            if (replacedRestartedRemote) {
                _peers.update { (setOf(selfId) + links.keys) - peerId }
            } else {
                _peers.update { setOf(selfId) + links.keys }
            }
        }

        if (shouldCloseSession) {
            runSuspendCatching {
                wsSession.close(KtorCloseReason(KtorCloseReason.Codes.NORMAL, "Duplicate link"))
            }
            return
        }

        if (replacedRestartedRemote) {
            delay(20)
            linkMutex.withLock {
                _peers.update { setOf(selfId) + links.keys }
            }
        }

        try {
            for (frame in wsSession.incoming) {
                if (frame is Frame.Binary) {
                    val bytes = frame.readBytes()
                    val swatch =
                        Swatch(
                            payload = bytes,
                            sender = peerId,
                            sequence = sequenceCounter.incrementAndGet(),
                        )
                    incomingChannel.trySend(swatch)
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {} finally {
            var reconnectAd: MDNSAdvertisement? = null
            linkMutex.withLock {
                val current = links[peerId]
                if (current?.wsSession === wsSession) {
                    links.remove(peerId)
                    _peers.update { setOf(selfId) + links.keys }
                    val candidateAd = latestAds[peerId]
                    val adInstance = candidateAd?.txtExtensions?.get("instance")
                    if (
                        !isClosed.get() &&
                            candidateAd != null &&
                            adInstance != null &&
                            adInstance != remoteInstanceId
                    ) {
                        reconnectAd = candidateAd
                    }
                }
            }
            val adToDial = reconnectAd
            if (adToDial != null && inFlightConnects.add(peerId)) {
                scope.launch {
                    try {
                        if (selfId.value > adToDial.serverPeerId.value) {
                            delay(1500)
                        }
                        if (!links.containsKey(peerId) && !isClosed.get()) {
                            connectToPeer(adToDial)
                        }
                    } finally {
                        inFlightConnects.remove(peerId)
                    }
                }
            }
        }
    }

    override suspend fun sendTo(peer: PeerId, payload: ByteArray) {
        check(!isClosed.get()) { "Seam is closed" }
        val link = links[peer] ?: throw PeerNotConnected(peer)
        link.sendMutex.withLock {
            link.wsSession.send(Frame.Binary(fin = true, data = payload))
        }
    }

    override suspend fun broadcast(payload: ByteArray) {
        check(!isClosed.get()) { "Seam is closed" }
        for (link in links.values) {
            runSuspendCatching {
                link.sendMutex.withLock {
                    link.wsSession.send(Frame.Binary(fin = true, data = payload))
                }
            }
        }
    }

    fun closeSync(reason: CloseReason) {
        if (isClosed.compareAndSet(false, true)) {
            _state.value = SeamState.Torn(reason)
            LoopbackDiscoveryRegistry.unregister(advertisement)
            registerJob?.cancel()
            if (advertiser != null) {
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    runSuspendCatching { advertiser.unregister() }
                }
            }
            incomingChannel.close()
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                linkMutex.withLock {
                    for (link in links.values) {
                        runSuspendCatching {
                            link.wsSession.close(
                                KtorCloseReason(
                                    KtorCloseReason.Codes.NORMAL,
                                    reason.toString(),
                                ),
                            )
                        }
                    }
                    links.clear()
                }
            }
            scope.cancel()
            _peers.value = setOf(selfId)
            onClosed(this)
        }
    }

    override suspend fun close(reason: CloseReason) {
        if (isClosed.compareAndSet(false, true)) {
            _state.value = SeamState.Torn(reason)
            LoopbackDiscoveryRegistry.unregister(advertisement)
            registerJob?.cancel()
            if (advertiser != null && registerJob?.isCompleted == true) {
                withContext(NonCancellable + Dispatchers.IO) {
                    runSuspendCatching { advertiser.unregister() }
                }
            } else if (advertiser != null) {
                scope.launch(Dispatchers.IO) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        runSuspendCatching { advertiser.unregister() }
                    }
                }
            }
            incomingChannel.close()
            scope.cancel()
            withContext(NonCancellable) {
                linkMutex.withLock {
                    for (link in links.values) {
                        runSuspendCatching {
                            link.wsSession.close(
                                KtorCloseReason(KtorCloseReason.Codes.NORMAL, reason.toString()),
                            )
                        }
                    }
                    links.clear()
                }
            }
            _peers.value = setOf(selfId)
            onClosed(this)
        }
    }
}
