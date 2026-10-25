package io.github.ptitjes.lava.core.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.LavaEngine
import io.github.ptitjes.lava.core.LavaNodeKind
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.LavaTag
import io.github.ptitjes.lava.core.net.NonClosingSeamView
import io.github.ptitjes.lava.core.net.PairingMessage
import io.github.ptitjes.lava.core.net.RootInviteState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import us.tractat.kuilt.core.InMemoryLoom
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.Pattern
import us.tractat.kuilt.core.Rendezvous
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
    public suspend fun startPairingHost(
        payload: PairingPayloadState,
        onEnrollingDeviceDiscovered: suspend (deviceName: String, signingPubKeyHex: String, encryptionPubKeyHex: String) -> Unit,
        onPairingCompleted: suspend () -> Unit,
    ): AutoCloseable = AutoCloseable {}

    public suspend fun executeJoinPairing(
        pairingUri: String,
        deviceName: String,
    ): Boolean = false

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
@Inject
public class LavaSyncRepository(
    private val engine: LavaEngine,
    private val loom: Loom = InMemoryLoom(),
    private val accessRepository: AccessRepository = LavaAccessRepository(engine),
    private val treeRepository: TreeRepository = LavaTreeRepository(engine),
    private val identityRepository: IdentityRepository = LavaIdentityRepository(engine),
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : SyncRepository {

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
    private val roomJobs = mutableMapOf<String, Job>()
    private val activeRoomKeys = mutableMapOf<String, String>()

    init {
        if (accessRepository is LavaAccessRepository) {
            accessRepository.syncRepository = this
        }
        engine.addCloseListener {
            scope.cancel()
        }
        scope.launch(dispatcher) {
            restorePersistedSharedRoots()
        }
    }

    override suspend fun rotateSharedRootEpoch(rootId: String, newRoomKey: String): Unit = withContext(dispatcher) {
        val root = engine.openRoot(rootId) ?: return@withContext
        val persistedBytes = engine.store.read(DurableStoreKeys.rootSyncMetadata(rootId))
        if (persistedBytes != null) {
            val meta = json.decodeFromString(SharedRootConnectionMetadata.serializer(), persistedBytes.decodeToString())
            val updated = meta.copy(
                roomKey = newRoomKey,
                inviteUri = LavaRendezvous.formatRootInviteUri(rootId, root.name, newRoomKey),
            )
            engine.store.writeAtomically(
                DurableStoreKeys.rootSyncMetadata(rootId),
                json.encodeToString(SharedRootConnectionMetadata.serializer(), updated).encodeToByteArray(),
            )
        }
        ensureSharedRootRoomActive(rootId, newRoomKey)
    }

    public suspend fun restorePersistedSharedRoots(): Unit = withContext(dispatcher) {
        val keys = engine.store.list(DurableStoreKeys.ROOT_SYNC_METADATA_PREFIX)
        for (key in keys) {
            val bytes = engine.store.read(key) ?: continue
            val meta = runCatching {
                json.decodeFromString(SharedRootConnectionMetadata.serializer(), bytes.decodeToString())
            }.getOrNull() ?: continue

            treeRepository.setRootShared(meta.rootId, true)
            ensureSharedRootRoomActive(meta.rootId, meta.roomKey)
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

            val persistedBytes = engine.store.read(DurableStoreKeys.rootSyncMetadata(rootId))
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
                    val contentKey = engine.getOrCreateRootContentKey(rootId)
                    val epoch = root.accessPolicy?.activeEpoch ?: 1L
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
                hostPeerId = engine.peerId,
                inviteUri = inviteUri,
            )
            engine.store.writeAtomically(
                DurableStoreKeys.rootSyncMetadata(rootId),
                json.encodeToString(SharedRootConnectionMetadata.serializer(), metadata).encodeToByteArray(),
            )

            ensureSharedRootRoomActive(rootId, effectiveRoomKey)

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
                wsEndpoint = invite.wsEndpoint.orEmpty(),
                roomKey = invite.roomKey,
                hostPeerId = invite.hostPeerId.orEmpty(),
                inviteUri = invite.inviteUri,
            )
            engine.store.writeAtomically(
                DurableStoreKeys.rootSyncMetadata(invite.rootId),
                json.encodeToString(SharedRootConnectionMetadata.serializer(), metadata).encodeToByteArray(),
            )

            ensureSharedRootRoomActive(invite.rootId, invite.roomKey)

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

    private fun ensureSharedRootRoomActive(rootId: String, roomKey: String) {
        val existingJob = roomJobs[rootId]
        if (existingJob != null && existingJob.isActive && activeRoomKeys[rootId] == roomKey) {
            return
        }
        existingJob?.cancel()
        activeRoomKeys[rootId] = roomKey

        roomJobs[rootId] = scope.launch(dispatcher) {
            val pattern = Pattern(
                sessionName = "lava:root:$rootId",
                maxPeers = 16,
                roomKey = roomKey,
            )
            val rawSeam = loom.weave(Rendezvous.New(pattern))
            val seamView = NonClosingSeamView(rawSeam)

            var currentRoom: Room? = null
            var currentRole: String? = null

            val singleLoom = object : Loom {
                override fun capability() = rawSeam.capability.value
                override suspend fun weave(rendezvous: Rendezvous) = seamView
            }
            val roomFactory = SeamRoomFactory.systemClock(loom = singleLoom, scope = scope)

            rawSeam.peers.collect { peerSet ->
                val sortedPeers = peerSet.toList().sortedBy { it.value }
                val electedHost = sortedPeers.firstOrNull() ?: rawSeam.selfId
                val targetRole = if (electedHost == rawSeam.selfId) "HOST" else "JOINER"

                if (currentRoom == null || currentRole != targetRole) {
                    currentRoom?.let { prevRoom ->
                        activeRooms.remove(rootId)
                        runCatching { prevRoom.leave(LeaveReason.Normal) }
                    }
                    currentRole = targetRole

                    val room = if (targetRole == "HOST") {
                        roomFactory.host(pattern = pattern, memberName = engine.peerId)
                    } else {
                        val tag = LavaTag(
                            sessionName = pattern.sessionName,
                            peerKey = electedHost.value,
                            roomKey = roomKey,
                        )
                        roomFactory.join(tag = tag, memberName = engine.peerId)
                    }

                    currentRoom = room
                    activeRooms[rootId] = room
                    connectSharedRootRoomInternal(rootId, room)
                }
            }
        }
    }

    @OptIn(ExperimentalStdlibApi::class)
    override suspend fun startPairingHost(
        payload: PairingPayloadState,
        onEnrollingDeviceDiscovered: suspend (deviceName: String, signingPubKeyHex: String, encryptionPubKeyHex: String) -> Unit,
        onPairingCompleted: suspend () -> Unit,
    ): AutoCloseable = withContext(dispatcher) {
        val job = Job()
        val pairScope = CoroutineScope(scope.coroutineContext + job)
        pairScope.launch {
            val pattern = LavaRendezvous.createPairingPattern(
                sessionName = "lava:pairing:${payload.rendezvousToken}",
                rendezvousToken = payload.rendezvousToken,
            )
            val seam = try {
                loom.weave(Rendezvous.New(pattern))
            } catch (_: Throwable) {
                return@launch
            }
            try {
                val localDevice = identityRepository.getLocalDeviceKeyPair()
                val hello = PairingMessage.EnrollingHello(
                    deviceSigningPublicKeyHex = localDevice.signingPublicKeyBytes.toHexString(),
                    deviceEncryptionPublicKeyHex = localDevice.encryptionPublicKeyBytes.toHexString(),
                    ephemeralPublicKeyHex = payload.ephemeralPublicKeyHex,
                    deviceFingerprint = payload.deviceFingerprint,
                    sasCode = payload.sasCode,
                    deviceName = "Secondary Device",
                )
                val helloBytes = json.encodeToString(PairingMessage.serializer(), hello).encodeToByteArray()

                launch {
                    seam.peers.collect { peers ->
                        if (peers.any { it != seam.selfId }) {
                            try {
                                seam.broadcast(helloBytes)
                            } catch (_: Throwable) {}
                        }
                    }
                }

                seam.incoming.collect { swatch ->
                    val rawText = swatch.decodeToString()
                    val msg = runCatching { json.decodeFromString(PairingMessage.serializer(), rawText) }.getOrNull() ?: return@collect
                    when (msg) {
                        is PairingMessage.AuthorizeDelegation -> {
                            val imported = identityRepository.importDelegatedIdentity(
                                masterPublicKeyHex = msg.masterPublicKeyHex,
                                deviceCertificate = msg.deviceCertificate,
                                deviceName = msg.deviceName,
                            )
                            if (!msg.personalSyncSecretHex.isNullOrBlank()) {
                                identityRepository.setPersonalSyncSecret(
                                    msg.personalSyncSecretHex.hexToByteArray()
                                )
                            }
                            val ack = PairingMessage.DelegationAck(success = imported)
                            val ackBytes = json.encodeToString(PairingMessage.serializer(), ack).encodeToByteArray()
                            try {
                                seam.broadcast(ackBytes)
                            } catch (_: Throwable) {}
                            if (imported) {
                                onPairingCompleted()
                                ensurePersonalSyncRoomActive()
                                seam.close(us.tractat.kuilt.core.CloseReason.Normal)
                                job.cancel()
                                cancel()
                            }
                        }
                        else -> {}
                    }
                }
            } finally {
                seam.close(us.tractat.kuilt.core.CloseReason.Normal)
            }
        }
        AutoCloseable { job.cancel() }
    }

    @OptIn(ExperimentalStdlibApi::class)
    override suspend fun executeJoinPairing(
        pairingUri: String,
        deviceName: String,
    ): Boolean = withContext(dispatcher) {
        val payload = LavaRendezvous.parsePairingUri(pairingUri) ?: return@withContext false
        val token = payload.rendezvousToken
        val pattern = LavaRendezvous.createPairingPattern(
            sessionName = "lava:pairing:$token",
            rendezvousToken = token,
        )
        val seam = try {
            loom.weave(Rendezvous.New(pattern))
        } catch (_: Throwable) {
            return@withContext false
        }
        var isSuccess = false
        try {
            suspend fun buildDelegation(signingPubKeyHex: String, encryptionPubKeyHex: String): ByteArray {
                val certState = identityRepository.createDeviceCertificate(
                    deviceSigningPubKeyHex = signingPubKeyHex,
                    deviceEncryptionPubKeyHex = encryptionPubKeyHex,
                    deviceName = deviceName,
                )
                identityRepository.enrollDevice(
                    deviceName = deviceName,
                    signingPubKeyHex = signingPubKeyHex,
                    encryptionPubKeyHex = encryptionPubKeyHex,
                    signatureHex = certState.signatureHex,
                )
                val identity = identityRepository.getOrCreateIdentity()
                val personalSecret = identityRepository.getPersonalSyncSecret()
                val deviceCert = identityRepository.issueCertificateForDevice(
                    signingPubKeyHex = signingPubKeyHex,
                    encryptionPubKeyHex = encryptionPubKeyHex,
                )
                val delegationMsg = PairingMessage.AuthorizeDelegation(
                    userId = identity.userId,
                    masterPublicKeyHex = identity.masterPublicKeyHex,
                    deviceCertificate = deviceCert,
                    deviceName = deviceName,
                    personalSyncSecretHex = personalSecret.toHexString(),
                )
                return json.encodeToString(PairingMessage.serializer(), delegationMsg).encodeToByteArray()
            }

            withTimeout(30.seconds) {
                seam.incoming.collect { swatch ->
                    val text = swatch.decodeToString()
                    val msg = runCatching { json.decodeFromString(PairingMessage.serializer(), text) }.getOrNull() ?: return@collect
                    when (msg) {
                        is PairingMessage.EnrollingHello -> {
                            val delegationBytes = buildDelegation(
                                signingPubKeyHex = msg.deviceSigningPublicKeyHex,
                                encryptionPubKeyHex = msg.deviceEncryptionPublicKeyHex,
                            )
                            try {
                                seam.broadcast(delegationBytes)
                            } catch (_: Throwable) {}
                        }
                        is PairingMessage.DelegationAck -> {
                            if (msg.success) {
                                isSuccess = true
                                ensurePersonalSyncRoomActive()
                                cancel()
                            }
                        }
                        else -> {}
                    }
                }
            }
            isSuccess
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException && isSuccess) {
                isSuccess
            } else {
                false
            }
        } finally {
            seam.close(us.tractat.kuilt.core.CloseReason.Normal)
        }
    }

    override suspend fun ensurePersonalSyncRoomActive(): Unit = withContext(dispatcher) {
        val identity = identityRepository.identityState.value ?: return@withContext
        val userId = identity.userId
        val secret = identityRepository.getPersonalSyncSecret()
        val roomKey = LavaRendezvous.derivePairingRoomKey("personal:$userId:${secret.toHexString()}")

        val existingJob = roomJobs["user:$userId"]
        if (existingJob != null && existingJob.isActive) return@withContext

        roomJobs["user:$userId"] = scope.launch(dispatcher) {
            val pattern = Pattern(
                sessionName = "lava:user:$userId",
                maxPeers = 16,
                roomKey = roomKey,
            )
            val rawSeam = loom.weave(Rendezvous.New(pattern))
            val seamView = NonClosingSeamView(rawSeam)

            var currentRoom: Room? = null
            var currentRole: String? = null

            val singleLoom = object : Loom {
                override fun capability() = rawSeam.capability.value
                override suspend fun weave(rendezvous: Rendezvous) = seamView
            }
            val roomFactory = SeamRoomFactory.systemClock(loom = singleLoom, scope = scope)

            rawSeam.peers.collect { peerSet ->
                val sortedPeers = peerSet.toList().sortedBy { it.value }
                val electedHost = sortedPeers.firstOrNull() ?: rawSeam.selfId
                val targetRole = if (electedHost == rawSeam.selfId) "HOST" else "JOINER"

                if (currentRoom == null || currentRole != targetRole) {
                    currentRoom?.let { prevRoom ->
                        activeRooms.remove("user:$userId")
                        runCatching { prevRoom.leave(LeaveReason.Normal) }
                    }
                    currentRole = targetRole

                    val room = if (targetRole == "HOST") {
                        roomFactory.host(pattern = pattern, memberName = engine.peerId)
                    } else {
                        val tag = LavaTag(
                            sessionName = pattern.sessionName,
                            peerKey = electedHost.value,
                            roomKey = roomKey,
                        )
                        roomFactory.join(tag = tag, memberName = engine.peerId)
                    }

                    currentRoom = room
                    activeRooms["user:$userId"] = room
                    connectPersonalSyncRoomInternal(room)
                }
            }
        }
    }

    private suspend fun connectPersonalSyncRoomInternal(room: Room) {
        watchRoomRoster("user:${engine.userId}", room)
        updateSyncStateFromRooms()

        // Attach all personal (non-shared) roots
        for (root in engine.listRoots().filter { !it.isShared }) {
            engine.connectTreeChannel(room, root.rootId)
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
        engine.disconnectTreeChannel(rootId)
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
                        transportMode = NetworkTransportMode.DirectP2P,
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
        roomJobs.remove(rootId)?.cancel()
        activeRoomKeys.remove(rootId)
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
        ensurePersonalSyncRoomActive()
        val targetRootIds = if (rootId.isNotBlank()) listOf(rootId) else activeRooms.keys.toList()
        for (rId in targetRootIds) {
            engine.getTreeReplicators(rId).forEach { it.broadcastFullState() }
            val root = engine.openRoot(rId)
            if (root != null) {
                for (nodeId in root.tree.allNodes()) {
                    val kind = root.tree.getKind(nodeId)
                    if (kind is LavaNodeKind.DocRef) {
                        engine.getDocumentReplicators(kind.docId).forEach { it.broadcastFullState() }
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
