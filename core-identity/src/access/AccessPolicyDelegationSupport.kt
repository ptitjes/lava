package io.github.ptitjes.lava.core.access

import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.DeviceSealAnnouncement
import io.github.ptitjes.lava.core.identity.IdentityStore
import kotlin.time.Clock
import us.tractat.kuilt.identity.Delegation
import us.tractat.kuilt.identity.DelegationAnswer
import us.tractat.kuilt.identity.DelegationApprover
import us.tractat.kuilt.identity.DelegationOutcome
import us.tractat.kuilt.identity.DelegationRequest
import us.tractat.kuilt.identity.Grant
import us.tractat.kuilt.identity.GrantPresenter
import us.tractat.kuilt.identity.GrantSubject
import us.tractat.kuilt.identity.IdentityInternalApi
import us.tractat.kuilt.identity.KeyScheme
import us.tractat.kuilt.identity.PersonaGraph
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.identity.RequestOrigin
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.identity.StoredPersona

internal suspend fun executeIssueAgentDelegation(
    identityStore: IdentityStore,
    contactStore: ContactStore?,
    keyManagementService: KeyManagementService,
    policy: RootAccessPolicy,
    localPersonaId: String,
    rootId: RootId,
    agentPersonaId: String,
    scopeLevel: DelegatedScopeLevel,
    lifetimeMillis: Long,
    resolveGraph: suspend (String) -> PersonaGraph?,
): AgentDelegationState {
    val (activePersona, localRole, agentPId) =
        validateDelegationParams(
            identityStore,
            policy,
            localPersonaId,
            rootId,
            agentPersonaId,
            scopeLevel,
            lifetimeMillis,
        )
    val now = Clock.System.now().toEpochMilliseconds()
    val notAfter =
        if (lifetimeMillis == Grant.NO_EXPIRY || now > Long.MAX_VALUE - lifetimeMillis) {
            Grant.NO_EXPIRY
        } else {
            now + lifetimeMillis
        }
    val (delegation, issuerStatementsWireHex) =
        mintKuiltDelegation(
            identityStore,
            rootId,
            activePersona,
            localRole,
            agentPId,
            scopeLevel,
            notAfter,
            now,
        )
    maybePublishLongLivedRevocations(identityStore, activePersona, policy, delegation, now)
    val (announcements, agentGraph, agentStatementsWireHex) =
        resolveAgentContactStatements(
            identityStore,
            contactStore,
            agentPersonaId,
            agentPId,
            now,
            resolveGraph,
        )
    val record =
        buildDelegationRecord(
            rootId = rootId,
            issuerPersonaId = activePersona.id.value,
            agentPersonaId = agentPId.value,
            delegation = delegation,
            issuerStatementsWireHex = issuerStatementsWireHex,
            agentStatementsWireHex = agentStatementsWireHex,
        )
    val contentKey =
        keyManagementService.getRootContentKey(rootId, policy.activeEpoch)
            ?: keyManagementService.getOrCreateRootContentKey(rootId, policy.activeEpoch)
    policy.addAgentDelegation(
        record = record,
        rootContentKey = contentKey,
        announcements = announcements,
        agentGraph = agentGraph,
        personaCache = identityStore.getPersonaCache(),
    )
    return record.toState()
}

private fun buildDelegationRecord(
    rootId: RootId,
    issuerPersonaId: String,
    agentPersonaId: String,
    delegation: Delegation,
    issuerStatementsWireHex: List<String>,
    agentStatementsWireHex: List<String>,
): AgentDelegationRecord {
    val effectiveScopeLevel =
        checkNotNull(LavaDelegatedScopes.parseLevel(rootId, delegation.scopes)) {
            "Delegation missing required root scope"
        }
    return AgentDelegationRecord(
        delegationId = delegation.id.toHexString(),
        issuerPersonaId = issuerPersonaId,
        agentPersonaId = agentPersonaId,
        delegationWireHex = delegation.wire.toHexString(),
        issuerStatementsWireHex = issuerStatementsWireHex,
        agentStatementsWireHex = agentStatementsWireHex,
        issuedAtMillis = delegation.issuedAt,
        notAfterMillis = delegation.notAfter,
        scopeLevel = effectiveScopeLevel,
        revokedAt = null,
    )
}

