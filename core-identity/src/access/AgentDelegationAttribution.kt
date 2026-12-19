package io.github.ptitjes.lava.core.access

import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.identity.IdentityStore
import kotlin.time.Clock
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.identity.DelegatedScope
import us.tractat.kuilt.identity.Delegation
import us.tractat.kuilt.identity.DelegationTrust
import us.tractat.kuilt.identity.DelegationVerdict
import us.tractat.kuilt.identity.GrantPresenter
import us.tractat.kuilt.identity.GrantSubject
import us.tractat.kuilt.identity.IdentityInternalApi
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.PersonaGraph
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.identity.StoredPersona

@OptIn(IdentityInternalApi::class)
internal suspend fun maybePublishLongLivedRevocations(
    identityStore: IdentityStore,
    activePersona: StoredPersona,
    policy: RootAccessPolicy,
    delegation: Delegation,
    now: Long,
) {
    if (!isLongLivedDelegationLifetime(delegation.issuedAt, delegation.notAfter)) return
    val personaStore = identityStore.getPersonaStore()
    val personaCache = identityStore.getPersonaCache()
    val published =
        personaStore.publishRevocations(person = activePersona.id, by = activePersona.key)
    val issuerGraph = personaStore.graph(activePersona.id)
    if (issuerGraph != null) {
        if (personaCache.graph(activePersona.id) == null) {
            personaCache.merge(
                persona = activePersona.id,
                statements = issuerGraph.statements,
                presenterAdmitted = true,
                now = now,
            )
        }
        personaCache.hear(
            revocations = published.wire,
            carrier = GrantPresenter.PersonaKey(activePersona.key.id, activePersona.id),
            personStatements = issuerGraph.statements,
        )
    }
    policy.publishedRevocations =
        mergePublishedRevocations(
            policy.publishedRevocations,
            mapOf(activePersona.id.value to published.wire.toHexString()),
        )
}

internal fun resolveVerifiedDelegationRecord(
    rootId: RootId,
    members: LWWMap<String, MemberPolicy>,
    delegations: Map<String, AgentDelegationRecord>,
    publishedRevocations: Map<String, String>,
    personaId: String,
    requiredLevel: DelegatedScopeLevel,
    nowMillis: Long,
): VerifiedDelegationAttribution? {
    if (isActiveDirectMember(members, personaId)) return null
    return delegations.values.firstNotNullOfOrNull { record ->
        evaluateCandidateAttributionRecord(
            rootId = rootId,
            members = members,
            publishedRevocations = publishedRevocations,
            record = record,
            personaId = personaId,
            requiredLevel = requiredLevel,
            nowMillis = nowMillis,
        )
    }
}

internal suspend fun executeVerifyCommitAuthorized(
    policy: RootAccessPolicy?,
    rootId: RootId,
    authorPersonaId: String,
    identityStore: IdentityStore,
    revocationList: RevocationList?,
    resolveGraph: suspend (String) -> PersonaGraph?,
): CommitAuthorizationResult {
    if (policy == null) return CommitAuthorizationResult.Authorized
    val structural = policy.verifyCommitAuthorized(authorPersonaId = authorPersonaId)
    if (structural !is CommitAuthorizationResult.Authorized) return structural
    if (policy.isActiveMember(authorPersonaId)) return structural
    val verified =
        executeResolveVerifiedDelegation(
            policy = policy,
            rootId = rootId,
            personaId = authorPersonaId,
            requiredLevel = DelegatedScopeLevel.EDIT,
            identityStore = identityStore,
            revocationList = revocationList,
            resolveGraph = resolveGraph,
        )
    return if (verified != null) {
        CommitAuthorizationResult.Authorized
    } else {
        CommitAuthorizationResult.Rejected(RejectionReason.NotMember)
    }
}

