package io.github.ptitjes.lava.core.sync

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.SHA256
import io.github.ptitjes.lava.core.access.AccessPolicyStore
import io.github.ptitjes.lava.core.access.LavaDelegatedScopes
import io.github.ptitjes.lava.core.access.isLongLivedDelegationLifetime
import io.github.ptitjes.lava.core.foundation.LavaCbor
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.identity.IdentityStore
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.identity.Delegation
import us.tractat.kuilt.identity.DelegationTrust
import us.tractat.kuilt.identity.DelegationVerdict
import us.tractat.kuilt.identity.Grant
import us.tractat.kuilt.identity.GrantPresenter
import us.tractat.kuilt.identity.HearOutcome
import us.tractat.kuilt.identity.IdentityInternalApi
import us.tractat.kuilt.identity.Inception
import us.tractat.kuilt.identity.KeyScheme
import us.tractat.kuilt.identity.PersonaGraph
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.identity.PersonaStatement
import us.tractat.kuilt.identity.PublishedRevocations
import us.tractat.kuilt.identity.merge
import us.tractat.kuilt.session.Member

/**
 * Tag `0x03` wire frame carrying a human issuer's signed Kuilt [PublishedRevocations] and
 * accompanying [PersonaStatement]s over a Shared Root Sync Room.
 */
@Serializable
internal data class PublishedRevocationsMessage(
    public val revocationsWire: ByteArray,
    public val personStatements: List<ByteArray> = emptyList(),
    public val wantsPeerRevocations: Boolean = false,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PublishedRevocationsMessage) return false
        if (!revocationsWire.contentEquals(other.revocationsWire)) return false
        if (wantsPeerRevocations != other.wantsPeerRevocations) return false
        if (personStatements.size != other.personStatements.size) return false
        return personStatements.indices.all { i ->
            personStatements[i].contentEquals(other.personStatements[i])
        }
    }

    override fun hashCode(): Int {
        var result = revocationsWire.contentHashCode()
        result = 31 * result + wantsPeerRevocations.hashCode()
        for (blob in personStatements) {
            result = 31 * result + blob.contentHashCode()
        }
        return result
    }
}

/**
 * Gossips the local human persona's signed Kuilt [PublishedRevocations] over a Shared Root Sync
 * Room (`MuxSeam` tag `0x03`, covering LAN/Mesh and Hub links via `CompositeLoom`) and feeds
 * incoming revocations into [us.tractat.kuilt.identity.PersonaCache.hear] with a proven
 * [GrantPresenter.PersonaKey] carrier derived from the room's admitted [Member].
 */
