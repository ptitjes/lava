package io.github.ptitjes.lava.core.repository


import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.access.AccessRole
import io.github.ptitjes.lava.core.crdt.RichText
import io.github.ptitjes.lava.core.crdt.RichTextCrdt
import io.github.ptitjes.lava.core.crdt.Text
import io.github.ptitjes.lava.core.crdt.TextCrdt
import io.github.ptitjes.lava.core.crdt.markdown.MdBlock
import io.github.ptitjes.lava.core.crdt.markdown.MdRichText
import io.github.ptitjes.lava.core.crdt.markdown.MdSpan
import io.github.ptitjes.lava.core.crdt.mdld.MdldBlock
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichText
import io.github.ptitjes.lava.core.crdt.mdld.MdldSpan
import io.github.ptitjes.lava.core.format.markdown.MarkdownSerializer
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.LavaTag
import io.github.ptitjes.lava.core.net.NonClosingSeamView
import io.github.ptitjes.lava.core.net.RootInviteState
import io.github.ptitjes.lava.core.session.MdDocumentSession
import io.github.ptitjes.lava.core.session.MdldDocumentSession
import io.github.ptitjes.lava.core.session.TextDocumentSession
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.storage.loadMdDocument
import io.github.ptitjes.lava.core.storage.loadMdldDocument
import io.github.ptitjes.lava.core.storage.loadTextDocument
import io.github.ptitjes.lava.core.storage.save
import io.github.ptitjes.lava.core.storage.saveMd
import io.github.ptitjes.lava.core.storage.saveMdld
import io.github.ptitjes.lava.core.sync.DocumentReplicator
import io.github.ptitjes.lava.core.sync.PresenceChannel
import io.github.ptitjes.lava.core.sync.TreeReplicator
import io.github.ptitjes.lava.core.tree.LavaNodeKind
import io.github.ptitjes.lava.core.tree.LavaNodeMetadata
import io.github.ptitjes.lava.core.tree.RootManifest
import io.github.ptitjes.lava.core.util.runSuspendCatching
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.Pattern
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.session.LeaveReason
import us.tractat.kuilt.session.MembershipEvent
import us.tractat.kuilt.session.Room
import us.tractat.kuilt.session.SeamRoomFactory
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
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
    public fun getDocumentReplicators(docId: String): List<DocumentReplicator<*>> = emptyList()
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

    public fun connectDocumentChannel(room: Room, docId: String): DocumentReplicator<*>? = null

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

