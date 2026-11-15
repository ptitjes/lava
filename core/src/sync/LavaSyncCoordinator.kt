package io.github.ptitjes.lava.core.sync

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.access.AccessPolicyEvent
import io.github.ptitjes.lava.core.access.AccessPolicyStore
import io.github.ptitjes.lava.core.access.KeyManagementService
import io.github.ptitjes.lava.core.document.Document
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.document.DocumentTypeHandler
import io.github.ptitjes.lava.core.document.DocumentTypeRegistry
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.DeviceRegistryStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.NetworkRoomManager
import io.github.ptitjes.lava.core.presence.PresenceService
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.NetworkSyncState
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.RootItemState
import io.github.ptitjes.lava.core.repository.toDocId
import io.github.ptitjes.lava.core.repository.toRootId
import io.github.ptitjes.lava.core.tree.LavaNodeKind
import io.github.ptitjes.lava.core.tree.LavaNodeMetadata
import io.github.ptitjes.lava.core.tree.LavaTreeStore
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.core.util.runSuspendCatching
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import us.tractat.kuilt.session.Room

/**
 * Concrete implementation of [SyncCoordinator] coordinating replication services reactively over
 * the single-responsibility domain store DAG.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<SyncCoordinator>())
@Inject
public class LavaSyncCoordinator(
    private val networkRoomManager: NetworkRoomManager,
    private val identityStore: IdentityStore,
    private val deviceRegistryStore: DeviceRegistryStore,
    private val contactStore: ContactStore,
    private val treeStore: TreeStore,
    private val accessPolicyStore: AccessPolicyStore,
    private val documentStore: DocumentStore,
    private val keyManagementService: KeyManagementService,
    private val presenceService: PresenceService,
    private val typeRegistry: io.github.ptitjes.lava.core.document.DocumentTypeRegistry =
        DocumentTypeRegistry.INSTANCE,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : SyncCoordinator, AutoCloseable {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutex = Mutex()
    private var isStarted = false

    private val _syncState = MutableStateFlow(NetworkSyncState())
    override val syncState: StateFlow<NetworkSyncState> = _syncState.asStateFlow()

    private val userCatalogServices = mutableMapOf<String, UserCatalogReplicationService>()
    private val treeServices = mutableMapOf<String, TreeReplicationService>()
    private val accessPolicyServices = mutableMapOf<String, AccessPolicyReplicationService>()
    private val documentServices = mutableMapOf<String, DocumentReplicationService>()

    override val activeUserReplicationServices: Map<String, UserCatalogReplicationService>
        get() = userCatalogServices.toMap()

    override val activeTreeReplicationServices: Map<String, TreeReplicationService>
        get() = treeServices.toMap()

    override val activeAccessPolicyReplicationServices: Map<String, AccessPolicyReplicationService>
        get() = accessPolicyServices.toMap()

    override val activeDocumentReplicationServices: Map<String, DocumentReplicationService>
        get() = documentServices.toMap()

    init {
        start()
    }

    override fun start() {
        if (isStarted) return
        isStarted = true

        observeRooms()
        observeIdentityAndUserCatalog()
        observeTreesAndSharedRoots()
        observeDocumentLeases()
        observeEpochRotations()
    }

    private fun observeRooms() {
        scope.launch {
            networkRoomManager.activeRooms.collect { rooms ->
                updateSyncState(rooms.keys)
            }
        }
    }

    private fun updateSyncState(networkRooms: Set<String> = emptySet()) {
        val rootRooms = treeServices.keys.map { NetworkRoomManager.rootChannelId(it) }
        val userRooms = userCatalogServices.keys.map { NetworkRoomManager.userChannelId(it) }
        val allActive = (networkRooms + rootRooms + userRooms).toList()
        _syncState.value =
            _syncState.value.copy(
                activeRooms = allActive,
                isConnected = allActive.isNotEmpty(),
                connectedPeerCount = allActive.size,
            )
    }

    private fun observeIdentityAndUserCatalog() {
        scope.launch {
            identityStore.identityState.collect { identity ->
                if (identity != null) {
                    val userId = identity.userId
                    mutex.withLock {
                        if (!userCatalogServices.containsKey(userId)) {
                            val service =
                                UserCatalogReplicationService(
                                    userId = userId,
                                    networkRoomManager = networkRoomManager,
                                    treeStore = treeStore,
                                    deviceRegistryStore = deviceRegistryStore,
                                    contactStore = contactStore,
                                    dispatcher = dispatcher,
                                )
                            userCatalogServices[userId] = service
                            service.start()
                            updateSyncState()
                        }
                    }
                }
            }
        }
    }

    private fun observeTreesAndSharedRoots() {
        scope.launch {
            treeStore.roots.collect { rootList ->
                val activeRootIds = rootList.map { it.rootId.value }.toSet()
                val sharedRootIds = rootList.filter { it.isShared }.map { it.rootId.value }.toSet()

                val toStartTree = mutableListOf<TreeReplicationService>()
                val toStartAccess = mutableListOf<AccessPolicyReplicationService>()
                val toCloseTree = mutableListOf<TreeReplicationService>()
                val toCloseAccess = mutableListOf<AccessPolicyReplicationService>()

                mutex.withLock {
                    for (root in rootList) {
                        if (!treeServices.containsKey(root.rootId.value)) {
                            val treeService =
                                TreeReplicationService(
                                    rootId = root.rootId,
                                    networkRoomManager = networkRoomManager,
                                    treeStore = treeStore,
                                    dispatcher = dispatcher,
                                )
                            treeServices[root.rootId.value] = treeService
                            toStartTree.add(treeService)
                        }
                    }

                    for (sharedRootId in sharedRootIds) {
                        if (!accessPolicyServices.containsKey(sharedRootId)) {
                            val accessService =
                                AccessPolicyReplicationService(
                                    rootId = sharedRootId.toRootId(),
                                    networkRoomManager = networkRoomManager,
                                    accessPolicyStore = accessPolicyStore,
                                    keyManagementService = keyManagementService,
                                    identityStore = identityStore,
                                    dispatcher = dispatcher,
                                )
                            accessPolicyServices[sharedRootId] = accessService
                            toStartAccess.add(accessService)
                        }
                    }

                    val removedTreeRoots = treeServices.keys - activeRootIds
                    for (removedId in removedTreeRoots) {
                        val s = treeServices.remove(removedId)
                        if (s != null) toCloseTree.add(s)
                    }

                    val removedSharedRoots = accessPolicyServices.keys - sharedRootIds
                    for (removedId in removedSharedRoots) {
                        val s = accessPolicyServices.remove(removedId)
                        if (s != null) toCloseAccess.add(s)
                    }
                }

                for (s in toStartTree) s.start()
                for (s in toStartAccess) s.start()
                for (s in toCloseTree) s.close()
                for (s in toCloseAccess) s.close()
                updateSyncState()
            }
        }
    }

    private fun observeDocumentLeases() {
        val refreshTrigger =
            MutableSharedFlow<Unit>(
                replay = 1,
                extraBufferCapacity = 16,
                onBufferOverflow = BufferOverflow.DROP_OLDEST,
            )
        refreshTrigger.tryEmit(Unit)

        scope.launch {
            documentStore.activeLeases.collect {
                refreshTrigger.emit(Unit)
            }
        }

        scope.launch {
            treeStore.roots.collect {
                refreshTrigger.emit(Unit)
            }
        }

        scope.launch {
            treeStore.treeEvents.collect {
                refreshTrigger.emit(Unit)
            }
        }

        scope.launch {
            refreshTrigger.collect {
                val activeLeases = documentStore.activeLeases.value
                val eagerDocs = mutableSetOf<String>()
                eagerDocs.addAll(activeLeases.map { it.value })
                val roots = treeStore.roots.value
                for (r in roots) {
                    val docs = runSuspendCatching { treeStore.getEagerDocIds(r.rootId) }.getOrNull()
                    if (docs != null) {
                        eagerDocs.addAll(docs.map { it.value })
                    }
                }

                val toStart = mutableListOf<DocumentReplicationService>()
                val toClose = mutableListOf<DocumentReplicationService>()

                mutex.withLock {
                    for (docId in eagerDocs) {
                        if (!documentServices.containsKey(docId)) {
                            val docService =
                                DocumentReplicationService(
                                    docId = docId.toDocId(),
                                    networkRoomManager = networkRoomManager,
                                    documentStore = documentStore,
                                    presenceService = presenceService,
                                    dispatcher = dispatcher,
                                )
                            documentServices[docId] = docService
                            toStart.add(docService)
                        }
                    }

                    val removedDocs = documentServices.keys - eagerDocs
                    for (removedDocId in removedDocs) {
                        val s = documentServices.remove(removedDocId)
                        if (s != null) toClose.add(s)
                    }
                }

                for (s in toStart) s.start()
                for (s in toClose) s.close()
            }
        }
    }

    private fun observeEpochRotations() {
        scope.launch {
            accessPolicyStore.accessPolicyEvents.collect { event ->
                if (event is AccessPolicyEvent.EpochRotated) {
                    handleEpochRotation(event)
                }
            }
        }
    }

    private fun handleEpochRotation(event: AccessPolicyEvent.EpochRotated) {
        scope.launch {
            val rootId = event.rootId
            val policyService = mutex.withLock { accessPolicyServices[rootId.value] }

            // Broadcast new epoch policy
            val currentPolicy = accessPolicyStore.getAccessPolicy(rootId)
            if (currentPolicy != null && policyService != null) {
                policyService.broadcastPolicy(currentPolicy)
            }

            // Drain previous epoch channel/room once acknowledged on universalAckFlow or timed out
            val ackFlow = policyService?.universalAckFlow
            if (ackFlow != null) {
                withTimeoutOrNull(2.seconds) {
                    runSuspendCatching {
                        ackFlow.first()
                    }
                }
            }

            val contentKey =
                keyManagementService.getOrCreateRootContentKey(rootId.value, event.newEpoch)
            val newRoomKey =
                LavaRendezvous.deriveSharedRootRoomKey(rootId, contentKey, event.newEpoch)
            rotateSharedRootEpoch(rootId, newRoomKey)
        }
    }

    override suspend fun hostSharedRoot(rootId: RootId, wsEndpoint: String): String {
        val key = keyManagementService.getOrCreateRootContentKey(rootId.value, 1L)
        val roomKey = LavaRendezvous.deriveSharedRootRoomKey(rootId, key, 1L)
        rotateSharedRootEpoch(rootId, roomKey)
        treeStore.setRootShared(rootId, true)
        val inviteUri =
            LavaRendezvous.formatRootInviteUri(
                wsEndpoint = wsEndpoint,
                rootId = rootId,
                rootName = treeStore.roots.value.find { it.rootId == rootId }?.name ?: rootId.value,
                roomKey = roomKey,
            )
        return inviteUri
    }

    override suspend fun joinSharedRoot(invite: LavaRendezvous.ParsedRootInviteUri): RootItemState {
        rotateSharedRootEpoch(invite.rootId, invite.roomKey)
        val root = treeStore.createRoot(invite.name, invite.rootId)
        treeStore.setRootShared(root.rootId, true)
        return root.copy(isShared = true)
    }

    override suspend fun rotateSharedRootEpoch(rootId: RootId, roomKey: String) {
        val channelId = NetworkRoomManager.rootChannelId(rootId)
        networkRoomManager.setChannelRoomKey(channelId, roomKey)
        networkRoomManager.closeRoom(channelId)

        mutex.withLock {
            val oldTree = treeServices.remove(rootId.value)
            oldTree?.close()
            val oldAccess = accessPolicyServices.remove(rootId.value)
            oldAccess?.close()

            val newTree =
                TreeReplicationService(
                    rootId = rootId,
                    networkRoomManager = networkRoomManager,
                    treeStore = treeStore,
                    dispatcher = dispatcher,
                )
            treeServices[rootId.value] = newTree

            val newAccess =
                AccessPolicyReplicationService(
                    rootId = rootId,
                    networkRoomManager = networkRoomManager,
                    accessPolicyStore = accessPolicyStore,
                    keyManagementService = keyManagementService,
                    identityStore = identityStore,
                    dispatcher = dispatcher,
                )
            accessPolicyServices[rootId.value] = newAccess

            newTree.start()
            newAccess.start()
            updateSyncState()
        }
    }

    override fun disconnectSharedRootRoom(rootId: RootId) {
        scope.launch {
            networkRoomManager.closeRoom(NetworkRoomManager.rootChannelId(rootId))
        }
    }

    override suspend fun connectDocumentReplication(
        room: Room,
        docId: DocId,
        rootId: RootId,
    ): DocumentReplicator<*> {
        val peeked = documentStore.peekDocument(docId)
        val docTypeId =
            documentStore.peekDocTypeId(docId)
                ?: documentStore.getDocTypeIdOrNull(docId)
                ?: DocTypeIds.MarkdownLd
        val doc =
            if (peeked != null) {
                peeked
            } else {
                val lease = documentStore.acquireLease(docId)
                lease.document
            }

        @Suppress("UNCHECKED_CAST")
        val handler = typeRegistry.handlerFor(docTypeId) as DocumentTypeHandler<Document<*, *, *>>
        return handler.connectDocumentReplication(room, docId, doc, scope)
    }

    override fun connectTreeReplication(
        room: Room,
        rootId: RootId,
    ): TreeReplicator<LavaNodeKind, LavaNodeMetadata> {
        val internalRoot = (treeStore as? LavaTreeStore)?.getInternalRootForTesting(rootId.value)
        val tree = internalRoot?.tree ?: error("Root $rootId not found")
        return TreeReplicator(
            replicatedTree = tree,
            room = room,
            rootId = rootId,
            kindSerializer = LavaNodeKind.serializer(),
            metadataSerializer = LavaNodeMetadata.serializer(),
            scope = scope,
        )
    }

    override fun connectPresenceChannel(room: Room, docId: DocId): PresenceChannel? {
        val channel =
            PresenceChannel(
                room = room,
                docId = docId,
                localPeerId = presenceService.localPeerId,
                scope = scope,
            )
        presenceService.bindPresenceChannel(docId, channel)
        return channel
    }

    override fun getPresenceChannel(docId: DocId): PresenceChannel? = null

    override fun disconnectPresenceChannel(docId: DocId) {
        // No-op: PresenceChannel is automatically cleaned up when the room closes or scope cancels.
    }

    override suspend fun triggerAntiEntropyResync(rootId: RootId) {
        val state = treeStore.encodeTreeState(rootId)
        if (state != null) {
            treeStore.mergeRemoteTreeState(rootId, state)
        }
    }

    override fun close() {
        scope.cancel()
        for ((_, service) in userCatalogServices) {
            service.close()
        }
        for ((_, service) in treeServices) {
            service.close()
        }
        for ((_, service) in accessPolicyServices) {
            service.close()
        }
        for ((_, service) in documentServices) {
            service.close()
        }
        userCatalogServices.clear()
        treeServices.clear()
        accessPolicyServices.clear()
        documentServices.clear()
        isStarted = false
    }
}
