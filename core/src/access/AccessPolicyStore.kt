package io.github.ptitjes.lava.core.access

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.identity.DeviceKeyPair
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.repository.KeyRatchetState
import io.github.ptitjes.lava.core.repository.MemberPolicyState
import io.github.ptitjes.lava.core.repository.RootAccessPolicyState
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.toRootId
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.storage.StoreKey
import io.github.ptitjes.lava.core.tree.RootManifest
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.ReplicaId

public sealed interface AccessPolicyEvent {
    public val rootId: RootId

    public data class PolicyMutated(
        override val rootId: RootId,
        val policy: RootAccessPolicy,
    ) : AccessPolicyEvent

    public data class EpochRotated(
        override val rootId: RootId,
        val previousEpoch: Long,
        val newEpoch: Long,
        val newRootContentKey: ByteArray,
    ) : AccessPolicyEvent
}

public interface AccessPolicyStore : AutoCloseable {
    public val accessPolicyEvents: SharedFlow<AccessPolicyEvent>

    public fun observePolicy(rootId: RootId): StateFlow<RootAccessPolicyState>

    public fun observePolicy(rootId: String): StateFlow<RootAccessPolicyState> =
        observePolicy(rootId.toRootId())

    public suspend fun getAccessPolicy(rootId: RootId): RootAccessPolicy?

    public suspend fun getAccessPolicy(rootId: String): RootAccessPolicy? =
        getAccessPolicy(rootId.toRootId())

    public suspend fun setAccessPolicy(rootId: RootId, policy: RootAccessPolicy)

    public suspend fun setAccessPolicy(rootId: String, policy: RootAccessPolicy): Unit =
        setAccessPolicy(rootId.toRootId(), policy)

    public suspend fun grantAccess(rootId: RootId, userId: String, role: AccessRole)

    public suspend fun grantAccess(rootId: String, userId: String, role: AccessRole): Unit =
        grantAccess(rootId.toRootId(), userId, role)

    public suspend fun revokeAccess(rootId: RootId, userId: String): KeyRatchetState?

    public suspend fun revokeAccess(rootId: String, userId: String): KeyRatchetState? =
        revokeAccess(rootId.toRootId(), userId)

    public suspend fun mergeRemotePolicy(rootId: RootId, remoteBytes: ByteArray): Boolean

    public suspend fun mergeRemotePolicy(rootId: String, remoteBytes: ByteArray): Boolean =
        mergeRemotePolicy(rootId.toRootId(), remoteBytes)

    public suspend fun compactPolicy(rootId: RootId, maxLamport: Long): Boolean

    public suspend fun compactPolicy(rootId: String, maxLamport: Long): Boolean =
        compactPolicy(rootId.toRootId(), maxLamport)

    public suspend fun canWrite(rootId: RootId, authorPublicKeyHex: String): Boolean

    public suspend fun canWrite(rootId: String, authorPublicKeyHex: String): Boolean =
        canWrite(rootId.toRootId(), authorPublicKeyHex)

    public suspend fun verifyCommitAuthorized(
        rootId: RootId,
        authorPublicKeyHex: String,
    ): CommitAuthorizationResult

    public suspend fun verifyCommitAuthorized(
        rootId: String,
        authorPublicKeyHex: String,
    ): CommitAuthorizationResult = verifyCommitAuthorized(rootId.toRootId(), authorPublicKeyHex)

    public suspend fun getRootInviteUri(
        rootId: RootId,
        wsEndpoint: String = "ws://127.0.0.1:8080",
    ): String?

    public suspend fun getRootInviteUri(
        rootId: String,
        wsEndpoint: String = "ws://127.0.0.1:8080",
    ): String? = getRootInviteUri(rootId.toRootId(), wsEndpoint)
}

