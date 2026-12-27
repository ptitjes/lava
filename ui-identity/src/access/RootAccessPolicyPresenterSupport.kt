package io.github.ptitjes.lava.ui.identity.access

import io.github.ptitjes.lava.core.access.DelegatedScopeLevel
import io.github.ptitjes.lava.core.access.LavaDelegatedScopes
import io.github.ptitjes.lava.core.access.RootAccessPolicyState
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.ui.contracts.AgentDelegationItemState
import io.github.ptitjes.lava.ui.contracts.ContactCardItemState
import io.github.ptitjes.lava.ui.contracts.MemberPolicyItemState
import io.github.ptitjes.lava.ui.contracts.formatFingerprint
import us.tractat.kuilt.identity.Grant

internal fun buildMemberItems(
    policy: RootAccessPolicyState,
    contacts: List<ContactCardItemState>,
    currentUserId: String,
): List<MemberPolicyItemState> =
    policy.members.map { member ->
        val matchedContact = contacts.firstOrNull { it.personaId == member.userId }
        MemberPolicyItemState(
            userId = member.userId,
            displayName = matchedContact?.displayName ?: member.userId,
            role = member.role,
            formattedFingerprint =
                matchedContact?.formattedFingerprint ?: formatFingerprint(member.userId),
            addedAt = member.addedAt,
            isRevoked = member.isRevoked,
            isCurrentMember = member.userId == currentUserId,
            verifiedDeviceCount = matchedContact?.activeDeviceSealAnnouncements?.size ?: 0,
        )
    }

internal fun buildDelegationItems(
    policy: RootAccessPolicyState,
    contacts: List<ContactCardItemState>,
    currentUserId: String,
    isOwner: Boolean,
    nowMillis: Long,
): List<AgentDelegationItemState> =
    policy.delegations.map { delegation ->
        val agentContact = contacts.firstOrNull { it.personaId == delegation.agentPersonaId }
        val issuerContact = contacts.firstOrNull { it.personaId == delegation.issuerPersonaId }
        val issuerName =
            if (delegation.issuerPersonaId == currentUserId) {
                "You"
            } else {
                issuerContact?.displayName ?: delegation.issuerPersonaId
            }
        val isExpired =
            !delegation.isRevoked &&
                delegation.notAfterMillis != Grant.NO_EXPIRY &&
                nowMillis >= delegation.notAfterMillis
        AgentDelegationItemState(
            delegationId = delegation.delegationId,
            agentPersonaId = delegation.agentPersonaId,
            displayName = agentContact?.displayName ?: delegation.agentPersonaId,
            issuerPersonaId = delegation.issuerPersonaId,
            issuerDisplayName = issuerName,
            scopeLevel = delegation.scopeLevel,
            issuedAtMillis = delegation.issuedAtMillis,
            notAfterMillis = delegation.notAfterMillis,
            isRevoked = delegation.isRevoked,
            isExpired = isExpired,
            isLongLived = delegation.isLongLived,
            canRevoke =
                !delegation.isRevoked && (isOwner || delegation.issuerPersonaId == currentUserId),
        )
    }

internal fun resolvePermissions(
    policy: RootAccessPolicyState,
    currentUserId: String,
): Triple<Boolean, Boolean, Boolean> {
    val userMember = policy.members.firstOrNull { it.userId == currentUserId }
    val isOwner = userMember?.role == AccessRole.Owner || policy.members.isEmpty()
    val isActiveMember = (userMember != null && !userMember.isRevoked) || policy.members.isEmpty()
    val canDelegateEdit =
        isActiveMember &&
            (policy.members.isEmpty() ||
                LavaDelegatedScopes.roleAllows(
                    userMember?.role ?: AccessRole.Owner,
                    DelegatedScopeLevel.EDIT,
                ))
    return Triple(isOwner, isActiveMember, canDelegateEdit)
}

internal fun clampScope(
    requested: DelegatedScopeLevel,
    canDelegateEdit: Boolean,
): DelegatedScopeLevel =
    if (!canDelegateEdit && requested == DelegatedScopeLevel.EDIT) {
        DelegatedScopeLevel.READ
    } else {
        requested
    }