@OptIn(IdentityInternalApi::class)
internal suspend fun executeResolveVerifiedDelegation(
    policy: RootAccessPolicy?,
    rootId: RootId,
    personaId: String,
    requiredLevel: DelegatedScopeLevel,
    identityStore: IdentityStore,
    revocationList: RevocationList?,
    resolveGraph: suspend (String) -> PersonaGraph?,
): VerifiedDelegationAttribution? {
    if (policy == null) return null
    return verifyDelegationAttributionCryptographically(
        rootId = rootId,
        members = policy.members,
        delegations = policy.delegations,
        publishedRevocations = policy.publishedRevocations,
        personaId = personaId,
        requiredLevel = requiredLevel,
        nowMillis = Clock.System.now().toEpochMilliseconds(),
        personaCache = identityStore.getPersonaCache(),
        revocationList = revocationList,
        resolveGraph = resolveGraph,
    )
}

private fun isActiveDirectMember(
    members: LWWMap<String, MemberPolicy>,
    personaId: String,
): Boolean {
    val directMember = members[personaId]
    return directMember != null && directMember.revokedAt == null
}

private fun decodeMatchingActiveDelegation(
    members: LWWMap<String, MemberPolicy>,
    publishedRevocations: Map<String, String>,
    record: AgentDelegationRecord,
    personaId: String,
): Pair<MemberPolicy, Delegation>? {
    if (record.agentPersonaId != personaId || record.revokedAt != null) return null
    if (record.delegationWireHex.isEmpty()) return null
    val issuerPolicy = members[record.issuerPersonaId] ?: return null
    if (issuerPolicy.revokedAt != null) return null
    if (isVoidedByPublishedRevocation(record, publishedRevocations)) return null
    val decoded =
        runCatching { Delegation.decode(record.delegationWireHex.hexToByteArray()) }.getOrNull()
            ?: return null
    val matches =
        decoded.issuer.persona.value == record.issuerPersonaId &&
            decoded.subject.persona.value == record.agentPersonaId
    return if (matches) issuerPolicy to decoded else null
}

private fun resolveEffectiveScopeLevel(
    rootId: RootId,
    issuerRole: AccessRole,
    decoded: Delegation,
    requiredLevel: DelegatedScopeLevel,
): DelegatedScopeLevel? {
    val parsedLevel = LavaDelegatedScopes.parseLevel(rootId, decoded.scopes) ?: return null
    val effectiveLevel =
        if (issuerRole == AccessRole.Viewer) DelegatedScopeLevel.READ else parsedLevel
    return if (
        requiredLevel == DelegatedScopeLevel.EDIT && effectiveLevel != DelegatedScopeLevel.EDIT
    ) {
        null
    } else {
        effectiveLevel
    }
}

private fun evaluateCandidateAttributionRecord(
    rootId: RootId,
    members: LWWMap<String, MemberPolicy>,
    publishedRevocations: Map<String, String>,
    record: AgentDelegationRecord,
    personaId: String,
    requiredLevel: DelegatedScopeLevel,
    nowMillis: Long,
): VerifiedDelegationAttribution? {
    val (issuerPolicy, decoded) =
        decodeMatchingActiveDelegation(members, publishedRevocations, record, personaId)
            ?: return null
    if (!isWithinDelegationWindow(decoded, record, nowMillis)) return null
    val effectiveLevel =
        resolveEffectiveScopeLevel(rootId, issuerPolicy.role, decoded, requiredLevel) ?: return null
    return VerifiedDelegationAttribution(
        agentPersonaId = record.agentPersonaId,
        issuerPersonaId = record.issuerPersonaId,
        delegationId = record.delegationId,
        scopeLevel = effectiveLevel,
        issuedAtMillis = decoded.issuedAt,
        notAfterMillis = decoded.notAfter,
    )
}