@OptIn(ExperimentalAtomicApi::class)
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<AccessPolicyStore>())
@Inject
public class LavaAccessPolicyStore(
    private val store: DurableStore,
    private val keyManagementService: KeyManagementService,
    private val inviteService: InviteService,
    private val identityStore: IdentityStore,
    peerId: String = "peer-default",
    private val userId: String = peerId,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AccessPolicyStore {

    private val peerId: ReplicaId = ReplicaId(peerId)

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutationMutex = Mutex()
    private val policyFlows =
        AtomicReference<Map<RootId, MutableStateFlow<RootAccessPolicyState>>>(emptyMap())
    private val userKeyToId = AtomicReference<Map<String, String>>(emptyMap())
    private val userIdToKey = AtomicReference<Map<String, String>>(emptyMap())
    private val loadedPolicies = AtomicReference<Map<RootId, RootAccessPolicy>>(emptyMap())
    private val json = Json { ignoreUnknownKeys = true }
    private val mapSerializer = MapSerializer(String.serializer(), String.serializer())

    private val _accessPolicyEvents = MutableSharedFlow<AccessPolicyEvent>(extraBufferCapacity = 64)
    override val accessPolicyEvents: SharedFlow<AccessPolicyEvent> =
        _accessPolicyEvents.asSharedFlow()

    override fun close() {
        // scope cancellation handled by host if needed
    }

    private fun getOrCreatePolicyFlow(
        rootId: RootId,
        initialFactory: () -> RootAccessPolicyState = {
            RootAccessPolicyState(rootId = rootId)
        },
    ): Pair<MutableStateFlow<RootAccessPolicyState>, Boolean> {
        policyFlows.load()[rootId]?.let {
            return it to false
        }
        val candidate = MutableStateFlow(initialFactory())
        while (true) {
            val current = policyFlows.load()
            current[rootId]?.let {
                return it to false
            }
            if (policyFlows.compareAndSet(current, current + (rootId to candidate))) {
                return candidate to true
            }
        }
    }

    private fun updatePolicyFlow(
        rootId: RootId,
        flow: MutableStateFlow<RootAccessPolicyState>,
        policy: RootAccessPolicy?,
    ) {
        val keyToIdSnapshot = userKeyToId.load()
        val nextState =
            if (policy != null) {
                val members =
                    policy.members.entries.map { entry ->
                        MemberPolicyState(
                            userId = keyToIdSnapshot[entry.key] ?: entry.key,
                            role = entry.value.role,
                            addedAt = entry.value.addedAt,
                            isRevoked = entry.value.revokedAt != null,
                        )
                    }
                RootAccessPolicyState(
                    rootId = rootId,
                    epoch = policy.activeEpoch,
                    members = members,
                )
            } else {
                RootAccessPolicyState(
                    rootId = rootId,
                    epoch = 0L,
                    members =
                        listOf(
                            MemberPolicyState(
                                userId = this.userId,
                                role = AccessRole.Owner,
                                addedAt = 0L,
                                isRevoked = false,
                            ),
                        ),
                )
            }
        flow.update { nextState }
    }

    private suspend fun loadMemberMappings(rootId: RootId) {
        val bytes = store.read(StoreKey("roots/${rootId.value}/members.json")) ?: return
        val map =
            runCatching {
                json.decodeFromString(mapSerializer, bytes.decodeToString())
            }
                .getOrNull() ?: return
        if (map.isNotEmpty()) {
            userKeyToId.update { it + map }
            val inverse = map.entries.associate { (k, v) -> v to k }
            userIdToKey.update { it + inverse }
        }
    }

    private suspend fun saveMemberMappings(rootId: RootId) {
        val bytes = json.encodeToString(mapSerializer, userKeyToId.load()).encodeToByteArray()
        store.writeAtomically(StoreKey("roots/${rootId.value}/members.json"), bytes)
    }

    private suspend fun loadPolicy(rootId: RootId): RootAccessPolicy? {
        loadMemberMappings(rootId)
        loadedPolicies.load()[rootId]?.let {
            return it
        }
        val policyBytes = store.read(DurableStoreKeys.rootPolicy(rootId.value)) ?: return null
        return runCatching {
            val policy = RootAccessPolicy.deserialize(policyBytes)
            loadedPolicies.update { it + (rootId to policy) }
            policy
        }
            .getOrNull()
    }

    private suspend fun savePolicy(rootId: RootId, policy: RootAccessPolicy) {
        loadedPolicies.update { it + (rootId to policy) }
        val bytes = RootAccessPolicy.serialize(policy)
        store.writeAtomically(DurableStoreKeys.rootPolicy(rootId.value), bytes)
        saveMemberMappings(rootId)
    }

    override fun observePolicy(rootId: RootId): StateFlow<RootAccessPolicyState> {
        val (flow, created) =
            getOrCreatePolicyFlow(rootId) {
                val cachedPolicy = loadedPolicies.load()[rootId]
                val localUserId = identityStore.identityState.value?.userId ?: this.userId
                val keyToIdSnapshot = userKeyToId.load()
                val initialMembers =
                    if (cachedPolicy != null) {
                        cachedPolicy.members.entries.map { entry ->
                            MemberPolicyState(
                                userId = keyToIdSnapshot[entry.key] ?: entry.key,
                                role = entry.value.role,
                                addedAt = entry.value.addedAt,
                                isRevoked = entry.value.revokedAt != null,
                            )
                        }
                    } else {
                        listOf(
                            MemberPolicyState(
                                userId = localUserId,
                                role = AccessRole.Owner,
                                addedAt = 0L,
                                isRevoked = false,
                            ),
                        )
                    }
                RootAccessPolicyState(
                    rootId = rootId,
                    epoch = cachedPolicy?.activeEpoch ?: 0L,
                    members = initialMembers,
                )
            }
        if (created) {
            scope.launch(dispatcher) {
                mutationMutex.withLock {
                    val policy = loadPolicy(rootId)
                    updatePolicyFlow(rootId, flow, policy)
                }
            }
        }
        return flow.asStateFlow()
    }

    override suspend fun getAccessPolicy(rootId: RootId): RootAccessPolicy? =
        withContext(dispatcher) {
            mutationMutex.withLock {
                val policy = loadPolicy(rootId)
                val flow = policyFlows.load()[rootId]
                if (flow != null) {
                    updatePolicyFlow(rootId, flow, policy)
                }
                policy
            }
        }

    override suspend fun setAccessPolicy(rootId: RootId, policy: RootAccessPolicy): Unit =
        withContext(dispatcher) {
            mutationMutex.withLock {
                savePolicy(rootId, policy)
                val (flow, _) = getOrCreatePolicyFlow(rootId)
                updatePolicyFlow(rootId, flow, policy)
                _accessPolicyEvents.emit(AccessPolicyEvent.PolicyMutated(rootId, policy))
            }
        }

    override suspend fun grantAccess(rootId: RootId, userId: String, role: AccessRole): Unit =
        withContext(dispatcher) {
            mutationMutex.withLock {
                val localUserId =
                    identityStore.identityState.value?.userId ?: this@LavaAccessPolicyStore.userId
                var policy = loadPolicy(rootId)
                if (policy == null) {
                    val ownerKeyPair = DeviceKeyPair.generate()
                    val ownerKey = ownerKeyPair.encryptionPublicKeyBytes
                    val ownerKeyHex = ownerKey.toHexString()
                    userKeyToId.update { it + (ownerKeyHex to localUserId) }
                    userIdToKey.update { it + (localUserId to ownerKeyHex) }
                    policy =
                        RootAccessPolicy.create(
                            replicaId = peerId,
                            rootId = rootId,
                            ownerId = ownerKey,
                        )
                }

                if (userId == localUserId || userId == this@LavaAccessPolicyStore.userId) {
                    val idToKeySnapshot = userIdToKey.load()
                    val keyHex =
                        idToKeySnapshot[localUserId]
                            ?: idToKeySnapshot[this@LavaAccessPolicyStore.userId]
                    if (keyHex != null && role != AccessRole.Owner) {
                        policy.updateMemberRole(
                            replicaId = peerId,
                            memberKeyHex = keyHex,
                            newRole = role,
                        )
                    }
                } else {
                    val existingKeyHex = userIdToKey.load()[userId]
                    if (
                        existingKeyHex != null && policy.members.entries.containsKey(existingKeyHex)
                    ) {
                        policy.updateMemberRole(
                            replicaId = peerId,
                            memberKeyHex = existingKeyHex,
                            newRole = role,
                        )
                    } else {
                        val deviceKeyPair = DeviceKeyPair.generate()
                        val dummyMemberKey = deviceKeyPair.encryptionPublicKeyBytes
                        val keyHex = dummyMemberKey.toHexString()
                        userKeyToId.update { it + (keyHex to userId) }
                        userIdToKey.update { it + (userId to keyHex) }

                        val contentKey =
                            keyManagementService.getOrCreateRootContentKey(
                                rootId.value,
                                policy.activeEpoch,
                            )
                        policy.addMember(
                            replicaId = peerId,
                            memberEncryptionPublicKey = dummyMemberKey,
                            role = role,
                            rootContentKey = contentKey,
                        )
                    }
                }

                savePolicy(rootId, policy)
                val (flow, _) = getOrCreatePolicyFlow(rootId)
                updatePolicyFlow(rootId, flow, policy)
                _accessPolicyEvents.emit(AccessPolicyEvent.PolicyMutated(rootId, policy))
            }
        }

    override suspend fun revokeAccess(rootId: RootId, userId: String): KeyRatchetState? =
        withContext(dispatcher) {
            mutationMutex.withLock {
                val policy = loadPolicy(rootId) ?: return@withLock null
                val targetKeyHex =
                    userIdToKey.load()[userId]
                        ?: policy.memberKeys.firstOrNull { it == userId }
                        ?: policy.memberKeys.firstOrNull()
                        ?: return@withLock null

                val nextEpoch = policy.activeEpoch + 1
                val newContentKey =
                    keyManagementService.generateAndStoreRootContentKey(rootId.value, nextEpoch)
                val result =
                    policy.revokeMemberWithRatchet(
                        replicaId = peerId,
                        memberKeyHex = targetKeyHex,
                        newRootContentKey = newContentKey,
                    )
                savePolicy(rootId, policy)

                val (flow, _) = getOrCreatePolicyFlow(rootId)
                updatePolicyFlow(rootId, flow, policy)

                _accessPolicyEvents.emit(
                    AccessPolicyEvent.EpochRotated(
                        rootId = rootId,
                        previousEpoch = result.previousEpoch,
                        newEpoch = result.newEpoch,
                        newRootContentKey = newContentKey,
                    ),
                )
                _accessPolicyEvents.emit(AccessPolicyEvent.PolicyMutated(rootId, policy))

                val keyToIdSnapshot = userKeyToId.load()
                val remainingMembers =
                    policy.members.entries
                        .filter { it.value.revokedAt == null }
                        .map { keyToIdSnapshot[it.key] ?: it.key }
                KeyRatchetState(
                    newEpoch = result.newEpoch,
                    previousEpoch = result.previousEpoch,
                    revokedUserId = userId,
                    encapsulatedMembers = remainingMembers,
                )
            }
        }

    override suspend fun mergeRemotePolicy(rootId: RootId, remoteBytes: ByteArray): Boolean =
        withContext(dispatcher) {
            mutationMutex.withLock {
                val remotePolicy =
                    runCatching { RootAccessPolicy.deserialize(remoteBytes) }.getOrNull()
                        ?: return@withLock false
                val existing = loadPolicy(rootId)
                val changed =
                    if (existing != null) {
                        existing.merge(
                            remoteMembers = remotePolicy.members,
                            remoteEpoch = remotePolicy.activeEpoch,
                            remoteKeyDistribution = remotePolicy.keyDistribution,
                        )
                    } else {
                        savePolicy(rootId, remotePolicy)
                        val (flow, _) = getOrCreatePolicyFlow(rootId)
                        updatePolicyFlow(rootId, flow, remotePolicy)
                        _accessPolicyEvents.emit(
                            AccessPolicyEvent.PolicyMutated(rootId, remotePolicy),
                        )
                        return@withLock true
                    }
                if (changed) {
                    savePolicy(rootId, existing)
                    val (flow, _) = getOrCreatePolicyFlow(rootId)
                    updatePolicyFlow(rootId, flow, existing)
                    _accessPolicyEvents.emit(AccessPolicyEvent.PolicyMutated(rootId, existing))
                }
                changed
            }
        }

    override suspend fun compactPolicy(rootId: RootId, maxLamport: Long): Boolean =
        withContext(dispatcher) {
            mutationMutex.withLock {
                val policy = loadPolicy(rootId) ?: return@withLock false
                val policyCompacted = policy.compact(maxLamport)
                if (policyCompacted) {
                    savePolicy(rootId, policy)
                    _accessPolicyEvents.emit(AccessPolicyEvent.PolicyMutated(rootId, policy))
                }
                policyCompacted
            }
        }

    override suspend fun canWrite(rootId: RootId, authorPublicKeyHex: String): Boolean =
        withContext(dispatcher) {
            val policy = loadPolicy(rootId) ?: return@withContext true
            val idToKeySnapshot = userIdToKey.load()
            val targetKeyHex = idToKeySnapshot[authorPublicKeyHex] ?: authorPublicKeyHex
            val result = policy.verifyCommitAuthorized(authorPublicKeyHex = targetKeyHex)
            result is CommitAuthorizationResult.Authorized ||
                idToKeySnapshot.containsKey(authorPublicKeyHex) ||
                authorPublicKeyHex == this@LavaAccessPolicyStore.userId
        }

    override suspend fun verifyCommitAuthorized(
        rootId: RootId,
        authorPublicKeyHex: String,
    ): CommitAuthorizationResult =
        withContext(dispatcher) {
            val policy =
                loadPolicy(rootId) ?: return@withContext CommitAuthorizationResult.Authorized
            val idToKeySnapshot = userIdToKey.load()
            val targetKeyHex = idToKeySnapshot[authorPublicKeyHex] ?: authorPublicKeyHex
            policy.verifyCommitAuthorized(authorPublicKeyHex = targetKeyHex)
        }

    override suspend fun getRootInviteUri(rootId: RootId, wsEndpoint: String): String? =
        withContext(dispatcher) {
            val manifestBytes = store.read(DurableStoreKeys.rootManifest(rootId.value))
            val rootName =
                manifestBytes?.let {
                    runCatching {
                        json.decodeFromString(RootManifest.serializer(), it.decodeToString()).name
                    }
                        .getOrNull()
                } ?: rootId.value

            val policy = loadPolicy(rootId)
            val epoch = policy?.activeEpoch ?: 1L
            val contentKey = keyManagementService.getOrCreateRootContentKey(rootId.value, epoch)
            val roomKey = LavaRendezvous.deriveSharedRootRoomKey(rootId, contentKey, epoch)
            inviteService.formatRootInviteUri(
                rootId = rootId,
                rootName = rootName,
                roomKey = roomKey,
                wsEndpoint = wsEndpoint,
            )
        }

    private fun ByteArray.toHexString(): String {
        return joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }
}