@OptIn(ExperimentalAtomicApi::class)
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
public class LavaSyncRepository(
    public val store: DurableStore,
    public val treeRepository: TreeRepository,
    public val documentRepository: DocumentRepository,
    public val accessRepository: AccessRepository,
    public val identityRepository: IdentityRepository,
    public val loom: Loom = InMemoryMeshLoom(PeerId("peer-default")),
    public val peerId: String = "peer-default",
    public val projectionPipeline: ProjectionPipeline? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : SyncRepository {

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

    private val activeRooms = AtomicReference<Map<String, Room>>(emptyMap())
    private val activeRootRooms = AtomicReference<Map<String, List<Room>>>(emptyMap())
    private val replicators = AtomicReference<Map<String, List<TreeReplicator<LavaNodeKind, LavaNodeMetadata>>>>(emptyMap())
    private val docReplicators = AtomicReference<Map<String, List<DocumentReplicator<*>>>>(emptyMap())
    private val presenceChannels = AtomicReference<Map<String, List<PresenceChannel>>>(emptyMap())
    private val docPresenceFlows = AtomicReference<Map<String, MutableStateFlow<List<PresenceChannel>>>>(emptyMap())
    private val disconnectedRooms = AtomicReference<Set<String>>(emptySet())
    private val rosterWatcherJobs = AtomicReference<Map<String, Job>>(emptyMap())
    private val personalRootsJobs = AtomicReference<Map<String, Job>>(emptyMap())
    private class RoomRuntime(
        val roomJob: Job,
        val rawSeam: Seam,
        val seamView: NonClosingSeamView,
    )

    private val roomJobs = AtomicReference<Map<String, Job>>(emptyMap())
    private val roomRuntimes = AtomicReference<Map<String, RoomRuntime>>(emptyMap())
    private val activeRoomKeys = AtomicReference<Map<String, String>>(emptyMap())
    private val attachedDocRepos = AtomicReference<Set<DocumentRepository>>(setOf(documentRepository))

    private fun getOrCreateDocPresenceFlow(docId: String): MutableStateFlow<List<PresenceChannel>> {
        docPresenceFlows.load()[docId]?.let { return it }
        val initial = presenceChannels.load()[docId] ?: emptyList()
        val candidate = MutableStateFlow(initial)
        while (true) {
            val current = docPresenceFlows.load()
            current[docId]?.let { return it }
            if (docPresenceFlows.compareAndSet(current, current + (docId to candidate))) {
                return candidate
            }
        }
    }

    init {
        if (accessRepository is LavaAccessRepository) {
            accessRepository.syncRepository = this
        }
        if (documentRepository is LavaDocumentRepository) {
            documentRepository.syncRepository = this
        }

        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            runSuspendCatching { restorePersistedSharedRoots() }
        }

        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            identityRepository.identityState.collect { identity ->
                if (identity != null) {
                    runSuspendCatching {
                        val hasPersonalSync = store.read(io.github.ptitjes.lava.core.storage.StoreKey("identity/personal_sync_secret")) != null ||
                            identityRepository.enrolledDevices.value.size > 1
                        if (hasPersonalSync) {
                            ensurePersonalSyncRoomActive()
                        }
                    }
                }
            }
        }

        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            treeRepository.treeEvents.collect { event ->
                handleTreeEvent(event)
            }
        }

        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            treeRepository.roots.collect { rootList ->
                handleRootsChanged(rootList)
            }
        }

        scope.launch(start = CoroutineStart.UNDISPATCHED) {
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
                    if (!isSessionActiveForDoc(docId)) {
                        disconnectPresenceChannel(docId)
                        if (!isDocPinned(docId)) {
                            disconnectDocumentChannel(docId)
                        }
                    }
                }
            }
        }

        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            documentRepository.documentEvents.collect { event ->
                handleDocumentEvent(event)
            }
        }
    }

    internal fun attachDocumentRepository(repo: DocumentRepository) {
        var added = false
        attachedDocRepos.update { current ->
            if (repo in current) {
                added = false
                current
            } else {
                added = true
                current + repo
            }
        }
        if (!added) return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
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
                    if (!isSessionActiveForDoc(docId)) {
                        disconnectPresenceChannel(docId)
                        if (!isDocPinned(docId)) {
                            disconnectDocumentChannel(docId)
                        }
                    }
                }
            }
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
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
        if (isSessionActiveForDoc(docId)) return
        disconnectPresenceChannel(docId)
        val lavaTree = treeRepository as? LavaTreeRepository
        val isPinnedSync = lavaTree != null && treeRepository.roots.value.any { docId in lavaTree.getEagerDocIdsSync(it.rootId) }
        if (!isPinnedSync) {
            disconnectDocumentChannel(docId)
        } else {
            scope.launch(dispatcher) {
                if (!isSessionActiveForDoc(docId) && !isDocPinned(docId)) {
                    disconnectDocumentChannel(docId)
                }
            }
        }
    }

    private fun isSessionActiveForDoc(docId: String): Boolean {
        if (documentRepository.activeSessions.value.containsKey(docId)) return true
        return attachedDocRepos.load().any { it.activeSessions.value.containsKey(docId) }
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
        val roomsMap = activeRooms.load()
        val fromActiveRooms = if (rootManifest?.isShared == true) {
            listOfNotNull(roomsMap[rootId])
        } else {
            val identity = identityRepository.identityState.value
            if (identity != null) {
                listOfNotNull(roomsMap["user:${identity.userId}"])
            } else {
                listOfNotNull(roomsMap[rootId])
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
                        is TreeNodeItemState.DocRef -> syncEager.add(node.docId)
                        is TreeNodeItemState.DocAlias -> syncEager.add(node.docId)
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
                    runSuspendCatching { rep.broadcastMutation() }
                }
                for (rep in getDocumentReplicators(event.docId)) {
                    runSuspendCatching { rep.broadcastFullState() }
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
                            runSuspendCatching { rep.broadcastFullState() }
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
                val rooms = getActiveRoomsForRoot(event.rootId)
                if (event.isLocal) {
                    for (room in rooms) {
                        connectTreeChannel(room, event.rootId)
                    }
                }
                val docId = event.docId
                if (docId != null) {
                    for (room in rooms) {
                        connectDocumentChannel(room, docId)
                        if (isSessionActiveForDoc(docId)) {
                            connectPresenceChannel(room, docId)
                        }
                    }
                }
            }
            is TreeChangeEvent.RootRenamed -> {
                val rooms = getActiveRoomsForRoot(event.rootId)
                for (room in rooms) {
                    connectTreeChannel(room, event.rootId)
                }
                for (rep in getTreeReplicators(event.rootId)) {
                    runSuspendCatching { rep.broadcastMutation() }
                }
                broadcastPersonalRoots()
            }
        }
    }

    private suspend fun handleDocumentEvent(event: DocumentChangeEvent) {
        when (event) {
            is DocumentChangeEvent.ContentChanged -> {
                if (event.isLocal) {
                    val rootId = event.rootId ?: findRootIdForDoc(event.docId)
                    val rooms = getActiveRoomsForRoot(rootId)
                    for (room in rooms) {
                        connectDocumentChannel(room, event.docId)
                    }
                    for (rep in getDocumentReplicators(event.docId)) {
                        runSuspendCatching { rep.broadcast() }
                    }
                }
            }
            is DocumentChangeEvent.TitleChanged -> {
                val rootId = event.rootId ?: findRootIdForDoc(event.docId)
                for (rep in getTreeReplicators(rootId)) {
                    runSuspendCatching { rep.broadcastMutation() }
                }
            }
        }
    }

    private suspend fun handleRootsChanged(rootList: List<RootItemState>) {
        val identity = identityRepository.identityState.value
        val roomsMap = activeRooms.load()
        val personalRoom = identity?.let { roomsMap["user:${it.userId}"] }
        if (personalRoom != null) {
            for (root in rootList.filter { !it.isShared }) {
                (treeRepository as? LavaTreeRepository)?.getOrOpenRoot(root.rootId)
                connectTreeChannel(personalRoom, root.rootId)
            }
            broadcastPersonalRoots(personalRoom)
        }
        for (root in rootList.filter { it.isShared }) {
            val sharedRoom = roomsMap[root.rootId]
            if (sharedRoom != null) {
                (treeRepository as? LavaTreeRepository)?.getOrOpenRoot(root.rootId)
                connectTreeChannel(sharedRoom, root.rootId)
            }
        }
    }

    private fun broadcastPersonalRoots(room: Room? = null, allowEmpty: Boolean = false) {
        val identity = identityRepository.identityState.value ?: return
        val targetRoom = room ?: activeRooms.load()["user:${identity.userId}"] ?: return
        val personalRoots = treeRepository.roots.value
            .filter { !it.isShared }
            .map { RootManifest(rootId = it.rootId, name = it.name, createdAt = it.createdAt, isShared = false) }
        if (personalRoots.isEmpty() && !allowEmpty) return
        val payload = json.encodeToString(ListSerializer(RootManifest.serializer()), personalRoots).encodeToByteArray()
        val ch = targetRoom.channel("lava:user:${identity.userId}:roots")
        scope.launch(dispatcher) {
            runSuspendCatching { ch.broadcast(payload) }
        }
    }

    private fun watchPersonalRootsChannel(roomId: String, userId: String, room: Room) {
        var oldJob: Job? = null
        personalRootsJobs.update { current ->
            oldJob = current[roomId]
            if (oldJob != null) current - roomId else current
        }
        oldJob?.cancel()
        val ch = room.channel("lava:user:$userId:roots")
        val newJob = scope.launch(dispatcher) {
            launch {
                broadcastPersonalRoots(room, allowEmpty = true)
                while (isActive) {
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
        var prevJob: Job? = null
        personalRootsJobs.update { current ->
            prevJob = current[roomId]
            current + (roomId to newJob)
        }
        prevJob?.cancel()
    }

    override fun getTreeReplicators(rootId: String): List<TreeReplicator<LavaNodeKind, LavaNodeMetadata>> =
        replicators.load()[rootId] ?: emptyList()

    override fun getDocumentReplicators(docId: String): List<DocumentReplicator<*>> =
        docReplicators.load()[docId] ?: emptyList()

    override fun getPresenceChannels(docId: String): List<PresenceChannel> =
        presenceChannels.load()[docId] ?: emptyList()

    override fun observePresenceChannels(docId: String): StateFlow<List<PresenceChannel>> {
        return getOrCreateDocPresenceFlow(docId).asStateFlow()
    }

    override fun getActiveRootRooms(rootId: String): List<Room> =
        activeRootRooms.load()[rootId] ?: emptyList()

    override fun connectTreeChannel(
        room: Room,
        rootId: String,
        onTreeUpdated: (suspend () -> Unit)?,
    ): TreeReplicator<LavaNodeKind, LavaNodeMetadata>? {
        val lavaTreeRepo = treeRepository as? LavaTreeRepository
        val root = lavaTreeRepo?.getInternalRootForTesting(rootId)
            ?: return null

        activeRootRooms.update { current ->
            val roomsForRoot = current[rootId] ?: emptyList()
            if (room in roomsForRoot) current else current + (rootId to (roomsForRoot + room))
        }

        val existing = replicators.load()[rootId]?.firstOrNull { it.room === room }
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
                lavaTreeRepo.handleRemoteTreeChange(rootId)
                treeRepository.refreshRoots()
                onTreeUpdated?.invoke()

                // Connect DocumentReplicator for newly discovered DocRefs
                val rooms = getActiveRoomsForRoot(rootId)
                for (nodeId in root.tree.allNodes()) {
                    val kind = root.tree.getKind(nodeId)
                    val meta = root.tree.getMetadata(nodeId)
                    if (kind is LavaNodeKind.DocRef) {
                        for (r in rooms) {
                            connectDocumentChannel(r, kind.docId)
                            if (isSessionActiveForDoc(kind.docId)) {
                                connectPresenceChannel(r, kind.docId)
                            }
                        }
                        getDocumentReplicators(kind.docId).forEach {
                            runSuspendCatching { it.broadcast() }
                        }
                    }
                }
            },
        )

        var duplicate: TreeReplicator<LavaNodeKind, LavaNodeMetadata>? = null
        replicators.update { current ->
            val list = current[rootId] ?: emptyList()
            val found = list.firstOrNull { it.room === room }
            if (found != null) {
                duplicate = found
                current
            } else {
                duplicate = null
                current + (rootId to (list + replicator))
            }
        }
        if (duplicate != null) {
            replicator.close()
            return duplicate
        }

        scope.launch(dispatcher) {
            runSuspendCatching { replicator.broadcastFullState() }
        }
        return replicator
    }

    override fun disconnectTreeChannel(rootId: String) {
        var reps: List<TreeReplicator<LavaNodeKind, LavaNodeMetadata>>? = null
        replicators.update { current ->
            reps = current[rootId]
            if (reps != null) current - rootId else current
        }
        reps?.forEach { it.close() }
        activeRootRooms.update { it - rootId }
    }

    override fun connectDocumentChannel(room: Room, docId: String): DocumentReplicator<*>? {
        val existing = docReplicators.load()[docId]?.firstOrNull { it.room === room }
        if (existing != null) return existing

        val effectiveDocRepo = documentRepository as? LavaDocumentRepository
        val session = effectiveDocRepo?.sessionManager?.getSession(docId)
        val rootIdForDoc = session?.rootId ?: findRootIdForDocSync(docId)
        val docTypeId = session?.docTypeId
            ?: effectiveDocRepo?.sessionManager?.resolveDocTypeId(rootIdForDoc, docId)
            ?: DocTypeIds.TEXT

        val qConfig = us.tractat.kuilt.quilter.QuilterConfig(
            antiEntropyInterval = 50.milliseconds,
            resendRetryInterval = 50.milliseconds,
        )

        val replicator: DocumentReplicator<*> = when (docTypeId) {
            DocTypeIds.MARKDOWN -> {
                val doc = (session as? MdDocumentSession)?.document
                    ?: run {
                        @Suppress("UNCHECKED_CAST")
                        effectiveDocRepo?.sessionManager?.getOrCreateOpenDocumentByType(docId, DocTypeIds.MARKDOWN) as? MdRichText
                    }
                    ?: io.github.ptitjes.lava.core.crdt.markdown.mdRichText(ReplicaId(peerId))
                DocumentReplicator(
                    docId = docId,
                    document = doc,
                    room = room,
                    blockSerializer = MdBlock.serializer(),
                    spanSerializer = MdSpan.serializer(),
                    scope = scope,
                    config = qConfig,
                    onRemoteMerged = {
                        doc.saveMd(store, docId)
                        val currentDocRepo = documentRepository as? LavaDocumentRepository
                        val currentSession = currentDocRepo?.sessionManager?.getSession(docId) as? MdDocumentSession
                        if (currentSession != null && currentSession.document !== doc) {
                            currentSession.document.piece(doc.currentState)
                        }
                        val rootId = currentSession?.rootId ?: findRootIdForDoc(docId)
                        val title = if (rootId.isNotBlank()) treeRepository.findDocTitle(docId) ?: docId else docId
                        val mdText = MarkdownSerializer.serialize(doc.currentRope)
                        currentDocRepo?.handleRemoteDocumentMerged(docId, rootId, mdText, doc.lamportClock)
                        projectionPipeline?.projectDocument(
                            docId = docId,
                            rootId = rootId,
                            title = title,
                            text = doc.text(),
                            lamport = doc.lamportClock,
                            docTypeId = DocTypeIds.MARKDOWN,
                        )
                        currentSession?.updateContentState()
                    },
                )
            }
            DocTypeIds.MARKDOWN_LD -> {
                // Check if session is actually TextDocumentSession (from legacy tests that pass a Text doc)
                if (session is TextDocumentSession) {
                    val doc = session.document
                    createTextDocumentReplicator(room, docId, doc, qConfig)
                } else if (session == null && effectiveDocRepo?.sessionManager?.openDocuments?.get(docId) is Text) {
                    val doc = effectiveDocRepo.sessionManager.getOrCreateOpenTextDocument(docId)
                    createTextDocumentReplicator(room, docId, doc, qConfig)
                } else {
                    val doc = (session as? MdldDocumentSession)?.document
                        ?: run {
                            @Suppress("UNCHECKED_CAST")
                            effectiveDocRepo?.sessionManager?.getOrCreateOpenDocumentByType(docId, DocTypeIds.MARKDOWN_LD) as? MdldRichText
                        }
                        ?: io.github.ptitjes.lava.core.crdt.mdld.mdldRichText(ReplicaId(peerId))
                    DocumentReplicator(
                        docId = docId,
                        document = doc,
                        room = room,
                        blockSerializer = MdldBlock.serializer(),
                        spanSerializer = MdldSpan.serializer(),
                        scope = scope,
                        config = qConfig,
                        onRemoteMerged = {
                            doc.saveMdld(store, docId)
                            val currentDocRepo = documentRepository as? LavaDocumentRepository
                            val currentSession = currentDocRepo?.sessionManager?.getSession(docId) as? MdldDocumentSession
                            if (currentSession != null && currentSession.document !== doc) {
                                currentSession.document.piece(doc.currentState)
                            }
                            val rootId = currentSession?.rootId ?: findRootIdForDoc(docId)
                            val title = if (rootId.isNotBlank()) treeRepository.findDocTitle(docId) ?: docId else docId
                            val mdldText = MDLDCodec.serialize(doc.currentRope)
                            currentDocRepo?.handleRemoteDocumentMerged(docId, rootId, mdldText, doc.lamportClock)
                            projectionPipeline?.projectDocument(
                                docId = docId,
                                rootId = rootId,
                                title = title,
                                text = mdldText,
                                lamport = doc.lamportClock,
                                docTypeId = DocTypeIds.MARKDOWN_LD,
                            )
                            currentSession?.updateContentState()
                        },
                    )
                }
            }
            else -> {
                val doc = (session as? TextDocumentSession)?.document
                    ?: effectiveDocRepo?.sessionManager?.getOrCreateOpenTextDocument(docId)
                    ?: Text(replicaId = ReplicaId(peerId))
                createTextDocumentReplicator(room, docId, doc, qConfig)
            }
        }

        var duplicate: DocumentReplicator<*>? = null
        docReplicators.update { current ->
            val list = current[docId] ?: emptyList()
            val found = list.firstOrNull { it.room === room }
            if (found != null) {
                duplicate = found
                current
            } else {
                duplicate = null
                current + (docId to (list + replicator))
            }
        }
        if (duplicate != null) {
            replicator.close()
            return duplicate
        }

        scope.launch(dispatcher) {
            val replicatorDoc = replicator.document
            when {
                replicatorDoc is Text -> {
                    val loaded = loadTextDocument(store, docId, peerId)
                    if (loaded != null) replicatorDoc.piece(loaded.currentState)
                }
                docTypeId == DocTypeIds.MARKDOWN && replicatorDoc is RichText<*, *> -> {
                    val loaded = loadMdDocument(store, docId, ReplicaId(peerId))
                    if (loaded != null) {
                        @Suppress("UNCHECKED_CAST")
                        (replicatorDoc as MdRichText).piece(loaded.currentState)
                    }
                }
                docTypeId == DocTypeIds.MARKDOWN_LD && replicatorDoc is RichText<*, *> -> {
                    val loaded = loadMdldDocument(store, docId, ReplicaId(peerId))
                    if (loaded != null) {
                        @Suppress("UNCHECKED_CAST")
                        (replicatorDoc as MdldRichText).piece(loaded.currentState)
                    }
                }
            }
            runSuspendCatching { replicator.broadcast() }
        }
        return replicator
    }

    private fun createTextDocumentReplicator(
        room: Room,
        docId: String,
        doc: Text,
        qConfig: us.tractat.kuilt.quilter.QuilterConfig,
    ): DocumentReplicator<TextCrdt> = DocumentReplicator(
        docId = docId,
        document = doc,
        room = room,
        scope = scope,
        config = qConfig,
        onRemoteMerged = {
            doc.save(store, docId)
            val currentDocRepo = documentRepository as? LavaDocumentRepository
            val currentSession = currentDocRepo?.sessionManager?.getSession(docId) as? TextDocumentSession
            if (currentSession != null && currentSession.document !== doc) {
                currentSession.document.piece(doc.currentState)
            }
            currentDocRepo?.sessionManager?.updateSessionContentFromRemote(docId, doc.currentState)
            val rootId = currentSession?.rootId ?: findRootIdForDoc(docId)
            val title = if (rootId.isNotBlank()) {
                treeRepository.findDocTitle(docId) ?: docId
            } else {
                docId
            }
            currentDocRepo?.handleRemoteDocumentMerged(docId, rootId, doc.text(), doc.lamportClock)
            projectionPipeline?.projectDocument(
                docId = docId,
                rootId = rootId,
                title = title,
                text = doc.text(),
                lamport = doc.lamportClock,
                docTypeId = DocTypeIds.TEXT,
            )
            currentSession?.updateContentState()
        },
    )

    override fun disconnectDocumentChannel(docId: String) {
        var reps: List<DocumentReplicator<*>>? = null
        docReplicators.update { current ->
            reps = current[docId]
            if (reps != null) current - docId else current
        }
        reps?.forEach { it.close() }
    }

    override fun connectPresenceChannel(room: Room, docId: String): PresenceChannel? {
        val existing = presenceChannels.load()[docId]?.firstOrNull { it.room === room }
        if (existing != null) return existing

        val channel = PresenceChannel(
            docId = docId,
            localPeerId = peerId,
            room = room,
            scope = scope,
        )

        var duplicate: PresenceChannel? = null
        var snapshot: List<PresenceChannel> = emptyList()
        presenceChannels.update { current ->
            val list = current[docId] ?: emptyList()
            val found = list.firstOrNull { it.room === room }
            if (found != null) {
                duplicate = found
                snapshot = list
                current
            } else {
                duplicate = null
                snapshot = list + channel
                current + (docId to snapshot)
            }
        }
        if (duplicate != null) {
            channel.close()
            return duplicate
        }

        getOrCreateDocPresenceFlow(docId).update { snapshot }
        return channel
    }

    override fun disconnectPresenceChannel(docId: String) {
        var channels: List<PresenceChannel>? = null
        presenceChannels.update { current ->
            channels = current[docId]
            if (channels != null) current - docId else current
        }
        channels?.forEach { it.close() }
        docPresenceFlows.load()[docId]?.update { emptyList() }
    }

    override suspend fun rotateSharedRootEpoch(rootId: String, newRoomKey: String): Unit = scope.async(start = CoroutineStart.UNDISPATCHED) {
        val root = (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)
            ?: (treeRepository as? LavaTreeRepository)?.getOrOpenRoot(rootId)
            ?: return@async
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
    }.await()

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
    ): String = scope.async(start = CoroutineStart.UNDISPATCHED) {
        mutex.withLock {
            var root = (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)
            if (root == null) {
                root = (treeRepository as? LavaTreeRepository)?.getOrOpenRoot(rootId)
            }
            if (root == null) {
                treeRepository.createRoot(name = rootId, rootId = rootId)
                root = (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)
            }
            if (root == null) return@withLock ""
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
    }.await()

    override suspend fun joinSharedRoot(invite: RootInviteState): RootItemState = scope.async(start = CoroutineStart.UNDISPATCHED) {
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
    }.await()

    private suspend fun ensureSharedRootRoomActive(
        rootId: String,
        roomKey: String,
        role: SharedRootRole = SharedRootRole.HOST,
        hostPeerId: String = "",
    ) {
        val existingJob = roomJobs.load()[rootId]
        if (existingJob != null && existingJob.isActive && activeRoomKeys.load()[rootId] == roomKey) {
            return
        }
        existingJob?.cancel()
        var oldRuntime: RoomRuntime? = null
        roomRuntimes.update { current ->
            oldRuntime = current[rootId]
            if (oldRuntime != null) current - rootId else current
        }
        oldRuntime?.let { rt ->
            rt.seamView.shutdown()
            runSuspendCatching { rt.rawSeam.close(CloseReason.Normal) }
        }
        activeRoomKeys.update { it + (rootId to roomKey) }

        val sessionName = if (rootId.startsWith("lava:")) rootId else "lava:root:$rootId"
        val firstRoomReady = kotlinx.coroutines.CompletableDeferred<Unit>()

        val roomJob = SupervisorJob(scope.coroutineContext[Job])
        val roomScope = CoroutineScope(scope.coroutineContext + Dispatchers.Unconfined + roomJob)
        val newRoomJob = roomScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val pattern = Pattern(
                sessionName = sessionName,
                maxPeers = 16,
                roomKey = roomKey,
            )
            val rawSeam = loom.weave(Rendezvous.New(pattern))
            val seamView = NonClosingSeamView(rawSeam, roomScope)
            roomRuntimes.update { it + (rootId to RoomRuntime(roomJob, rawSeam, seamView)) }

            var currentRoom: Room? = null
            var currentRole: String? = null

            val singleLoom = object : Loom {
                override fun capability() = rawSeam.capability.value
                override suspend fun weave(rendezvous: Rendezvous) = seamView.nextGeneration()
            }
            val roomFactory = SeamRoomFactory.systemClock(loom = singleLoom, scope = roomScope)

            try {
                rawSeam.peers.collect { peerSet ->
                    val sortedPeers = peerSet.toList().sortedBy { it.value }
                    val electedHost = sortedPeers.firstOrNull() ?: rawSeam.selfId
                    val targetRole = if (electedHost == rawSeam.selfId) "HOST" else "JOINER"

                    if (currentRoom == null || currentRole != targetRole) {
                        currentRoom?.let { prevRoom ->
                            activeRooms.update { it - rootId }
                            updateSyncStateFromRooms()
                            seamView.deactivateCurrent()
                            disconnectTreeChannel(rootId)
                            val docIdsToDisconnect = mutableSetOf<String>()
                            docIdsToDisconnect.addAll(treeRepository.getEagerDocIds(rootId))
                            docIdsToDisconnect.addAll(treeRepository.docIdsForRoot(rootId))
                            for (node in treeRepository.observeTree(rootId).value) {
                                if (node is TreeNodeItemState.DocRef) {
                                    docIdsToDisconnect.add(node.docId)
                                }
                            }
                            for (docId in docIdsToDisconnect) {
                                disconnectPresenceChannel(docId)
                                disconnectDocumentChannel(docId)
                            }
                            runSuspendCatching { prevRoom.leave(LeaveReason.Normal) }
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
                        connectSharedRootRoomInternal(rootId, room)
                        firstRoomReady.complete(Unit)
                    } else {
                        connectTreeChannel(currentRoom, rootId)
                        for (rep in getTreeReplicators(rootId)) {
                            runSuspendCatching { rep.broadcastFullState() }
                        }
                        val docIds = mutableSetOf<String>()
                        docIds.addAll(treeRepository.getEagerDocIds(rootId))
                        docIds.addAll(treeRepository.docIdsForRoot(rootId))
                        for (node in treeRepository.observeTree(rootId).value) {
                            if (node is TreeNodeItemState.DocRef) {
                                docIds.add(node.docId)
                            }
                        }
                        for (docId in docIds) {
                            connectDocumentChannel(currentRoom, docId)
                            for (rep in getDocumentReplicators(docId)) {
                                runSuspendCatching { rep.broadcastFullState() }
                            }
                        }
                    }
                }
            } finally {
                firstRoomReady.complete(Unit)
                withContext(NonCancellable) {
                    seamView.shutdown()
                    currentRoom?.let { runSuspendCatching { it.leave(LeaveReason.Normal) } }
                    runSuspendCatching { rawSeam.close(CloseReason.Normal) }
                    roomJob.cancel()
                }
            }
        }
        var prevJob: Job? = null
        roomJobs.update { current ->
            prevJob = current[rootId]
            current + (rootId to roomJob)
        }
        prevJob?.takeIf { it !== roomJob }?.cancel()
        firstRoomReady.await()
    }

    public fun createPairingHoster(): DevicePairingHoster = DevicePairingHoster(
        loom = loom,
        identityRepository = identityRepository,
        onEnsurePersonalSyncRoomActive = {
            ensurePersonalSyncRoomActive()
        },
        dispatcher = dispatcher,
        parentScope = scope,
    )

    public fun createPairingJoiner(): DevicePairingJoiner = DevicePairingJoiner(
        loom = loom,
        identityRepository = identityRepository,
        onEnsurePersonalSyncRoomActive = {
            ensurePersonalSyncRoomActive()
        },
        dispatcher = dispatcher,
        parentScope = scope,
    )

    override suspend fun startPairingHost(
        payload: PairingPayloadState,
        onEnrollingDeviceDiscovered: suspend (deviceName: String, signingPubKeyHex: String, encryptionPubKeyHex: String) -> Unit,
        onPairingCompleted: suspend () -> Unit,
    ): AutoCloseable {
        val hoster = createPairingHoster()
        val handle = hoster.start(
            payload = payload,
            onEnrollingDeviceDiscovered = onEnrollingDeviceDiscovered,
            onPairingCompleted = {
                ensurePersonalSyncRoomActive()
                onPairingCompleted()
            },
        )
        return AutoCloseable {
            handle.close()
            hoster.close()
        }
    }

    override suspend fun startPairingHostSession(
        payload: PairingPayloadState,
    ): DevicePairingSession {
        val hoster = createPairingHoster()
        return hoster.startHosting(payload)
    }

    override suspend fun executeJoinPairing(
        pairingUri: String,
        deviceName: String,
    ): Boolean {
        val joiner = createPairingJoiner()
        try {
            val result = joiner.executeJoin(
                pairingUri = pairingUri,
                deviceName = deviceName,
            )
            if (result) {
                ensurePersonalSyncRoomActive()
            }
            return result
        } finally {
            joiner.close()
        }
    }

    override suspend fun createPairingJoinerSession(
        payload: PairingPayloadState,
    ): DevicePairingSession {
        val joiner = createPairingJoiner()
        return joiner.startJoining(payload)
    }

    override suspend fun createPairingJoinerSession(
        pairingUri: String,
    ): DevicePairingSession {
        val joiner = createPairingJoiner()
        return joiner.startJoining(pairingUri)
    }

    override suspend fun ensurePersonalSyncRoomActive() {
        val identity = identityRepository.identityState.value ?: return
        val userId = identity.userId
        val secret = identityRepository.getPersonalSyncSecret()
        val roomKey = LavaRendezvous.derivePairingRoomKey("personal:$userId:${secret.toHexString()}")

        val sessionName = "lava:user:$userId"
        val roomId = "user:$userId"
        roomStartMutex.withLock {
            val staleUserRooms = (roomJobs.load().keys + activeRooms.load().keys).filter { it.startsWith("user:") && it != roomId }.toSet()
            for (staleRoomId in staleUserRooms) {
                var staleJob: Job? = null
                roomJobs.update { current ->
                    staleJob = current[staleRoomId]
                    if (staleJob != null) current - staleRoomId else current
                }
                staleJob?.cancel()
                activeRoomKeys.update { it - staleRoomId }
                var staleWatcher: Job? = null
                rosterWatcherJobs.update { current ->
                    staleWatcher = current[staleRoomId]
                    if (staleWatcher != null) current - staleRoomId else current
                }
                staleWatcher?.cancel()
                var removed: Room? = null
                activeRooms.update { current ->
                    removed = current[staleRoomId]
                    if (removed != null) current - staleRoomId else current
                }
                runSuspendCatching { removed?.leave(LeaveReason.Normal) }
            }
            val existingJob = roomJobs.load()[roomId]
            if (existingJob != null && existingJob.isActive && activeRoomKeys.load()[roomId] == roomKey) {
                return
            }
            existingJob?.cancel()
            var oldRuntime: RoomRuntime? = null
            roomRuntimes.update { current ->
                oldRuntime = current[roomId]
                if (oldRuntime != null) current - roomId else current
            }
            oldRuntime?.let { rt ->
                rt.seamView.shutdown()
                runSuspendCatching { rt.rawSeam.close(CloseReason.Normal) }
            }
            activeRoomKeys.update { it + (roomId to roomKey) }

            val firstRoomReady = kotlinx.coroutines.CompletableDeferred<Unit>()
            val roomJob = SupervisorJob(scope.coroutineContext[Job])
            val roomScope = CoroutineScope(scope.coroutineContext + Dispatchers.Unconfined + roomJob)
            val newRoomJob = roomScope.launch(start = CoroutineStart.UNDISPATCHED) {
                val pattern = Pattern(
                    sessionName = sessionName,
                    maxPeers = 16,
                    roomKey = roomKey,
                )
                val rawSeam = loom.weave(Rendezvous.New(pattern))
                val seamView = NonClosingSeamView(rawSeam, roomScope)
                roomRuntimes.update { it + (roomId to RoomRuntime(roomJob, rawSeam, seamView)) }

                var currentRoom: Room? = null
                var currentRole: String? = null

                val singleLoom = object : Loom {
                    override fun capability() = rawSeam.capability.value
                    override suspend fun weave(rendezvous: Rendezvous) = seamView.nextGeneration()
                }
                val roomFactory = SeamRoomFactory.systemClock(loom = singleLoom, scope = roomScope)

                try {
                    rawSeam.peers.collect { peerSet ->
                        val sortedPeers = peerSet.toList().sortedBy { it.value }
                        val electedHost = sortedPeers.firstOrNull() ?: rawSeam.selfId
                        val targetRole = if (electedHost == rawSeam.selfId) "HOST" else "JOINER"

                        if (currentRoom == null || currentRole != targetRole) {
                            currentRoom?.let { prevRoom ->
                                activeRooms.update { it - roomId }
                                updateSyncStateFromRooms()
                                seamView.deactivateCurrent()
                                for (rootManifest in treeRepository.roots.value.filter { !it.isShared }) {
                                    val rId = rootManifest.rootId
                                    disconnectTreeChannel(rId)
                                    val docIdsToDisconnect = mutableSetOf<String>()
                                    docIdsToDisconnect.addAll(treeRepository.getEagerDocIds(rId))
                                    docIdsToDisconnect.addAll(treeRepository.docIdsForRoot(rId))
                                    for (node in treeRepository.observeTree(rId).value) {
                                        if (node is TreeNodeItemState.DocRef) {
                                            docIdsToDisconnect.add(node.docId)
                                        }
                                    }
                                    for (docId in docIdsToDisconnect) {
                                        disconnectPresenceChannel(docId)
                                        disconnectDocumentChannel(docId)
                                    }
                                }
                                runSuspendCatching { prevRoom.leave(LeaveReason.Normal) }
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
                            connectPersonalSyncRoomInternal(roomId, room)
                            firstRoomReady.complete(Unit)
                        } else {
                            broadcastPersonalRoots(currentRoom)
                            for (rootManifest in treeRepository.roots.value.filter { !it.isShared }) {
                                val rId = rootManifest.rootId
                                connectTreeChannel(currentRoom, rId)
                                for (rep in getTreeReplicators(rId)) {
                                    runSuspendCatching { rep.broadcastFullState() }
                                }
                                val docIds = mutableSetOf<String>()
                                docIds.addAll(treeRepository.getEagerDocIds(rId))
                                docIds.addAll(treeRepository.docIdsForRoot(rId))
                                for (node in treeRepository.observeTree(rId).value) {
                                    if (node is TreeNodeItemState.DocRef) {
                                        docIds.add(node.docId)
                                    }
                                }
                                for (docId in docIds) {
                                    connectDocumentChannel(currentRoom, docId)
                                    for (rep in getDocumentReplicators(docId)) {
                                        runSuspendCatching { rep.broadcastFullState() }
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    firstRoomReady.complete(Unit)
                    withContext(NonCancellable) {
                        seamView.shutdown()
                        currentRoom?.let { runSuspendCatching { it.leave(LeaveReason.Normal) } }
                        runSuspendCatching { rawSeam.close(CloseReason.Normal) }
                        roomJob.cancel()
                    }
                }
            }
            var prevJob: Job? = null
            roomJobs.update { current ->
                prevJob = current[roomId]
                current + (roomId to roomJob)
            }
            prevJob?.takeIf { it !== roomJob }?.cancel()
            firstRoomReady.await()
        }
    }

    private suspend fun connectPersonalSyncRoomInternal(roomId: String, room: Room) {
        val userId = roomId.removePrefix("user:")
        activeRooms.update { it + (roomId to room) }

        treeRepository.refreshRoots()

        // Attach all personal (non-shared) roots before publishing room readiness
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

        watchPersonalRootsChannel(roomId, userId, room)
        watchRoomRoster(roomId, room)
        broadcastPersonalRoots(room)
        updateSyncStateFromRooms()
    }

    override suspend fun connectRoom(roomId: String, room: Room): Unit = withContext(dispatcher) {
        activeRooms.update { it + (roomId to room) }
        watchRoomRoster(roomId, room)
        updateSyncStateFromRooms()
    }

    override suspend fun connectSharedRootRoom(rootId: String, room: Room): Unit = withContext(dispatcher) {
        connectSharedRootRoomInternal(rootId, room)
    }

    private suspend fun connectSharedRootRoomInternal(rootId: String, room: Room) {
        activeRooms.update { it + (rootId to room) }
        (treeRepository as? LavaTreeRepository)?.getOrOpenRoot(rootId)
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

        watchRoomRoster(rootId, room)
        updateSyncStateFromRooms()
    }

    private fun watchRoomRoster(roomId: String, room: Room) {
        disconnectedRooms.update { it - roomId }
        var oldWatcher: Job? = null
        rosterWatcherJobs.update { current ->
            oldWatcher = current[roomId]
            if (oldWatcher != null) current - roomId else current
        }
        oldWatcher?.cancel()
        val newWatcher = scope.launch(dispatcher) {
            launch {
                room.events.collect { event ->
                    if (event is MembershipEvent.HostLost || event is MembershipEvent.AdmissionFailed) {
                        disconnectedRooms.update { it + roomId }
                    }
                }
            }
            var prevPeerIds = emptySet<String>()
            room.roster.collect { members ->
                val remoteMembers = members.filter { it.id != room.selfId }
                val newPeers = remoteMembers.map { it.id.value }.toSet() - prevPeerIds
                prevPeerIds = remoteMembers.map { it.id.value }.toSet()

                _peerMetrics.update { current ->
                    val updatedMetrics = current.toMutableMap()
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
                    updatedMetrics
                }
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
                        (treeRepository as? LavaTreeRepository)?.getOrOpenRoot(rootId)
                        connectTreeChannel(room, rootId)
                        getTreeReplicators(rootId).forEach {
                            runSuspendCatching { it.broadcastFullState() }
                        }
                        val docIds = treeRepository.docIdsForRoot(rootId) +
                            treeRepository.observeTree(rootId).value.mapNotNull { (it as? TreeNodeItemState.DocRef)?.docId }
                        for (docId in docIds) {
                            runSuspendCatching { connectDocumentChannel(room, docId)?.broadcast() }
                        }
                    }
                }
            }
        }
        var prevWatcher: Job? = null
        rosterWatcherJobs.update { current ->
            prevWatcher = current[roomId]
            current + (roomId to newWatcher)
        }
        prevWatcher?.takeIf { it !== newWatcher }?.cancel()
    }

    private fun updateSyncStateFromRooms() {
        val roomsSnapshot = activeRooms.load()
        val remotePeerCount = roomsSnapshot.values
            .flatMap { r -> r.roster.value.filter { it.id != r.selfId }.map { it.id.value } }
            .distinct()
            .size
        val effectivePeerCount = maxOf(remotePeerCount, roomsSnapshot.size)
        _syncState.update { current ->
            current.copy(
                isConnected = roomsSnapshot.isNotEmpty(),
                connectedPeerCount = if (roomsSnapshot.isNotEmpty()) effectivePeerCount else 0,
                activeRooms = roomsSnapshot.keys.toList(),
                transportMode = if (roomsSnapshot.isNotEmpty()) NetworkTransportMode.DirectP2P else NetworkTransportMode.Offline,
                pendingSyncOperations = 0,
            )
        }
    }

    override suspend fun disconnectSharedRootRoom(rootId: String) {
        var job: Job? = null
        roomJobs.update { current ->
            job = current[rootId]
            if (job != null) current - rootId else current
        }
        job?.cancel()
        var runtime: RoomRuntime? = null
        roomRuntimes.update { current ->
            runtime = current[rootId]
            if (runtime != null) current - rootId else current
        }
        runtime?.let { rt ->
            rt.seamView.shutdown()
            runSuspendCatching { rt.rawSeam.close(CloseReason.Normal) }
        }
        activeRoomKeys.update { it - rootId }
        disconnectTreeChannel(rootId)
        val docIdsToDisconnect = mutableSetOf<String>()
        docIdsToDisconnect.addAll(getEagerDocIdsForRootSync(rootId))
        docIdsToDisconnect.addAll(getDocIdsForRootSync(rootId))
        for (docId in docIdsToDisconnect) {
            disconnectPresenceChannel(docId)
            disconnectDocumentChannel(docId)
        }
        disconnectRoom(rootId)
    }

    override suspend fun disconnectRoom(roomId: String) {
        var personalJob: Job? = null
        personalRootsJobs.update { current ->
            personalJob = current[roomId]
            if (personalJob != null) current - roomId else current
        }
        personalJob?.cancel()
        var watcherJob: Job? = null
        rosterWatcherJobs.update { current ->
            watcherJob = current[roomId]
            if (watcherJob != null) current - roomId else current
        }
        watcherJob?.cancel()
        var removed: Room? = null
        activeRooms.update { current ->
            removed = current[roomId]
            if (removed != null) current - roomId else current
        }
        runSuspendCatching { removed?.leave(LeaveReason.Normal) }
        updateSyncStateFromRooms()
    }

    override fun close() {
        roomJobs.exchange(emptyMap()).values.forEach { it.cancel() }
        roomRuntimes.exchange(emptyMap()).values.forEach { rt ->
            rt.seamView.shutdown()
            scope.launch(Dispatchers.Unconfined) {
                runSuspendCatching { rt.rawSeam.close(CloseReason.Normal) }
            }
        }
        personalRootsJobs.exchange(emptyMap()).values.forEach { it.cancel() }
        rosterWatcherJobs.exchange(emptyMap()).values.forEach { it.cancel() }
        replicators.exchange(emptyMap()).values.flatten().forEach { val _ = runCatching { it.close() } }
        activeRootRooms.store(emptyMap())
        docReplicators.exchange(emptyMap()).values.flatten().forEach { val _ = runCatching { it.close() } }
        presenceChannels.exchange(emptyMap()).values.flatten().forEach { val _ = runCatching { it.close() } }
        docPresenceFlows.store(emptyMap())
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
                runSuspendCatching { it.broadcastFullState() }
            }
            val treeNodes = treeRepository.observeTree(rId).value
            for (node in treeNodes) {
                if (node is TreeNodeItemState.DocRef) {
                    getDocumentReplicators(node.docId).forEach {
                        runSuspendCatching { it.broadcastFullState() }
                    }
                }
            }
        }
        projectionPipeline?.rebuildAll()
        val now = Clock.System.now().toEpochMilliseconds()
        _syncState.update { current ->
            current.copy(
                lastResyncTimestamp = now,
                lastProjectionRebuildTimestamp = now,
            )
        }
    }

    override suspend fun rebuildProjections(): Unit = withContext(dispatcher) {
        projectionPipeline?.rebuildAll()
        val now = Clock.System.now().toEpochMilliseconds()
        _syncState.update { current ->
            current.copy(
                lastProjectionRebuildTimestamp = now,
            )
        }
    }

    override suspend fun updatePeerMetrics(peerId: String, metrics: PeerMetricsState): Unit = withContext(dispatcher) {
        var updatedMap: Map<String, PeerMetricsState> = emptyMap()
        _peerMetrics.update { current ->
            updatedMap = current + (peerId to metrics)
            updatedMap
        }

        val connectedPeers = updatedMap.values.filter { it.isConnected }
        val avgRtt = if (connectedPeers.isNotEmpty()) {
            connectedPeers.map { it.rttMillis }.average().toLong()
        } else 0L
        val avgLoss = if (connectedPeers.isNotEmpty()) {
            connectedPeers.map { it.packetLossRate }.average()
        } else 0.0

        _syncState.update { current ->
            current.copy(
                avgRttMillis = avgRtt,
                avgPacketLossRate = avgLoss,
            )
        }
    }

    override suspend fun updateChannelMetrics(channelMetrics: List<ChannelSyncMetricsState>): Unit = withContext(dispatcher) {
        val pendingCount = channelMetrics.sumOf { it.pendingOps }
        _syncState.update { current ->
            current.copy(
                channelMetrics = channelMetrics,
                pendingSyncOperations = pendingCount,
            )
        }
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
