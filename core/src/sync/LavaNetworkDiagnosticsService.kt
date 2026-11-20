package io.github.ptitjes.lava.core.sync

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.di.CoreScope
import io.github.ptitjes.lava.core.net.NetworkRoomManager
import io.github.ptitjes.lava.core.repository.ChannelSyncMetricsState
import io.github.ptitjes.lava.core.repository.NetworkSyncState
import io.github.ptitjes.lava.core.repository.NetworkTransportMode
import io.github.ptitjes.lava.core.repository.PeerMetricsState
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.tree.TreeStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.tractat.kuilt.crdt.ReplicaId

/**
 * Concrete implementation of [NetworkDiagnosticsService] tracking active rooms, peer metrics, and
 * orchestrating anti-entropy resync passes.
 */
@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<NetworkDiagnosticsService>())
@Inject
public class LavaNetworkDiagnosticsService(
    private val syncCoordinator: SyncCoordinator,
    private val networkRoomManager: NetworkRoomManager,
    private val treeStore: TreeStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : NetworkDiagnosticsService, AutoCloseable {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private val _syncState =
        MutableStateFlow(
            NetworkSyncState(
                isConnected = false,
                connectedPeerCount = 0,
                activeRooms = emptyList(),
                transportMode = NetworkTransportMode.Offline,
                pendingSyncOperations = 0,
                channelMetrics = emptyList(),
            ),
        )
    override val syncState: StateFlow<NetworkSyncState> = _syncState.asStateFlow()

    private val _peerMetrics = MutableStateFlow<Map<ReplicaId, PeerMetricsState>>(emptyMap())
    override val peerMetrics: StateFlow<Map<ReplicaId, PeerMetricsState>> =
        _peerMetrics.asStateFlow()

    init {
        scope.launch {
            combine(syncCoordinator.syncState, networkRoomManager.activeRooms) { scState, rooms ->
                    scState to rooms
                }
                .collect { (scState, rooms) ->
                    val activeRoomIds = (rooms.keys + scState.activeRooms).distinct()
                    val isConnected = scState.isConnected || rooms.isNotEmpty()
                    val mode =
                        if (isConnected) NetworkTransportMode.DirectP2P
                        else NetworkTransportMode.Offline

                    val rosterPeerCount =
                        rooms.values
                            .flatMap { it.roster.value.map { peer -> peer.id } }
                            .distinct()
                            .size
                    val metricPeerCount = _peerMetrics.value.values.count { it.isConnected }
                    val connectedPeerCount =
                        maxOf(scState.connectedPeerCount, rosterPeerCount, metricPeerCount)

                    val derivedChannelMetrics =
                        rooms.entries.map { (channelId, room) ->
                            val channelType =
                                when {
                                    channelId.startsWith("lava:user:") -> "User"
                                    channelId.startsWith("lava:root:") -> "Root"
                                    else -> "Document"
                                }
                            val peerCount = room.roster.value.size
                            val status =
                                if (peerCount > 0) "Synced ($peerCount peers)" else "Active"
                            ChannelSyncMetricsState(
                                channelId = channelId,
                                channelType = channelType,
                                syncStatus = status,
                            )
                        }

                    _syncState.update { current ->
                        current.copy(
                            isConnected = isConnected,
                            activeRooms = activeRoomIds,
                            connectedPeerCount = connectedPeerCount,
                            transportMode = mode,
                            channelMetrics =
                                if (derivedChannelMetrics.isNotEmpty()) derivedChannelMetrics
                                else current.channelMetrics,
                        )
                    }
                }
        }
    }

    override suspend fun forceResync(rootId: RootId?): Unit =
        withContext(dispatcher) {
            if (rootId != null) {
                syncCoordinator.triggerAntiEntropyResync(rootId)
            } else {
                val roots = treeStore.roots.value
                for (root in roots) {
                    syncCoordinator.triggerAntiEntropyResync(root.rootId)
                }
            }
        }

    override suspend fun triggerAntiEntropyResync(rootId: RootId): Unit =
        withContext(dispatcher) {
            forceResync(rootId)
        }

    override suspend fun updatePeerMetrics(peerId: ReplicaId, metrics: PeerMetricsState): Unit =
        withContext(dispatcher) {
            _peerMetrics.update { current ->
                current + (peerId to metrics)
            }
            val peerCount = _peerMetrics.value.values.count { it.isConnected }
            _syncState.update { current ->
                current.copy(connectedPeerCount = peerCount)
            }
        }

    override suspend fun removePeerMetrics(peerId: ReplicaId): Unit =
        withContext(dispatcher) {
            _peerMetrics.update { current ->
                current - peerId
            }
            val peerCount = _peerMetrics.value.values.count { it.isConnected }
            _syncState.update { current ->
                current.copy(connectedPeerCount = peerCount)
            }
        }

    override suspend fun updateChannelMetrics(channelMetrics: List<ChannelSyncMetricsState>): Unit =
        withContext(dispatcher) {
            _syncState.update { current ->
                current.copy(channelMetrics = channelMetrics)
            }
        }

    override fun close() {
        scope.cancel()
    }
}
