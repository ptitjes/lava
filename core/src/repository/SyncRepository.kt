package io.github.ptitjes.lava.core.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.LavaEngine
import io.github.ptitjes.lava.core.LavaNodeKind
import io.github.ptitjes.lava.core.net.DynamicCompositeLoom
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.RootInviteState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import us.tractat.kuilt.core.InMemoryLoom
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.Pattern
import us.tractat.kuilt.ext.access.AccessRole
import us.tractat.kuilt.ext.tree.DurableStoreKeys
import us.tractat.kuilt.session.LeaveReason
import us.tractat.kuilt.session.MembershipEvent
import us.tractat.kuilt.session.Room
import us.tractat.kuilt.session.SeamRoomFactory

@Serializable
public enum class SharedRootRole {
    HOST,
    JOINER,
}

@Serializable
public data class SharedRootConnectionMetadata(
    val rootId: String,
    val rootName: String,
    val role: SharedRootRole,
    val wsEndpoint: String,
    val roomKey: String,
    val hostPeerId: String = "",
    val inviteUri: String = "",
)

public interface SyncRepository {
    public val syncState: StateFlow<NetworkSyncState>
    public val peerMetrics: StateFlow<Map<String, PeerMetricsState>>
    public suspend fun hostSharedRoot(
        rootId: String,
        wsEndpoint: String? = null,
        roomKey: String? = null,
    ): String = ""
    public suspend fun joinSharedRoot(invite: RootInviteState): RootItemState =
        RootItemState(rootId = invite.rootId, name = invite.name, isShared = true)
    public suspend fun joinSharedRoot(
        rootId: String,
        rootName: String,
        wsEndpoint: String,
        roomKey: String,
        hostPeerId: String = "",
    ): RootItemState = joinSharedRoot(
        RootInviteState(
            rootId = rootId,
            name = rootName,
            wsEndpoint = wsEndpoint,
            roomKey = roomKey,
            hostPeerId = hostPeerId,
        )
    )
    public suspend fun triggerAntiEntropyResync(rootId: String = ""): Unit = forceResync(rootId)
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
    private val loom: Loom,
    private val accessRepository: AccessRepository,
    private val treeRepository: TreeRepository,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : SyncRepository {

    public constructor(
        engine: LavaEngine,
        loom: Loom = InMemoryLoom(),
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        engine = engine,
        loom = loom,
        accessRepository = LavaAccessRepository(engine, dispatcher),
        treeRepository = LavaTreeRepository(engine, dispatcher),
        dispatcher = dispatcher,
    )

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()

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
    private val disconnectedRooms = mutableSetOf<String>()
    private val rosterWatcherJobs = mutableMapOf<String, Job>()

    init {
        scope.launch(dispatcher) {
            restorePersistedSharedRoots()
        }
    }

    public suspend fun restorePersistedSharedRoots(): Unit = withContext(dispatcher) {
        val keys = engine.store.list(DurableStoreKeys.ROOT_SYNC_METADATA_PREFIX)
        for (key in keys) {
            val bytes = engine.store.read(key) ?: continue
            val meta = runCatching {
                json.decodeFromString(SharedRootConnectionMetadata.serializer(), bytes.decodeToString())
            }.getOrNull() ?: continue

            treeRepository.setRootShared(meta.rootId, true)
            when (meta.role) {
                SharedRootRole.HOST -> {
                    if (!activeRooms.containsKey(meta.rootId)) {
                        runCatching {
                            hostSharedRoot(
                                rootId = meta.rootId,
                                wsEndpoint = null,
                                roomKey = meta.roomKey,
                            )
                        }
                    }
                }
                SharedRootRole.JOINER -> {
                    val currentRoom = activeRooms[meta.rootId]
                    val isAlive = currentRoom != null && meta.rootId !in disconnectedRooms
                    if (!isAlive) {
                        runCatching {
                            joinSharedRoot(
                                RootInviteState(
                                    rootId = meta.rootId,
                                    name = meta.rootName,
                                    wsEndpoint = meta.wsEndpoint,
                                    roomKey = meta.roomKey,
                                    hostPeerId = meta.hostPeerId,
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    override suspend fun hostSharedRoot(
        rootId: String,
        wsEndpoint: String?,
        roomKey: String?,
    ): String = withContext(dispatcher) {
        mutex.withLock {
            val root = engine.openRoot(rootId) ?: engine.createRoot(rootId, rootId)
            treeRepository.setRootShared(rootId, true)

            val effectiveEndpoint = wsEndpoint?.takeIf { it.isNotBlank() }
                ?: (loom as? DynamicCompositeLoom)?.localRendezvousEndpoint
                ?: engine.localRendezvousEndpoint
                ?: "ws://127.0.0.1:8080/ws"

            val persistedBytes = engine.store.read(DurableStoreKeys.rootSyncMetadata(rootId))
            val persistedMeta = persistedBytes?.let {
                runCatching {
                    json.decodeFromString(SharedRootConnectionMetadata.serializer(), it.decodeToString())
                }.getOrNull()
            }

            val effectiveRoomKey = when {
                !roomKey.isNullOrBlank() -> roomKey
                persistedMeta != null && persistedMeta.role == SharedRootRole.HOST && persistedMeta.roomKey.isNotBlank() ->
                    persistedMeta.roomKey
                else -> {
                    val contentKey = engine.getOrCreateRootContentKey(rootId)
                    val epoch = root.accessPolicy?.activeEpoch ?: 1L
                    LavaRendezvous.deriveSharedRootRoomKey(rootId, contentKey, epoch)
                }
            }

            val inviteUri = LavaRendezvous.formatRootInviteUri(
                rootId = rootId,
                rootName = root.name,
                wsEndpoint = effectiveEndpoint,
                roomKey = effectiveRoomKey,
                hostPeerId = engine.peerId,
            )

            val metadata = SharedRootConnectionMetadata(
                rootId = rootId,
                rootName = root.name,
                role = SharedRootRole.HOST,
                wsEndpoint = effectiveEndpoint,
                roomKey = effectiveRoomKey,
                hostPeerId = engine.peerId,
                inviteUri = inviteUri,
            )
            engine.store.writeAtomically(
                DurableStoreKeys.rootSyncMetadata(rootId),
                json.encodeToString(SharedRootConnectionMetadata.serializer(), metadata).encodeToByteArray(),
            )

            if (!activeRooms.containsKey(rootId)) {
                val pattern = Pattern(
                    sessionName = "lava:root:$rootId",
                    maxPeers = 16,
                    roomKey = effectiveRoomKey,
                )
                val roomFactory = SeamRoomFactory.systemClock(loom = loom, scope = scope)
                val room = roomFactory.host(pattern = pattern, memberName = engine.peerId)
                connectSharedRootRoomInternal(rootId, room)
            }

            inviteUri
        }
    }

    override suspend fun joinSharedRoot(invite: RootInviteState): RootItemState = withContext(dispatcher) {
        mutex.withLock {
            val rootName = invite.name.ifBlank { invite.rootId }
            val root = engine.createRoot(name = rootName, rootId = invite.rootId)
            if (root.name != rootName) {
                engine.renameRoot(invite.rootId, rootName)
            }
            treeRepository.setRootShared(invite.rootId, true)

            val metadata = SharedRootConnectionMetadata(
                rootId = invite.rootId,
                rootName = rootName,
                role = SharedRootRole.JOINER,
                wsEndpoint = invite.wsEndpoint,
                roomKey = invite.roomKey,
                hostPeerId = invite.hostPeerId,
                inviteUri = invite.inviteUri,
            )
            engine.store.writeAtomically(
                DurableStoreKeys.rootSyncMetadata(invite.rootId),
                json.encodeToString(SharedRootConnectionMetadata.serializer(), metadata).encodeToByteArray(),
            )

            // Close any previous room for this rootId before dialing fresh
            activeRooms.remove(invite.rootId)?.let { prev ->
                runCatching { prev.leave(LeaveReason.Normal) }
            }

            val existingRendezvous = LavaRendezvous.createExistingRendezvous(invite)
            val effectiveTag = if (loom is InMemoryLoom && existingRendezvous.tag !is us.tractat.kuilt.core.InMemoryTag) {
                val t = existingRendezvous.tag
                us.tractat.kuilt.core.InMemoryTag(
                    sessionName = t.sessionName,
                    peerKey = t.peerKey,
                    roomKey = t.roomKey,
                )
            } else {
                existingRendezvous.tag
            }
            val roomFactory = SeamRoomFactory.systemClock(loom = loom, scope = scope)
            val room = roomFactory.join(tag = effectiveTag, memberName = engine.peerId)
            connectSharedRootRoomInternal(invite.rootId, room)

            treeRepository.refreshRoots()
            RootItemState(
                rootId = invite.rootId,
                name = rootName,
                createdAt = 0L,
                isShared = true,
                role = AccessRole.Editor,
                isPinned = engine.isPinned(invite.rootId, invite.rootId),
            )
        }
    }

    override suspend fun connectRoom(roomId: String, room: Room): Unit = withContext(dispatcher) {
        activeRooms[roomId] = room
        watchRoomRoster(roomId, room)
        updateSyncStateFromRooms()
    }

    override suspend fun connectSharedRootRoom(rootId: String, room: Room): Unit = withContext(dispatcher) {
        connectSharedRootRoomInternal(rootId, room)
    }

    private suspend fun connectSharedRootRoomInternal(rootId: String, room: Room) {
        activeRooms[rootId] = room
        watchRoomRoster(rootId, room)
        updateSyncStateFromRooms()

        val root = engine.openRoot(rootId) ?: engine.createRoot(rootId, rootId)
        engine.connectTreeChannel(room, rootId)

        // Eagerly attach DocumentReplicator for all DocRefs in the root + pinned/open docs
        val docIds = mutableSetOf<String>()
        docIds.addAll(engine.getEagerDocIds(rootId))
        for (nodeId in root.tree.allNodes()) {
            val kind = root.tree.getKind(nodeId)
            if (kind is LavaNodeKind.DocRef) {
                docIds.add(kind.docId)
            }
        }
        for (docId in docIds) {
            engine.openDocument(docId, rootId)
            engine.connectDocumentChannel(room, docId)
            if (engine.sessionManager.getSession(docId) != null || docId in engine.getEagerDocIds(rootId)) {
                engine.connectPresenceChannel(room, docId)
            }
        }
    }

    private fun watchRoomRoster(roomId: String, room: Room) {
        disconnectedRooms.remove(roomId)
        rosterWatcherJobs.remove(roomId)?.cancel()
        rosterWatcherJobs[roomId] = scope.launch(dispatcher) {
            launch {
                room.events.collect { event ->
                    if (event is MembershipEvent.HostLost || event is MembershipEvent.AdmissionFailed) {
                        disconnectedRooms.add(roomId)
                    }
                }
            }
            var prevPeerIds = emptySet<String>()
            room.roster.collect { members ->
                val remoteMembers = members.filter { it.id != room.selfId }
                val newPeers = remoteMembers.map { it.id.value }.toSet() - prevPeerIds
                prevPeerIds = remoteMembers.map { it.id.value }.toSet()

                val updatedMetrics = _peerMetrics.value.toMutableMap()
                for (m in remoteMembers) {
                    updatedMetrics[m.id.value] = PeerMetricsState(
                        peerId = m.id.value,
                        displayName = m.identity.displayName.ifBlank { m.id.value },
                        rttMillis = 5L,
                        packetLossRate = 0.0,
                        isConnected = true,
                        transportType = "WebSocket / P2P",
                    )
                }
                _peerMetrics.value = updatedMetrics
                updateSyncStateFromRooms()

                if (newPeers.isNotEmpty()) {
                    // Broadcast local tree and document states to newly admitted collaborator(s)
                    engine.getTreeReplicators(roomId).forEach { it.broadcastMutation() }
                    val root = engine.openRoot(roomId)
                    if (root != null) {
                        for (nodeId in root.tree.allNodes()) {
                            val kind = root.tree.getKind(nodeId)
                            if (kind is LavaNodeKind.DocRef) {
                                engine.openDocument(kind.docId, roomId)
                                engine.connectDocumentChannel(room, kind.docId)?.broadcast()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun updateSyncStateFromRooms() {
        val current = _syncState.value
        val remotePeerCount = activeRooms.values
            .flatMap { r -> r.roster.value.filter { it.id != r.selfId }.map { it.id.value } }
            .distinct()
            .size
        val effectivePeerCount = maxOf(remotePeerCount, activeRooms.size)
        _syncState.value = current.copy(
            isConnected = activeRooms.isNotEmpty(),
            connectedPeerCount = if (activeRooms.isNotEmpty()) effectivePeerCount else 0,
            activeRooms = activeRooms.keys.toList(),
            transportMode = if (activeRooms.isNotEmpty()) NetworkTransportMode.DirectP2P else NetworkTransportMode.Offline,
            pendingSyncOperations = 0,
        )
    }

    override suspend fun disconnectSharedRootRoom(rootId: String): Unit = withContext(dispatcher) {
        engine.disconnectTreeChannel(rootId)
        disconnectRoom(rootId)
    }

    override suspend fun disconnectRoom(roomId: String): Unit = withContext(dispatcher) {
        rosterWatcherJobs.remove(roomId)?.cancel()
        val removed = activeRooms.remove(roomId)
        runCatching { removed?.leave(LeaveReason.Normal) }
        updateSyncStateFromRooms()
    }

    override suspend fun forceResync(rootId: String): Unit = withContext(dispatcher) {
        restorePersistedSharedRoots()
        val targetRootIds = if (rootId.isNotBlank()) listOf(rootId) else activeRooms.keys.toList()
        for (rId in targetRootIds) {
            engine.getTreeReplicators(rId).forEach { it.broadcastMutation() }
            val root = engine.openRoot(rId)
            if (root != null) {
                for (nodeId in root.tree.allNodes()) {
                    val kind = root.tree.getKind(nodeId)
                    if (kind is LavaNodeKind.DocRef) {
                        engine.getDocumentReplicators(kind.docId).forEach { it.broadcast() }
                    }
                }
            }
        }
        engine.projectionManager?.rebuildAll()
        val current = _syncState.value
        val now = Clock.System.now().toEpochMilliseconds()
        _syncState.value = current.copy(
            lastResyncTimestamp = now,
            lastProjectionRebuildTimestamp = now,
        )
    }

    override suspend fun rebuildProjections(): Unit = withContext(dispatcher) {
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

public object NoOpSyncRepository : SyncRepository {
    override val syncState: StateFlow<NetworkSyncState> = MutableStateFlow(NetworkSyncState())
    override val peerMetrics: StateFlow<Map<String, PeerMetricsState>> = MutableStateFlow(emptyMap())
    override suspend fun connectRoom(roomId: String, room: Room) {}
    override suspend fun disconnectRoom(roomId: String) {}
    override suspend fun connectSharedRootRoom(rootId: String, room: Room) {}
    override suspend fun disconnectSharedRootRoom(rootId: String) {}
    override suspend fun forceResync(rootId: String) {}
    override suspend fun rebuildProjections() {}
    override suspend fun updatePeerMetrics(peerId: String, metrics: PeerMetricsState) {}
    override suspend fun updateChannelMetrics(channelMetrics: List<ChannelSyncMetricsState>) {}
}
