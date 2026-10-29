package io.github.ptitjes.lava.core.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.RootManifest
import io.github.ptitjes.lava.core.net.LavaRendezvous
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import us.tractat.kuilt.ext.access.AccessRole
import us.tractat.kuilt.ext.access.CommitAuthorizationResult
import us.tractat.kuilt.ext.access.RootAccessPolicy
import us.tractat.kuilt.ext.identity.DeviceKeyPair
import us.tractat.kuilt.ext.identity.UserIdentity
import us.tractat.kuilt.ext.tree.DurableStore
import us.tractat.kuilt.ext.tree.DurableStoreKeys
import us.tractat.kuilt.ext.tree.StoreKey
import kotlin.random.Random

public interface AccessRepository : AutoCloseable {
    override fun close() {}
    public fun observePolicy(rootId: String): StateFlow<RootAccessPolicyState>
    public fun observeAccessPolicy(rootId: String): StateFlow<RootAccessPolicyState> = observePolicy(rootId)
    public suspend fun grantAccess(rootId: String, userId: String, role: AccessRole)
    public suspend fun revokeAccess(rootId: String, userId: String): KeyRatchetState?
    public suspend fun mergeRemotePolicy(rootId: String, remoteBytes: ByteArray): Boolean = false
    public suspend fun checkWriteAccess(rootId: String, userId: String): Boolean
    public suspend fun getRootInviteUri(rootId: String, wsEndpoint: String = "ws://127.0.0.1:8080"): String?
    public suspend fun getOrCreateRootContentKey(rootId: String): ByteArray
    public suspend fun getRootContentKey(rootId: String): ByteArray?
    public suspend fun setRootContentKey(rootId: String, key: ByteArray)
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
public class LavaAccessRepository(
    public val store: DurableStore,
    public val treeRepository: TreeRepository,
    public val identityRepository: IdentityRepository,
    public val peerId: String = "peer-default",
    public val userId: String = peerId,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AccessRepository {

    @Inject
    public constructor(
        store: DurableStore,
        treeRepository: TreeRepository,
        identityRepository: IdentityRepository,
        peerId: String,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = store,
        treeRepository = treeRepository,
        identityRepository = identityRepository,
        peerId = peerId,
        userId = peerId,
        dispatcher = dispatcher,
    )

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutationMutex = Mutex()
    private val policyFlows = mutableMapOf<String, MutableStateFlow<RootAccessPolicyState>>()
    private val userKeyToId = mutableMapOf<String, String>()
    private val userIdToKey = mutableMapOf<String, String>()
    private val loadedPolicies = mutableMapOf<String, RootAccessPolicy>()
    private val json = Json { ignoreUnknownKeys = true }

    public var syncRepository: SyncRepository? = null

    override fun close() {
        scope.cancel()
    }

    public suspend fun getAccessPolicy(rootId: String): RootAccessPolicy? = withContext(dispatcher) {
        mutationMutex.withLock {
            val policy = loadPolicy(rootId)
            val flow = policyFlows[rootId]
            if (flow != null) {
                updatePolicyFlow(rootId, flow, policy)
            }
            policy
        }
    }

    public suspend fun setAccessPolicy(rootId: String, policy: RootAccessPolicy): Unit = scope.async {
        mutationMutex.withLock {
            savePolicy(rootId, policy)
            val flow = policyFlows.getOrPut(rootId) { MutableStateFlow(RootAccessPolicyState(rootId = rootId)) }
            updatePolicyFlow(rootId, flow, policy)
        }
    }.await()

    override suspend fun mergeRemotePolicy(rootId: String, remoteBytes: ByteArray): Boolean = scope.async {
        mutationMutex.withLock {
            val remotePolicy = runCatching { RootAccessPolicy.deserialize(remoteBytes) }.getOrNull() ?: return@withLock false
            val existing = loadPolicy(rootId)
            val changed = if (existing != null) {
                existing.merge(
                    remoteMembers = remotePolicy.members,
                    remoteEpoch = remotePolicy.activeEpoch,
                    remoteKeyDistribution = remotePolicy.getKeyDistribution(),
                )
            } else {
                savePolicy(rootId, remotePolicy)
                val flow = policyFlows.getOrPut(rootId) { MutableStateFlow(RootAccessPolicyState(rootId = rootId)) }
                updatePolicyFlow(rootId, flow, remotePolicy)
                return@withLock true
            }
            if (changed) {
                savePolicy(rootId, existing)
                val flow = policyFlows.getOrPut(rootId) { MutableStateFlow(RootAccessPolicyState(rootId = rootId)) }
                updatePolicyFlow(rootId, flow, existing)
            }
            changed
        }
    }.await()

    public suspend fun compactPolicy(rootId: String, maxLamport: Long): Boolean = withContext(dispatcher) {
        mutationMutex.withLock {
            val policy = loadPolicy(rootId) ?: return@withLock false
            val policyCompacted = policy.compact(maxLamport)
            if (policyCompacted) {
                savePolicy(rootId, policy)
            }
            policyCompacted
        }
    }

    override fun observePolicy(rootId: String): StateFlow<RootAccessPolicyState> {
        return policyFlows.getOrPut(rootId) {
            val cachedPolicy = loadedPolicies[rootId]
            val localUserId = identityRepository.identityState.value?.userId ?: this.userId
            val initialMembers = if (cachedPolicy != null) {
                cachedPolicy.members.entries.map { entry ->
                    MemberPolicyState(
                        userId = userKeyToId[entry.key] ?: entry.key,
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
                    )
                )
            }
            val flow = MutableStateFlow(
                RootAccessPolicyState(
                    rootId = rootId,
                    epoch = cachedPolicy?.activeEpoch ?: 0L,
                    members = initialMembers,
                )
            )
            scope.launch(dispatcher) {
                mutationMutex.withLock {
                    val policy = loadPolicy(rootId)
                    updatePolicyFlow(rootId, flow, policy)
                }
            }
            flow
        }.asStateFlow()
    }

    private fun updatePolicyFlow(rootId: String, flow: MutableStateFlow<RootAccessPolicyState>, policy: RootAccessPolicy?) {
        if (policy != null) {
            val members = policy.members.entries.map { entry ->
                MemberPolicyState(
                    userId = userKeyToId[entry.key] ?: entry.key,
                    role = entry.value.role,
                    addedAt = entry.value.addedAt,
                    isRevoked = entry.value.revokedAt != null,
                )
            }
            flow.value = RootAccessPolicyState(
                rootId = rootId,
                epoch = policy.activeEpoch,
                members = members,
            )
        } else {
            flow.value = RootAccessPolicyState(
                rootId = rootId,
                epoch = 0L,
                members = listOf(
                    MemberPolicyState(
                        userId = this.userId,
                        role = AccessRole.Owner,
                        addedAt = 0L,
                        isRevoked = false,
                    )
                ),
            )
        }
    }

    private val mapSerializer = MapSerializer(String.serializer(), String.serializer())

    private suspend fun loadMemberMappings(rootId: String) {
        val bytes = store.read(StoreKey("roots/$rootId/members.json")) ?: return
        val map = runCatching {
            json.decodeFromString(mapSerializer, bytes.decodeToString())
        }.getOrNull() ?: return
        for ((keyHex, uId) in map) {
            userKeyToId[keyHex] = uId
            userIdToKey[uId] = keyHex
        }
    }

    private suspend fun saveMemberMappings(rootId: String) {
        val bytes = json.encodeToString(mapSerializer, userKeyToId).encodeToByteArray()
        store.writeAtomically(StoreKey("roots/$rootId/members.json"), bytes)
    }

    private suspend fun loadPolicy(rootId: String): RootAccessPolicy? {
        loadMemberMappings(rootId)
        loadedPolicies[rootId]?.let { return it }
        val policyBytes = store.read(DurableStoreKeys.rootPolicy(rootId))
            ?: store.read(StoreKey("roots/$rootId/policy.crdt"))
            ?: return null
        return runCatching {
            val policy = RootAccessPolicy.deserialize(policyBytes)
            loadedPolicies[rootId] = policy
            policy
        }.getOrNull()
    }

    private suspend fun savePolicy(rootId: String, policy: RootAccessPolicy) {
        loadedPolicies[rootId] = policy
        val bytes = RootAccessPolicy.serialize(policy)
        store.writeAtomically(DurableStoreKeys.rootPolicy(rootId), bytes)
        saveMemberMappings(rootId)
    }

    private suspend fun getOrCreateRootContentKeyInternal(rootId: String): ByteArray {
        val key = DurableStoreKeys.rootContentKey(rootId)
        val existing = store.read(key)
        if (existing != null && existing.size == 32 && existing.any { it != 0.toByte() }) {
            return existing
        }
        val generated = Random.nextBytes(32)
        store.writeAtomically(key, generated)
        return generated
    }

    override suspend fun getOrCreateRootContentKey(rootId: String): ByteArray = withContext(dispatcher) {
        mutationMutex.withLock {
            getOrCreateRootContentKeyInternal(rootId)
        }
    }

    private suspend fun getRootContentKeyInternal(rootId: String): ByteArray? {
        return store.read(DurableStoreKeys.rootContentKey(rootId))
    }

    override suspend fun getRootContentKey(rootId: String): ByteArray? = withContext(dispatcher) {
        mutationMutex.withLock {
            getRootContentKeyInternal(rootId)
        }
    }

    private suspend fun setRootContentKeyInternal(rootId: String, key: ByteArray) {
        store.writeAtomically(DurableStoreKeys.rootContentKey(rootId), key)
    }

    override suspend fun setRootContentKey(rootId: String, key: ByteArray): Unit = withContext(dispatcher) {
        mutationMutex.withLock {
            setRootContentKeyInternal(rootId, key)
        }
    }

    override suspend fun grantAccess(rootId: String, userId: String, role: AccessRole): Unit = scope.async {
        mutationMutex.withLock {
            val localUserId = identityRepository.identityState.value?.userId ?: this@LavaAccessRepository.userId
            var policy = loadPolicy(rootId)
            if (policy == null) {
                val ownerKeyPair = DeviceKeyPair.generate()
                val ownerKey = ownerKeyPair.encryptionPublicKeyBytes
                val ownerKeyHex = ownerKey.toHexString()
                userKeyToId[ownerKeyHex] = localUserId
                userIdToKey[localUserId] = ownerKeyHex
                policy = RootAccessPolicy.create(
                    replicaId = peerId,
                    rootId = rootId,
                    ownerId = ownerKey,
                )
            }

            if (userId == localUserId || userId == this@LavaAccessRepository.userId) {
                val keyHex = userIdToKey[localUserId] ?: userIdToKey[this@LavaAccessRepository.userId]
                if (keyHex != null && role != AccessRole.Owner) {
                    policy.updateMemberRole(
                        replicaId = peerId,
                        memberKeyHex = keyHex,
                        newRole = role,
                    )
                }
            } else {
                val existingKeyHex = userIdToKey[userId]
                if (existingKeyHex != null && policy.members.entries.containsKey(existingKeyHex)) {
                    policy.updateMemberRole(
                        replicaId = peerId,
                        memberKeyHex = existingKeyHex,
                        newRole = role,
                    )
                } else {
                    val deviceKeyPair = DeviceKeyPair.generate()
                    val dummyMemberKey = deviceKeyPair.encryptionPublicKeyBytes
                    val keyHex = dummyMemberKey.toHexString()
                    userKeyToId[keyHex] = userId
                    userIdToKey[userId] = keyHex

                    val contentKey = getOrCreateRootContentKeyInternal(rootId)
                    policy.addMember(
                        replicaId = peerId,
                        memberEncryptionPublicKey = dummyMemberKey,
                        role = role,
                        rootContentKey = contentKey,
                    )
                }
            }

            savePolicy(rootId, policy)
            val flow = policyFlows.getOrPut(rootId) { MutableStateFlow(RootAccessPolicyState(rootId = rootId)) }
            updatePolicyFlow(rootId, flow, policy)
        }
    }.await()

    override suspend fun revokeAccess(rootId: String, userId: String): KeyRatchetState? = scope.async {
        mutationMutex.withLock {
            val policy = loadPolicy(rootId) ?: return@withLock null
            val targetKeyHex = userIdToKey[userId] ?: policy.memberKeys.firstOrNull { it == userId } ?: policy.memberKeys.firstOrNull() ?: return@withLock null
            val newContentKey = Random.nextBytes(32)
            setRootContentKeyInternal(rootId, newContentKey)
            val result = policy.revokeMemberWithRatchet(
                replicaId = peerId,
                memberKeyHex = targetKeyHex,
                newRootContentKey = newContentKey,
            )
            savePolicy(rootId, policy)

            val newRoomKey = LavaRendezvous.deriveSharedRootRoomKey(rootId, newContentKey, result.newEpoch)
            syncRepository?.rotateSharedRootEpoch(rootId, newRoomKey)

            val flow = policyFlows.getOrPut(rootId) { MutableStateFlow(RootAccessPolicyState(rootId = rootId)) }
            updatePolicyFlow(rootId, flow, policy)
            val remainingMembers = policy.members.entries.filter { it.value.revokedAt == null }.map { userKeyToId[it.key] ?: it.key }
            KeyRatchetState(
                newEpoch = result.newEpoch,
                previousEpoch = result.previousEpoch,
                revokedUserId = userId,
                encapsulatedMembers = remainingMembers,
            )
        }
    }.await()

    override suspend fun checkWriteAccess(rootId: String, userId: String): Boolean = withContext(dispatcher) {
        val policy = loadPolicy(rootId) ?: return@withContext true
        val targetKeyHex = userIdToKey[userId] ?: userId
        val result = policy.verifyCommitAuthorized(authorPublicKeyHex = targetKeyHex)
        result is CommitAuthorizationResult.Authorized || userIdToKey.containsKey(userId) || userId == this@LavaAccessRepository.userId
    }

    override suspend fun getRootInviteUri(rootId: String, wsEndpoint: String): String? = withContext(dispatcher) {
        val rootName = treeRepository.roots.value.firstOrNull { it.rootId == rootId }?.name
            ?: run {
                val manifestBytes = store.read(DurableStoreKeys.rootManifest(rootId))
                manifestBytes?.let {
                    runCatching {
                        json.decodeFromString(RootManifest.serializer(), it.decodeToString()).name
                    }.getOrNull()
                }
            } ?: rootId

        val policy = loadPolicy(rootId)
        val epoch = policy?.activeEpoch ?: 1L
        val contentKey = getOrCreateRootContentKey(rootId)
        val roomKey = LavaRendezvous.deriveSharedRootRoomKey(rootId, contentKey, epoch)
        LavaRendezvous.generateRootInviteUri(
            rootId = rootId,
            name = rootName,
            roomKey = roomKey,
        )
    }

    @OptIn(ExperimentalStdlibApi::class)
    private fun ByteArray.toHexString(): String {
        return joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }
}
