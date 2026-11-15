package io.github.ptitjes.lava.core.sync

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.access.AccessPolicyEvent
import io.github.ptitjes.lava.core.access.AccessPolicyStore
import io.github.ptitjes.lava.core.access.KeyManagementService
import io.github.ptitjes.lava.core.access.RootAccessPolicy
import io.github.ptitjes.lava.core.document.Document
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.document.DocumentTypeHandler
import io.github.ptitjes.lava.core.document.DocumentTypeRegistry
import io.github.ptitjes.lava.core.identity.ContactCard
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.DeviceRegistryStore
import io.github.ptitjes.lava.core.identity.EnrolledDevice
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.NetworkRoomManager
import io.github.ptitjes.lava.core.presence.PresenceService
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocumentChangeEvent
import io.github.ptitjes.lava.core.repository.NetworkSyncState
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.RootItemState
import io.github.ptitjes.lava.core.repository.toRootId
import io.github.ptitjes.lava.core.tree.RootManifest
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
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.builtins.serializer
import us.tractat.kuilt.crdt.LWWMap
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

    private val userKeyedQuilters = mutableMapOf<String, KeyedQuilter<UserSyncKey>>()
    private val userPresenceReplicators = mutableMapOf<String, RoomPresenceReplicator>()
    private val userProviders = mutableMapOf<String, UserSyncEntityProvider>()
    private val userLocalDeltaFlow =
        MutableSharedFlow<KeyedDelta<UserSyncKey>>(
            extraBufferCapacity = 256,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    private val rootKeyedQuilters = mutableMapOf<String, KeyedQuilter<RootSyncKey>>()
    private val rootPresenceReplicators = mutableMapOf<String, RoomPresenceReplicator>()
    private val rootProviders = mutableMapOf<String, RootSyncEntityProvider>()
    private val rootLocalDeltaFlows =
        mutableMapOf<String, MutableSharedFlow<KeyedDelta<RootSyncKey>>>()

    init {
        start()
    }

    override fun start() {
        if (isStarted) return
        isStarted = true

        observeRooms()
        observeIdentityAndUserCatalog()
        observeTreesAndSharedRoots()
        observeUserCatalogAndRegistryEvents()
        observeTreeEventsForKeyedQuilters()
        observeDocumentEventsForKeyedQuilters()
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
        val rootRooms = rootKeyedQuilters.keys.map { NetworkRoomManager.rootChannelId(it) }
        val userRooms = userKeyedQuilters.keys.map { NetworkRoomManager.userChannelId(it) }
        val allActive = (networkRooms + rootRooms + userRooms).toList()
        _syncState.value =
            _syncState.value.copy(
                activeRooms = allActive,
                isConnected = allActive.isNotEmpty(),
                connectedPeerCount = allActive.size,
            )
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun observeIdentityAndUserCatalog() {
        scope.launch {
            identityStore.identityState.collect { identity ->
                if (identity != null) {
                    val userId = identity.userId
                    mutex.withLock {
                        if (!userKeyedQuilters.containsKey(userId)) {
                            val muxSeam =
                                networkRoomManager.getOrCreateMuxSeam(
                                    NetworkRoomManager.userChannelId(userId),
                                )
                            val provider =
                                UserSyncEntityProvider(
                                    documentStore = documentStore,
                                    treeStore = treeStore,
                                    deviceRegistryStore = deviceRegistryStore,
                                    contactStore = contactStore,
                                    typeRegistry = typeRegistry,
                                )
                            provider.refreshSummaries()
                            userProviders[userId] = provider
                            userKeyedQuilters[userId] =
                                KeyedQuilter(
                                    selfReplicaId = presenceService.localPeerId,
                                    muxSeam = muxSeam,
                                    keySerializer = UserSyncKey.serializer(),
                                    provider = provider,
                                    localDeltas = userLocalDeltaFlow,
                                    scope = scope,
                                    dispatcher = dispatcher,
                                )
                            userPresenceReplicators[userId] =
                                RoomPresenceReplicator(
                                    localPeerId = presenceService.localPeerId,
                                    presenceSeam = muxSeam.channel(0x01.toByte()),
                                    presenceService = presenceService,
                                    scope = scope,
                                )

                            updateSyncState()
                        }
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun createRootQuilterAndPresenceLocked(rootId: RootId) {
        val sharedRootId = rootId.value
        val muxSeam =
            networkRoomManager.getOrCreateMuxSeam(
                NetworkRoomManager.rootChannelId(sharedRootId),
            )
        val provider =
            RootSyncEntityProvider(
                rootId = rootId,
                documentStore = documentStore,
                treeStore = treeStore,
                accessPolicyStore = accessPolicyStore,
                keyManagementService = keyManagementService,
                identityStore = identityStore,
                typeRegistry = typeRegistry,
            )
        val deltaFlow =
            MutableSharedFlow<KeyedDelta<RootSyncKey>>(
                extraBufferCapacity = 256,
                onBufferOverflow = BufferOverflow.DROP_OLDEST,
            )
        rootProviders[sharedRootId] = provider
        rootLocalDeltaFlows[sharedRootId] = deltaFlow
        rootKeyedQuilters[sharedRootId] =
            KeyedQuilter(
                selfReplicaId = presenceService.localPeerId,
                muxSeam = muxSeam,
                keySerializer = RootSyncKey.serializer(),
                provider = provider,
                localDeltas = deltaFlow,
                scope = scope,
                dispatcher = dispatcher,
            )
        rootPresenceReplicators[sharedRootId] =
            RoomPresenceReplicator(
                localPeerId = presenceService.localPeerId,
                presenceSeam = muxSeam.channel(0x01.toByte()),
                presenceService = presenceService,
                scope = scope,
                docFilter = { docId -> docId in treeStore.docIdsForRoot(rootId) },
            )
    }

    private fun observeTreesAndSharedRoots() {
        scope.launch {
            treeStore.roots.collect { rootList ->
                val sharedRootIds = rootList.filter { it.isShared }.map { it.rootId.value }.toSet()
                val newProviders = mutableListOf<RootSyncEntityProvider>()

                mutex.withLock {
                    for (sharedRootId in sharedRootIds) {
                        if (!rootKeyedQuilters.containsKey(sharedRootId)) {
                            createRootQuilterAndPresenceLocked(sharedRootId.toRootId())
                            rootProviders[sharedRootId]?.let { newProviders.add(it) }
                        }
                    }

                    val removedSharedRoots = rootKeyedQuilters.keys - sharedRootIds
                    for (removedId in removedSharedRoots) {
                        rootKeyedQuilters.remove(removedId)?.close()
                        rootPresenceReplicators.remove(removedId)?.close()
                        rootProviders.remove(removedId)
                        rootLocalDeltaFlows.remove(removedId)
                    }
                }

                for (p in newProviders) p.refreshSummaries()
                val uProviders = mutex.withLock { userProviders.values.toList() }
                for (p in uProviders) p.refreshSummaries()

                val catalog = treeStore.getRootCatalog()
                val catalogBytes =
                    DefaultKeyedQuiltCbor.encodeToByteArray(
                        LWWMap.serializer(String.serializer(), RootManifest.serializer()),
                        catalog,
                    )
                userLocalDeltaFlow.emit(KeyedDelta(UserSyncKey.Catalog, catalogBytes))

                updateSyncState()
            }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun observeUserCatalogAndRegistryEvents() {
        scope.launch {
            deviceRegistryStore.devices.collect { devices ->
                val bytes =
                    DefaultKeyedQuiltCbor.encodeToByteArray(
                        LWWMap.serializer(String.serializer(), EnrolledDevice.serializer()),
                        devices,
                    )
                userLocalDeltaFlow.emit(KeyedDelta(UserSyncKey.Devices, bytes))
                val uProviders = mutex.withLock { userProviders.values.toList() }
                for (p in uProviders) p.refreshSummaries()
            }
        }
        scope.launch {
            contactStore.contacts.collect { contacts ->
                val bytes =
                    DefaultKeyedQuiltCbor.encodeToByteArray(
                        LWWMap.serializer(String.serializer(), ContactCard.serializer()),
                        contacts,
                    )
                userLocalDeltaFlow.emit(KeyedDelta(UserSyncKey.Contacts, bytes))
                val uProviders = mutex.withLock { userProviders.values.toList() }
                for (p in uProviders) p.refreshSummaries()
            }
        }
    }

    private fun observeTreeEventsForKeyedQuilters() {
        scope.launch {
            treeStore.treeEvents.collect { event ->
                val bytes = treeStore.encodeTreeState(event.rootId) ?: return@collect
                val root =
                    treeStore.roots.value.find { it.rootId == event.rootId } ?: return@collect
                if (root.isShared) {
                    rootLocalDeltaFlows[event.rootId.value]?.emit(
                        KeyedDelta(RootSyncKey.Tree, bytes),
                    )
                    rootProviders[event.rootId.value]?.refreshSummaries()
                } else {
                    userLocalDeltaFlow.emit(
                        KeyedDelta(UserSyncKey.Root.Tree(event.rootId), bytes),
                    )
                    val uProviders = mutex.withLock { userProviders.values.toList() }
                    for (p in uProviders) p.refreshSummaries()
                }
            }
        }
    }

    private fun observeDocumentEventsForKeyedQuilters() {
        scope.launch {
            documentStore.documentEvents.collect { event ->
                if (event is DocumentChangeEvent.ContentChanged && event.isLocal) {
                    val bytes =
                        runSuspendCatching {
                            documentStore.withDocument(event.docId, event.docTypeId) { lease ->
                                @Suppress("UNCHECKED_CAST")
                                val handler =
                                    typeRegistry.handlerFor(event.docTypeId)
                                        as DocumentTypeHandler<Document<*, *, *>>
                                handler
                                    .createEntityBinding(lease.document, priority = 2)
                                    .encodeFullState()
                            }
                        }
                            .getOrNull() ?: return@collect

                    val roots = treeStore.roots.value
                    for (root in roots) {
                        val docIds = treeStore.docIdsForRoot(root.rootId)
                        if (event.docId in docIds) {
                            if (root.isShared) {
                                rootLocalDeltaFlows[root.rootId.value]?.emit(
                                    KeyedDelta(
                                        key =
                                            RootSyncKey.Doc(
                                                docId = event.docId,
                                                docTypeId = event.docTypeId,
                                            ),
                                        bytes = bytes,
                                    ),
                                )
                            } else {
                                userLocalDeltaFlow.emit(
                                    KeyedDelta(
                                        key =
                                            UserSyncKey.Root.Doc(
                                                rootId = root.rootId,
                                                docId = event.docId,
                                                docTypeId = event.docTypeId,
                                            ),
                                        bytes = bytes,
                                    ),
                                )
                            }
                        }
                    }

                    val (uProviders, rProviders) =
                        mutex.withLock {
                            userProviders.values.toList() to rootProviders.values.toList()
                        }
                    for (p in uProviders) p.refreshSummaries()
                    for (p in rProviders) p.refreshSummaries()
                }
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
            val (rootQuilter, deltaFlow, provider) =
                mutex.withLock {
                    Triple(
                        rootKeyedQuilters[rootId.value],
                        rootLocalDeltaFlows[rootId.value],
                        rootProviders[rootId.value],
                    )
                }

            // Broadcast new epoch policy
            val currentPolicy = accessPolicyStore.getAccessPolicy(rootId)
            if (currentPolicy != null && deltaFlow != null) {
                deltaFlow.emit(
                    KeyedDelta(RootSyncKey.Policy, RootAccessPolicy.serialize(currentPolicy)),
                )
                provider?.refreshSummaries()
            }

            // Drain previous epoch channel/room once acknowledged on KeyedQuilter<RootSyncKey> or
            // timed out
            if (rootQuilter != null) {
                withTimeoutOrNull(2.seconds) {
                    runSuspendCatching {
                        rootQuilter.ackFlowForKey(RootSyncKey.Policy).first()
                    }
                }
            }

            val contentKey = keyManagementService.getOrCreateRootContentKey(rootId, event.newEpoch)
            val newRoomKey =
                LavaRendezvous.deriveSharedRootRoomKey(rootId, contentKey, event.newEpoch)
            rotateSharedRootEpoch(rootId, newRoomKey)
        }
    }

    override suspend fun hostSharedRoot(rootId: RootId, wsEndpoint: String): String {
        val key = keyManagementService.getOrCreateRootContentKey(rootId, 1L)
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

        val newProvider = mutex.withLock {
            rootKeyedQuilters.remove(rootId.value)?.close()
            rootPresenceReplicators.remove(rootId.value)?.close()
            rootProviders.remove(rootId.value)
            rootLocalDeltaFlows.remove(rootId.value)

            createRootQuilterAndPresenceLocked(rootId)
            updateSyncState()
            rootProviders[rootId.value]
        }
        newProvider?.refreshSummaries()
    }

    override fun disconnectSharedRootRoom(rootId: RootId) {
        scope.launch {
            networkRoomManager.closeRoom(NetworkRoomManager.rootChannelId(rootId))
        }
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
        for ((_, quilter) in userKeyedQuilters) {
            quilter.close()
        }
        for ((_, replicator) in userPresenceReplicators) {
            replicator.close()
        }
        for ((_, quilter) in rootKeyedQuilters) {
            quilter.close()
        }
        for ((_, replicator) in rootPresenceReplicators) {
            replicator.close()
        }
        userKeyedQuilters.clear()
        userPresenceReplicators.clear()
        userProviders.clear()
        rootKeyedQuilters.clear()
        rootPresenceReplicators.clear()
        rootProviders.clear()
        rootLocalDeltaFlows.clear()
        isStarted = false
    }
}