private suspend fun validateDelegationParams(
    identityStore: IdentityStore,
    policy: RootAccessPolicy,
    localPersonaId: String,
    rootId: RootId,
    agentPersonaId: String,
    scopeLevel: DelegatedScopeLevel,
    lifetimeMillis: Long,
): Triple<StoredPersona, AccessRole, PersonaId> {
    val activePersona =
        checkNotNull(identityStore.getActivePersona()) {
            "No active Persona available to delegate"
        }
    check(policy.isActiveMember(localPersonaId)) {
        "Local persona $localPersonaId is not an active member of ${rootId.value}"
    }
    val localRole =
        checkNotNull(policy.getRole(localPersonaId)) {
            "Local persona $localPersonaId has no role in ${rootId.value}"
        }
    require(LavaDelegatedScopes.roleAllows(localRole, scopeLevel)) {
        "Role $localRole cannot issue $scopeLevel delegation"
    }
    require(lifetimeMillis > 0L) {
        "Delegation lifetime must be positive (was $lifetimeMillis)"
    }
    val agentPId =
        requireNotNull(PersonaId.parse(agentPersonaId)) {
            "Invalid agent PersonaId: $agentPersonaId"
        }
    require(agentPId != activePersona.id) {
        "A persona cannot delegate to itself: ${activePersona.id.value}"
    }
    return Triple(activePersona, localRole, agentPId)
}

internal suspend fun executeRevokeAgentDelegation(
    identityStore: IdentityStore,
    revocationList: RevocationList?,
    keyManagementService: KeyManagementService,
    policy: RootAccessPolicy,
    localPersonaId: String,
    rootId: RootId,
    agentPersonaId: String,
    resolveGraph: suspend (String) -> PersonaGraph?,
): KeyRatchetResult? {
    val matchingDelegations =
        policy.delegations.values.filter {
            it.agentPersonaId == agentPersonaId ||
                it.agentPersonaId.startsWith(agentPersonaId) ||
                it.agentPersonaId.equals(agentPersonaId, ignoreCase = true)
        }
    if (matchingDelegations.isEmpty()) return null

    val actualAgentId = matchingDelegations.first().agentPersonaId
    val isOwner =
        policy.isActiveMember(localPersonaId) && policy.getRole(localPersonaId) == AccessRole.Owner
    val isIssuer = matchingDelegations.any { it.issuerPersonaId == localPersonaId }
    check(isOwner || isIssuer) {
        "Only the delegation issuer or a Root Owner can revoke agent $actualAgentId"
    }

    val now = Clock.System.now().toEpochMilliseconds()
    val publishedMap =
        publishIssuerAgentRevocation(identityStore, localPersonaId, actualAgentId, isIssuer, now)
    PersonaId.parse(actualAgentId)?.let { agentPId ->
        revocationList?.revoke(GrantSubject.Persona(agentPId), now + 1L)
    }

    val personaGraphs =
        collectRemainingGraphs(
            policy = policy,
            excludedAgentId = actualAgentId,
            resolveGraph = resolveGraph,
        )
    val newContentKey = RootAccessPolicy.generateRootContentKey()
    val result =
        policy.revokeAgentWithRatchet(
            agentPersonaId = actualAgentId,
            newRootContentKey = newContentKey,
            publishedRevocationWireHexByIssuer = publishedMap,
            personaCache = identityStore.getPersonaCache(),
            personaGraphs = personaGraphs,
        )
    keyManagementService.storeRootContentKey(rootId, result.newEpoch, newContentKey)
    return result
}

@OptIn(IdentityInternalApi::class)
private suspend fun mintKuiltDelegation(
    identityStore: IdentityStore,
    rootId: RootId,
    activePersona: StoredPersona,
    localRole: AccessRole,
    agentPId: PersonaId,
    scopeLevel: DelegatedScopeLevel,
    notAfter: Long,
    now: Long,
): Pair<Delegation, List<String>> {
    val personaStore = identityStore.getPersonaStore()
    val issuerPId = activePersona.id
    val request =
        DelegationRequest(
            person = issuerPId,
            agent = agentPId,
            scopes = LavaDelegatedScopes.scopesFor(rootId, scopeLevel),
            notAfter = notAfter,
            origin =
                object : RequestOrigin {
                    override val description: String = "Lava Root ${rootId.value}"
                },
        )
    val approver = DelegationApprover { req ->
        val maxLevel = LavaDelegatedScopes.maxLevelForRole(localRole)
        val allowedScopes =
            if (maxLevel == DelegatedScopeLevel.READ) {
                req.scopes.filter { it == LavaDelegatedScopes.readScope(rootId) }.toSet()
            } else {
                req.scopes
            }
        DelegationAnswer(scopes = allowedScopes, notAfter = req.notAfter)
    }
    val outcome =
        if (isLongLivedDelegationLifetime(now, notAfter)) {
            personaStore.delegateUntilRevoked(
                by = activePersona.key,
                request = request,
                approver = approver,
            )
        } else {
            personaStore.delegate(
                by = activePersona.key,
                request = request,
                approver = approver,
            )
        }
    check(outcome is DelegationOutcome.Delegated) {
        when (outcome) {
            is DelegationOutcome.Declined -> "Delegation was declined"
            is DelegationOutcome.Refused -> "Delegation refused: ${outcome.reason}"
            is DelegationOutcome.Delegated -> "Unexpected"
        }
    }
    val wires = loadAndCacheIssuerStatements(identityStore, personaStore, issuerPId, now)
    return outcome.delegation to wires
}

