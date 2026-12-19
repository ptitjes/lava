@file:Suppress(
    "TooManyFunctions",
    "LongMethod",
    "CyclomaticComplexMethod",
    "LargeClass",
)

package io.github.ptitjes.lava.core.sync

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.access.AccessPolicyEvent
import io.github.ptitjes.lava.core.access.AccessPolicyStore
import io.github.ptitjes.lava.core.access.AccessRole
import io.github.ptitjes.lava.core.access.KeyManagementService
import io.github.ptitjes.lava.core.access.RootAccessPolicy
import io.github.ptitjes.lava.core.document.DocumentChangeEvent
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.document.DocumentTypeHandler
import io.github.ptitjes.lava.core.document.DocumentTypeRegistry
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.di.CoreConfig
import io.github.ptitjes.lava.core.foundation.di.CoreLifecycle
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.toRootId
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.identity.ContactCard
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.DeviceRegistryStore
import io.github.ptitjes.lava.core.identity.EnrolledDevice
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.NetworkRoomManager
import io.github.ptitjes.lava.core.presence.PresenceService
import io.github.ptitjes.lava.core.text.Document
import io.github.ptitjes.lava.core.tree.RootItemState
import io.github.ptitjes.lava.core.tree.RootManifest
import io.github.ptitjes.lava.core.tree.TreeStore
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.builtins.serializer
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.session.Member
import us.tractat.kuilt.session.Room

/**
 * Concrete implementation of [SyncCoordinator] coordinating replication services reactively over
 * the single-responsibility domain store DAG.
 */