@OptIn(ExperimentalSerializationApi::class, IdentityInternalApi::class)
internal class PublishedRevocationsReplicator(
    private val seam: Seam,
    private val rootId: RootId,
    private val identityStore: IdentityStore,
    private val accessPolicyStore: AccessPolicyStore,
    private val memberLookup: (PeerId) -> Member?,
    scope: CoroutineScope,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val rosterFlow: Flow<Collection<Member>>? = null,
    private val onRevocationsUpdated: (suspend () -> Unit)? = null,
) : AutoCloseable {

    private val replicatorJob = SupervisorJob(scope.coroutineContext[Job])
    private val replicatorScope = scope + replicatorJob + dispatcher
    private val mutex = Mutex()
    private val hasher = CryptographyProvider.Default.get(SHA256).hasher()

    private val peerKnownDigests = mutableMapOf<PeerId, String>()
    private val peersReceivedFrom = mutableSetOf<PeerId>()
    private val pendingRosterMessages = mutableMapOf<PeerId, PublishedRevocationsMessage>()
    private var lastKnownPeers: Set<PeerId> = emptySet()
    private var cachedStateKey: String? = null
    private var cachedMessage: PublishedRevocationsMessage? = null
    private var cachedPayloadDigest: String? = null

    init {
        replicatorScope.launch(start = CoroutineStart.UNDISPATCHED) {
            seam.incoming.collect { swatch ->
                runSuspendCatching {
                    val sender = swatch.sender ?: return@collect
                    val msg =
                        LavaCbor.decodeFromByteArray(
                            PublishedRevocationsMessage.serializer(),
                            swatch.toByteArray(),
                        )
                    handleIncoming(sender, msg)
                }
            }
        }

        replicatorScope.launch(start = CoroutineStart.UNDISPATCHED) {
            seam.peers.collect { peers ->
                val remotePeers = peers.filter { it != seam.selfId }.toSet()
                mutex.withLock {
                    val removed = lastKnownPeers - remotePeers
                    for (left in removed) {
                        peerKnownDigests.remove(left)
                        peersReceivedFrom.remove(left)
                        pendingRosterMessages.remove(left)
                    }
                    lastKnownPeers = remotePeers
                }
                drainPendingRosterMessages()
                syncWithPeers()
            }
        }

        if (rosterFlow != null) {
            replicatorScope.launch(start = CoroutineStart.UNDISPATCHED) {
                rosterFlow.collect {
                    drainPendingRosterMessages()
                }
            }
        }

        replicatorScope.launch(start = CoroutineStart.UNDISPATCHED) {
            accessPolicyStore.accessPolicyEvents.collect { event ->
                if (event.rootId == rootId) {
                    syncWithPeers()
                }
            }
        }

        replicatorScope.launch(start = CoroutineStart.UNDISPATCHED) {
            identityStore.personaGraph.collect { graph ->
                if (graph != null) {
                    syncWithPeers()
                }
            }
        }
    }

    public suspend fun syncNow() {
        drainPendingRosterMessages()
        syncWithPeers()
    }

    private suspend fun drainPendingRosterMessages() {
        val ready = mutex.withLock {
            val list = mutableListOf<Pair<PeerId, PublishedRevocationsMessage>>()
            val it = pendingRosterMessages.entries.iterator()
            while (it.hasNext()) {
                val (peer, msg) = it.next()
                if (memberLookup(peer) != null) {
                    list.add(peer to msg)
                    it.remove()
                }
            }
            list
        }
        for ((peer, msg) in ready) {
            runSuspendCatching { handleIncoming(peer, msg) }
        }
    }

    private suspend fun handleIncoming(sender: PeerId, message: PublishedRevocationsMessage) {
        if (message.revocationsWire.size > PublishedRevocations.MAX_BYTES) return
        val read = PublishedRevocations.decode(message.revocationsWire) ?: return
        val issuerPersona = read.issuer.persona
        val statements =
            message.personStatements.mapNotNull { wire ->
                runCatching { PersonaStatement.decode(wire) }.getOrNull()
            }
        val senderMember = memberLookup(sender)
        if (senderMember == null) {
            mutex.withLock { pendingRosterMessages[sender] = message }
            return
        }
        val provenCarrier =
            senderMember.persona
                ?.takeIf { it == issuerPersona }
                ?.let { persona -> GrantPresenter.PersonaKey(senderMember.key, persona) }

        val personaCache = identityStore.getPersonaCache()
        val now = clock()
        if (provenCarrier != null && statements.isNotEmpty()) {
            runSuspendCatching {
                personaCache.merge(
                    persona = issuerPersona,
                    statements = statements,
                    presenterAdmitted = true,
                    now = now,
                )
            }
        } else if (personaCache.graph(issuerPersona) == null && statements.isNotEmpty()) {
            pinIssuerIfDelegated(issuerPersona, statements, read, now)
        }

        val hearOutcome = runSuspendCatching {
            personaCache.hear(
                revocations = message.revocationsWire,
                carrier = provenCarrier,
                personStatements = statements,
            )
        }
            .getOrNull()
        mutex.withLock {
            peersReceivedFrom.add(sender)
            if (message.wantsPeerRevocations) {
                peerKnownDigests.remove(sender)
            }
        }
        if (hearOutcome is HearOutcome.Heard || hearOutcome is HearOutcome.Merged) {
            runSuspendCatching { onRevocationsUpdated?.invoke() }
        }
        if (message.wantsPeerRevocations) {
            syncWithPeers()
        }
    }

    private suspend fun pinIssuerIfDelegated(
        issuerPersona: PersonaId,
        statements: List<PersonaStatement>,
        incomingRevocations: PublishedRevocations,
        now: Long,
    ) {
        val policy =
            runSuspendCatching { accessPolicyStore.getAccessPolicy(rootId) }.getOrNull() ?: return
        if (!policy.isActiveMember(issuerPersona.value)) return
        val personaCache = identityStore.getPersonaCache()
        val trust = DelegationTrust(personaCache)

        val maxNotAfter =
            policy.delegations.values
                .mapNotNull { record ->
                    verifyPinCandidateNotAfter(
                        rootId = rootId,
                        policy = policy,
                        record = record,
                        issuerPersona = issuerPersona,
                        statements = statements,
                        incomingRevocations = incomingRevocations,
                        personaCache = personaCache,
                        trust = trust,
                        now = now,
                    )
                }
                .maxOrNull() ?: return

        if (maxNotAfter > now) {
            runSuspendCatching {
                personaCache.recordDelegationFrom(issuerPersona, maxNotAfter, now)
                personaCache.merge(
                    persona = issuerPersona,
                    statements = statements,
                    presenterAdmitted = false,
                    now = now,
                )
            }
        }
    }

    private suspend fun syncWithPeers() {
        val persona = runSuspendCatching { identityStore.getActivePersona() }.getOrNull() ?: return
        val policy = runSuspendCatching { accessPolicyStore.getAccessPolicy(rootId) }.getOrNull()
        val shouldPublish =
            policy == null ||
                policy.isActiveMember(persona.id.value) ||
                policy.delegations.values.any { it.issuerPersonaId == persona.id.value }
        if (!shouldPublish) return

        val personaStore = identityStore.getPersonaStore()
        val statements = runSuspendCatching {
            identityStore.exportLocalPersonaStatements()
        }
            .getOrNull()
            .orEmpty()
        if (statements.isEmpty()) return

        val cutoffs = personaStore.agentCutoffs(persona.id)
        val statementsDigest =
            hasher.hash(statements.fold(ByteArray(0)) { acc, bytes -> acc + bytes }).toHexString()
        val cutoffsKey =
            cutoffs.entries
                .sortedBy { it.key.value }
                .joinToString(",") { "${it.key.value}=${it.value}" }
        val stateKey = "${persona.id.value}:${persona.key.id.value}:$cutoffsKey:$statementsDigest"

        val (baseMessage, payloadDigest) = preparePayload(stateKey, persona, statements) ?: return

        val targets = mutex.withLock {
            val remotePeers = seam.peers.value.filter { it != seam.selfId }
            val selected = mutableListOf<Triple<PeerId, String?, Boolean>>()
            for (peer in remotePeers) {
                val prev = peerKnownDigests[peer]
                if (prev != payloadDigest) {
                    val wantsPeer = peer !in peersReceivedFrom
                    selected.add(Triple(peer, prev, wantsPeer))
                    peerKnownDigests[peer] = payloadDigest
                }
            }
            selected
        }

        for ((peer, prev, wantsPeer) in targets) {
            val outgoing =
                if (wantsPeer) baseMessage.copy(wantsPeerRevocations = true) else baseMessage
            val wireBytes =
                LavaCbor.encodeToByteArray(PublishedRevocationsMessage.serializer(), outgoing)
            val result = runSuspendCatching { seam.sendTo(peer, wireBytes) }
            if (result.isFailure) {
                mutex.withLock {
                    if (prev == null) {
                        peerKnownDigests.remove(peer)
                    } else {
                        peerKnownDigests[peer] = prev
                    }
                }
            }
        }
    }

    private suspend fun preparePayload(
        stateKey: String,
        persona: us.tractat.kuilt.identity.StoredPersona,
        statements: List<ByteArray>,
    ): Pair<PublishedRevocationsMessage, String>? {
        val cached = mutex.withLock {
            if (
                cachedStateKey == stateKey && cachedMessage != null && cachedPayloadDigest != null
            ) {
                cachedMessage!! to cachedPayloadDigest!!
            } else {
                null
            }
        }
        if (cached != null) return cached

        val published =
            runSuspendCatching {
                identityStore
                    .getPersonaStore()
                    .publishRevocations(person = persona.id, by = persona.key)
            }
                .getOrNull() ?: return null

        val decodedStatements = statements.mapNotNull {
            runCatching { PersonaStatement.decode(it) }.getOrNull()
        }
        val personaCache = identityStore.getPersonaCache()
        val now = clock()
        runSuspendCatching {
            if (personaCache.graph(persona.id) == null && decodedStatements.isNotEmpty()) {
                personaCache.merge(
                    persona = persona.id,
                    statements = decodedStatements,
                    presenterAdmitted = true,
                    now = now,
                )
            }
            personaCache.hear(
                revocations = published.wire,
                carrier = GrantPresenter.PersonaKey(persona.key.id, persona.id),
                personStatements = decodedStatements,
            )
        }

        val message =
            PublishedRevocationsMessage(
                revocationsWire = published.wire,
                personStatements = statements,
                wantsPeerRevocations = false,
            )
        val wireBytes =
            LavaCbor.encodeToByteArray(PublishedRevocationsMessage.serializer(), message)
        val payloadDigest = hasher.hash(wireBytes).toHexString()
        mutex.withLock {
            cachedStateKey = stateKey
            cachedMessage = message
            cachedPayloadDigest = payloadDigest
        }
        return message to payloadDigest
    }

    override fun close() {
        replicatorJob.cancel()
    }

    public companion object {
        public const val TAG_PUBLISHED_REVOCATIONS: Byte = 0x03
    }
}

