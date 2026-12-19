package io.github.ptitjes.lava.core.access

import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.foundation.RootId
import kotlinx.serialization.Serializable

@Serializable
public data class MemberPolicyState(
    public val userId: String,
    public val role: AccessRole,
    public val addedAt: Long = 0L,
    public val isRevoked: Boolean = false,
)

@Serializable
public data class AgentDelegationState(
    public val delegationId: String,
    public val issuerPersonaId: String,
    public val agentPersonaId: String,
    public val scopeLevel: DelegatedScopeLevel,
    public val issuedAtMillis: Long,
    public val notAfterMillis: Long,
    public val isRevoked: Boolean = false,
    public val isLongLived: Boolean = false,
)

@Serializable
public data class VerifiedDelegationAttribution(
    public val agentPersonaId: String,
    public val issuerPersonaId: String,
    public val delegationId: String,
    public val scopeLevel: DelegatedScopeLevel,
    public val issuedAtMillis: Long,
    public val notAfterMillis: Long,
)

@Serializable
public data class RootAccessPolicyState(
    public val rootId: RootId,
    public val epoch: Long = 0L,
    public val members: List<MemberPolicyState> = emptyList(),
    public val delegations: List<AgentDelegationState> = emptyList(),
)

@Serializable
public data class KeyRatchetState(
    public val newEpoch: Long,
    public val previousEpoch: Long,
    public val revokedUserId: String,
    public val encapsulatedMembers: List<String> = emptyList(),
)