@OptIn(IdentityInternalApi::class)
private suspend fun loadAndCacheIssuerStatements(
    identityStore: IdentityStore,
    personaStore: PersonaStore,
    issuerPId: PersonaId,
    now: Long,
): List<String> {
    val personaCache = identityStore.getPersonaCache()
    val issuerGraph =
        personaStore.graph(issuerPId)
            ?: personaCache.graph(issuerPId)
            ?: throw IllegalStateException("Missing graph for issuer ${issuerPId.value}")
    if (personaCache.graph(issuerPId) == null) {
        personaCache.merge(
            persona = issuerPId,
            statements = issuerGraph.statements,
            presenterAdmitted = true,
            now = now,
        )
    }
    return issuerGraph.statements.map { it.wire.toHexString() }
}

@OptIn(IdentityInternalApi::class)
private suspend fun resolveAgentContactStatements(
    identityStore: IdentityStore,
    contactStore: ContactStore?,
    agentPersonaId: String,
    agentPId: PersonaId,
    now: Long,
    resolveGraph: suspend (String) -> PersonaGraph?,
): Triple<List<DeviceSealAnnouncement>, PersonaGraph?, List<String>> {
    val personaCache = identityStore.getPersonaCache()
    val contact = contactStore?.getContact(agentPersonaId)
    if (contact == null) {
        val graph = resolveGraph(agentPersonaId)
        val wires = graph?.statements?.map { it.wire.toHexString() }.orEmpty()
        return Triple(emptyList(), graph, wires)
    }
    require(contact.verify(personaCache)) {
        "Invalid or tampered ContactCard for ${contact.personaId}"
    }
    if (personaCache.graph(agentPId) == null) {
        contact.toInception()?.let { inception ->
            personaCache.merge(
                persona = agentPId,
                statements = listOf(inception),
                presenterAdmitted = true,
                now = now,
            )
        }
    }
    val graph =
        resolveGraph(agentPersonaId)
            ?: contact.toInception()?.let { PersonaGraph.of(it, KeyScheme.P256) }
    val wires = graph?.statements?.map { it.wire.toHexString() }.orEmpty()
    return Triple(contact.activeDeviceSealAnnouncements, graph, wires)
}

@OptIn(IdentityInternalApi::class)
private suspend fun publishIssuerAgentRevocation(
    identityStore: IdentityStore,
    localPersonaId: String,
    actualAgentId: String,
    isIssuer: Boolean,
    now: Long,
): Map<String, String> {
    val agentPId = PersonaId.parse(actualAgentId) ?: return emptyMap()
    val activePersona = identityStore.getActivePersona() ?: return emptyMap()
    if (!isIssuer || activePersona.id.value != localPersonaId) return emptyMap()

    val personaStore = identityStore.getPersonaStore()
    val personaCache = identityStore.getPersonaCache()
    personaStore.revokeAgent(person = activePersona.id, agent = agentPId)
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
    return mapOf(activePersona.id.value to published.wire.toHexString())
}

internal suspend fun collectRemainingGraphs(
    policy: RootAccessPolicy,
    excludedMemberId: String? = null,
    excludedAgentId: String? = null,
    resolveGraph: suspend (String) -> PersonaGraph?,
): Map<String, PersonaGraph> {
    val personaGraphs = mutableMapOf<String, PersonaGraph>()
    for (activeId in policy.activeMemberIds) {
        if (activeId != excludedMemberId) {
            resolveGraph(activeId)?.let { personaGraphs[activeId] = it }
        }
    }
    for (agentId in policy.activeDelegatedAgentIds) {
        if (agentId != excludedAgentId) {
            resolveRemainingAgentGraph(policy, agentId, excludedMemberId, resolveGraph)?.let {
                personaGraphs[agentId] = it
            }
        }
    }
    return personaGraphs
}

private suspend fun resolveRemainingAgentGraph(
    policy: RootAccessPolicy,
    agentId: String,
    excludedMemberId: String?,
    resolveGraph: suspend (String) -> PersonaGraph?,
): PersonaGraph? {
    val fallbackRecord =
        policy.delegations.values.firstOrNull { rec ->
            rec.agentPersonaId == agentId &&
                rec.issuerPersonaId != excludedMemberId &&
                policy.isActiveDelegation(rec)
        } ?: return null
    val cached = resolveGraph(agentId)
    if (cached != null) return cached
    val parsedId = PersonaId.parse(agentId) ?: return null
    return buildPersonaGraphFromWires(fallbackRecord.agentStatementsWireHex, parsedId)
}
