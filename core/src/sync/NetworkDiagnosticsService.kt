package io.github.ptitjes.lava.core.sync

import io.github.ptitjes.lava.core.repository.ChannelSyncMetricsState
import io.github.ptitjes.lava.core.repository.NetworkSyncState
import io.github.ptitjes.lava.core.repository.PeerMetricsState
import kotlinx.coroutines.flow.StateFlow

/**
 * Service exposing live network topology, channel sync states, and peer metrics across the service
 * DAG.
 */
public interface NetworkDiagnosticsService : AutoCloseable {
    public val syncState: StateFlow<NetworkSyncState>
    public val peerMetrics: StateFlow<Map<String, PeerMetricsState>>

    public suspend fun forceResync(rootId: String? = null)

    public suspend fun triggerAntiEntropyResync(rootId: String)

    public suspend fun updatePeerMetrics(peerId: String, metrics: PeerMetricsState)

    public suspend fun removePeerMetrics(peerId: String)

    public suspend fun updateChannelMetrics(channelMetrics: List<ChannelSyncMetricsState>)

    override fun close() {}
}
