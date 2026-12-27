package io.github.ptitjes.lava.core.access

import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.foundation.RootId
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.identity.DelegatedScope
import us.tractat.kuilt.identity.Delegation
import us.tractat.kuilt.identity.Grant
import us.tractat.kuilt.identity.GrantTrust
import us.tractat.kuilt.identity.IdentityInternalApi
import us.tractat.kuilt.identity.Inception
import us.tractat.kuilt.identity.KeyScheme
import us.tractat.kuilt.identity.PersonaGraph
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.identity.PersonaStatement
import us.tractat.kuilt.identity.merge

/**
 * Effective permission level granted by a root-scoped Kuilt [us.tractat.kuilt.identity.Delegation].
 */
@Serializable
public enum class DelegatedScopeLevel {
    READ,
    EDIT,
}

/**
 * Helpers for constructing and parsing root-scoped Kuilt [DelegatedScope] values.
 *
 * `EDIT` delegations always carry both [readScope] and [editScope] so room admission checks for
 * [readScope] succeed for both read-only and read-write agents, while commit authorization checks
 * [editScope].
 */
public object LavaDelegatedScopes {
    public fun readScope(rootId: RootId): DelegatedScope =
        DelegatedScope("lava:root:${rootId.value}:read")

    public fun editScope(rootId: RootId): DelegatedScope =
        DelegatedScope("lava:root:${rootId.value}:edit")

    public fun scopesFor(rootId: RootId, level: DelegatedScopeLevel): Set<DelegatedScope> =
        when (level) {
            DelegatedScopeLevel.READ -> setOf(readScope(rootId))
            DelegatedScopeLevel.EDIT -> setOf(readScope(rootId), editScope(rootId))
        }

    /**
     * Parse the [DelegatedScopeLevel] granted for [rootId] from [scopes], enforcing that
     * [DelegatedScopeLevel.EDIT] includes both [readScope] and [editScope]. Returns `null` if
     * [readScope] for [rootId] is absent.
     */
    public fun parseLevel(rootId: RootId, scopes: Set<DelegatedScope>): DelegatedScopeLevel? {
        val hasRead = readScope(rootId) in scopes
        if (!hasRead) return null
        val hasEdit = editScope(rootId) in scopes
        return if (hasEdit) DelegatedScopeLevel.EDIT else DelegatedScopeLevel.READ
    }

    /** Maximum [DelegatedScopeLevel] a member with [role] is permitted to delegate. */
    public fun maxLevelForRole(role: AccessRole): DelegatedScopeLevel =
        when (role) {
            AccessRole.Owner,
            AccessRole.Editor -> DelegatedScopeLevel.EDIT
            AccessRole.Viewer -> DelegatedScopeLevel.READ
        }

    /** Whether a member holding [role] may issue a delegation at [level]. */
    public fun roleAllows(role: AccessRole, level: DelegatedScopeLevel): Boolean =
        when (role) {
            AccessRole.Owner,
            AccessRole.Editor -> true
            AccessRole.Viewer -> level == DelegatedScopeLevel.READ
        }
}

/**
 * Replicated record of a root-scoped agent delegation stored inside [RootAccessPolicy].
 *
 * Carries the signed Kuilt [us.tractat.kuilt.identity.Delegation] wire alongside the issuer and
 * agent [us.tractat.kuilt.identity.PersonaStatement] wires needed for offline `DelegationTrust`
 * verification and `DeviceSealAnnouncement` validation.
 */
@Serializable
public data class AgentDelegationRecord(
    val delegationId: String,
    val issuerPersonaId: String,
    val agentPersonaId: String,
    val delegationWireHex: String,
    val issuerStatementsWireHex: List<String>,
    val agentStatementsWireHex: List<String>,
    val issuedAtMillis: Long,
    val notAfterMillis: Long,
    val scopeLevel: DelegatedScopeLevel,
    val revokedAt: Long? = null,
)

public fun isLongLivedDelegationLifetime(issuedAtMillis: Long, notAfterMillis: Long): Boolean =
    notAfterMillis == Grant.NO_EXPIRY ||
        (notAfterMillis > issuedAtMillis &&
            (notAfterMillis - issuedAtMillis).toULong() >
                Delegation.MAX_UNHEARD_LIFETIME_MILLIS.toULong())

internal fun AgentDelegationRecord.toState(): AgentDelegationState =
    AgentDelegationState(
        delegationId = delegationId,
        issuerPersonaId = issuerPersonaId,
        agentPersonaId = agentPersonaId,
        scopeLevel = scopeLevel,
        issuedAtMillis = issuedAtMillis,
        notAfterMillis = notAfterMillis,
        isRevoked = revokedAt != null,
        isLongLived = isLongLivedDelegationLifetime(issuedAtMillis, notAfterMillis),
    )

internal fun decodePersonaStatements(wiresHex: List<String>): List<PersonaStatement> =
    wiresHex.mapNotNull { hex ->
        runCatching { PersonaStatement.decode(hex.hexToByteArray()) }.getOrNull()
    }

