package io.github.ptitjes.lava.core.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.LavaEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import us.tractat.kuilt.session.Room

public interface SyncRepository {
    public val syncState: StateFlow<NetworkSyncState>
    public val peerMetrics: StateFlow<Map<String, PeerMetricsState>>
    public suspend fun connectRoom(roomId: String, room: Room)
    public suspend fun disconnectRoom(roomId: String)
    public suspend fun connectSharedRootRoom(rootId: String, room: Room)
    public suspend fun disconnectSharedRootRoom(rootId: String)
    public suspend fun forceResync(rootId: String)
    public suspend fun rebuildProjections()
    public suspend fun updatePeerMetrics(peerId: String, metrics: PeerMetricsState)
    public suspend fun updateChannelMetrics(channelMetrics: List<ChannelSyncMetricsState>)
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
public class LavaSyncRepository(
    private val engine: LavaEngine,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : SyncRepository {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val _syncState = MutableStateFlow(
        NetworkSyncState(
            isConnected = false,
            connectedPeerCount = 0,
            activeRooms = emptyList(),
            transportMode = NetworkTransportMode.Offline,
            pendingSyncOperations = 0,
        )
    )
    override val syncState: StateFlow<NetworkSyncState> = _syncState.asStateFlow()

    private val _peerMetrics = MutableStateFlow<Map<String, PeerMetricsState>>(emptyMap())
    override val peerMetrics: StateFlow<Map<String, PeerMetricsState>> = _peerMetrics.asStateFlow()

    private val activeRooms = mutableMapOf<String, Room>()

    override suspend fun connectRoom(roomId: String, room: Room): Unit = withContext(dispatcher) {
        activeRooms[roomId] = room
        val current = _syncState.value
        _syncState.value = current.copy(
            isConnected = true,
            connectedPeerCount = activeRooms.size,
            activeRooms = activeRooms.keys.toList(),
            transportMode = NetworkTransportMode.DirectP2P,
            pendingSyncOperations = 0,
        )
    }

    override suspend fun connectSharedRootRoom(rootId: String, room: Room): Unit = withContext(dispatcher) {
        connectRoom(rootId, room)
        engine.connectTreeChannel(room, rootId)
        val eagerDocIds = engine.getEagerDocIds(rootId)
        for (docId in eagerDocIds) {
            engine.openDocument(docId, rootId)
            engine.connectDocumentChannel(room, docId)
            engine.connectPresenceChannel(room, docId)
        }
    }

    override suspend fun disconnectSharedRootRoom(rootId: String): Unit = withContext(dispatcher) {
        engine.disconnectTreeChannel(rootId)
        disconnectRoom(rootId)
    }

    override suspend fun disconnectRoom(roomId: String): Unit = withContext(dispatcher) {
        activeRooms.remove(roomId)
        val current = _syncState.value
        _syncState.value = current.copy(
            isConnected = activeRooms.isNotEmpty(),
            connectedPeerCount = activeRooms.size,
            activeRooms = activeRooms.keys.toList(),
            transportMode = if (activeRooms.isNotEmpty()) NetworkTransportMode.DirectP2P else NetworkTransportMode.Offline,
            pendingSyncOperations = 0,
        )
    }

    override suspend fun forceResync(rootId: String): Unit = withContext(dispatcher) {
        // Trigger self-healing anti-entropy reconciliation and projection rebuild
        engine.projectionManager?.rebuildAll()
        val current = _syncState.value
        val now = Clock.System.now().toEpochMilliseconds()
        _syncState.value = current.copy(
            lastResyncTimestamp = now,
            lastProjectionRebuildTimestamp = now,
        )
    }

    override suspend fun rebuildProjections(): Unit = withContext(dispatcher) {
        // Reconstruct SQLite indices from authoritative CRDT snapshots stored in DurableStore
        engine.projectionManager?.rebuildAll()
        val current = _syncState.value
        _syncState.value = current.copy(
            lastProjectionRebuildTimestamp = Clock.System.now().toEpochMilliseconds(),
        )
    }

    override suspend fun updatePeerMetrics(peerId: String, metrics: PeerMetricsState): Unit = withContext(dispatcher) {
        val updatedMap = _peerMetrics.value.toMutableMap()
        updatedMap[peerId] = metrics
        _peerMetrics.value = updatedMap

        // Update overall sync stats
        val current = _syncState.value
        val connectedPeers = updatedMap.values.filter { it.isConnected }
        val avgRtt = if (connectedPeers.isNotEmpty()) {
            connectedPeers.map { it.rttMillis }.average().toLong()
        } else 0L
        val avgLoss = if (connectedPeers.isNotEmpty()) {
            connectedPeers.map { it.packetLossRate }.average()
        } else 0.0

        _syncState.value = current.copy(
            connectedPeerCount = connectedPeers.size,
            avgRttMillis = avgRtt,
            avgPacketLossRate = avgLoss,
        )
    }

    override suspend fun updateChannelMetrics(channelMetrics: List<ChannelSyncMetricsState>): Unit = withContext(dispatcher) {
        val current = _syncState.value
        _syncState.value = current.copy(
            channelMetrics = channelMetrics,
            pendingSyncOperations = channelMetrics.sumOf { it.pendingOps },
        )
    }
}
