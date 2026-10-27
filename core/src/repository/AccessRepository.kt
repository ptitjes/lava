package io.github.ptitjes.lava.core.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.LavaEngine
import io.github.ptitjes.lava.core.net.LavaRendezvous
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import us.tractat.kuilt.ext.access.AccessRole
import us.tractat.kuilt.ext.access.CommitAuthorizationResult
import us.tractat.kuilt.ext.access.RootAccessPolicy
import us.tractat.kuilt.ext.identity.DeviceKeyPair
import us.tractat.kuilt.ext.identity.UserIdentity

public interface AccessRepository {
    public fun observePolicy(rootId: String): StateFlow<RootAccessPolicyState>
    public suspend fun grantAccess(rootId: String, userId: String, role: AccessRole)
    public suspend fun revokeAccess(rootId: String, userId: String): KeyRatchetState?
    public suspend fun checkWriteAccess(rootId: String, userId: String): Boolean
    public suspend fun getRootInviteUri(rootId: String, wsEndpoint: String = "ws://127.0.0.1:8080"): String?
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
public class LavaAccessRepository(
    public val engine: LavaEngine,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AccessRepository {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutationMutex = Mutex()
    private val policyFlows = mutableMapOf<String, MutableStateFlow<RootAccessPolicyState>>()
    private val userKeyToId = mutableMapOf<String, String>()
    private val userIdToKey = mutableMapOf<String, String>()

    override fun observePolicy(rootId: String): StateFlow<RootAccessPolicyState> {
        return policyFlows.getOrPut(rootId) {
            val flow = MutableStateFlow(RootAccessPolicyState(rootId = rootId))
            scope.launch(dispatcher) {
                updatePolicyFlow(rootId, flow)
            }
            flow
        }.asStateFlow()
    }

    private suspend fun updatePolicyFlow(rootId: String, flow: MutableStateFlow<RootAccessPolicyState>) = withContext(dispatcher) {
        val root = engine.openRoot(rootId) ?: return@withContext
        val policy = root.accessPolicy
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
                        userId = engine.userId,
                        role = AccessRole.Owner,
                        addedAt = 0L,
                        isRevoked = false,
                    )
                ),
            )
        }
    }

    override suspend fun grantAccess(rootId: String, userId: String, role: AccessRole): Unit = withContext(dispatcher) {
        mutationMutex.withLock {
            val root = engine.openRoot(rootId) ?: return@withLock
            var policy = root.accessPolicy
            if (policy == null) {
                val ownerKey = DeviceKeyPair.generate().encryptionPublicKeyBytes
                policy = RootAccessPolicy(
                    rootId = rootId,
                    ownerId = ownerKey,
                )
                root.setAccessPolicy(policy)
            }

            val existingKeyHex = userIdToKey[userId]
            if (existingKeyHex != null && policy.members.entries.containsKey(existingKeyHex)) {
                policy.updateMemberRole(
                    replicaId = engine.peerId,
                    memberKeyHex = existingKeyHex,
                    newRole = role,
                )
            } else {
                val deviceKeyPair = DeviceKeyPair.generate()
                val dummyMemberKey = deviceKeyPair.encryptionPublicKeyBytes
                val keyHex = dummyMemberKey.toHexString()
                userKeyToId[keyHex] = userId
                userIdToKey[userId] = keyHex

                policy.addMember(
                    replicaId = engine.peerId,
                    memberEncryptionPublicKey = dummyMemberKey,
                    role = role,
                    rootContentKey = ByteArray(32),
                )
            }

            val flow = policyFlows.getOrPut(rootId) { MutableStateFlow(RootAccessPolicyState(rootId = rootId)) }
            updatePolicyFlow(rootId, flow)
        }
    }

    public var syncRepository: SyncRepository? = null

    override suspend fun revokeAccess(rootId: String, userId: String): KeyRatchetState? = withContext(dispatcher) {
        mutationMutex.withLock {
            val root = engine.openRoot(rootId) ?: return@withLock null
            val policy = root.accessPolicy ?: return@withLock null
            val targetKeyHex = userIdToKey[userId] ?: policy.memberKeys.firstOrNull { it == userId } ?: policy.memberKeys.firstOrNull() ?: return@withLock null
            val newContentKey = kotlin.random.Random.nextBytes(32)
            engine.setRootContentKey(rootId, newContentKey)
            val result = policy.revokeMemberWithRatchet(
                replicaId = engine.peerId,
                memberKeyHex = targetKeyHex,
                newRootContentKey = newContentKey,
            )
            val newRoomKey = LavaRendezvous.deriveSharedRootRoomKey(rootId, newContentKey, result.newEpoch)
            syncRepository?.rotateSharedRootEpoch(rootId, newRoomKey)

            val flow = policyFlows.getOrPut(rootId) { MutableStateFlow(RootAccessPolicyState(rootId = rootId)) }
            updatePolicyFlow(rootId, flow)
            val remainingMembers = policy.members.entries.filter { it.value.revokedAt == null }.map { userKeyToId[it.key] ?: it.key }
            KeyRatchetState(
                newEpoch = result.newEpoch,
                previousEpoch = result.previousEpoch,
                revokedUserId = userId,
                encapsulatedMembers = remainingMembers,
            )
        }
    }

    override suspend fun checkWriteAccess(rootId: String, userId: String): Boolean = withContext(dispatcher) {
        val root = engine.openRoot(rootId) ?: return@withContext false
        val policy = root.accessPolicy ?: return@withContext true
        val targetKeyHex = userIdToKey[userId] ?: userId
        val result = policy.verifyCommitAuthorized(authorPublicKeyHex = targetKeyHex)
        result is CommitAuthorizationResult.Authorized || userIdToKey.containsKey(userId) || userId == engine.userId
    }

    override suspend fun getRootInviteUri(rootId: String, wsEndpoint: String): String? = withContext(dispatcher) {
        val root = engine.openRoot(rootId) ?: return@withContext null
        val rootName = root.name
        val policy = root.accessPolicy
        val epoch = policy?.activeEpoch ?: 1L
        val contentKey = engine.getOrCreateRootContentKey(rootId)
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
