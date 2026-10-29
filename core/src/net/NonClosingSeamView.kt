package io.github.ptitjes.lava.core.net

import io.github.ptitjes.lava.core.util.lavaSynchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.core.SeamState
import us.tractat.kuilt.core.Swatch
import us.tractat.kuilt.core.TransportCapability

/**
 * A [Seam] view that delegates all state, incoming frames, and sends to an underlying
 * transport [Seam], but intercepts [close] so that tearing down or re-adopting a higher-level
 * [us.tractat.kuilt.session.SeamRoom] does not close the underlying transport fabric.
 */
public class NonClosingSeamView(
    public val delegate: Seam,
    scope: CoroutineScope? = null,
) : Seam {
    private val lock = Any()
    private var activeChannel: Channel<Swatch>? = if (scope != null) Channel(Channel.UNLIMITED) else null
    private var currentActiveFlag: (() -> Unit)? = null
    private val forwardJob: Job? = scope?.launch {
        delegate.incoming.collect { swatch ->
            val ch = lavaSynchronized(lock) { activeChannel }
            ch?.trySend(swatch)
        }
    }

    override val selfId: PeerId get() = delegate.selfId
    override val peers: StateFlow<Set<PeerId>> get() = delegate.peers
    override val state: StateFlow<SeamState> get() = delegate.state
    override val incoming: Flow<Swatch>
        get() {
            val ch = lavaSynchronized(lock) { activeChannel }
            return ch?.receiveAsFlow() ?: delegate.incoming
        }
    override val maxPayloadBytes: Int? get() = delegate.maxPayloadBytes
    override val capability: StateFlow<TransportCapability> get() = delegate.capability

    public fun deactivateCurrent() {
        val (oldChannel, deactivate) = lavaSynchronized(lock) {
            val prevCh = activeChannel
            val prevDeactivate = currentActiveFlag
            activeChannel = null
            currentActiveFlag = null
            prevCh to prevDeactivate
        }
        deactivate?.invoke()
        oldChannel?.close()
    }

    public fun nextGeneration(): Seam {
        val newChannel = Channel<Swatch>(Channel.UNLIMITED)
        var active = true
        val (oldChannel, oldDeactivate) = lavaSynchronized(lock) {
            val prev = activeChannel
            val prevDeactivate = currentActiveFlag
            activeChannel = newChannel
            currentActiveFlag = { active = false }
            prev to prevDeactivate
        }
        oldDeactivate?.invoke()
        oldChannel?.close()
        return object : Seam {
            override val selfId: PeerId get() = delegate.selfId
            override val peers: StateFlow<Set<PeerId>> get() = delegate.peers
            override val state: StateFlow<SeamState> get() = delegate.state
            override val incoming: Flow<Swatch> = newChannel.receiveAsFlow()
            override val maxPayloadBytes: Int? get() = delegate.maxPayloadBytes
            override val capability: StateFlow<TransportCapability> get() = delegate.capability

            override suspend fun broadcast(payload: ByteArray) {
                if (active) delegate.broadcast(payload)
            }

            override suspend fun sendTo(peer: PeerId, payload: ByteArray) {
                if (active) delegate.sendTo(peer, payload)
            }

            override suspend fun close(reason: CloseReason) {
                active = false
                newChannel.close()
            }
        }
    }

    public fun shutdown() {
        forwardJob?.cancel()
        lavaSynchronized(lock) {
            activeChannel?.close()
            activeChannel = null
        }
    }

    override suspend fun broadcast(payload: ByteArray) {
        delegate.broadcast(payload)
    }

    override suspend fun sendTo(peer: PeerId, payload: ByteArray) {
        delegate.sendTo(peer, payload)
    }

    override suspend fun close(reason: CloseReason) {
        // Intentionally no-op on the underlying delegate to allow room re-adoption
    }

    public suspend fun closeUnderlying(reason: CloseReason = CloseReason.Normal) {
        shutdown()
        delegate.close(reason)
    }
}