@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<SyncCoordinator>())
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
    private val settingsStore: io.github.ptitjes.lava.core.settings.SettingsStore? = null,
    private val typeRegistry: io.github.ptitjes.lava.core.document.DocumentTypeRegistry =
        DocumentTypeRegistry.INSTANCE,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    lifecycle: CoreLifecycle = CoreLifecycle(),
) : SyncCoordinator, AutoCloseable {

    @Inject
    public constructor(
        networkRoomManager: NetworkRoomManager,
        identityStore: IdentityStore,
        deviceRegistryStore: DeviceRegistryStore,
        contactStore: ContactStore,
        treeStore: TreeStore,
        accessPolicyStore: AccessPolicyStore,
        documentStore: DocumentStore,
        keyManagementService: KeyManagementService,
        presenceService: PresenceService,
        settingsStore: io.github.ptitjes.lava.core.settings.SettingsStore,
        typeRegistry: io.github.ptitjes.lava.core.document.DocumentTypeRegistry,
        dispatcher: CoroutineDispatcher,
        lifecycle: CoreLifecycle,
        @Suppress("UNUSED_PARAMETER") config: CoreConfig,
    ) : this(
        networkRoomManager = networkRoomManager,
        identityStore = identityStore,
        deviceRegistryStore = deviceRegistryStore,
        contactStore = contactStore,
        treeStore = treeStore,
        accessPolicyStore = accessPolicyStore,
        documentStore = documentStore,
        keyManagementService = keyManagementService,
        presenceService = presenceService,
        settingsStore = settingsStore,
        typeRegistry = typeRegistry,
        dispatcher = dispatcher,
        lifecycle = lifecycle,
    )

    private val scopeJob = SupervisorJob()
    private val scope = CoroutineScope(scopeJob + dispatcher)
    private val mutex = Mutex()
    private var isStarted = false

    private val _syncState = MutableStateFlow(NetworkSyncState())
    override val syncState: StateFlow<NetworkSyncState> = _syncState.asStateFlow()

    private val userKeyedQuilters = mutableMapOf<String, KeyedQuilter<UserSyncKey>>()
    private val userPresenceReplicators = mutableMapOf<String, RoomPresenceReplicator>()
    private val userPersonaGraphReplicators = mutableMapOf<String, PersonaGraphReplicator>()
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
        lifecycle.registerCloseable { closeSuspending() }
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

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeRooms() {
        scope.launch {
            networkRoomManager.activeRooms
                .flatMapLatest { rooms ->
                    if (rooms.isEmpty()) {
                        flowOf(emptyMap())
                    } else {
                        val roomFlows =
                            rooms.entries.map { (channelId, room) ->
                                room.roster.map { roster -> channelId to (room to roster) }
                            }
                        combine(roomFlows) { pairs -> pairs.toMap() }
                    }
                }
                .collect { roomsWithRosters ->
                    updateSyncState(roomsWithRosters)
                }
        }
    }

    private fun updateSyncState(
        roomsWithRosters: Map<String, Pair<Room, Set<Member>>>? = null,
    ) {
        val rootRooms = rootKeyedQuilters.keys.map { NetworkRoomManager.rootChannelId(it) }
        val userRooms = userKeyedQuilters.keys.map { NetworkRoomManager.userChannelId(it) }
        val effectiveRoomKeys = roomsWithRosters?.keys ?: networkRoomManager.activeRooms.value.keys
        val allActive = (effectiveRoomKeys + rootRooms + userRooms).distinct()

        val remotePeerCount =
            if (roomsWithRosters != null) {
                roomsWithRosters.values
                    .flatMap { (room, roster) ->
                        (roster + room.roster.value).map { member ->
                            member.persona?.value ?: member.key.value
                        }
                    }
                    .distinct()
                    .size
            } else {
                val liveRoster =
                    networkRoomManager.activeRooms.value.values
                        .flatMap {
                            it.roster.value.map { member ->
                                member.persona?.value ?: member.key.value
                            }
                        }
                        .distinct()
                        .size
                maxOf(_syncState.value.connectedPeerCount, liveRoster)
            }

        _syncState.value =
            _syncState.value.copy(
                activeRooms = allActive,
                isConnected = allActive.isNotEmpty(),
                connectedPeerCount = remotePeerCount,
            )
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun observeIdentityAndUserCatalog() {
        scope.launch {
            identityStore.identityState.collect { identity ->
                try {
                    if (identity == null) return@collect
                    val activePersona = runSuspendCatching {
                        identityStore.getActivePersona()
                    }
                        .getOrNull()
                    val personaId = activePersona?.id
                    val userId = personaId?.value ?: identity.userId
                    val syncSecret = runSuspendCatching {
                        identityStore.getPersonalSyncSecret()
                    }
                        .getOrNull()
                    val userChannelId = NetworkRoomManager.userChannelId(userId)
                    if (syncSecret != null) {
                        val roomKey =
                            if (personaId != null) {
                                LavaRendezvous.derivePersonalRoomKey(personaId, syncSecret)
                            } else {
                                LavaRendezvous.derivePersonalRoomKey(userId, syncSecret)
                            }
                        networkRoomManager.setChannelRoomKey(
                            userChannelId,
                            roomKey,
                        )
                    }
                    val staleUserIds = mutex.withLock {
                        val stale = userKeyedQuilters.keys.filter { it != userId }
                        for (oldUserId in stale) {
                            userKeyedQuilters.remove(oldUserId)?.close()
                            userPresenceReplicators.remove(oldUserId)?.close()
                            userPersonaGraphReplicators.remove(oldUserId)?.close()
                            userProviders.remove(oldUserId)
                        }
                        stale
                    }
                    for (oldUserId in staleUserIds) {
                        networkRoomManager.closeRoom(NetworkRoomManager.userChannelId(oldUserId))
                    }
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
                                    settingsStore = settingsStore,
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
                                    localPersonaId = personaId,
                                    memberLookup = { senderPeerId ->
                                        networkRoomManager.activeRooms.value[userChannelId]
                                            ?.roster
                                            ?.value
                                            ?.firstOrNull { it.id == senderPeerId }
                                    },
                                    displayNameResolver = { pId ->
                                        contactStore.contacts.value[pId.value]?.displayName
                                    },
                                )
                            userPersonaGraphReplicators[userId] =
                                PersonaGraphReplicator(
                                    seam =
                                        muxSeam.channel(PersonaGraphReplicator.TAG_PERSONA_GRAPH),
                                    identityStore = identityStore,
                                    scope = scope,
                                    dispatcher = dispatcher,
                                )
                        }
                    }
                    updateSyncState()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {}
            }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun createRootQuilterAndPresenceLocked(
        rootId: RootId,
        overrideRoomKey: String? = null,
    ) {
        val sharedRootId = rootId.value
        val channelId = NetworkRoomManager.rootChannelId(sharedRootId)
        if (overrideRoomKey == null) {
            val policy = runSuspendCatching {
                accessPolicyStore.getAccessPolicy(rootId)
            }
                .getOrNull()
            val currentEpoch = policy?.activeEpoch ?: 1L
            val contentKey = runSuspendCatching {
                keyManagementService.getRootContentKey(rootId, currentEpoch)
            }
                .getOrNull()
            if (contentKey != null) {
                val roomKey =
                    LavaRendezvous.deriveSharedRootRoomKey(rootId, contentKey, currentEpoch)
                networkRoomManager.setChannelRoomKey(channelId, roomKey)
            }
        }
        val muxSeam = networkRoomManager.getOrCreateMuxSeam(channelId)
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
        provider.refreshSummaries()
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
                canMergeInbound = { sender, key ->
                    val roster =
                        networkRoomManager.activeRooms.value[channelId]?.roster?.value.orEmpty()
                    val senderPersonaId = roster.firstOrNull { it.id == sender }?.persona?.value
                    when (key) {
                        is RootSyncKey.Tree,
                        is RootSyncKey.Doc -> {
                            val currentPolicy = accessPolicyStore.getAccessPolicy(rootId)
                            if (currentPolicy == null) {
                                true
                            } else if (senderPersonaId == null) {
                                false
                            } else {
                                accessPolicyStore.canWrite(rootId, senderPersonaId)
                            }
                        }
                        is RootSyncKey.Policy -> {
                            val currentPolicy = accessPolicyStore.getAccessPolicy(rootId)
                            if (currentPolicy == null) {
                                true
                            } else if (senderPersonaId == null) {
                                false
                            } else {
                                currentPolicy.isActiveMember(senderPersonaId) ||
                                    currentPolicy.isActiveDelegatedAgent(senderPersonaId)
                            }
                        }
                    }
                },
            )
        val activePersonaId = runSuspendCatching {
            identityStore.getActivePersona()?.id
        }
            .getOrNull()
        rootPresenceReplicators[sharedRootId] =
            RoomPresenceReplicator(
                localPeerId = presenceService.localPeerId,
                presenceSeam = muxSeam.channel(0x01.toByte()),
                presenceService = presenceService,
                scope = scope,
                docFilter = { docId -> docId in treeStore.docIdsForRoot(rootId) },
                localPersonaId = activePersonaId,
                memberLookup = { senderPeerId ->
                    networkRoomManager.activeRooms.value[channelId]?.roster?.value?.firstOrNull {
                        it.id == senderPeerId
                    }
                },
                displayNameResolver = { pId ->
                    contactStore.contacts.value[pId.value]?.displayName
                },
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
                val isShared =
                    mutex.withLock { rootKeyedQuilters.containsKey(event.rootId.value) } ||
                        (treeStore.roots.value.find { it.rootId == event.rootId }?.isShared == true)
                if (isShared) {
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
                    val allSharedIds = mutex.withLock { rootKeyedQuilters.keys.toSet() }
                    for (root in roots) {
                        val docIds = treeStore.docIdsForRoot(root.rootId)
                        if (event.docId in docIds) {
                            val isSharedRoot = root.isShared || root.rootId.value in allSharedIds
                            if (isSharedRoot) {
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
            val channelId = NetworkRoomManager.rootChannelId(rootId)
            val (rootQuilter, _, provider) =
                mutex.withLock {
                    Triple(
                        rootKeyedQuilters[rootId.value],
                        rootLocalDeltaFlows[rootId.value],
                        rootProviders[rootId.value],
                    )
                }

            // Broadcast new epoch policy and wait for authorized connected peers to acknowledge
            val currentPolicy = accessPolicyStore.getAccessPolicy(rootId)
            if (currentPolicy != null && rootQuilter != null) {
                val expectedPeerIds =
                    networkRoomManager.activeRooms.value[channelId]
                        ?.roster
                        ?.value
                        .orEmpty()
                        .filter { member ->
                            member.id.value != presenceService.localPeerId.value &&
                                member.persona?.value?.let { personaId ->
                                    currentPolicy.isActiveMember(personaId) ||
                                        currentPolicy.isActiveDelegatedAgent(personaId)
                                } == true
                        }
                        .map { it.id }
                        .toSet()

                val targetSeq =
                    rootQuilter.applyAndTrackSeq(
                        RootSyncKey.Policy,
                        RootAccessPolicy.serialize(currentPolicy),
                    )
                provider?.refreshSummaries()

                if (expectedPeerIds.isNotEmpty()) {
                    val ackedPeers = mutableSetOf<us.tractat.kuilt.core.PeerId>()
                    withTimeoutOrNull(2.seconds) {
                        runSuspendCatching {
                            rootQuilter.peerAckFlowForKey(RootSyncKey.Policy).first { (peer, seq) ->
                                if (seq >= targetSeq && peer in expectedPeerIds) {
                                    ackedPeers.add(peer)
                                }
                                ackedPeers.containsAll(expectedPeerIds)
                            }
                        }
                    }
                }
            }

            val stillSameQuilter = mutex.withLock {
                rootKeyedQuilters[rootId.value] === rootQuilter
            }
            if (stillSameQuilter) {
                val contentKey =
                    keyManagementService.getOrCreateRootContentKey(rootId, event.newEpoch)
                val newRoomKey =
                    LavaRendezvous.deriveSharedRootRoomKey(rootId, contentKey, event.newEpoch)
                rotateSharedRootEpoch(rootId, newRoomKey)
            }
        }
    }

    override suspend fun hostSharedRoot(rootId: RootId, wsEndpoint: String): String {
        if (accessPolicyStore.getAccessPolicy(rootId) == null) {
            val ownerId =
                identityStore.getActivePersona()?.id?.value
                    ?: identityStore.getOrCreateIdentity().userId
            accessPolicyStore.grantAccess(rootId, ownerId, AccessRole.Owner)
        }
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

        val newProvider = mutex.withLock {
            rootKeyedQuilters.remove(rootId.value)?.close()
            rootPresenceReplicators.remove(rootId.value)?.close()
            rootProviders.remove(rootId.value)
            rootLocalDeltaFlows.remove(rootId.value)

            createRootQuilterAndPresenceLocked(rootId, overrideRoomKey = roomKey)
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

    override suspend fun triggerAntiEntropyResync(rootId: RootId) {
        val state = treeStore.encodeTreeState(rootId)
        if (state != null) {
            treeStore.mergeRemoteTreeState(rootId, state)
        }
    }

    public suspend fun closeSuspending() {
        withContext(NonCancellable) {
            withTimeoutOrNull(1.seconds) {
                scopeJob.cancelAndJoin()
            }
        }
        close()
    }

    override fun close() {
        scope.cancel()
        for ((_, quilter) in userKeyedQuilters) {
            quilter.close()
        }
        for ((_, replicator) in userPresenceReplicators) {
            replicator.close()
        }
        for ((_, replicator) in userPersonaGraphReplicators) {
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
        userPersonaGraphReplicators.clear()
        userProviders.clear()
        rootKeyedQuilters.clear()
        rootPresenceReplicators.clear()
        rootProviders.clear()
        rootLocalDeltaFlows.clear()
        isStarted = false
    }
}
