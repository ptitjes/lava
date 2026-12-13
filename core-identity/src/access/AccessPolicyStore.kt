@file:Suppress("TooManyFunctions", "LongMethod")

package io.github.ptitjes.lava.core.access

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.SHA256
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.di.CoreConfig
import io.github.ptitjes.lava.core.foundation.di.CoreLifecycle
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.foundation.storage.TypedStoreKey
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.foundation.storage.write
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.DeviceCertificate
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.SignedDeviceRevocation
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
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
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.seal.SealPrivateKey
import us.tractat.kuilt.store.DurableStore

@Serializable
private data class RootManifestSummary(
    val name: String? = null,
)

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

    public suspend fun getAccessPolicy(rootId: RootId): RootAccessPolicy?

    public suspend fun setAccessPolicy(rootId: RootId, policy: RootAccessPolicy)

    public suspend fun grantAccess(rootId: RootId, userId: String, role: AccessRole)

    public suspend fun revokeAccess(rootId: RootId, userId: String): KeyRatchetState?

    public suspend fun mergeRemotePolicy(rootId: RootId, remoteBytes: ByteArray): Boolean

    public suspend fun compactPolicy(rootId: RootId, maxLamport: Long): Boolean

    public suspend fun canWrite(rootId: RootId, authorPublicKeyHex: String): Boolean

    public suspend fun verifyCommitAuthorized(
        rootId: RootId,
        authorPublicKeyHex: String,
    ): CommitAuthorizationResult

    public suspend fun selfPublishDeviceCertificate(
        rootId: RootId,
        certificate: DeviceCertificate,
    ): Boolean

    public suspend fun selfPublishDeviceRevocation(
        rootId: RootId,
        revocation: SignedDeviceRevocation,
    ): Boolean

    public suspend fun getRootInviteUri(
        rootId: RootId,
        wsEndpoint: String = "ws://127.0.0.1:8080",
    ): String?
}

public fun AccessPolicyStore(
    store: DurableStore,
    keyManagementService: KeyManagementService,
    inviteService: InviteService,
    identityStore: IdentityStore,
    contactStore: ContactStore? = null,
    peerId: ReplicaId = ReplicaId("peer-default"),
    userId: String = peerId.value,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    lifecycle: CoreLifecycle = CoreLifecycle(),
): AccessPolicyStore =
    LavaAccessPolicyStore(
        store = store,
        keyManagementService = keyManagementService,
        inviteService = inviteService,
        identityStore = identityStore,
        contactStore = contactStore,
        peerId = peerId,
        userId = userId,
        dispatcher = dispatcher,
        lifecycle = lifecycle,
    )