@OptIn(IdentityInternalApi::class)
private suspend fun verifyPinCandidateNotAfter(
    rootId: RootId,
    policy: io.github.ptitjes.lava.core.access.RootAccessPolicy,
    record: io.github.ptitjes.lava.core.access.AgentDelegationRecord,
    issuerPersona: PersonaId,
    statements: List<PersonaStatement>,
    incomingRevocations: PublishedRevocations,
    personaCache: us.tractat.kuilt.identity.PersonaCache,
    trust: DelegationTrust,
    now: Long,
): Long? {
    val decoded =
        decodeActiveLongLivedCandidate(
            rootId,
            policy,
            record,
            issuerPersona,
            incomingRevocations,
            now,
        ) ?: return null
    val agentPId = PersonaId.parse(record.agentPersonaId) ?: return null
    val agentStatements =
        record.agentStatementsWireHex.mapNotNull { hex ->
            runCatching { PersonaStatement.decode(decodeHexString(hex)) }.getOrNull()
        }
    val agentGraph =
        personaCache.graph(agentPId) ?: buildPinAgentGraph(agentStatements, agentPId) ?: return null
    val agentKey = agentGraph.validKeys.keys.firstOrNull() ?: return null
    val verdict = runSuspendCatching {
        trust.verify(
            delegation = decoded,
            presenter = GrantPresenter.PersonaKey(agentKey, agentPId),
            personStatements = statements,
            agentStatements = agentStatements.ifEmpty { agentGraph.statements },
            scopes = setOf(LavaDelegatedScopes.readScope(rootId)),
            now = now,
        )
    }
        .getOrNull()
    return decoded.notAfter.takeIf {
        verdict is DelegationVerdict.Valid || verdict is DelegationVerdict.Unrevocable
    }
}

