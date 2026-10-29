package io.github.ptitjes.lava.core.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.DocumentReplicator
import io.github.ptitjes.lava.core.DocumentSequence
import io.github.ptitjes.lava.core.LavaEngine
import io.github.ptitjes.lava.core.LavaNodeKind
import io.github.ptitjes.lava.core.LavaNodeMetadata
import io.github.ptitjes.lava.core.LavaTreeNode
import io.github.ptitjes.lava.core.PresenceChannel
import io.github.ptitjes.lava.core.RootManifest
import io.github.ptitjes.lava.core.TreeReplicator
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.RootInviteState
import io.github.ptitjes.lava.core.util.lavaSynchronized
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import us.tractat.kuilt.core.InMemoryLoom
import us.tractat.kuilt.core.InMemoryTag
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.Pattern
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.CloseReason
import io.github.ptitjes.lava.core.net.LavaTag
import io.github.ptitjes.lava.core.net.NonClosingSeamView
import us.tractat.kuilt.ext.access.AccessRole
import us.tractat.kuilt.ext.tree.DurableStore
import us.tractat.kuilt.ext.tree.DurableStoreKeys
import us.tractat.kuilt.session.LeaveReason
import us.tractat.kuilt.session.MembershipEvent
import us.tractat.kuilt.session.Room
import us.tractat.kuilt.session.SeamRoomFactory
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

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

public interface SyncRepository : AutoCloseable {
    public val syncState: StateFlow<NetworkSyncState>
    public val peerMetrics: StateFlow<Map<String, PeerMetricsState>>

    public fun getTreeReplicators(rootId: String): List<TreeReplicator<LavaNodeKind, LavaNodeMetadata>> = emptyList()
    public fun getDocumentReplicators(docId: String): List<DocumentReplicator> = emptyList()
    public fun getPresenceChannel(docId: String): PresenceChannel? = getPresenceChannels(docId).lastOrNull()
    public fun getPresenceChannels(docId: String): List<PresenceChannel> = emptyList()
    public fun observePresenceChannels(docId: String): StateFlow<List<PresenceChannel>> = MutableStateFlow(emptyList())
    public fun getActiveRootRooms(rootId: String): List<Room> = emptyList()

    override fun close() {}

    public fun connectTreeChannel(
        room: Room,
        rootId: String,
        onTreeUpdated: (suspend () -> Unit)? = null,
    ): TreeReplicator<LavaNodeKind, LavaNodeMetadata>? = null

    public fun disconnectTreeChannel(rootId: String) {}

    public fun connectDocumentChannel(room: Room, docId: String): DocumentReplicator? = null

    public fun disconnectDocumentChannel(docId: String) {}

    public fun connectPresenceChannel(room: Room, docId: String): PresenceChannel? = null

    public fun disconnectPresenceChannel(docId: String) {}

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

    public suspend fun startPairingHost(
        payload: PairingPayloadState,
        onEnrollingDeviceDiscovered: suspend (deviceName: String, signingPubKeyHex: String, encryptionPubKeyHex: String) -> Unit = { _, _, _ -> },
        onPairingCompleted: suspend () -> Unit = {},
    ): AutoCloseable = AutoCloseable {}

    public suspend fun startPairingHostSession(
        payload: PairingPayloadState,
    ): DevicePairingSession = object : DevicePairingSession {
        override val state: StateFlow<DevicePairingState> = MutableStateFlow(DevicePairingState.Idle)
        override suspend fun awaitCompletion(timeout: kotlin.time.Duration): Result<Unit> = Result.success(Unit)
        override fun close() {}
    }

    public suspend fun executeJoinPairing(
        pairingUri: String,
        deviceName: String,
    ): Boolean = false

    public suspend fun createPairingJoinerSession(
        payload: PairingPayloadState,
    ): DevicePairingSession = object : DevicePairingSession {
        override val state: StateFlow<DevicePairingState> = MutableStateFlow(DevicePairingState.Idle)
        override suspend fun awaitCompletion(timeout: kotlin.time.Duration): Result<Unit> = Result.success(Unit)
        override fun close() {}
    }

    public suspend fun createPairingJoinerSession(
        pairingUri: String,
    ): DevicePairingSession = object : DevicePairingSession {
        override val state: StateFlow<DevicePairingState> = MutableStateFlow(DevicePairingState.Idle)
        override suspend fun awaitCompletion(timeout: kotlin.time.Duration): Result<Unit> = Result.success(Unit)
        override fun close() {}
    }

    public suspend fun ensurePersonalSyncRoomActive() {}