@OptIn(IdentityInternalApi::class)
private suspend fun verifyDelegationAttributionCryptographically(
    rootId: RootId,
    members: LWWMap<String, MemberPolicy>,
    delegations: Map<String, AgentDelegationRecord>,
    publishedRevocations: Map<String, String>,
    personaId: String,
    requiredLevel: DelegatedScopeLevel,
    nowMillis: Long,
    personaCache: PersonaCache,
    revocationList: RevocationList?,
    resolveGraph: suspend (String) -> PersonaGraph?,
): VerifiedDelegationAttribution? {
    if (isActiveDirectMember(members, personaId)) return null
    val agentPersona = PersonaId.parse(personaId) ?: return null
    val agentNotBefore = revocationList?.notBefore(GrantSubject.Persona(agentPersona))
    val trust = DelegationTrust(personaCache)
    val requiredScopes = LavaDelegatedScopes.scopesFor(rootId, requiredLevel)

    for (record in delegations.values) {
        val verified =
            verifySingleDelegationRecord(
                rootId = rootId,
                members = members,
                publishedRevocations = publishedRevocations,
                record = record,
                agentPersona = agentPersona,
                agentNotBefore = agentNotBefore,
                requiredLevel = requiredLevel,
                requiredScopes = requiredScopes,
                nowMillis = nowMillis,
                trust = trust,
                revocationList = revocationList,
                resolveGraph = resolveGraph,
            )
        if (verified != null) return verified
    }
    return null
}

@OptIn(IdentityInternalApi::class)
private suspend fun verifySingleDelegationRecord(
    rootId: RootId,
    members: LWWMap<String, MemberPolicy>,
    publishedRevocations: Map<String, String>,
    record: AgentDelegationRecord,
    agentPersona: PersonaId,
    agentNotBefore: Long?,
    requiredLevel: DelegatedScopeLevel,
    requiredScopes: Set<DelegatedScope>,
    nowMillis: Long,
    trust: DelegationTrust,
    revocationList: RevocationList?,
    resolveGraph: suspend (String) -> PersonaGraph?,
): VerifiedDelegationAttribution? {
    val (issuerPolicy, decoded) =
        decodeMatchingActiveDelegation(members, publishedRevocations, record, agentPersona.value)
            ?: return null
    if (isRevokedInList(decoded, agentNotBefore, revocationList)) return null
    val effectiveLevel =
        resolveEffectiveScopeLevel(rootId, issuerPolicy.role, decoded, requiredLevel) ?: return null
    val issuerStatements =
        decodePersonaStatements(record.issuerStatementsWireHex).ifEmpty {
            resolveGraph(record.issuerPersonaId)?.statements.orEmpty()
        }
    val agentGraph =
        resolveGraph(record.agentPersonaId)
            ?: buildPersonaGraphFromWires(record.agentStatementsWireHex, agentPersona)
    val agentKey = agentGraph?.validKeys?.keys?.firstOrNull() ?: return null
    val agentStatements =
        decodePersonaStatements(record.agentStatementsWireHex).ifEmpty { agentGraph.statements }
    val verdict =
        trust.verify(
            delegation = decoded,
            presenter = GrantPresenter.PersonaKey(agentKey, agentPersona),
            personStatements = issuerStatements,
            agentStatements = agentStatements,
            scopes = requiredScopes,
            now = nowMillis,
        )
    if (verdict !is DelegationVerdict.Valid && verdict !is DelegationVerdict.Unrevocable) {
        return null
    }
    return VerifiedDelegationAttribution(
        agentPersonaId = record.agentPersonaId,
        issuerPersonaId = record.issuerPersonaId,
        delegationId = record.delegationId,
        scopeLevel = effectiveLevel,
        issuedAtMillis = decoded.issuedAt,
        notAfterMillis = decoded.notAfter,
    )
}

private fun isRevokedInList(
    decoded: Delegation,
    agentNotBefore: Long?,
    revocationList: RevocationList?,
): Boolean {
    if (agentNotBefore != null && decoded.issuedAt < agentNotBefore) return true
    val issuerNotBefore = revocationList?.notBefore(GrantSubject.Persona(decoded.issuer.persona))
    return issuerNotBefore != null && decoded.issuedAt < issuerNotBefore
}
