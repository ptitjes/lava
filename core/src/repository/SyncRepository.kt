package io.github.ptitjes.lava.core.repository

import io.github.ptitjes.lava.core.LavaEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import us.tractat.kuilt.session.Room

public interface SyncRepository {
    public val syncState: StateFlow<NetworkSyncState>
    public val peerMetrics: StateFlow<Map<String, PeerMetricsState>>
    public suspend fun connectRoom(roomId: String, room: Room)
    public suspend fun disconnectRoom(roomId: String)
    public suspend fun forceResync(rootId: String)
}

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
        _syncState.value = NetworkSyncState(
            isConnected = true,
            connectedPeerCount = activeRooms.size,
            activeRooms = activeRooms.keys.toList(),
            transportMode = NetworkTransportMode.DirectP2P,
            pendingSyncOperations = 0,
        )
    }

    override suspend fun disconnectRoom(roomId: String): Unit = withContext(dispatcher) {
        activeRooms.remove(roomId)
        _syncState.value = NetworkSyncState(
            isConnected = activeRooms.isNotEmpty(),
            connectedPeerCount = activeRooms.size,
            activeRooms = activeRooms.keys.toList(),
            transportMode = if (activeRooms.isNotEmpty()) NetworkTransportMode.DirectP2P else NetworkTransportMode.Offline,
            pendingSyncOperations = 0,
        )
    }

    override suspend fun forceResync(rootId: String): Unit = withContext(dispatcher) {
        // Trigger self-healing projection & tree sync
        engine.projectionManager?.rebuildAll()
    }
}