    public suspend fun rotateSharedRootEpoch(rootId: String, newRoomKey: String) {}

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
public class LavaSyncRepository(
    public val store: DurableStore,
    public val treeRepository: TreeRepository,
    public val documentRepository: DocumentRepository,
    public val accessRepository: AccessRepository,
    public val identityRepository: IdentityRepository,
    public val loom: Loom = InMemoryMeshLoom(PeerId("peer-default")),
    public val peerId: String = "peer-default",
    public val projectionPipeline: ProjectionPipeline? = null,
    public var engine: LavaEngine? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : SyncRepository {

    @Inject
    public constructor(
        store: DurableStore,
        treeRepository: TreeRepository,
        documentRepository: DocumentRepository,
        accessRepository: AccessRepository,
        identityRepository: IdentityRepository,
        loom: Loom,
        peerId: String,
        projectionPipeline: ProjectionPipeline,
    ) : this(
        store = store,
        treeRepository = treeRepository,
        documentRepository = documentRepository,
        accessRepository = accessRepository,
        identityRepository = identityRepository,
        loom = loom,
        peerId = peerId,
        projectionPipeline = projectionPipeline,
        engine = null,
        dispatcher = Dispatchers.Default,
    )

    public constructor(
        engine: LavaEngine,
        treeRepository: TreeRepository,
        documentRepository: DocumentRepository,
        accessRepository: AccessRepository,
        identityRepository: IdentityRepository,
        loom: Loom = InMemoryMeshLoom(PeerId(engine.peerId)),
    ) : this(
        store = engine.store,
        treeRepository = treeRepository,
        documentRepository = documentRepository,
        accessRepository = accessRepository,
        identityRepository = identityRepository,
        loom = loom,
        peerId = engine.peerId,
        engine = engine,
    )

    public constructor(
        engine: LavaEngine,
        loom: Loom = InMemoryMeshLoom(PeerId(engine.peerId)),
        accessRepository: AccessRepository = engine.accessRepository,
        treeRepository: TreeRepository = engine.treeRepository,
        identityRepository: IdentityRepository = engine.identityRepository,
        documentRepository: DocumentRepository = engine.documentRepository,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = engine.store,
        treeRepository = treeRepository,
        documentRepository = documentRepository,
        accessRepository = accessRepository,
        identityRepository = identityRepository,
        loom = loom,
        peerId = engine.peerId,
        engine = engine,
        dispatcher = dispatcher,
    )

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val roomStartMutex = Mutex()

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
    private val activeRootRooms = mutableMapOf<String, MutableList<Room>>()
    private val replicators = mutableMapOf<String, MutableList<TreeReplicator<LavaNodeKind, LavaNodeMetadata>>>()
    private val docReplicators = mutableMapOf<String, MutableList<DocumentReplicator>>()
    private val presenceChannels = mutableMapOf<String, MutableList<PresenceChannel>>()
    private val docPresenceFlows = mutableMapOf<String, MutableStateFlow<List<PresenceChannel>>>()
    private val disconnectedRooms = mutableSetOf<String>()
    private val rosterWatcherJobs = mutableMapOf<String, Job>()
    private val personalRootsJobs = mutableMapOf<String, Job>()
    private val roomJobs = mutableMapOf<String, Job>()
    private val activeRoomKeys = mutableMapOf<String, String>()

    init {
        if (accessRepository is LavaAccessRepository) {
            accessRepository.syncRepository = this
        }
        if (documentRepository is LavaDocumentRepository) {
            documentRepository.syncRepository = this
        }
        val eng = engine
        if (eng != null) {
            eng.syncRepository = this
            eng.addCloseListener {
                close()
            }
        }

        scope.launch(dispatcher) {
            restorePersistedSharedRoots()
        }

        scope.launch(dispatcher) {
            identityRepository.identityState.collect { identity ->
                if (identity != null) {
                    val hasPersonalSync = store.read(us.tractat.kuilt.ext.tree.StoreKey("identity/personal_sync_secret")) != null ||
                        identityRepository.enrolledDevices.value.size > 1
                    if (hasPersonalSync) {
                        ensurePersonalSyncRoomActive()
                    }
                }
            }
        }

        scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            treeRepository.treeEvents.collect { event ->
                handleTreeEvent(event)
            }
        }

        scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            treeRepository.roots.collect { rootList ->
                handleRootsChanged(rootList)
            }
        }

        scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            var prevSessions = emptySet<String>()
            documentRepository.activeSessions.collect { sessionsMap ->
                val currentSessions = sessionsMap.keys
                val acquired = currentSessions - prevSessions
                val released = prevSessions - currentSessions
                prevSessions = currentSessions

                for (docId in acquired) {
                    val rootId = sessionsMap[docId]?.rootId
                        ?: findRootIdForDocSync(docId)
                    val rooms = getActiveRoomsForRoot(rootId)
                    for (room in rooms) {
                        connectDocumentChannel(room, docId)
                        connectPresenceChannel(room, docId)
                    }
                }

                for (docId in released) {
                    disconnectPresenceChannel(docId)
                    if (!isDocPinned(docId)) {
                        disconnectDocumentChannel(docId)
                    }
                }
            }
        }

        scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            documentRepository.documentEvents.collect { event ->
                handleDocumentEvent(event)
            }
        }
    }

    private val attachedDocRepos = mutableSetOf<DocumentRepository>(documentRepository)

    internal fun attachDocumentRepository(repo: DocumentRepository) {
        if (!lavaSynchronized(attachedDocRepos) { attachedDocRepos.add(repo) }) return
        scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            var prevSessions = emptySet<String>()
            repo.activeSessions.collect { sessionsMap ->
                val currentSessions = sessionsMap.keys
                val acquired = currentSessions - prevSessions
                val released = prevSessions - currentSessions
                prevSessions = currentSessions

                for (docId in acquired) {
                    val rootId = sessionsMap[docId]?.rootId
                        ?: findRootIdForDocSync(docId)
                    val rooms = getActiveRoomsForRoot(rootId)
                    for (room in rooms) {
                        connectDocumentChannel(room, docId)
                        connectPresenceChannel(room, docId)
                    }
                }

                for (docId in released) {
                    disconnectPresenceChannel(docId)
                    if (!isDocPinned(docId)) {
                        disconnectDocumentChannel(docId)
                    }
                }
            }
        }
        scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            repo.documentEvents.collect { event ->
                handleDocumentEvent(event)
            }
        }
    }

    internal fun onSessionAcquiredSync(rootId: String, docId: String) {
        val effectiveRootId = rootId.ifBlank { findRootIdForDocSync(docId) }
        val rooms = getActiveRoomsForRoot(effectiveRootId)
        for (room in rooms) {
            connectDocumentChannel(room, docId)
            connectPresenceChannel(room, docId)
        }
    }

    internal fun onSessionReleasedSync(docId: String) {
        disconnectPresenceChannel(docId)
        val lavaTree = treeRepository as? LavaTreeRepository
        val isPinnedSync = lavaTree != null && treeRepository.roots.value.any { docId in lavaTree.getEagerDocIdsSync(it.rootId) }
        if (!isPinnedSync) {
            scope.launch(dispatcher) {
                if (!isDocPinned(docId)) {
                    disconnectDocumentChannel(docId)
                }
            }
        }
    }

    private fun isSessionActiveForDoc(docId: String): Boolean {
        if (documentRepository.activeSessions.value.containsKey(docId)) return true
        val repos = lavaSynchronized(attachedDocRepos) { attachedDocRepos.toList() }
        return repos.any { it.activeSessions.value.containsKey(docId) }
    }

    private fun getEagerDocIdsForRootSync(rootId: String): Set<String> {
        val lavaTree = treeRepository as? LavaTreeRepository
        return lavaTree?.getEagerDocIdsSync(rootId) ?: emptySet()
    }

    private fun getDocIdsForRootSync(rootId: String): Set<String> {
        val lavaTree = treeRepository as? LavaTreeRepository
        val fromTree = lavaTree?.docIdsForRootSync(rootId) ?: emptySet()
        val fromObserved = treeRepository.observeTree(rootId).value.mapNotNull { node ->
            when (node) {
                is TreeNodeItemState.DocRef -> node.docId
                is TreeNodeItemState.DocAlias -> node.docId
                else -> null
            }
        }
        return fromTree + fromObserved
    }

    private suspend fun isDocPinned(docId: String): Boolean {
        val lavaTree = treeRepository as? LavaTreeRepository
        if (lavaTree != null) {
            val syncMatch = treeRepository.roots.value.any { docId in lavaTree.getEagerDocIdsSync(it.rootId) }
            if (syncMatch) return true
        }
        return treeRepository.roots.value.any { docId in treeRepository.getEagerDocIds(it.rootId) }
    }

    private fun findRootIdForDocSync(docId: String): String {
        for (root in treeRepository.roots.value) {
            if (docId in getDocIdsForRootSync(root.rootId) || docId in getEagerDocIdsForRootSync(root.rootId)) {
                return root.rootId
            }
        }
        return treeRepository.roots.value.firstOrNull()?.rootId ?: "default"
    }

    private suspend fun findRootIdForDoc(docId: String): String {
        val syncFound = findRootIdForDocSync(docId)
        if (syncFound != "default" || treeRepository.roots.value.any { it.rootId == "default" }) {
            for (root in treeRepository.roots.value) {
                if (docId in treeRepository.docIdsForRoot(root.rootId) || docId in treeRepository.getEagerDocIds(root.rootId)) {
                    return root.rootId
                }
            }
        }
        return syncFound
    }

    private fun getActiveRoomsForRoot(rootId: String): List<Room> {
        val fromRootRooms = getActiveRootRooms(rootId)
        val rootManifest = treeRepository.roots.value.firstOrNull { it.rootId == rootId }
        val fromActiveRooms = if (rootManifest?.isShared == true) {
            listOfNotNull(activeRooms[rootId])
        } else {
            val identity = identityRepository.identityState.value
            if (identity != null) {
                listOfNotNull(activeRooms["user:${identity.userId}"])
            } else {
                listOfNotNull(activeRooms[rootId])
            }
        }
        return (fromRootRooms + fromActiveRooms).distinct()
    }

    private suspend fun handleTreeEvent(event: TreeChangeEvent) {
        when (event) {
            is TreeChangeEvent.RootOpened -> {
                val rooms = getActiveRoomsForRoot(event.rootId)
                val syncEager = getEagerDocIdsForRootSync(event.rootId).toMutableSet()
                for (node in event.nodes) {
                    when (node) {
                        is LavaTreeNode.DocRefNode -> syncEager.add(node.docId)
                        is LavaTreeNode.DocAliasNode -> syncEager.add(node.docId)
                        else -> {}
                    }
                }
                for (room in rooms) {
                    connectTreeChannel(room, event.rootId)
                    for (docId in syncEager) {
                        connectDocumentChannel(room, docId)
                        if (isSessionActiveForDoc(docId)) {
                            connectPresenceChannel(room, docId)
                        }
                    }
                }
                if (!event.manifest.isShared) {
                    broadcastPersonalRoots()
                }
            }
            is TreeChangeEvent.DocRefCreated -> {
                val rooms = getActiveRoomsForRoot(event.rootId)
                for (room in rooms) {
                    connectTreeChannel(room, event.rootId)
                    connectDocumentChannel(room, event.docId)
                    if (isSessionActiveForDoc(event.docId)) {
                        connectPresenceChannel(room, event.docId)
                    }
                }
                for (rep in getTreeReplicators(event.rootId)) {
                    runCatching { rep.broadcastMutation() }
                }
                for (rep in getDocumentReplicators(event.docId)) {
                    runCatching { rep.broadcastFullState() }
                }
            }
            is TreeChangeEvent.PinChanged -> {
                val rooms = getActiveRoomsForRoot(event.rootId)
                if (event.pinned) {
                    val eagerDocs = getEagerDocIdsForRootSync(event.rootId).ifEmpty {
                        treeRepository.getEagerDocIds(event.rootId)
                    }
                    for (docId in eagerDocs) {
                        for (room in rooms) {
                            connectTreeChannel(room, event.rootId)
                            connectDocumentChannel(room, docId)
                            if (isSessionActiveForDoc(docId)) {
                                connectPresenceChannel(room, docId)
                            }
                        }
                        for (rep in getDocumentReplicators(docId)) {
                            runCatching { rep.broadcastFullState() }
                        }
                    }
                } else {
                    val eagerDocs = getEagerDocIdsForRootSync(event.rootId)
                    val allRootDocs = getDocIdsForRootSync(event.rootId).ifEmpty {
                        treeRepository.docIdsForRoot(event.rootId)
                    }
                    for (docId in allRootDocs) {
                        if (docId !in eagerDocs && !isSessionActiveForDoc(docId)) {
                            disconnectPresenceChannel(docId)
                            disconnectDocumentChannel(docId)
                        }
                    }
                }
            }
            is TreeChangeEvent.NodeMutated -> {
                if (event.isLocal) {
                    val rooms = getActiveRoomsForRoot(event.rootId)
                    for (room in rooms) {
                        connectTreeChannel(room, event.rootId)
                    }
                    for (rep in getTreeReplicators(event.rootId)) {
                        runCatching { rep.broadcastMutation() }
                    }
                }
            }
            is TreeChangeEvent.RootRenamed -> {
                val rooms = getActiveRoomsForRoot(event.rootId)
                for (room in rooms) {
                    connectTreeChannel(room, event.rootId)
                }
                for (rep in getTreeReplicators(event.rootId)) {
                    runCatching { rep.broadcastMutation() }
                }
                broadcastPersonalRoots()
            }
        }
    }

    private suspend fun handleDocumentEvent(event: DocumentChangeEvent) {
        when (event) {
            is DocumentChangeEvent.ContentChanged -> {
                if (event.isLocal) {
                    for (rep in getDocumentReplicators(event.docId)) {
                        runCatching { rep.broadcastFullState() }
                    }
                }
            }
            is DocumentChangeEvent.TitleChanged -> {
                val rootId = event.rootId ?: findRootIdForDoc(event.docId)
                for (rep in getTreeReplicators(rootId)) {
                    runCatching { rep.broadcastMutation() }
                }
            }
        }
    }

    private suspend fun handleRootsChanged(rootList: List<RootItemState>) {
        val identity = identityRepository.identityState.value
        val personalRoom = identity?.let { activeRooms["user:${it.userId}"] }
        if (personalRoom != null) {
            for (root in rootList.filter { !it.isShared }) {
                (treeRepository as? LavaTreeRepository)?.getOrOpenRoot(root.rootId)
                connectTreeChannel(personalRoom, root.rootId)
            }
            broadcastPersonalRoots(personalRoom)
        }
        for (root in rootList.filter { it.isShared }) {
            val sharedRoom = activeRooms[root.rootId]
            if (sharedRoom != null) {
                (treeRepository as? LavaTreeRepository)?.getOrOpenRoot(root.rootId)
                connectTreeChannel(sharedRoom, root.rootId)
            }
        }
    }

    private fun broadcastPersonalRoots(room: Room? = null, allowEmpty: Boolean = false) {
        val identity = identityRepository.identityState.value ?: return
        val targetRoom = room ?: activeRooms["user:${identity.userId}"] ?: return
        val personalRoots = treeRepository.roots.value
            .filter { !it.isShared }
            .map { RootManifest(rootId = it.rootId, name = it.name, createdAt = it.createdAt, isShared = false) }
        if (personalRoots.isEmpty() && !allowEmpty) return
        val payload = json.encodeToString(ListSerializer(RootManifest.serializer()), personalRoots).encodeToByteArray()
        val ch = targetRoom.channel("lava:user:${identity.userId}:roots")
        scope.launch(dispatcher) {
            runCatching { ch.broadcast(payload) }
        }
    }

    private fun watchPersonalRootsChannel(roomId: String, userId: String, room: Room) {
        personalRootsJobs.remove(roomId)?.cancel()
        val ch = room.channel("lava:user:$userId:roots")
        personalRootsJobs[roomId] = scope.launch(dispatcher) {
            launch {
                broadcastPersonalRoots(room, allowEmpty = true)
                while (true) {
                    kotlinx.coroutines.delay(150.milliseconds)
                    if (room.roster.value.any { it.id != room.selfId }) {
                        broadcastPersonalRoots(room)
                    }
                }
            }
            ch.incoming.collect { swatch ->
                val manifests = runCatching {
                    json.decodeFromString(ListSerializer(RootManifest.serializer()), swatch.toByteArray().decodeToString())
                }.getOrNull() ?: return@collect
                val remoteIds = manifests.map { it.rootId }.toSet()
                val localMissingOnRemote = treeRepository.roots.value.any { !it.isShared && it.rootId !in remoteIds }
                if (localMissingOnRemote) {
                    broadcastPersonalRoots(room)
                }
                for (manifest in manifests) {
                    if (manifest.isShared) continue
                    val existing = treeRepository.roots.value.firstOrNull { it.rootId == manifest.rootId }
                    val openRoot = (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(manifest.rootId)
                    if (existing == null && openRoot == null) {
                        treeRepository.createRoot(name = manifest.name, rootId = manifest.rootId)
                        connectTreeChannel(room, manifest.rootId)
                    } else {
                        (treeRepository as? LavaTreeRepository)?.getOrOpenRoot(manifest.rootId)
                        connectTreeChannel(room, manifest.rootId)
                    }
                }
            }
        }
    }

    override fun getTreeReplicators(rootId: String): List<TreeReplicator<LavaNodeKind, LavaNodeMetadata>> =
        replicators[rootId]?.let { lavaSynchronized(it) { it.toList() } } ?: emptyList()

    override fun getDocumentReplicators(docId: String): List<DocumentReplicator> =
        docReplicators[docId]?.let { lavaSynchronized(it) { it.toList() } } ?: emptyList()

    override fun getPresenceChannels(docId: String): List<PresenceChannel> =
        presenceChannels[docId]?.let { lavaSynchronized(it) { it.toList() } } ?: emptyList()

    override fun observePresenceChannels(docId: String): StateFlow<List<PresenceChannel>> {
        val initial = presenceChannels[docId]?.let { lavaSynchronized(it) { it.toList() } } ?: emptyList()
        return docPresenceFlows.getOrPut(docId) {
            MutableStateFlow(initial)
        }.asStateFlow()
    }

    override fun getActiveRootRooms(rootId: String): List<Room> =
        activeRootRooms[rootId]?.let { lavaSynchronized(it) { it.toList() } } ?: emptyList()

    override fun connectTreeChannel(
        room: Room,
        rootId: String,
        onTreeUpdated: (suspend () -> Unit)?,
    ): TreeReplicator<LavaNodeKind, LavaNodeMetadata>? {
        val root = (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)
            ?: engine?.openRoots?.get(rootId)
            ?: return null

        val roomsForRoot = activeRootRooms.getOrPut(rootId) { mutableListOf() }
        lavaSynchronized(roomsForRoot) {
            if (room !in roomsForRoot) {
                roomsForRoot.add(room)
            }
        }

        val existingList = replicators.getOrPut(rootId) { mutableListOf() }
        val existing = lavaSynchronized(existingList) {
            existingList.firstOrNull { it.room === room }
        }
        if (existing != null) return existing

        // Eagerly attach DocumentReplicator for existing DocRefs/pinned docs and PresenceChannel for active sessions
        val initialDocIds = (root.docIds() + getEagerDocIdsForRootSync(rootId)).toMutableSet()
        for (session in documentRepository.activeSessions.value.values) {
            if (session.rootId == rootId) {
                initialDocIds.add(session.docId)
            }
        }
        for (docId in initialDocIds) {
            connectDocumentChannel(room, docId)
            if (isSessionActiveForDoc(docId)) {
                connectPresenceChannel(room, docId)
            }
        }

        val replicator = TreeReplicator(
            replicatedTree = root.tree,
            room = room,
            rootId = rootId,
            kindSerializer = LavaNodeKind.serializer(),
            metadataSerializer = LavaNodeMetadata.serializer(),
            scope = scope,
            config = us.tractat.kuilt.quilter.QuilterConfig(antiEntropyInterval = 50.milliseconds, resendRetryInterval = 50.milliseconds),
            onTreeUpdated = {
                root.onRemoteStateMerged()
                (treeRepository as? LavaTreeRepository)?.handleRemoteTreeChange(rootId)
                treeRepository.refreshRoots()
                engine?.notifyTreeChanged(rootId)
                onTreeUpdated?.invoke()

                // Connect DocumentReplicator for newly discovered DocRefs
                val rooms = getActiveRoomsForRoot(rootId)
                for (nodeId in root.tree.allNodes()) {
                    val kind = root.tree.getKind(nodeId)
                    val meta = root.tree.getMetadata(nodeId)
                    if (kind is LavaNodeKind.DocRef) {
                        if (meta != null) {
                            (treeRepository as? LavaTreeRepository)?.notifyTitleListeners(kind.docId, rootId, meta.name)
                        }
                        for (r in rooms) {
                            connectDocumentChannel(r, kind.docId)
                            if (isSessionActiveForDoc(kind.docId)) {
                                connectPresenceChannel(r, kind.docId)
                            }
                        }
                        getDocumentReplicators(kind.docId).forEach {
                            runCatching { it.broadcast() }
                        }
                    }
                }
            },
        )

        lavaSynchronized(existingList) {
            val secondCheck = existingList.firstOrNull { it.room === room }
            if (secondCheck != null) {
                replicator.close()
                return secondCheck
            }
            existingList.add(replicator)
        }
        root.addReplicator(replicator)
        scope.launch(dispatcher) {
            runCatching { replicator.broadcastFullState() }
        }
        return replicator
    }

    override fun disconnectTreeChannel(rootId: String) {
        val reps = replicators.remove(rootId)?.let { lavaSynchronized(it) { it.toList() } }
        reps?.forEach { it.close() }
        (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)?.clearReplicator()
        engine?.openRoots?.get(rootId)?.clearReplicator()
        activeRootRooms.remove(rootId)
    }

    override fun connectDocumentChannel(room: Room, docId: String): DocumentReplicator? {
        val effectiveDocRepo = (engine?._documentRepository as? LavaDocumentRepository)
            ?: (documentRepository as? LavaDocumentRepository)
        val session = effectiveDocRepo?.sessionManager?.getSession(docId)
            ?: engine?.sessionManager?.getSession(docId)
        val docSeq = session?.documentSequence
            ?: engine?.getOrCreateOpenDocumentSequence(docId)
            ?: effectiveDocRepo?.let { repo ->
                lavaSynchronized(repo.openDocuments) {
                    repo.openDocuments.getOrPut(docId) { DocumentSequence(replicaId = peerId) }
                }
            }
            ?: DocumentSequence(replicaId = peerId)
        effectiveDocRepo?.let { repo ->
            lavaSynchronized(repo.openDocuments) {
                if (!repo.openDocuments.containsKey(docId)) {
                    repo.openDocuments[docId] = docSeq
                }
            }
        }

        val existingList = docReplicators.getOrPut(docId) { mutableListOf() }
        val existing = lavaSynchronized(existingList) {
            existingList.firstOrNull { it.room === room }
        }
        if (existing != null) return existing

        val replicator = DocumentReplicator(
            docId = docId,
            documentSequence = docSeq,
            room = room,
            scope = scope,
            config = us.tractat.kuilt.quilter.QuilterConfig(antiEntropyInterval = 250.milliseconds),
            onRemoteMerged = {
                docSeq.save(store, docId)
                val currentDocRepo = (engine?._documentRepository as? LavaDocumentRepository)
                    ?: (documentRepository as? LavaDocumentRepository)
                val currentSession = currentDocRepo?.sessionManager?.getSession(docId)
                    ?: engine?.sessionManager?.getSession(docId)
                val rootId = currentSession?.rootId
                    ?: engine?.docRootIds?.get(docId)
                    ?: findRootIdForDoc(docId)
                currentDocRepo?.handleRemoteDocumentMerged(docId, rootId, docSeq)
                val title = if (rootId.isNotBlank()) {
                    treeRepository.findDocTitle(docId) ?: engine?.getDocumentTitle(rootId, docId) ?: docId
                } else {
                    docId
                }
                engine?.indexDocumentText(docId, rootId, title)
                engine?.indexDocumentQuads(docId)
                engine?.projectionPipeline?.projectDocument(
                    docId = docId,
                    rootId = rootId,
                    title = title,
                    text = docSeq.text(),
                    lamport = docSeq.lamportClock,
                )
                currentSession?.updateContentState()
            },
        )

        lavaSynchronized(existingList) {
            val secondCheck = existingList.firstOrNull { it.room === room }
            if (secondCheck != null) {
                replicator.close()
                return secondCheck
            }
            existingList.add(replicator)
        }
        scope.launch(dispatcher) {
            val loaded = DocumentSequence.load(store, docId, peerId)
            if (loaded != null) {
                docSeq.piece(loaded.state)
            }
            runCatching { replicator.broadcast() }
        }
        return replicator
    }

    override fun disconnectDocumentChannel(docId: String) {
        val reps = docReplicators.remove(docId)?.let { lavaSynchronized(it) { it.toList() } }
        reps?.forEach { it.close() }
    }

    override fun connectPresenceChannel(room: Room, docId: String): PresenceChannel? {
        val existingList = presenceChannels.getOrPut(docId) { mutableListOf() }
        val existing = lavaSynchronized(existingList) {
            existingList.firstOrNull { it.room === room }
        }
        if (existing != null) return existing

        val channel = PresenceChannel(
            docId = docId,
            localPeerId = peerId,
            room = room,
            scope = scope,
        )

        val snapshot = lavaSynchronized(existingList) {
            val secondCheck = existingList.firstOrNull { it.room === room }
            if (secondCheck != null) {
                channel.close()
                return secondCheck
            }
            existingList.add(channel)
            existingList.toList()
        }
        docPresenceFlows.getOrPut(docId) { MutableStateFlow(emptyList()) }.value = snapshot
        return channel
    }

    override fun disconnectPresenceChannel(docId: String) {
        val channels = presenceChannels.remove(docId)?.let { lavaSynchronized(it) { it.toList() } }
        channels?.forEach { it.close() }
        docPresenceFlows[docId]?.value = emptyList()
    }

    override suspend fun rotateSharedRootEpoch(rootId: String, newRoomKey: String): Unit = withContext(dispatcher) {
        val root = (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)
            ?: engine?.openRoot(rootId)
            ?: return@withContext
        val persistedBytes = store.read(DurableStoreKeys.rootSyncMetadata(rootId))
        var role = SharedRootRole.HOST
        var hostPeerId = peerId
        if (persistedBytes != null) {
            val meta = json.decodeFromString(SharedRootConnectionMetadata.serializer(), persistedBytes.decodeToString())
            role = meta.role
            hostPeerId = meta.hostPeerId
            val updated = meta.copy(
                roomKey = newRoomKey,
                inviteUri = LavaRendezvous.formatRootInviteUri(rootId, root.name, newRoomKey),
            )
            store.writeAtomically(
                DurableStoreKeys.rootSyncMetadata(rootId),
                json.encodeToString(SharedRootConnectionMetadata.serializer(), updated).encodeToByteArray(),
            )
        }
        disconnectSharedRootRoom(rootId)
        ensureSharedRootRoomActive(rootId, newRoomKey, role, hostPeerId)
    }

    public suspend fun restorePersistedSharedRoots(): Unit = withContext(dispatcher) {
        val keys = store.list(DurableStoreKeys.ROOT_SYNC_METADATA_PREFIX)
        for (key in keys) {
            val bytes = store.read(key) ?: continue
            val meta = runCatching {
                json.decodeFromString(SharedRootConnectionMetadata.serializer(), bytes.decodeToString())
            }.getOrNull() ?: continue

            (treeRepository as? LavaTreeRepository)?.getOrOpenRoot(meta.rootId)
            treeRepository.setRootShared(meta.rootId, true)
            ensureSharedRootRoomActive(meta.rootId, meta.roomKey, meta.role, meta.hostPeerId)
        }
    }

    override suspend fun hostSharedRoot(
        rootId: String,
        wsEndpoint: String?,
        roomKey: String?,
    ): String = withContext(dispatcher) {
        mutex.withLock {
            var root = (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)
            if (root == null) {
                root = (treeRepository as? LavaTreeRepository)?.getOrOpenRoot(rootId)
            }
            if (root == null) {
                treeRepository.createRoot(name = rootId, rootId = rootId)
                root = (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)
            }
            if (root == null) {
                root = engine?.openRoot(rootId) ?: engine?.createRoot(rootId, rootId)
            }
            if (root == null) return@withContext ""
            treeRepository.setRootShared(rootId, true)

            val persistedBytes = store.read(DurableStoreKeys.rootSyncMetadata(rootId))
            val persistedMeta = persistedBytes?.let {
                runCatching {
                    json.decodeFromString(SharedRootConnectionMetadata.serializer(), it.decodeToString())
                }.getOrNull()
            }

            val effectiveRoomKey = when {
                !roomKey.isNullOrBlank() -> roomKey
                persistedMeta != null && persistedMeta.roomKey.isNotBlank() ->
                    persistedMeta.roomKey
                else -> {
                    val contentKey = accessRepository.getOrCreateRootContentKey(rootId)
                    val epoch = accessRepository.observePolicy(rootId).value.epoch.let { if (it == 0L) 1L else it }
                    LavaRendezvous.deriveSharedRootRoomKey(rootId, contentKey, epoch)
                }
            }

            val inviteUri = LavaRendezvous.formatRootInviteUri(
                rootId = rootId,
                rootName = root.name,
                roomKey = effectiveRoomKey,
            )

            val metadata = SharedRootConnectionMetadata(
                rootId = rootId,
                rootName = root.name,
                role = SharedRootRole.HOST,
                wsEndpoint = wsEndpoint.orEmpty(),
                roomKey = effectiveRoomKey,
                hostPeerId = peerId,
                inviteUri = inviteUri,
            )
            store.writeAtomically(
                DurableStoreKeys.rootSyncMetadata(rootId),
                json.encodeToString(SharedRootConnectionMetadata.serializer(), metadata).encodeToByteArray(),
            )

            ensureSharedRootRoomActive(rootId, effectiveRoomKey, SharedRootRole.HOST, peerId)

            inviteUri
        }
    }

    override suspend fun joinSharedRoot(invite: RootInviteState): RootItemState = withContext(dispatcher) {
        mutex.withLock {
            val rootName = invite.name.ifBlank { invite.rootId }
            var root = (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(invite.rootId)
            if (root == null) {
                root = (treeRepository as? LavaTreeRepository)?.getOrOpenRoot(invite.rootId)
            }
            if (root == null) {
                treeRepository.createRoot(name = rootName, rootId = invite.rootId)
                root = (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(invite.rootId)
            }
            if (root == null) {
                root = engine?.createRoot(name = rootName, rootId = invite.rootId) ?: engine?.openRoot(invite.rootId)
            }
            if (root != null && root.name != rootName) {
                treeRepository.renameRoot(invite.rootId, rootName)
            }
            treeRepository.setRootShared(invite.rootId, true)

            val metadata = SharedRootConnectionMetadata(
                rootId = invite.rootId,
                rootName = rootName,
                role = SharedRootRole.JOINER,
                wsEndpoint = invite.wsEndpoint.orEmpty(),
                roomKey = invite.roomKey,
                hostPeerId = invite.hostPeerId.orEmpty(),
                inviteUri = invite.inviteUri,
            )
            store.writeAtomically(
                DurableStoreKeys.rootSyncMetadata(invite.rootId),
                json.encodeToString(SharedRootConnectionMetadata.serializer(), metadata).encodeToByteArray(),
            )

            ensureSharedRootRoomActive(invite.rootId, invite.roomKey, SharedRootRole.JOINER, invite.hostPeerId.orEmpty())

            treeRepository.refreshRoots()
            RootItemState(
                rootId = invite.rootId,
                name = rootName,
                createdAt = 0L,
                isShared = true,
                role = AccessRole.Editor,
                isPinned = treeRepository.isPinned(invite.rootId, invite.rootId),
            )
        }
    }

    private suspend fun ensureSharedRootRoomActive(
        rootId: String,
        roomKey: String,
        role: SharedRootRole = SharedRootRole.HOST,
        hostPeerId: String = "",
    ) {
        val existingJob = roomJobs[rootId]
        if (existingJob != null && existingJob.isActive && activeRoomKeys[rootId] == roomKey) {
            return
        }
        existingJob?.cancel()
        activeRoomKeys[rootId] = roomKey

        val sessionName = if (rootId.startsWith("lava:")) rootId else "lava:root:$rootId"

        roomJobs[rootId] = scope.launch(dispatcher) {
            val pattern = Pattern(
                sessionName = sessionName,
                maxPeers = 16,
                roomKey = roomKey,
            )
            val rawSeam = loom.weave(Rendezvous.New(pattern))
            val seamView = NonClosingSeamView(rawSeam, scope)

            var currentRoom: Room? = null
            var currentRole: String? = null

            val singleLoom = object : Loom {
                override fun capability() = rawSeam.capability.value
                override suspend fun weave(rendezvous: Rendezvous) = seamView.nextGeneration()
            }
            val roomFactory = SeamRoomFactory.systemClock(loom = singleLoom, scope = scope)

            try {
                rawSeam.peers.collect { peerSet ->
                    val sortedPeers = peerSet.toList().sortedBy { it.value }
                    val electedHost = sortedPeers.firstOrNull() ?: rawSeam.selfId
                    val targetRole = if (electedHost == rawSeam.selfId) "HOST" else "JOINER"

                    if (currentRoom == null || currentRole != targetRole) {
                        currentRoom?.let { prevRoom ->
                            seamView.deactivateCurrent()
                            disconnectTreeChannel(rootId)
                            runCatching { prevRoom.leave(LeaveReason.Normal) }
                        }
                        currentRole = targetRole

                        val room = if (targetRole == "HOST") {
                            roomFactory.host(pattern = pattern, memberName = peerId)
                        } else {
                            val tag = LavaTag(
                                sessionName = pattern.sessionName,
                                peerKey = electedHost.value,
                                roomKey = roomKey,
                            )
                            roomFactory.join(tag = tag, memberName = peerId)
                        }

                        currentRoom = room
                        activeRooms[rootId] = room
                        connectSharedRootRoomInternal(rootId, room)
                    }
                }
            } finally {
                withContext(NonCancellable) {
                    seamView.shutdown()
                    currentRoom?.let { runCatching { it.leave(LeaveReason.Normal) } }
                    runCatching { rawSeam.close(CloseReason.Normal) }
                }
            }
        }
    }

    public fun createPairingHoster(): DevicePairingHoster = DevicePairingHoster(
        loom = loom,
        identityRepository = identityRepository,
        onEnsurePersonalSyncRoomActive = {
            ensurePersonalSyncRoomActive()
        },
    )

    public fun createPairingJoiner(): DevicePairingJoiner = DevicePairingJoiner(
        loom = loom,
        identityRepository = identityRepository,
        onEnsurePersonalSyncRoomActive = {
            ensurePersonalSyncRoomActive()
        },
    )

    override suspend fun startPairingHost(
        payload: PairingPayloadState,
        onEnrollingDeviceDiscovered: suspend (deviceName: String, signingPubKeyHex: String, encryptionPubKeyHex: String) -> Unit,
        onPairingCompleted: suspend () -> Unit,
    ): AutoCloseable = withContext(dispatcher) {
        val hoster = createPairingHoster()
        val handle = hoster.start(
            payload = payload,
            onEnrollingDeviceDiscovered = onEnrollingDeviceDiscovered,
            onPairingCompleted = {
                ensurePersonalSyncRoomActive()
                onPairingCompleted()
            },
        )
        AutoCloseable {
            handle.close()
            hoster.close()
        }
    }

    override suspend fun startPairingHostSession(
        payload: PairingPayloadState,
    ): DevicePairingSession = withContext(dispatcher) {
        val hoster = createPairingHoster()
        hoster.startHosting(payload)
    }

    override suspend fun executeJoinPairing(
        pairingUri: String,
        deviceName: String,
    ): Boolean = withContext(dispatcher) {
        val joiner = createPairingJoiner()
        try {
            val result = joiner.executeJoin(
                pairingUri = pairingUri,
                deviceName = deviceName,
            )
            if (result) {
                ensurePersonalSyncRoomActive()
            }
            result
        } finally {
            joiner.close()
        }
    }

    override suspend fun createPairingJoinerSession(
        payload: PairingPayloadState,
    ): DevicePairingSession = withContext(dispatcher) {
        val joiner = createPairingJoiner()
        joiner.startJoining(payload)
    }

    override suspend fun createPairingJoinerSession(
        pairingUri: String,
    ): DevicePairingSession = withContext(dispatcher) {
        val joiner = createPairingJoiner()
        joiner.startJoining(pairingUri)
    }

    override suspend fun ensurePersonalSyncRoomActive(): Unit = withContext(dispatcher) {
        val identity = identityRepository.identityState.value ?: return@withContext
        val userId = identity.userId
        val secret = identityRepository.getPersonalSyncSecret()
        val roomKey = LavaRendezvous.derivePairingRoomKey("personal:$userId:${secret.toHexString()}")

        val sessionName = "lava:user:$userId"
        val roomId = "user:$userId"
        roomStartMutex.withLock {
            val staleUserRooms = (roomJobs.keys + activeRooms.keys).filter { it.startsWith("user:") && it != roomId }.toSet()
            for (staleRoomId in staleUserRooms) {
                roomJobs.remove(staleRoomId)?.cancel()
                activeRoomKeys.remove(staleRoomId)
                rosterWatcherJobs.remove(staleRoomId)?.cancel()
                val removed = activeRooms.remove(staleRoomId)
                runCatching { removed?.leave(LeaveReason.Normal) }
            }
            val existingJob = roomJobs[roomId]
            if (existingJob != null && existingJob.isActive && activeRoomKeys[roomId] == roomKey) {
                return@withContext
            }
            existingJob?.cancel()
            activeRoomKeys[roomId] = roomKey

            roomJobs[roomId] = scope.launch(dispatcher) {
                val pattern = Pattern(
                    sessionName = sessionName,
                    maxPeers = 16,
                    roomKey = roomKey,
                )
                val rawSeam = loom.weave(Rendezvous.New(pattern))
                val seamView = NonClosingSeamView(rawSeam, scope)

                var currentRoom: Room? = null
                var currentRole: String? = null

                val singleLoom = object : Loom {
                    override fun capability() = rawSeam.capability.value
                    override suspend fun weave(rendezvous: Rendezvous) = seamView.nextGeneration()
                }
                val roomFactory = SeamRoomFactory.systemClock(loom = singleLoom, scope = scope)

                try {
                    rawSeam.peers.collect { peerSet ->
                        val sortedPeers = peerSet.toList().sortedBy { it.value }
                        val electedHost = sortedPeers.firstOrNull() ?: rawSeam.selfId
                        val targetRole = if (electedHost == rawSeam.selfId) "HOST" else "JOINER"

                        if (currentRoom == null || currentRole != targetRole) {
                            currentRoom?.let { prevRoom ->
                                seamView.deactivateCurrent()
                                for (rootManifest in treeRepository.roots.value.filter { !it.isShared }) {
                                    disconnectTreeChannel(rootManifest.rootId)
                                }
                                runCatching { prevRoom.leave(LeaveReason.Normal) }
                            }
                            currentRole = targetRole

                            val room = if (targetRole == "HOST") {
                                roomFactory.host(pattern = pattern, memberName = peerId)
                            } else {
                                val tag = LavaTag(
                                    sessionName = pattern.sessionName,
                                    peerKey = electedHost.value,
                                    roomKey = roomKey,
                                )
                                roomFactory.join(tag = tag, memberName = peerId)
                            }

                            currentRoom = room
                            activeRooms[roomId] = room
                            connectPersonalSyncRoomInternal(roomId, room)
                        }
                    }
                } finally {
                    withContext(NonCancellable) {
                        seamView.shutdown()
                        currentRoom?.let { runCatching { it.leave(LeaveReason.Normal) } }
                        runCatching { rawSeam.close(CloseReason.Normal) }
                    }
                }
            }
        }
    }

    private suspend fun connectPersonalSyncRoomInternal(roomId: String, room: Room) {
        val userId = roomId.removePrefix("user:")
        watchPersonalRootsChannel(roomId, userId, room)
        watchRoomRoster(roomId, room)
        updateSyncStateFromRooms()

        treeRepository.refreshRoots()
        broadcastPersonalRoots(room)

        // Attach all personal (non-shared) roots
        for (rootManifest in treeRepository.roots.value.filter { !it.isShared }) {
            val rootId = rootManifest.rootId
            (treeRepository as? LavaTreeRepository)?.getOrOpenRoot(rootId)
            connectTreeChannel(room, rootId)

            val docIds = mutableSetOf<String>()
            docIds.addAll(treeRepository.getEagerDocIds(rootId))
            docIds.addAll(treeRepository.docIdsForRoot(rootId))
            val treeNodes = treeRepository.observeTree(rootId).value
            for (node in treeNodes) {
                if (node is TreeNodeItemState.DocRef) {
                    docIds.add(node.docId)
                }
            }
            for (docId in docIds) {
                connectDocumentChannel(room, docId)
                if (isSessionActiveForDoc(docId)) {
                    connectPresenceChannel(room, docId)
                }
            }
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

        connectTreeChannel(room, rootId)

        // Eagerly attach DocumentReplicator for all DocRefs in the root + pinned/open docs
        val docIds = mutableSetOf<String>()
        docIds.addAll(treeRepository.getEagerDocIds(rootId))
        docIds.addAll(treeRepository.docIdsForRoot(rootId))
        val treeNodes = treeRepository.observeTree(rootId).value
        for (node in treeNodes) {
            if (node is TreeNodeItemState.DocRef) {
                docIds.add(node.docId)
            }
        }
        for (docId in docIds) {
            connectDocumentChannel(room, docId)
            if (isSessionActiveForDoc(docId)) {
                connectPresenceChannel(room, docId)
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
                        transportMode = NetworkTransportMode.DirectP2P,
                    )
                }
                _peerMetrics.value = updatedMetrics
                updateSyncStateFromRooms()

                if (newPeers.isNotEmpty()) {
                    if (roomId.startsWith("user:")) {
                        broadcastPersonalRoots(room)
                    }
                    // Broadcast local tree and document states to newly admitted collaborator(s)
                    val targetRoots = if (roomId.startsWith("user:")) {
                        treeRepository.roots.value.filter { !it.isShared }.map { it.rootId }
                    } else {
                        listOf(roomId)
                    }
                    for (rootId in targetRoots) {
                        getTreeReplicators(rootId).forEach {
                            runCatching { it.broadcastFullState() }
                        }
                        val docIds = treeRepository.docIdsForRoot(rootId) +
                            treeRepository.observeTree(rootId).value.mapNotNull { (it as? TreeNodeItemState.DocRef)?.docId }
                        for (docId in docIds) {
                            runCatching { connectDocumentChannel(room, docId)?.broadcast() }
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
        val job = roomJobs.remove(rootId)
        job?.cancel()
        job?.join()
        activeRoomKeys.remove(rootId)
        disconnectTreeChannel(rootId)
        disconnectRoom(rootId)
    }

    override suspend fun disconnectRoom(roomId: String): Unit = withContext(dispatcher) {
        personalRootsJobs.remove(roomId)?.cancel()
        val watcherJob = rosterWatcherJobs.remove(roomId)
        watcherJob?.cancel()
        watcherJob?.join()
        val removed = activeRooms.remove(roomId)
        runCatching { removed?.leave(LeaveReason.Normal) }
        updateSyncStateFromRooms()
    }

    override fun close() {
        roomJobs.values.forEach { it.cancel() }
        roomJobs.clear()
        personalRootsJobs.values.forEach { it.cancel() }
        personalRootsJobs.clear()
        rosterWatcherJobs.values.forEach { it.cancel() }
        rosterWatcherJobs.clear()
        replicators.values.flatten().forEach { runCatching { it.close() } }
        replicators.clear()
        activeRootRooms.clear()
        docReplicators.values.flatten().forEach { runCatching { it.close() } }
        docReplicators.clear()
        presenceChannels.values.flatten().forEach { runCatching { it.close() } }
        presenceChannels.clear()
        docPresenceFlows.clear()
        scope.cancel()
    }

    override suspend fun forceResync(rootId: String): Unit = withContext(dispatcher) {
        restorePersistedSharedRoots()
        ensurePersonalSyncRoomActive()
        val targetRootIds = if (rootId.isNotBlank()) {
            listOf(rootId)
        } else {
            treeRepository.roots.value.map { it.rootId }
        }
        for (rId in targetRootIds) {
            getTreeReplicators(rId).forEach {
                runCatching { it.broadcastFullState() }
            }
            val treeNodes = treeRepository.observeTree(rId).value
            for (node in treeNodes) {
                if (node is TreeNodeItemState.DocRef) {
                    getDocumentReplicators(node.docId).forEach {
                        runCatching { it.broadcastFullState() }
                    }
                }
            }
        }
        projectionPipeline?.rebuildAll() ?: engine?.projectionManager?.rebuildAll()
        val current = _syncState.value
        val now = Clock.System.now().toEpochMilliseconds()
        _syncState.value = current.copy(
            lastResyncTimestamp = now,
            lastProjectionRebuildTimestamp = now,
        )
    }

    override suspend fun rebuildProjections(): Unit = withContext(dispatcher) {
        projectionPipeline?.rebuildAll() ?: engine?.projectionManager?.rebuildAll()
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
            avgRttMillis = avgRtt,
            avgPacketLossRate = avgLoss,
        )
    }

    override suspend fun updateChannelMetrics(channelMetrics: List<ChannelSyncMetricsState>): Unit = withContext(dispatcher) {
        val current = _syncState.value
        val pendingCount = channelMetrics.sumOf { it.pendingOps }
        _syncState.value = current.copy(
            channelMetrics = channelMetrics,
            pendingSyncOperations = pendingCount,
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
