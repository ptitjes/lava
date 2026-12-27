package io.github.ptitjes.lava.net

import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.settings.HubEndpoint
import io.github.ptitjes.lava.core.sync.HubConnectionStatus
import io.ktor.client.HttpClient
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.DeliveryPolicy
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.core.SeamState
import us.tractat.kuilt.core.Swatch
import us.tractat.kuilt.core.TransportCapability
import us.tractat.kuilt.websocket.HubDialContext
import us.tractat.kuilt.websocket.HubLinkRefusedException
import us.tractat.kuilt.websocket.KtorHubLinkLoom
import us.tractat.kuilt.websocket.WebSocketAdvertisement
import us.tractat.kuilt.websocket.WebSocketDialContext

@OptIn(ExperimentalAtomicApi::class)
internal class LavaHubLinkLoom(
    public val endpoint: HubEndpoint,
    private val httpClient: HttpClient,
    private val selfPeerId: PeerId,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val onStatusChange: (HubConnectionStatus) -> Unit = {},
) : Loom, AutoCloseable {

    public val hubUrl: String
        get() = endpoint.url

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val closed = AtomicBoolean(false)
    private val activeSeams = AtomicReference<Set<HubTrackedSeam>>(emptySet())

    private val delegate =
        KtorHubLinkLoom(
            httpClient = httpClient,
            dispatcher = dispatcher,
            weft = {
                HubDialContext(
                    dialContext = WebSocketDialContext(),
                    peerId = selfPeerId,
                )
            },
            policy = DeliveryPolicy.Reliable,
        )

    override fun capability(): TransportCapability = delegate.capability()

    @Suppress("TooGenericExceptionCaught")
    override suspend fun weave(rendezvous: Rendezvous): Seam {
        ensureOpen()
        val adaptedRendezvous = adaptRendezvous(rendezvous)
        onStatusChange(HubConnectionStatus.Connecting)
        return try {
            val innerSeam = delegate.weave(adaptedRendezvous)
            if (closed.load()) {
                withContext(NonCancellable) {
                    val _ = runSuspendCatching { innerSeam.close(CloseReason.Normal) }
                }
                ensureOpen()
            }
            trackSeam(innerSeam)
        } catch (e: Exception) {
            if (e !is CancellationException && !closed.load()) {
                onStatusChange(classifyHubError(e))
            }
            throw e
        }
    }

    private fun ensureOpen() {
        if (closed.load()) {
            throw CancellationException("LavaHubLinkLoom is closed")
        }
    }

    private fun adaptRendezvous(rendezvous: Rendezvous): Rendezvous =
        when (rendezvous) {
            is Rendezvous.New -> {
                val pattern = rendezvous.pattern
                val advertisement =
                    WebSocketAdvertisement(
                        url = hubUrl,
                        serverPeerId = PeerId("hub"),
                        sessionName = pattern.sessionName,
                        roomKey = pattern.roomKey,
                    )
                Rendezvous.Existing(tag = advertisement, selfId = rendezvous.selfId)
            }
            is Rendezvous.Existing -> {
                if (rendezvous.tag is WebSocketAdvertisement) {
                    rendezvous
                } else {
                    val tag = rendezvous.tag
                    val advertisement =
                        WebSocketAdvertisement(
                            url = hubUrl,
                            serverPeerId = PeerId("hub"),
                            sessionName = tag.sessionName,
                            roomKey = tag.roomKey,
                        )
                    Rendezvous.Existing(tag = advertisement, selfId = rendezvous.selfId)
                }
            }
        }

    private fun trackSeam(innerSeam: Seam): Seam {
        val tracked = HubTrackedSeam(innerSeam)
        val initialState = innerSeam.state.value
        if (initialState is SeamState.Torn) {
            if (!closed.load()) {
                onStatusChange(statusForTearReason(initialState.reason))
            }
            return tracked
        }
        activeSeams.update { it + tracked }
        if (!closed.load()) {
            onStatusChange(HubConnectionStatus.Connected)
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val torn = innerSeam.state.first { it is SeamState.Torn } as SeamState.Torn
            handleSeamTorn(tracked, torn.reason)
        }
        return tracked
    }

    private fun handleSeamTorn(seam: HubTrackedSeam, reason: CloseReason) {
        if (closed.load()) return
        var removed = false
        var remainingEmpty = false
        activeSeams.update { current ->
            if (seam in current) {
                removed = true
                val next = current - seam
                remainingEmpty = next.isEmpty()
                next
            } else {
                removed = false
                remainingEmpty = false
                current
            }
        }
        if (!removed || !remainingEmpty) return
        onStatusChange(statusForTearReason(reason))
    }

    private fun statusForTearReason(reason: CloseReason): HubConnectionStatus =
        when (reason) {
            is CloseReason.Normal -> HubConnectionStatus.Idle
            is CloseReason.Error -> classifyHubError(reason.throwable)
            is CloseReason.RemoteRequested ->
                HubConnectionStatus.Error(reason = "Hub connection closed by remote")
            is CloseReason.Unreachable ->
                HubConnectionStatus.Error(reason = "Hub connection unreachable")
        }

    override fun close() {
        if (closed.compareAndSet(expectedValue = false, newValue = true)) {
            scope.cancel()
            activeSeams.store(emptySet())
            val _ = runCatching { httpClient.close() }
            onStatusChange(HubConnectionStatus.Idle)
        }
    }

    private inner class HubTrackedSeam(
        private val delegate: Seam,
    ) : Seam by delegate {

        override val incoming: Flow<Swatch> =
            delegate.incoming.onCompletion { cause ->
                val stateReason = (delegate.state.value as? SeamState.Torn)?.reason
                val effectiveReason =
                    when {
                        stateReason != null -> stateReason
                        cause != null && cause !is CancellationException -> CloseReason.Error(cause)
                        else -> CloseReason.Normal
                    }
                handleSeamTorn(this@HubTrackedSeam, effectiveReason)
            }

        @Suppress("TooGenericExceptionCaught")
        override suspend fun close(reason: CloseReason) {
            var closeError: Throwable? = null
            try {
                delegate.close(reason)
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                closeError = e
                throw e
            } finally {
                val effectiveReason =
                    if (closeError != null && reason is CloseReason.Normal) {
                        CloseReason.Error(closeError)
                    } else {
                        reason
                    }
                handleSeamTorn(this@HubTrackedSeam, effectiveReason)
            }
        }
    }

    private fun classifyHubError(error: Throwable): HubConnectionStatus.Error {
        val causeChain = collectCauseChain(error)
        val refused = causeChain.filterIsInstance<HubLinkRefusedException>().firstOrNull()
        if (refused != null) {
            return HubConnectionStatus.Error(
                reason = "Hub refused connection: ${refused.message ?: "refused"}",
            )
        }
        val tlsMatch = causeChain.firstOrNull(::isTlsThrowable)
        return if (tlsMatch != null) {
            val detail = tlsMatch.message ?: tlsMatch::class.simpleName ?: "certificate rejected"
            HubConnectionStatus.Error(
                reason = "TLS verification failed: $detail",
            )
        } else {
            val detail = error.message ?: error::class.simpleName ?: "connection failed"
            HubConnectionStatus.Error(
                reason = "Connection failed: $detail",
            )
        }
    }

    private fun collectCauseChain(root: Throwable): List<Throwable> {
        val chain = ArrayList<Throwable>(MAX_CAUSE_DEPTH)
        var current: Throwable? = root
        var depth = 0
        while (current != null && depth < MAX_CAUSE_DEPTH) {
            chain.add(current)
            current = current.cause
            depth++
        }
        return chain
    }

    private fun isTlsThrowable(throwable: Throwable): Boolean {
        val name = throwable::class.simpleName.orEmpty()
        val msg = throwable.message.orEmpty()
        return name.contains("SSL", ignoreCase = true) ||
            name.contains("TLS", ignoreCase = true) ||
            name.contains("Certificate", ignoreCase = true) ||
            name.contains("CertPath", ignoreCase = true) ||
            msg.contains("pin", ignoreCase = true) ||
            msg.contains("certificate", ignoreCase = true) ||
            msg.contains("CertPath", ignoreCase = true) ||
            msg.contains("trust", ignoreCase = true) ||
            msg.contains("TLS", ignoreCase = true) ||
            msg.contains("SSL", ignoreCase = true) ||
            msg.contains("handshake", ignoreCase = true)
    }

    private companion object {
        private const val MAX_CAUSE_DEPTH = 8
    }
}
