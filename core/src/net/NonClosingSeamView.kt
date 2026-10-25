package io.github.ptitjes.lava.core.net

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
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
) : Seam {
    override val selfId: PeerId get() = delegate.selfId
    override val peers: StateFlow<Set<PeerId>> get() = delegate.peers
    override val state: StateFlow<SeamState> get() = delegate.state
    override val incoming: Flow<Swatch> get() = delegate.incoming
    override val maxPayloadBytes: Int? get() = delegate.maxPayloadBytes
    override val capability: StateFlow<TransportCapability> get() = delegate.capability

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
        delegate.close(reason)
    }
}