@OptIn(ExperimentalAtomicApi::class)
@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<AccessPolicyStore>())
public class LavaAccessPolicyStore(
    private val store: DurableStore,
    private val keyManagementService: KeyManagementService,
    private val inviteService: InviteService,
    private val identityStore: IdentityStore,
    private val contactStore: ContactStore? = null,
    private val peerId: ReplicaId = ReplicaId("peer-default"),
    private val userId: String = peerId.value,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    lifecycle: CoreLifecycle = CoreLifecycle(),
) : AccessPolicyStore {

    init {
        lifecycle.registerCloseable { close() }
    }

    @Inject
    public constructor(
        store: DurableStore,
        keyManagementService: KeyManagementService,
        inviteService: InviteService,
        identityStore: IdentityStore,
        contactStore: ContactStore? = null,
        peerId: ReplicaId,
        config: CoreConfig,
        dispatcher: CoroutineDispatcher,
        lifecycle: CoreLifecycle = CoreLifecycle(),
    ) : this(
        store = store,
        keyManagementService = keyManagementService,
        inviteService = inviteService,
        identityStore = identityStore,
        contactStore = contactStore,
        peerId = peerId,
        userId = peerId.value,
        dispatcher = dispatcher,
        lifecycle = lifecycle,
    )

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
        scope.cancel()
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
        val localUserId = identityStore.identityState.value?.userId ?: this.userId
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
                                userId = localUserId,
                                role = AccessRole.Owner,
                                addedAt = 0L,
                                isRevoked = false,
                            ),
                        ),
                )
            }
        flow.update { nextState }
    }

    private fun memberMappingsKey(rootId: RootId): TypedStoreKey<Map<String, String>> =
        TypedStoreKey("roots/${rootId.value}/members.json", mapSerializer)

    private suspend fun ensureMemberMappingsLoaded(rootId: RootId) {
        val mappings = store.read(memberMappingsKey(rootId)) ?: return
        var currentK2I = userKeyToId.load()
        var currentI2K = userIdToKey.load()
        val newK2I = currentK2I.toMutableMap()
        val newI2K = currentI2K.toMutableMap()
        for ((key, id) in mappings) {
            newK2I[key] = id
            newI2K[id] = key
        }
        userKeyToId.store(newK2I)
        userIdToKey.store(newI2K)
    }

    private suspend fun saveMemberMappings(rootId: RootId) {
        val k2i = userKeyToId.load()
        store.write(memberMappingsKey(rootId), k2i)
    }

    private suspend fun loadPolicy(rootId: RootId): RootAccessPolicy? {
        loadedPolicies.load()[rootId]?.let {
            return it
        }
        ensureMemberMappingsLoaded(rootId)
        val bytes = store.read(DurableStoreKeys.rootPolicy(rootId)) ?: return null
        val policy = runCatching { RootAccessPolicy.deserialize(bytes) }.getOrNull() ?: return null
        loadedPolicies.update { it + (rootId to policy) }
        return policy
    }

    private suspend fun savePolicy(rootId: RootId, policy: RootAccessPolicy) {
        loadedPolicies.update { it + (rootId to policy) }
        val bytes = RootAccessPolicy.serialize(policy)
        store.write(DurableStoreKeys.rootPolicy(rootId), bytes)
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
        scope
            .async {
                mutationMutex.withLock {
                    savePolicy(rootId, policy)
                    val (flow, _) = getOrCreatePolicyFlow(rootId)
                    updatePolicyFlow(rootId, flow, policy)
                    _accessPolicyEvents.emit(AccessPolicyEvent.PolicyMutated(rootId, policy))
                }
            }
            .await()

    override suspend fun grantAccess(rootId: RootId, userId: String, role: AccessRole): Unit =
        scope
            .async {
                mutationMutex.withLock {
                    val localUserId =
                        identityStore.identityState.value?.userId
                            ?: this@LavaAccessPolicyStore.userId
                    var policy = loadPolicy(rootId)
                    if (policy == null) {
                        val ownerKeyPair = SealPrivateKey.generate()
                        val ownerKey = ownerKeyPair.publicKey.encoded()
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
                        val contact = contactStore?.getContact(userId)
                        if (contact != null) {
                            val masterHex = contact.masterPublicKeyHex
                            val certs = contact.activeDeviceCertificates
                            val encKey =
                                contact.encryptionPublicKeyHex
                                    .takeIf { it.isNotBlank() }
                                    ?.let {
                                        runCatching { it.hexToByteArray() }.getOrNull()
                                    }
                            userKeyToId.update { it + (masterHex to userId) }
                            userIdToKey.update { it + (userId to masterHex) }
                            val contentKey =
                                keyManagementService.getOrCreateRootContentKey(
                                    rootId = rootId,
                                    epoch = policy.activeEpoch,
                                )
                            policy.addMemberWithCertificates(
                                replicaId = peerId,
                                memberMasterPublicKeyHex = masterHex,
                                deviceCertificates = certs,
                                role = role,
                                rootContentKey = contentKey,
                                fallbackEncryptionPublicKey = encKey,
                            )
                        } else {
                            val existingKeyHex = userIdToKey.load()[userId]
                            if (
                                existingKeyHex != null &&
                                    policy.members.entries.containsKey(existingKeyHex)
                            ) {
                                policy.updateMemberRole(
                                    replicaId = peerId,
                                    memberKeyHex = existingKeyHex,
                                    newRole = role,
                                )
                            } else {
                                val sealKey = SealPrivateKey.generate()
                                val dummyMemberKey = sealKey.publicKey.encoded()
                                val memberHex = dummyMemberKey.toHexString()
                                userKeyToId.update { it + (memberHex to userId) }
                                userIdToKey.update { it + (userId to memberHex) }
                                val contentKey =
                                    keyManagementService.getOrCreateRootContentKey(
                                        rootId = rootId,
                                        epoch = policy.activeEpoch,
                                    )
                                policy.addMember(
                                    replicaId = peerId,
                                    memberEncryptionPublicKey = dummyMemberKey,
                                    role = role,
                                    rootContentKey = contentKey,
                                )
                            }
                        }
                    }

                    savePolicy(rootId, policy)
                    val (flow, _) = getOrCreatePolicyFlow(rootId)
                    updatePolicyFlow(rootId, flow, policy)
                    _accessPolicyEvents.emit(AccessPolicyEvent.PolicyMutated(rootId, policy))
                }
            }
            .await()

    override suspend fun selfPublishDeviceCertificate(
        rootId: RootId,
        certificate: DeviceCertificate,
    ): Boolean =
        scope
            .async {
                mutationMutex.withLock {
                    val policy = loadPolicy(rootId) ?: return@withLock false
                    val published = policy.publishDeviceCertificate(certificate)
                    if (published) {
                        savePolicy(rootId, policy)
                        val (flow, _) = getOrCreatePolicyFlow(rootId)
                        updatePolicyFlow(rootId, flow, policy)
                        _accessPolicyEvents.emit(AccessPolicyEvent.PolicyMutated(rootId, policy))
                    }
                    published
                }
            }
            .await()

    override suspend fun selfPublishDeviceRevocation(
        rootId: RootId,
        revocation: SignedDeviceRevocation,
    ): Boolean =
        scope
            .async {
                mutationMutex.withLock {
                    val policy = loadPolicy(rootId) ?: return@withLock false
                    val published = policy.publishDeviceRevocation(revocation)
                    if (published) {
                        savePolicy(rootId, policy)
                        val (flow, _) = getOrCreatePolicyFlow(rootId)
                        updatePolicyFlow(rootId, flow, policy)
                        _accessPolicyEvents.emit(AccessPolicyEvent.PolicyMutated(rootId, policy))
                    }
                    published
                }
            }
            .await()

    override suspend fun revokeAccess(rootId: RootId, userId: String): KeyRatchetState? =
        scope
            .async {
                mutationMutex.withLock {
                    val policy = loadPolicy(rootId) ?: return@withLock null
                    ensureMemberMappingsLoaded(rootId)

                    val targetKeyHex = userIdToKey.load()[userId] ?: userId
                    val memberKey =
                        policy.members.entries.keys.firstOrNull { k ->
                            k == targetKeyHex ||
                                userKeyToId.load()[k] == userId ||
                                k.startsWith(userId)
                        } ?: return@withLock null

                    val newContentKey = RootAccessPolicy.generateRootContentKey()
                    val result =
                        policy.revokeMemberWithRatchet(
                            replicaId = peerId,
                            memberKeyHex = memberKey,
                            newRootContentKey = newContentKey,
                        )

                    keyManagementService.storeRootContentKey(
                        rootId = rootId,
                        epoch = result.newEpoch,
                        key = newContentKey,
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
            .await()

    override suspend fun mergeRemotePolicy(rootId: RootId, remoteBytes: ByteArray): Boolean =
        scope
            .async {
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
                                remoteEpochKeyStore = remotePolicy.epochKeyStore,
                                remoteDeviceCertificates = remotePolicy.deviceCertificates,
                                remoteDeviceRevocations = remotePolicy.deviceRevocations,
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
            .await()

    override suspend fun compactPolicy(rootId: RootId, maxLamport: Long): Boolean =
        scope
            .async {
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
            .await()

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
            val manifest = runCatching {
                store.read(
                    TypedStoreKey(
                        "roots/${rootId.value}/manifest.json",
                        RootManifestSummary.serializer(),
                    ),
                )
            }
                .getOrNull()
            val rootName = manifest?.name ?: rootId.value

            val policy = loadPolicy(rootId)
            val epoch = policy?.activeEpoch ?: 1L
            val contentKey = keyManagementService.getOrCreateRootContentKey(rootId, epoch)
            val roomKey = deriveSharedRootRoomKey(rootId, contentKey, epoch)
            inviteService.formatRootInviteUri(
                rootId = rootId,
                rootName = rootName,
                roomKey = roomKey,
                wsEndpoint = wsEndpoint,
            )
        }

    private suspend fun deriveSharedRootRoomKey(
        rootId: RootId,
        contentKey: ByteArray,
        keyEpoch: Long,
    ): String {
        require(rootId.value.isNotBlank()) { "rootId must not be blank" }
        require(contentKey.isNotEmpty()) { "contentKey must not be empty" }
        val input =
            "lava:root:${rootId.value}:epoch:$keyEpoch:key:${contentKey.toHexString()}"
                .encodeToByteArray()
        val hash = CryptographyProvider.Default.get(SHA256).hasher().hash(input)
        return hash.toHexString()
    }

    private fun ByteArray.toHexString(): String {
        return joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }
}
