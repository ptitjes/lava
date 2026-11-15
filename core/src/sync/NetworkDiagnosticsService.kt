package io.github.ptitjes.lava.core.sync

import io.github.ptitjes.lava.core.repository.ChannelSyncMetricsState
import io.github.ptitjes.lava.core.repository.NetworkSyncState
import io.github.ptitjes.lava.core.repository.PeerMetricsState
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.toRootId
import kotlinx.coroutines.flow.StateFlow
import us.tractat.kuilt.crdt.ReplicaId

/**
 * Service exposing live network topology, channel sync states, and peer metrics across the service
 * DAG.
 */
public interface NetworkDiagnosticsService : AutoCloseable {
    public val syncState: StateFlow<NetworkSyncState>
    public val peerMetrics: StateFlow<Map<ReplicaId, PeerMetricsState>>

    public suspend fun forceResync(rootId: RootId? = null)

    public suspend fun forceResync(rootId: String?) {
        forceResync(rootId?.toRootId())
    }

    public suspend fun triggerAntiEntropyResync(rootId: RootId)

    public suspend fun triggerAntiEntropyResync(rootId: String) {
        triggerAntiEntropyResync(rootId.toRootId())
    }

    public suspend fun updatePeerMetrics(peerId: ReplicaId, metrics: PeerMetricsState)

    public suspend fun updatePeerMetrics(peerId: String, metrics: PeerMetricsState) {
        updatePeerMetrics(ReplicaId(peerId), metrics)
    }

    public suspend fun removePeerMetrics(peerId: ReplicaId)

    public suspend fun removePeerMetrics(peerId: String) {
        removePeerMetrics(ReplicaId(peerId))
    }

    public suspend fun updateChannelMetrics(channelMetrics: List<ChannelSyncMetricsState>)

    override fun close() {}
}
