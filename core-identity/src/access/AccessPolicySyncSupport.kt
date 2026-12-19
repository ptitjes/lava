package io.github.ptitjes.lava.core.access

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.SHA256
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.identity.DeviceSealAnnouncement
import io.github.ptitjes.lava.core.identity.IdentityStore
import kotlin.time.Clock
import us.tractat.kuilt.identity.GrantSubject
import us.tractat.kuilt.identity.IdentityInternalApi
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.PersonaGraph
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.identity.PersonaStatement
import us.tractat.kuilt.identity.RevocationList

internal fun buildPolicyState(
    rootId: RootId,
    policy: RootAccessPolicy?,
    fallbackUserId: String,
): RootAccessPolicyState {
    if (policy == null) {
        return RootAccessPolicyState(
            rootId = rootId,
            epoch = 0L,
            members =
                listOf(
                    MemberPolicyState(
                        userId = fallbackUserId,
                        role = AccessRole.Owner,
                        addedAt = 0L,
                        isRevoked = false,
                    ),
                ),
        )
    }
    val members =
        policy.members.entries.map { entry ->
            MemberPolicyState(
                userId = entry.key,
                role = entry.value.role,
                addedAt = entry.value.addedAt,
                isRevoked = entry.value.revokedAt != null,
            )
        }
    return RootAccessPolicyState(
        rootId = rootId,
        epoch = policy.activeEpoch,
        members = members,
        delegations = policy.delegations.values.map { it.toState() },
    )
}

internal suspend fun prepareRemotePolicySync(
    identityStore: IdentityStore,
    remotePolicy: RootAccessPolicy,
    now: Long,
    resolveGraph: suspend (String) -> PersonaGraph?,
): Pair<Map<String, PersonaGraph>, Map<String, DeviceSealAnnouncement>> {
    val personaCache = identityStore.getPersonaCache()
    val (issuerStatementsById, agentGraphsById) =
        preseedDelegationStatements(personaCache, remotePolicy.delegations, now)
    hearPublishedRevocations(personaCache, remotePolicy, issuerStatementsById, now, resolveGraph)

    val personaGraphs = mutableMapOf<String, PersonaGraph>()
    val verifiedAnnouncements = mutableMapOf<String, DeviceSealAnnouncement>()
    for ((didKey, announcement) in remotePolicy.deviceSealAnnouncements) {
        val pId = announcement.payload.personaId
        val active = remotePolicy.isActiveMember(pId) || remotePolicy.isActiveDelegatedAgent(pId)
        if (!active) continue
        val graph = resolveGraph(pId) ?: agentGraphsById[pId]
        if (graph != null) personaGraphs[pId] = graph
        if (announcement.verify(graph = graph, cache = personaCache)) {
            verifiedAnnouncements[didKey] = announcement
        }
    }
    return personaGraphs to verifiedAnnouncements
}

@OptIn(IdentityInternalApi::class)
private suspend fun preseedDelegationStatements(
    personaCache: PersonaCache,
    delegations: Map<String, AgentDelegationRecord>,
    now: Long,
): Pair<Map<String, List<PersonaStatement>>, Map<String, PersonaGraph>> {
    val issuerStatementsById = mutableMapOf<String, List<PersonaStatement>>()
    val agentGraphsById = mutableMapOf<String, PersonaGraph>()
    for (record in delegations.values) {
        val issuerPId = PersonaId.parse(record.issuerPersonaId)
        val issuerStatements = decodePersonaStatements(record.issuerStatementsWireHex)
        if (issuerPId != null && issuerStatements.isNotEmpty()) {
            issuerStatementsById[record.issuerPersonaId] = issuerStatements
            if (personaCache.graph(issuerPId) == null && record.notAfterMillis > now) {
                personaCache.recordDelegationFrom(issuerPId, record.notAfterMillis, now)
            }
            personaCache.merge(issuerPId, issuerStatements, presenterAdmitted = false, now = now)
        }
        val agentPId = PersonaId.parse(record.agentPersonaId)
        val agentStatements = decodePersonaStatements(record.agentStatementsWireHex)
        if (agentPId != null && agentStatements.isNotEmpty()) {
            personaCache.merge(agentPId, agentStatements, presenterAdmitted = false, now = now)
            buildPersonaGraphFromWires(record.agentStatementsWireHex, agentPId)?.let {
                agentGraphsById[record.agentPersonaId] = it
            }
        }
    }
    return issuerStatementsById to agentGraphsById
}

@OptIn(IdentityInternalApi::class)
private suspend fun hearPublishedRevocations(
    personaCache: PersonaCache,
    remotePolicy: RootAccessPolicy,
    issuerStatementsById: Map<String, List<PersonaStatement>>,
    now: Long,
    resolveGraph: suspend (String) -> PersonaGraph?,
) {
    for ((issuerId, pubHex) in remotePolicy.publishedRevocations) {
        val pubBytes = runCatching { pubHex.hexToByteArray() }.getOrNull() ?: continue
        val issuerPId = PersonaId.parse(issuerId) ?: continue
        val statements =
            issuerStatementsById[issuerId] ?: resolveGraph(issuerId)?.statements ?: emptyList()
        if (personaCache.graph(issuerPId) == null && statements.isNotEmpty()) {
            val maxNotAfter =
                remotePolicy.delegations.values
                    .filter { it.issuerPersonaId == issuerId }
                    .maxOfOrNull { it.notAfterMillis }
            if (maxNotAfter != null) {
                personaCache.recordDelegationFrom(issuerPId, maxNotAfter, now)
            }
            personaCache.merge(issuerPId, statements, presenterAdmitted = false, now = now)
        }
        personaCache.hear(revocations = pubBytes, carrier = null, personStatements = statements)
    }
}

internal suspend fun recordRevokedPersonasInList(
    revocationList: RevocationList?,
    policy: RootAccessPolicy,
) {
    val list = revocationList ?: return
    val revokedMemberIds =
        policy.members.entries
            .filter { it.value.revokedAt != null }
            .mapNotNull { PersonaId.parse(it.key) }
    val revokedAgentIds =
        policy.delegations.values
            .filter { record ->
                record.revokedAt != null ||
                    !policy.isActiveMember(record.issuerPersonaId) ||
                    isVoidedByPublishedRevocation(record, policy.publishedRevocations)
            }
            .filter {
                !policy.isActiveMember(it.agentPersonaId) &&
                    !policy.isActiveDelegatedAgent(it.agentPersonaId)
            }
            .mapNotNull { PersonaId.parse(it.agentPersonaId) }

    val cutoff = Clock.System.now().toEpochMilliseconds() + 1L
    for (revokedPersonaId in (revokedMemberIds + revokedAgentIds).distinct()) {
        val subject = GrantSubject.Persona(revokedPersonaId)
        if (list.notBefore(subject) == null) {
            list.revoke(subject, cutoff)
        }
    }
}

internal suspend fun deriveSharedRootRoomKey(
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