@OptIn(IdentityInternalApi::class)
internal suspend fun buildPersonaGraphFromWires(
    wiresHex: List<String>,
    personaId: PersonaId,
): PersonaGraph? {
    val scheme = KeyScheme.P256
    val statements = decodePersonaStatements(wiresHex)
    val inception =
        statements.filterIsInstance<Inception>().firstOrNull { it.persona == personaId }
            ?: return null
    val base = PersonaGraph.of(inception, scheme) ?: return null
    val rest = statements.filter { it != inception }
    return if (rest.isEmpty()) base else base.merge(rest, scheme).graph
}

private enum class DelegationAuthOutcome {
    AUTHORIZED,
    READ_ONLY_OR_VIEWER,
    REVOKED,
    INVALID,
}

internal fun verifyDelegationCommitAuthorization(
    rootId: RootId,
    members: LWWMap<String, MemberPolicy>,
    delegations: Map<String, AgentDelegationRecord>,
    publishedRevocations: Map<String, String>,
    authorPersonaId: String,
    nowMillis: Long,
): CommitAuthorizationResult {
    val agentDelegations = delegations.values.filter { it.agentPersonaId == authorPersonaId }
    if (agentDelegations.isEmpty()) {
        return CommitAuthorizationResult.Rejected(RejectionReason.NotMember)
    }
    var sawActiveReadOnlyOrViewerIssuer = false
    var sawRevoked = false
    for (record in agentDelegations) {
        when (evaluateDelegationRecord(rootId, members, publishedRevocations, record, nowMillis)) {
            DelegationAuthOutcome.AUTHORIZED -> return CommitAuthorizationResult.Authorized
            DelegationAuthOutcome.READ_ONLY_OR_VIEWER -> sawActiveReadOnlyOrViewerIssuer = true
            DelegationAuthOutcome.REVOKED -> sawRevoked = true
            DelegationAuthOutcome.INVALID -> Unit
        }
    }
    return when {
        sawActiveReadOnlyOrViewerIssuer ->
            CommitAuthorizationResult.Rejected(RejectionReason.ViewerCannotWrite)
        sawRevoked -> CommitAuthorizationResult.Rejected(RejectionReason.Revoked)
        else -> CommitAuthorizationResult.Rejected(RejectionReason.NotMember)
    }
}

private fun evaluateDelegationRecord(
    rootId: RootId,
    members: LWWMap<String, MemberPolicy>,
    publishedRevocations: Map<String, String>,
    record: AgentDelegationRecord,
    nowMillis: Long,
): DelegationAuthOutcome {
    val issuerPolicy = members[record.issuerPersonaId]
    val voided = isVoidedByPublishedRevocation(record, publishedRevocations)
    if (record.revokedAt != null || issuerPolicy?.revokedAt != null || voided) {
        return DelegationAuthOutcome.REVOKED
    }
    if (issuerPolicy == null) return DelegationAuthOutcome.INVALID
    val decoded =
        if (record.delegationWireHex.isNotEmpty()) {
            runCatching { Delegation.decode(record.delegationWireHex.hexToByteArray()) }.getOrNull()
                ?: return DelegationAuthOutcome.INVALID
        } else {
            null
        }
    if (!matchesDelegationRecord(decoded, record)) return DelegationAuthOutcome.INVALID
    if (!isWithinDelegationWindow(decoded, record, nowMillis)) return DelegationAuthOutcome.INVALID
    val effectiveScopeLevel =
        if (decoded != null) {
            LavaDelegatedScopes.parseLevel(rootId, decoded.scopes)
                ?: return DelegationAuthOutcome.INVALID
        } else {
            record.scopeLevel
        }
    val canWrite =
        issuerPolicy.role != AccessRole.Viewer && effectiveScopeLevel == DelegatedScopeLevel.EDIT
    return if (canWrite) {
        DelegationAuthOutcome.AUTHORIZED
    } else {
        DelegationAuthOutcome.READ_ONLY_OR_VIEWER
    }
}

internal fun isWithinDelegationWindow(
    decoded: Delegation?,
    record: AgentDelegationRecord,
    nowMillis: Long,
): Boolean {
    val effectiveNotAfter = decoded?.notAfter ?: record.notAfterMillis
    val effectiveIssuedAt = decoded?.issuedAt ?: record.issuedAtMillis
    val expired = effectiveNotAfter != Grant.NO_EXPIRY && nowMillis >= effectiveNotAfter
    val futureIssued = effectiveIssuedAt > nowMillis + GrantTrust.CLOCK_SKEW_ALLOWANCE_MILLIS
    return !expired && !futureIssued
}

private fun matchesDelegationRecord(
    decoded: Delegation?,
    record: AgentDelegationRecord,
): Boolean =
    decoded == null ||
        (decoded.issuer.persona.value == record.issuerPersonaId &&
            decoded.subject.persona.value == record.agentPersonaId)