private fun decodeActiveLongLivedCandidate(
    rootId: RootId,
    policy: io.github.ptitjes.lava.core.access.RootAccessPolicy,
    record: io.github.ptitjes.lava.core.access.AgentDelegationRecord,
    issuerPersona: PersonaId,
    incomingRevocations: PublishedRevocations,
    now: Long,
): Delegation? {
    val eligible =
        record.issuerPersonaId == issuerPersona.value &&
            policy.isActiveDelegation(record) &&
            isLongLivedDelegationLifetime(record.issuedAtMillis, record.notAfterMillis)
    if (!eligible) return null
    val decoded =
        runCatching { Delegation.decode(decodeHexString(record.delegationWireHex)) }.getOrNull()
            ?: return null
    val validTerms =
        decoded.issuer.persona == issuerPersona &&
            decoded.subject.persona.value == record.agentPersonaId &&
            isLongLivedDelegationLifetime(decoded.issuedAt, decoded.notAfter) &&
            (decoded.notAfter == Grant.NO_EXPIRY || decoded.notAfter > now) &&
            LavaDelegatedScopes.parseLevel(rootId, decoded.scopes) != null
    if (!validTerms) return null
    val cutoff = incomingRevocations.cutoffs[decoded.subject.persona]
    return decoded.takeUnless { cutoff != null && decoded.issuedAt < cutoff }
}

@OptIn(IdentityInternalApi::class)
private suspend fun buildPinAgentGraph(
    statements: List<PersonaStatement>,
    personaId: PersonaId,
): PersonaGraph? {
    val scheme = KeyScheme.P256
    val inception =
        statements.filterIsInstance<Inception>().firstOrNull { it.persona == personaId }
            ?: return null
    val base = PersonaGraph.of(inception, scheme) ?: return null
    val rest = statements.filter { it != inception }
    return if (rest.isEmpty()) base else base.merge(rest, scheme).graph
}

private fun decodeHexString(hex: String): ByteArray {
    require(hex.length % 2 == 0) { "Hex string must have even length" }
    return ByteArray(hex.length / 2) { index ->
        hex.substring(index * 2, index * 2 + 2).toInt(16).toByte()
    }
}
