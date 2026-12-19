@file:Suppress("TooManyFunctions")

package io.github.ptitjes.lava.core.access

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
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.DeviceSealAnnouncement
import io.github.ptitjes.lava.core.identity.IdentityStore
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlin.time.Clock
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
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.Delegation
import us.tractat.kuilt.identity.GrantSubject
import us.tractat.kuilt.identity.IdentityInternalApi
import us.tractat.kuilt.identity.KeyScheme
import us.tractat.kuilt.identity.PersonaGraph
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.identity.merge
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

    public suspend fun issueAgentDelegation(
        rootId: RootId,
        agentPersonaId: String,
        scopeLevel: DelegatedScopeLevel,
        lifetimeMillis: Long = Delegation.MAX_UNHEARD_LIFETIME_MILLIS,
    ): AgentDelegationState

    public suspend fun revokeAgentDelegation(
        rootId: RootId,
        agentPersonaId: String,
    ): KeyRatchetState?

    public suspend fun mergeRemotePolicy(rootId: RootId, remoteBytes: ByteArray): Boolean

    public suspend fun compactPolicy(rootId: RootId, maxLamport: Long): Boolean

    public suspend fun canWrite(rootId: RootId, authorPublicKeyHex: String): Boolean

    public suspend fun verifyCommitAuthorized(
        rootId: RootId,
        authorPublicKeyHex: String,
    ): CommitAuthorizationResult

    public suspend fun resolveVerifiedDelegation(
        rootId: RootId,
        personaId: String,
        requiredLevel: DelegatedScopeLevel = DelegatedScopeLevel.READ,
    ): VerifiedDelegationAttribution? = null

    public suspend fun selfPublishDeviceSealAnnouncement(
        rootId: RootId,
        announcement: DeviceSealAnnouncement,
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
    revocationList: RevocationList? = null,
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
        revocationList = revocationList,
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
    private val revocationList: RevocationList? = null,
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
        contactStore: ContactStore,
        revocationList: RevocationList,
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
        revocationList = revocationList,
        peerId = peerId,
        userId = peerId.value,
        dispatcher = dispatcher,
        lifecycle = lifecycle,
    )

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutationMutex = Mutex()
    private val policyFlows =
        AtomicReference<Map<RootId, MutableStateFlow<RootAccessPolicyState>>>(emptyMap())
    private val loadedPolicies = AtomicReference<Map<RootId, RootAccessPolicy>>(emptyMap())

    private val _accessPolicyEvents = MutableSharedFlow<AccessPolicyEvent>(extraBufferCapacity = 64)
    override val accessPolicyEvents: SharedFlow<AccessPolicyEvent> =
        _accessPolicyEvents.asSharedFlow()

    override fun close() {
        scope.cancel()
    }

    private suspend fun resolveLocalPersonaId(): String =
        identityStore.getActivePersona()?.id?.value ?: identityStore.getOrCreateIdentity().userId

    private suspend fun resolvePersonaGraph(personaId: String): PersonaGraph? {
        val parsed = PersonaId.parse(personaId) ?: return null
        return identityStore.getPersonaCache().graph(parsed)
            ?: identityStore.getPersonaStore().graph(parsed)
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
        flow.update { buildPolicyState(rootId, policy, localUserId) }
    }

    private suspend fun loadPolicy(rootId: RootId): RootAccessPolicy? {
        loadedPolicies.load()[rootId]?.let {
            return it
        }
        val bytes = store.read(DurableStoreKeys.rootPolicy(rootId)) ?: return null
        val policy = runCatching { RootAccessPolicy.deserialize(bytes) }.getOrNull() ?: return null
        loadedPolicies.update { it + (rootId to policy) }
        return policy
    }

    private suspend fun savePolicy(rootId: RootId, policy: RootAccessPolicy) {
        loadedPolicies.update { it + (rootId to policy) }
        val bytes = RootAccessPolicy.serialize(policy)
        store.write(DurableStoreKeys.rootPolicy(rootId), bytes)
    }

    override fun observePolicy(rootId: RootId): StateFlow<RootAccessPolicyState> {
        val (flow, created) =
            getOrCreatePolicyFlow(rootId) {
                val cachedPolicy = loadedPolicies.load()[rootId]
                val localUserId = identityStore.identityState.value?.userId ?: this.userId
                buildPolicyState(rootId, cachedPolicy, localUserId)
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

    @OptIn(IdentityInternalApi::class)
    override suspend fun grantAccess(rootId: RootId, userId: String, role: AccessRole): Unit =
        scope
            .async {
                mutationMutex.withLock {
                    val localPersonaId = resolveLocalPersonaId()
                    val policy =
                        loadPolicy(rootId)
                            ?: createInitialPolicyWithLocalAnnouncement(
                                rootId = rootId,
                                localPersonaId = localPersonaId,
                                createKeyIfMissing = role == AccessRole.Owner,
                            )

                    if (userId == localPersonaId || userId == this@LavaAccessPolicyStore.userId) {
                        grantLocalMemberAccess(rootId, policy, localPersonaId, userId, role)
                    } else {
                        grantRemoteMemberAccess(rootId, policy, userId, role)
                    }

                    savePolicy(rootId, policy)
                    val (flow, _) = getOrCreatePolicyFlow(rootId)
                    updatePolicyFlow(rootId, flow, policy)
                    _accessPolicyEvents.emit(AccessPolicyEvent.PolicyMutated(rootId, policy))
                }
            }
            .await()

    private suspend fun createInitialPolicyWithLocalAnnouncement(
        rootId: RootId,
        localPersonaId: String,
        createKeyIfMissing: Boolean,
    ): RootAccessPolicy {
        val policy =
            RootAccessPolicy.create(
                replicaId = peerId,
                rootId = rootId,
                ownerId = localPersonaId,
            )
        sealLocalAnnouncementIfPresent(
            rootId = rootId,
            policy = policy,
            localPersonaId = localPersonaId,
            createKeyIfMissing = createKeyIfMissing,
        )
        return policy
    }

    private suspend fun grantLocalMemberAccess(
        rootId: RootId,
        policy: RootAccessPolicy,
        localPersonaId: String,
        userId: String,
        role: AccessRole,
    ) {
        val targetId = if (policy.isMember(userId)) userId else localPersonaId
        if (policy.isMember(targetId) && role != AccessRole.Owner) {
            policy.updateMemberRole(
                replicaId = peerId,
                memberPersonaId = targetId,
                newRole = role,
            )
        }
        sealLocalAnnouncementIfPresent(
            rootId = rootId,
            policy = policy,
            localPersonaId = localPersonaId,
            createKeyIfMissing = role == AccessRole.Owner,
        )
    }

    private suspend fun sealLocalAnnouncementIfPresent(
        rootId: RootId,
        policy: RootAccessPolicy,
        localPersonaId: String,
        createKeyIfMissing: Boolean,
    ) {
        val localAnnouncement =
            runSuspendCatching { identityStore.getDeviceSealAnnouncement() }.getOrNull() ?: return
        if (policy.deviceSealAnnouncements.containsKey(localAnnouncement.payload.deviceDidKey)) {
            return
        }
        val localGraph = resolvePersonaGraph(localPersonaId)
        if (
            policy.publishDeviceSealAnnouncement(
                announcement = localAnnouncement,
                personaGraph = localGraph,
            )
        ) {
            val contentKey =
                if (createKeyIfMissing) {
                    keyManagementService.getOrCreateRootContentKey(
                        rootId = rootId,
                        epoch = policy.activeEpoch,
                    )
                } else {
                    keyManagementService.getRootContentKey(
                        rootId = rootId,
                        epoch = policy.activeEpoch,
                    )
                }
            if (contentKey != null) {
                policy.sealMissingKeyBoxesForActiveDevices(
                    rootContentKey = contentKey,
                    personaCache = identityStore.getPersonaCache(),
                    personaGraphs = localGraph?.let { mapOf(localPersonaId to it) } ?: emptyMap(),
                )
            }
        }
    }

    @OptIn(IdentityInternalApi::class)
    private suspend fun grantRemoteMemberAccess(
        rootId: RootId,
        policy: RootAccessPolicy,
        userId: String,
        role: AccessRole,
    ) {
        val contact = contactStore?.getContact(userId)
        if (contact != null) {
            val personaCache = identityStore.getPersonaCache()
            require(contact.verify(personaCache)) {
                "Invalid or tampered ContactCard for ${contact.personaId}"
            }
            val parsedId = contact.parsedPersonaId
            if (parsedId != null && personaCache.graph(parsedId) == null) {
                contact.toInception()?.let { inception ->
                    personaCache.merge(
                        persona = parsedId,
                        statements = listOf(inception),
                        presenterAdmitted = true,
                        now = Clock.System.now().toEpochMilliseconds(),
                    )
                }
            }
            val contentKey =
                keyManagementService.getOrCreateRootContentKey(
                    rootId = rootId,
                    epoch = policy.activeEpoch,
                )
            val graph =
                resolvePersonaGraph(userId)
                    ?: contact.toInception()?.let { PersonaGraph.of(it, KeyScheme.P256) }
            policy.addMember(
                replicaId = peerId,
                memberPersonaId = contact.personaId,
                role = role,
                rootContentKey = contentKey,
                announcements = contact.activeDeviceSealAnnouncements,
                personaGraph = graph,
                personaCache = personaCache,
            )
        } else if (policy.isMember(userId)) {
            policy.updateMemberRole(
                replicaId = peerId,
                memberPersonaId = userId,
                newRole = role,
            )
        } else {
            policy.addMember(
                replicaId = peerId,
                memberPersonaId = userId,
                role = role,
                rootContentKey = ByteArray(0),
                announcements = emptyList(),
            )
        }
    }

    override suspend fun selfPublishDeviceSealAnnouncement(
        rootId: RootId,
        announcement: DeviceSealAnnouncement,
    ): Boolean =
        scope
            .async {
                mutationMutex.withLock {
                    val policy = loadPolicy(rootId) ?: return@withLock false
                    val graph = resolvePersonaGraph(announcement.payload.personaId)
                    val personaCache = identityStore.getPersonaCache()
                    val published =
                        policy.publishDeviceSealAnnouncement(
                            announcement = announcement,
                            personaGraph = graph,
                            personaCache = personaCache,
                        )
                    if (published) {
                        val contentKey =
                            keyManagementService.getRootContentKey(rootId, policy.activeEpoch)
                        if (contentKey != null) {
                            policy.sealMissingKeyBoxesForActiveDevices(
                                rootContentKey = contentKey,
                                personaCache = personaCache,
                                personaGraphs =
                                    graph?.let { mapOf(announcement.payload.personaId to it) }
                                        ?: emptyMap(),
                            )
                        }
                        savePolicy(rootId, policy)
                        val (flow, _) = getOrCreatePolicyFlow(rootId)
                        updatePolicyFlow(rootId, flow, policy)
                        _accessPolicyEvents.emit(AccessPolicyEvent.PolicyMutated(rootId, policy))
                    }
                    published
                }
            }
            .await()

    override suspend fun issueAgentDelegation(
        rootId: RootId,
        agentPersonaId: String,
        scopeLevel: DelegatedScopeLevel,
        lifetimeMillis: Long,
    ): AgentDelegationState =
        scope
            .async {
                mutationMutex.withLock {
                    val policy =
                        loadPolicy(rootId)
                            ?: throw IllegalStateException(
                                "Access policy not found for root ${rootId.value}",
                            )
                    val state =
                        executeIssueAgentDelegation(
                            identityStore = identityStore,
                            contactStore = contactStore,
                            keyManagementService = keyManagementService,
                            policy = policy,
                            localPersonaId = resolveLocalPersonaId(),
                            rootId = rootId,
                            agentPersonaId = agentPersonaId,
                            scopeLevel = scopeLevel,
                            lifetimeMillis = lifetimeMillis,
                            resolveGraph = ::resolvePersonaGraph,
                        )
                    saveAndNotifyPolicy(rootId, policy)
                    state
                }
            }
            .await()

    override suspend fun revokeAgentDelegation(
        rootId: RootId,
        agentPersonaId: String,
    ): KeyRatchetState? =
        scope
            .async {
                mutationMutex.withLock {
                    val policy = loadPolicy(rootId) ?: return@withLock null
                    val result =
                        executeRevokeAgentDelegation(
                            identityStore = identityStore,
                            revocationList = revocationList,
                            keyManagementService = keyManagementService,
                            policy = policy,
                            localPersonaId = resolveLocalPersonaId(),
                            rootId = rootId,
                            agentPersonaId = agentPersonaId,
                            resolveGraph = ::resolvePersonaGraph,
                        ) ?: return@withLock null
                    saveAndNotifyPolicy(rootId, policy)
                    _accessPolicyEvents.emit(
                        AccessPolicyEvent.EpochRotated(
                            rootId = rootId,
                            previousEpoch = result.previousEpoch,
                            newEpoch = result.newEpoch,
                            newRootContentKey = result.newRootContentKey,
                        ),
                    )
                    KeyRatchetState(
                        newEpoch = result.newEpoch,
                        previousEpoch = result.previousEpoch,
                        revokedUserId = result.revokedMember,
                        encapsulatedMembers =
                            (policy.activeMemberIds + policy.activeDelegatedAgentIds).toList(),
                    )
                }
            }
            .await()

    override suspend fun revokeAccess(rootId: RootId, userId: String): KeyRatchetState? =
        scope
            .async {
                mutationMutex.withLock {
                    val policy = loadPolicy(rootId) ?: return@withLock null
                    val memberId =
                        policy.members.entries.keys.firstOrNull { k ->
                            k == userId || k.startsWith(userId)
                        } ?: return@withLock null

                    val personaGraphs =
                        collectRemainingGraphs(
                            policy = policy,
                            excludedMemberId = memberId,
                            resolveGraph = ::resolvePersonaGraph,
                        )
                    val newContentKey = RootAccessPolicy.generateRootContentKey()
                    val result =
                        policy.revokeMemberWithRatchet(
                            replicaId = peerId,
                            memberPersonaId = memberId,
                            newRootContentKey = newContentKey,
                            personaCache = identityStore.getPersonaCache(),
                            personaGraphs = personaGraphs,
                        )

                    PersonaId.parse(memberId)?.let { revokedPersonaId ->
                        revocationList?.revoke(
                            GrantSubject.Persona(revokedPersonaId),
                            Clock.System.now().toEpochMilliseconds() + 1L,
                        )
                    }

                    keyManagementService.storeRootContentKey(rootId, result.newEpoch, newContentKey)
                    saveAndNotifyPolicy(rootId, policy)
                    _accessPolicyEvents.emit(
                        AccessPolicyEvent.EpochRotated(
                            rootId = rootId,
                            previousEpoch = result.previousEpoch,
                            newEpoch = result.newEpoch,
                            newRootContentKey = newContentKey,
                        ),
                    )
                    KeyRatchetState(
                        newEpoch = result.newEpoch,
                        previousEpoch = result.previousEpoch,
                        revokedUserId = memberId,
                        encapsulatedMembers =
                            policy.members.entries
                                .filter { it.value.revokedAt == null }
                                .keys
                                .toList(),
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
                    if (existing != null && remotePolicy.ownerId != existing.ownerId) {
                        return@withLock false
                    }

                    val now = Clock.System.now().toEpochMilliseconds()
                    val (personaGraphs, verifiedAnnouncements) =
                        prepareRemotePolicySync(
                            identityStore = identityStore,
                            remotePolicy = remotePolicy,
                            now = now,
                            resolveGraph = ::resolvePersonaGraph,
                        )

                    val targetPolicy: RootAccessPolicy
                    val changed: Boolean
                    if (existing != null) {
                        changed =
                            existing.merge(
                                remoteMembers = remotePolicy.members,
                                remoteEpoch = remotePolicy.activeEpoch,
                                remoteKeyDistribution = remotePolicy.keyDistribution,
                                remoteEpochKeyStore = remotePolicy.epochKeyStore,
                                remoteDeviceSealAnnouncements = verifiedAnnouncements,
                                remoteDelegations = remotePolicy.delegations,
                                remotePublishedRevocations = remotePolicy.publishedRevocations,
                            )
                        targetPolicy = existing
                    } else {
                        targetPolicy =
                            remotePolicy.copy(deviceSealAnnouncements = verifiedAnnouncements)
                        changed = true
                    }

                    val currentEpochKey =
                        keyManagementService.getRootContentKey(rootId, targetPolicy.activeEpoch)
                    val newlySealed =
                        if (currentEpochKey != null) {
                            targetPolicy.sealMissingKeyBoxesForActiveDevices(
                                rootContentKey = currentEpochKey,
                                personaCache = identityStore.getPersonaCache(),
                                personaGraphs = personaGraphs,
                            )
                        } else {
                            emptyList()
                        }

                    if (changed || newlySealed.isNotEmpty()) {
                        saveAndNotifyPolicy(rootId, targetPolicy)
                    }
                    recordRevokedPersonasInList(revocationList, targetPolicy)
                    changed || newlySealed.isNotEmpty()
                }
            }
            .await()

    private suspend fun saveAndNotifyPolicy(rootId: RootId, policy: RootAccessPolicy) {
        savePolicy(rootId, policy)
        val (flow, _) = getOrCreatePolicyFlow(rootId)
        updatePolicyFlow(rootId, flow, policy)
        _accessPolicyEvents.emit(AccessPolicyEvent.PolicyMutated(rootId, policy))
    }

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
        verifyCommitAuthorized(rootId, authorPublicKeyHex) is CommitAuthorizationResult.Authorized

    override suspend fun verifyCommitAuthorized(
        rootId: RootId,
        authorPublicKeyHex: String,
    ): CommitAuthorizationResult =
        withContext(dispatcher) {
            executeVerifyCommitAuthorized(
                policy = loadPolicy(rootId),
                rootId = rootId,
                authorPersonaId = authorPublicKeyHex,
                identityStore = identityStore,
                revocationList = revocationList,
                resolveGraph = ::resolvePersonaGraph,
            )
        }

    override suspend fun resolveVerifiedDelegation(
        rootId: RootId,
        personaId: String,
        requiredLevel: DelegatedScopeLevel,
    ): VerifiedDelegationAttribution? =
        withContext(dispatcher) {
            executeResolveVerifiedDelegation(
                policy = loadPolicy(rootId),
                rootId = rootId,
                personaId = personaId,
                requiredLevel = requiredLevel,
                identityStore = identityStore,
                revocationList = revocationList,
                resolveGraph = ::resolvePersonaGraph,
            )
        }

    override suspend fun getRootInviteUri(rootId: RootId, wsEndpoint: String): String? =
        withContext(dispatcher) {
            val manifest = runSuspendCatching {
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
}
