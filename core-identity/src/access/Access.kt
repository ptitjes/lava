@file:Suppress("TooManyFunctions")

package io.github.ptitjes.lava.core.access

import dev.whyoleg.cryptography.random.CryptographyRandom
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.identity.ContactCard
import io.github.ptitjes.lava.core.identity.DeviceSealAnnouncement
import kotlin.jvm.JvmName
import kotlin.time.Clock
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.identity.IdentityInternalApi
import us.tractat.kuilt.identity.KeyScheme
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.PersonaGraph
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.seal.SealPrivateKey
import us.tractat.kuilt.seal.SealedBox

/**
 * Policy entry for a single member recorded in a [RootAccessPolicy].
 *
 * The [role] determines what operations the member may perform on root content. [addedAt] is the
 * Lamport timestamp when the membership was created. [addedBy] identifies the [PersonaId] of the
 * owner who granted this membership. [revokedAt] is the Lamport timestamp when the membership was
 * revoked, or null if active.
 */
@Serializable
public data class MemberPolicy(
    val role: AccessRole,
    val addedAt: Long,
    val addedBy: String,
    val revokedAt: Long? = null,
)

/**
 * An encapsulated symmetric payload distributing the active Root Content Key to an authorized
 * collaborator's public sealing key.
 *
 * Backed by `kuilt-seal` SealedBox (ephemeral P-256 ECDH + HKDF-SHA-256 + AES-256-GCM) with
 * associated data binding rootId and epoch ("lava:root-key:<rootId>:<epoch>").
 *
 * [epoch] is the monotonically increasing generation number for the Root Content Key. [sealedBytes]
 * is the kuilt-seal SealedBox encoded bytes.
 */
@Serializable
public data class EncryptedKeyBox(
    val epoch: Long,
    val sealedBytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EncryptedKeyBox) return false
        if (epoch != other.epoch) return false
        if (!sealedBytes.contentEquals(other.sealedBytes)) return false
        return true
    }

    override fun hashCode(): Int {
        var result = epoch.hashCode()
        result = 31 * result + sealedBytes.contentHashCode()
        return result
    }
}

/**
 * A recorded Root Content Key for a specific epoch, stored locally for historical decryption.
 *
 * When the key epoch advances, the previous key is retained so that historical commits encrypted
 * under the old epoch remain decryptable without full re-encryption.
 */
@Serializable
public data class EpochKeyRecord(
    val epoch: Long,
    val keyBytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EpochKeyRecord) return false
        if (epoch != other.epoch) return false
        if (!keyBytes.contentEquals(other.keyBytes)) return false
        return true
    }

    override fun hashCode(): Int {
        var result = epoch.hashCode()
        result = 31 * result + keyBytes.contentHashCode()
        return result
    }
}

/**
 * Result of authorizing a commit against a [RootAccessPolicy].
 *
 * Indicates whether the commit author is authorized to write and, if not, the reason for rejection.
 */
public sealed class CommitAuthorizationResult {
    public data object Authorized : CommitAuthorizationResult()

    public data class Rejected(val reason: RejectionReason) : CommitAuthorizationResult()
}

/** Reason why a commit was rejected by [RootAccessPolicy.verifyCommitAuthorized]. */
public enum class RejectionReason {
    NotMember,
    ViewerCannotWrite,
    Revoked,
}

/**
 * Result of a [RootAccessPolicy.revokeMemberWithRatchet] operation.
 *
 * Contains the new epoch, the fresh Root Content Key, and the encrypted key boxes for all remaining
 * active members.
 */
@Serializable
public data class KeyRatchetResult(
    val newEpoch: Long,
    val previousEpoch: Long,
    val newRootContentKey: ByteArray,
    val keyBoxes: Map<String, EncryptedKeyBox>,
    val revokedMember: String,
)

/**
 * A root-level replicated access control declaration defining authorized Personas and their
 * assigned roles (Owner, Editor, Viewer).
 *
 * This CRDT uses an [LWWMap] to store member policies keyed by [PersonaId] (`persona:z...`). The
 * most recent role assignment wins on concurrent updates, providing deterministic convergence.
 *
 * [rootId] identifies the root this policy governs. [ownerId] is the [PersonaId] string of the root
 * creator (immutable owner). [members] maps each member's [PersonaId] to their [MemberPolicy].
 * [activeEpoch] is the current key epoch generation number. [deviceSealAnnouncements] maps each
 * verified member device's `DidKey` to its signed [DeviceSealAnnouncement]. [keyDistribution] maps
 * each verified device's `DidKey` to its [EncryptedKeyBox]. [lamportClock] tracks the causal
 * ordering of policy mutations.
 */
public data class RootAccessPolicy(
    public val rootId: RootId,
    public val ownerId: String,
    public var members: LWWMap<String, MemberPolicy> = LWWMap.empty(),
    public var activeEpoch: Long = 1L,
    public var deviceSealAnnouncements: Map<String, DeviceSealAnnouncement> = emptyMap(),
    @get:JvmName("keyDistributionMap")
    public var keyDistribution: Map<String, EncryptedKeyBox> = emptyMap(),
    public var lamportClock: Long = 0L,
    public var epochKeyStore: List<EpochKeyRecord> = emptyList(),
    public var delegations: Map<String, AgentDelegationRecord> = emptyMap(),
    public var publishedRevocations: Map<String, String> = emptyMap(),
) : Quilted<RootAccessPolicy> {

    public val ownerPersonaId: PersonaId?
        get() = PersonaId.parse(ownerId)

    public fun getKeyDistribution(): Map<String, EncryptedKeyBox> = keyDistribution

    override fun causalDots(): Set<Dot> = members.causalDots()

    override fun causalFloor(): VersionVector = members.causalFloor()

    override fun piece(other: RootAccessPolicy): RootAccessPolicy {
        val copy = copy(lamportClock = maxOf(lamportClock, other.lamportClock))
        mergeIntoRootAccessPolicy(
            target = copy,
            remoteMembers = other.members,
            remoteEpoch = other.activeEpoch,
            remoteKeyDistribution = other.keyDistribution,
            remoteEpochKeyStore = other.epochKeyStore,
            remoteDeviceSealAnnouncements = other.deviceSealAnnouncements,
            remoteDelegations = other.delegations,
            remotePublishedRevocations = other.publishedRevocations,
        )
        return copy
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RootAccessPolicy) return false
        if (rootId != other.rootId) return false
        if (ownerId != other.ownerId) return false
        if (members != other.members) return false
        if (activeEpoch != other.activeEpoch) return false
        if (deviceSealAnnouncements != other.deviceSealAnnouncements) return false
        if (keyDistribution != other.keyDistribution) return false
        if (lamportClock != other.lamportClock) return false
        if (epochKeyStore != other.epochKeyStore) return false
        if (delegations != other.delegations) return false
        if (publishedRevocations != other.publishedRevocations) return false
        return true
    }

    override fun hashCode(): Int {
        var result = rootId.hashCode()
        result = 31 * result + ownerId.hashCode()
        result = 31 * result + members.hashCode()
        result = 31 * result + activeEpoch.hashCode()
        result = 31 * result + deviceSealAnnouncements.hashCode()
        result = 31 * result + keyDistribution.hashCode()
        result = 31 * result + lamportClock.hashCode()
        result = 31 * result + epochKeyStore.hashCode()
        result = 31 * result + delegations.hashCode()
        result = 31 * result + publishedRevocations.hashCode()
        return result
    }

    public suspend fun addMember(
        replicaId: ReplicaId,
        memberPersonaId: String,
        role: AccessRole,
        rootContentKey: ByteArray,
        announcements: List<DeviceSealAnnouncement> = emptyList(),
        personaGraph: PersonaGraph? = null,
        personaCache: PersonaCache? = null,
    ): List<EncryptedKeyBox> {
        lamportClock++
        val policy = MemberPolicy(role = role, addedAt = lamportClock, addedBy = ownerId)
        val patch = members.set(replicaId, lamportClock, memberPersonaId, policy)
        members = members.piece(patch.delta)
        val (newAnnouncements, newDist, createdBoxes) =
            sealVerifiedAnnouncementsForPersona(
                rootId = rootId,
                activeEpoch = activeEpoch,
                targetPersonaId = memberPersonaId,
                rootContentKey = rootContentKey,
                announcements = announcements,
                currentAnnouncements = deviceSealAnnouncements,
                currentDistribution = keyDistribution,
                personaGraph = personaGraph,
                personaCache = personaCache,
            )
        deviceSealAnnouncements = newAnnouncements
        keyDistribution = newDist
        return createdBoxes
    }

    public suspend fun addMember(
        replicaId: ReplicaId,
        memberPersonaId: PersonaId,
        role: AccessRole,
        rootContentKey: ByteArray,
        announcements: List<DeviceSealAnnouncement> = emptyList(),
        personaGraph: PersonaGraph? = null,
        personaCache: PersonaCache? = null,
    ): List<EncryptedKeyBox> =
        addMember(
            replicaId = replicaId,
            memberPersonaId = memberPersonaId.value,
            role = role,
            rootContentKey = rootContentKey,
            announcements = announcements,
            personaGraph = personaGraph,
            personaCache = personaCache,
        )

    @OptIn(IdentityInternalApi::class)
    public suspend fun addMember(
        replicaId: ReplicaId,
        contactCard: ContactCard,
        role: AccessRole,
        rootContentKey: ByteArray,
        personaCache: PersonaCache? = null,
    ): List<EncryptedKeyBox> {
        require(contactCard.verify(personaCache)) {
            "Invalid or tampered ContactCard for ${contactCard.personaId}"
        }
        val inception = contactCard.toInception()
        val inceptionGraph = inception?.let { PersonaGraph.of(it, KeyScheme.P256) }
        val effectiveGraph =
            contactCard.parsedPersonaId?.let { personaCache?.graph(it) } ?: inceptionGraph
        return addMember(
            replicaId = replicaId,
            memberPersonaId = contactCard.personaId,
            role = role,
            rootContentKey = rootContentKey,
            announcements = contactCard.activeDeviceSealAnnouncements,
            personaGraph = effectiveGraph,
            personaCache = personaCache,
        )
    }

    public suspend fun addMemberWithAnnouncements(
        replicaId: ReplicaId,
        memberPersonaId: String,
        announcements: List<DeviceSealAnnouncement>,
        role: AccessRole,
        rootContentKey: ByteArray,
        personaGraph: PersonaGraph? = null,
        personaCache: PersonaCache? = null,
    ): List<EncryptedKeyBox> =
        addMember(
            replicaId = replicaId,
            memberPersonaId = memberPersonaId,
            role = role,
            rootContentKey = rootContentKey,
            announcements = announcements,
            personaGraph = personaGraph,
            personaCache = personaCache,
        )

    public val memberIds: Set<String>
        get() = members.entries.keys.toSet()

    public val memberKeys: Set<String>
        get() = memberIds

    /**
     * Add an [AgentDelegationRecord] and immediately seal initial [EncryptedKeyBox]es for every
     * verified [DeviceSealAnnouncement] of the agent if the delegation is active and its issuer is
     * an active member.
     */
    public suspend fun addAgentDelegation(
        record: AgentDelegationRecord,
        rootContentKey: ByteArray,
        announcements: List<DeviceSealAnnouncement> = emptyList(),
        agentGraph: PersonaGraph? = null,
        personaCache: PersonaCache? = null,
    ): List<EncryptedKeyBox> {
        lamportClock++
        delegations = mergeDelegations(delegations, mapOf(record.delegationId to record))

        if (!isActiveDelegation(record) || announcements.isEmpty() || rootContentKey.isEmpty()) {
            return emptyList()
        }

        val resolvedGraph =
            agentGraph
                ?: PersonaId.parse(record.agentPersonaId)?.let { pId ->
                    personaCache?.graph(pId)
                        ?: buildPersonaGraphFromWires(record.agentStatementsWireHex, pId)
                }

        val (newAnnouncements, newDist, createdBoxes) =
            sealVerifiedAnnouncementsForPersona(
                rootId = rootId,
                activeEpoch = activeEpoch,
                targetPersonaId = record.agentPersonaId,
                rootContentKey = rootContentKey,
                announcements = announcements,
                currentAnnouncements = deviceSealAnnouncements,
                currentDistribution = keyDistribution,
                personaGraph = resolvedGraph,
                personaCache = personaCache,
            )
        deviceSealAnnouncements = newAnnouncements
        keyDistribution = newDist
        return createdBoxes
    }

    /**
     * Publish a collaborator's or active delegated agent's [DeviceSealAnnouncement] directly into
     * the policy.
     *
     * Validates that the persona is an active member or active delegated agent, that the
     * announcement signature and key validity check out against [personaGraph] / [personaCache],
     * and that the persona does not exceed [MAX_ACTIVE_DEVICES_PER_USER].
     */
    public suspend fun publishDeviceSealAnnouncement(
        announcement: DeviceSealAnnouncement,
        personaGraph: PersonaGraph? = null,
        personaCache: PersonaCache? = null,
    ): Boolean {
        val personaId = announcement.payload.personaId
        if (!isActiveMember(personaId) && !isActiveDelegatedAgent(personaId)) return false
        val effectiveGraph =
            personaGraph
                ?: PersonaId.parse(personaId)?.let { pId ->
                    personaCache?.graph(pId) ?: findAgentGraphFromDelegations(pId)
                }
        if (!announcement.verify(graph = effectiveGraph, cache = personaCache)) return false
        if (runCatching { announcement.sealPublicKey() }.isFailure) return false

        val didKey = announcement.payload.deviceDidKey
        val userActiveAnnouncements =
            deviceSealAnnouncements.values.filter { it.payload.personaId == personaId }
        if (
            userActiveAnnouncements.size >= MAX_ACTIVE_DEVICES_PER_USER &&
                !deviceSealAnnouncements.containsKey(didKey)
        ) {
            return false
        }

        deviceSealAnnouncements = deviceSealAnnouncements + (didKey to announcement)
        return true
    }

    /**
     * Seal an [EncryptedKeyBox] at [activeEpoch] for any active member's or active delegated
     * agent's verified [DeviceSealAnnouncement] that does not yet have a box for the current epoch.
     */
    public suspend fun sealMissingKeyBoxesForActiveDevices(
        rootContentKey: ByteArray,
        personaCache: PersonaCache? = null,
        personaGraphs: Map<String, PersonaGraph> = emptyMap(),
    ): List<EncryptedKeyBox> {
        if (rootContentKey.isEmpty()) return emptyList()
        val (validAnnouncements, newDist, created) =
            verifyAndSealAllActiveDevices(
                policy = this,
                rootContentKey = rootContentKey,
                forceResealAll = false,
                personaCache = personaCache,
                personaGraphs = personaGraphs,
            )
        deviceSealAnnouncements = validAnnouncements
        keyDistribution = newDist
        return created
    }

    /**
     * Update an existing member's role.
     *
     * @param replicaId the local replica identifier for CRDT ordering
     * @param memberPersonaId the member's Persona ID
     * @param newRole the new role to assign
     */
    public fun updateMemberRole(
        replicaId: ReplicaId,
        memberPersonaId: String,
        newRole: AccessRole,
    ) {
        lamportClock++
        val current =
            members[memberPersonaId]
                ?: throw IllegalArgumentException("Member not found: $memberPersonaId")

        val updated =
            MemberPolicy(
                role = newRole,
                addedAt = current.addedAt,
                addedBy = current.addedBy,
            )
        val patch = members.set(replicaId, lamportClock, memberPersonaId, updated)
        members = members.piece(patch.delta)
    }

    public fun updateMemberRole(
        replicaId: String,
        memberPersonaId: String,
        newRole: AccessRole,
    ) {
        updateMemberRole(ReplicaId(replicaId), memberPersonaId, newRole)
    }

    /**
     * Remove a member from this root's access policy.
     *
     * This removes the member's policy entry, their device announcements, and their key boxes. For
     * forward secrecy, prefer [revokeMemberWithRatchet], which also advances the key epoch and
     * re-encrypts for remaining members.
     */
    public fun removeMember(
        replicaId: ReplicaId,
        memberPersonaId: String,
    ): Boolean {
        if (memberPersonaId !in members.entries) return false

        lamportClock++
        val patch = members.remove(replicaId, lamportClock, memberPersonaId)
        members = members.piece(patch.delta)
        val userDidKeys =
            deviceSealAnnouncements.filter { it.value.payload.personaId == memberPersonaId }.keys
        deviceSealAnnouncements = deviceSealAnnouncements.filterKeys { it !in userDidKeys }
        keyDistribution = keyDistribution - memberPersonaId - userDidKeys
        return true
    }

    public fun removeMember(
        replicaId: String,
        memberPersonaId: String,
    ): Boolean = removeMember(ReplicaId(replicaId), memberPersonaId)

    /**
     * Revoke a member and ratchet the key epoch for forward secrecy.
     *
     * Marks the member as revoked in the policy, advances the key epoch, removes the revoked
     * persona's [DeviceSealAnnouncement]s, validates remaining active devices against
     * [personaCache] / [personaGraphs], and produces new [EncryptedKeyBox] instances for all
     * remaining verified devices.
     */
    public suspend fun revokeMemberWithRatchet(
        replicaId: ReplicaId,
        memberPersonaId: String,
        newRootContentKey: ByteArray,
        personaCache: PersonaCache? = null,
        personaGraphs: Map<String, PersonaGraph> = emptyMap(),
    ): KeyRatchetResult {
        val actualMemberId =
            members.entries.entries
                .firstOrNull {
                    it.key == memberPersonaId ||
                        it.key.startsWith(memberPersonaId) ||
                        it.key.equals(memberPersonaId, ignoreCase = true)
                }
                ?.key
        val current =
            actualMemberId?.let { members[it] }
                ?: throw IllegalArgumentException("Member not found: $memberPersonaId")

        lamportClock++
        val revokedPolicy =
            MemberPolicy(
                role = current.role,
                addedAt = current.addedAt,
                addedBy = current.addedBy,
                revokedAt = lamportClock,
            )
        val patch = members.set(replicaId, lamportClock, actualMemberId, revokedPolicy)
        members = members.piece(patch.delta)

        val previousEpoch = activeEpoch
        activeEpoch++

        val (verifiedAnnouncements, newKeyBoxes, _) =
            verifyAndSealAllActiveDevices(
                policy = this,
                rootContentKey = newRootContentKey,
                forceResealAll = true,
                excludedPersonaIds = setOf(actualMemberId, memberPersonaId),
                personaCache = personaCache,
                personaGraphs = personaGraphs,
            )

        deviceSealAnnouncements = verifiedAnnouncements
        keyDistribution = newKeyBoxes

        return KeyRatchetResult(
            newEpoch = activeEpoch,
            previousEpoch = previousEpoch,
            newRootContentKey = newRootContentKey,
            keyBoxes = newKeyBoxes,
            revokedMember = actualMemberId,
        )
    }

    public suspend fun revokeMemberWithRatchet(
        replicaId: String,
        memberPersonaId: String,
        newRootContentKey: ByteArray,
        personaCache: PersonaCache? = null,
        personaGraphs: Map<String, PersonaGraph> = emptyMap(),
    ): KeyRatchetResult =
        revokeMemberWithRatchet(
            replicaId = ReplicaId(replicaId),
            memberPersonaId = memberPersonaId,
            newRootContentKey = newRootContentKey,
            personaCache = personaCache,
            personaGraphs = personaGraphs,
        )

    /**
     * Revoke an agent's delegation(s) and ratchet the key epoch for forward secrecy.
     *
     * Marks all delegations for [agentPersonaId] as revoked, merges any signed
     * [publishedRevocationWireHexByIssuer] into [publishedRevocations], advances [activeEpoch],
     * strips the revoked agent's [DeviceSealAnnouncement]s (unless also an active human member),
     * and seals fresh [EncryptedKeyBox]es for all remaining active members and active delegated
     * agents.
     */
    public suspend fun revokeAgentWithRatchet(
        agentPersonaId: String,
        newRootContentKey: ByteArray,
        publishedRevocationWireHexByIssuer: Map<String, String> = emptyMap(),
        personaCache: PersonaCache? = null,
        personaGraphs: Map<String, PersonaGraph> = emptyMap(),
    ): KeyRatchetResult {
        val actualAgentId =
            delegations.values
                .firstOrNull {
                    it.agentPersonaId == agentPersonaId ||
                        it.agentPersonaId.startsWith(agentPersonaId) ||
                        it.agentPersonaId.equals(agentPersonaId, ignoreCase = true)
                }
                ?.agentPersonaId
                ?: throw IllegalArgumentException("Agent delegation not found: $agentPersonaId")

        lamportClock++
        delegations = delegations.mapValues { (_, record) ->
            if (record.agentPersonaId == actualAgentId && record.revokedAt == null) {
                record.copy(revokedAt = lamportClock)
            } else {
                record
            }
        }
        if (publishedRevocationWireHexByIssuer.isNotEmpty()) {
            publishedRevocations =
                mergePublishedRevocations(publishedRevocations, publishedRevocationWireHexByIssuer)
        }

        val previousEpoch = activeEpoch
        activeEpoch++

        val (verifiedAnnouncements, newKeyBoxes, _) =
            verifyAndSealAllActiveDevices(
                policy = this,
                rootContentKey = newRootContentKey,
                forceResealAll = true,
                personaCache = personaCache,
                personaGraphs = personaGraphs,
            )

        deviceSealAnnouncements = verifiedAnnouncements
        keyDistribution = newKeyBoxes

        return KeyRatchetResult(
            newEpoch = activeEpoch,
            previousEpoch = previousEpoch,
            newRootContentKey = newRootContentKey,
            keyBoxes = newKeyBoxes,
            revokedMember = actualAgentId,
        )
    }

    /**
     * Verify that a commit author (by [PersonaId]) is authorized to write to this root at
     * [nowMillis].
     */
    public fun verifyCommitAuthorized(
        authorPersonaId: String,
        nowMillis: Long = Clock.System.now().toEpochMilliseconds(),
    ): CommitAuthorizationResult {
        val policy = members[authorPersonaId]
        if (policy != null) {
            return when {
                policy.revokedAt != null ->
                    CommitAuthorizationResult.Rejected(RejectionReason.Revoked)
                policy.role == AccessRole.Viewer ->
                    CommitAuthorizationResult.Rejected(RejectionReason.ViewerCannotWrite)
                else -> CommitAuthorizationResult.Authorized
            }
        }
        return verifyDelegationCommitAuthorization(
            rootId = rootId,
            members = members,
            delegations = delegations,
            publishedRevocations = publishedRevocations,
            authorPersonaId = authorPersonaId,
            nowMillis = nowMillis,
        )
    }

    /** Get the active (non-revoked) member Persona IDs. */
    public val activeMemberIds: Set<String>
        get() = members.entries.filter { it.value.revokedAt == null }.keys.toSet()

    /** Get the active (non-revoked) member keys (alias for [activeMemberIds]). */
    public val activeMemberKeys: Set<String>
        get() = activeMemberIds

    /** Check if a member is active (not revoked). */
    public fun isActiveMember(memberPersonaId: String): Boolean {
        val policy = members[memberPersonaId] ?: return false
        return policy.revokedAt == null
    }

    /** Check if [record] is active in this policy (not revoked and issuer is an active member). */
    public fun isActiveDelegation(record: AgentDelegationRecord): Boolean =
        record.revokedAt == null &&
            isActiveMember(record.issuerPersonaId) &&
            !isVoidedByPublishedRevocation(record, publishedRevocations)

    /** Check if [agentPersonaId] holds at least one active delegation in this policy. */
    public fun isActiveDelegatedAgent(agentPersonaId: String): Boolean =
        delegations.values.any { it.agentPersonaId == agentPersonaId && isActiveDelegation(it) }

    /** Get active (non-revoked, active-issuer) delegated agent Persona IDs. */
    public val activeDelegatedAgentIds: Set<String>
        get() =
            delegations.values.filter { isActiveDelegation(it) }.map { it.agentPersonaId }.toSet()

    /**
     * Resolve the verified [VerifiedDelegationAttribution] if [personaId] is currently acting as an
     * active delegated agent (and not a direct active member) on this root.
     */
    public fun resolveVerifiedDelegation(
        personaId: String,
        requiredLevel: DelegatedScopeLevel = DelegatedScopeLevel.READ,
        nowMillis: Long = Clock.System.now().toEpochMilliseconds(),
    ): VerifiedDelegationAttribution? =
        resolveVerifiedDelegationRecord(
            rootId = rootId,
            members = members,
            delegations = delegations,
            publishedRevocations = publishedRevocations,
            personaId = personaId,
            requiredLevel = requiredLevel,
            nowMillis = nowMillis,
        )

    /** Get the role assigned to a member, or null if they are not a member. */
    public fun getRole(memberPersonaId: String): AccessRole? = members[memberPersonaId]?.role

    /** Check if a member is authorized to access this root. */
    public fun isMember(memberPersonaId: String): Boolean = memberPersonaId in members.entries

    /**
     * Check if a member or active delegated agent has write permission at [nowMillis].
     *
     * Revoked members, Viewers, and `:read` or revoked/expired agents are unable to write.
     */
    public fun canWrite(
        memberPersonaId: String,
        nowMillis: Long = Clock.System.now().toEpochMilliseconds(),
    ): Boolean =
        verifyCommitAuthorized(memberPersonaId, nowMillis) is CommitAuthorizationResult.Authorized

    /** Get the encrypted key box for a device `DidKey`, if one exists. */
    public fun getKeyBox(deviceDidKey: String): EncryptedKeyBox? = keyDistribution[deviceDidKey]

    /** Get all encrypted key boxes belonging to devices of [memberPersonaId]. */
    public fun getKeyBoxesForMember(memberPersonaId: String): Map<String, EncryptedKeyBox> {
        val memberDidKeys =
            deviceSealAnnouncements.filter { it.value.payload.personaId == memberPersonaId }.keys
        return keyDistribution.filterKeys { it in memberDidKeys }
    }

    /**
     * Decrypt an [EncryptedKeyBox] using the recipient's private sealing key to recover the Root
     * Content Key.
     *
     * @param keyBox the encrypted key box
     * @param recipientPrivateKey the recipient's private sealing key
     * @return the decrypted Root Content Key bytes, or null if decryption fails
     */
    public suspend fun decryptKeyBox(
        keyBox: EncryptedKeyBox,
        recipientPrivateKey: SealPrivateKey,
    ): ByteArray? {
        return runCatching {
            val associatedData = "lava:root-key:${rootId.value}:${keyBox.epoch}".encodeToByteArray()
            SealedBox.open(recipientPrivateKey, keyBox.sealedBytes, associatedData)
        }
            .getOrNull()
    }

    /**
     * Merge remote policy state into this instance.
     *
     * This applies the union of both peers' member LWWMaps and key distributions, ensuring
     * deterministic convergence. The higher epoch value wins. Epoch key stores are merged to
     * preserve historical decryption capability.
     *
     * @param remoteMembers the remote peer's member LWWMap
     * @param remoteEpoch the remote peer's active key epoch
     * @param remoteKeyDistribution the remote peer's key distribution map
     * @param remoteEpochKeyStore the remote peer's epoch key store (optional)
     * @param remoteDeviceSealAnnouncements the remote peer's device seal announcements (optional)
     * @return true if any changes were applied during the merge
     */
    public fun merge(
        remoteMembers: LWWMap<String, MemberPolicy>,
        remoteEpoch: Long,
        remoteKeyDistribution: Map<String, EncryptedKeyBox>,
        remoteEpochKeyStore: List<EpochKeyRecord> = emptyList(),
        remoteDeviceSealAnnouncements: Map<String, DeviceSealAnnouncement> = emptyMap(),
        remoteDelegations: Map<String, AgentDelegationRecord> = emptyMap(),
        remotePublishedRevocations: Map<String, String> = emptyMap(),
    ): Boolean =
        mergeIntoRootAccessPolicy(
            target = this,
            remoteMembers = remoteMembers,
            remoteEpoch = remoteEpoch,
            remoteKeyDistribution = remoteKeyDistribution,
            remoteEpochKeyStore = remoteEpochKeyStore,
            remoteDeviceSealAnnouncements = remoteDeviceSealAnnouncements,
            remoteDelegations = remoteDelegations,
            remotePublishedRevocations = remotePublishedRevocations,
        )

    internal suspend fun findAgentGraphFromDelegations(agentPersonaId: PersonaId): PersonaGraph? {
        val record =
            delegations.values.firstOrNull {
                it.agentPersonaId == agentPersonaId.value && isActiveDelegation(it)
            } ?: return null
        return buildPersonaGraphFromWires(record.agentStatementsWireHex, agentPersonaId)
    }

    /**
     * Compact the policy state when operations are causally stable across active peers.
     *
     * Purges revoked members and outdated key allocations from operational memory.
     *
     * @param stableLamport the Lamport timestamp threshold for causal stability
     * @return true if any tombstoned state was purged
     */
    public fun compact(stableLamport: Long): Boolean = compactRootAccessPolicy(this, stableLamport)

    public companion object {
        public const val MAX_ACTIVE_DEVICES_PER_USER: Int = 32

        /** Create a new [RootAccessPolicy] with the owner as the sole initial member. */
        public fun create(
            replicaId: ReplicaId,
            rootId: RootId,
            ownerId: String,
        ): RootAccessPolicy {
            return RootAccessPolicy(rootId = rootId, ownerId = ownerId).also { policy ->
                policy.lamportClock = 1
                val ownerPolicy =
                    MemberPolicy(role = AccessRole.Owner, addedAt = 1, addedBy = ownerId)
                val patch = policy.members.set(replicaId, 1, ownerId, ownerPolicy)
                policy.members = policy.members.piece(patch.delta)
            }
        }

        public fun create(
            replicaId: ReplicaId,
            rootId: RootId,
            ownerId: PersonaId,
        ): RootAccessPolicy = create(replicaId, rootId, ownerId.value)

        /** Generate a fresh 32-byte symmetric Root Content Key. */
        public suspend fun generateRootContentKey(): ByteArray = CryptographyRandom.nextBytes(32)

        /** Serialize the policy state to JSON bytes for durable storage or replication. */
        public fun serialize(policy: RootAccessPolicy): ByteArray =
            serializeRootAccessPolicy(policy)

        /** Deserialize a [RootAccessPolicy] from JSON bytes. */
        public fun deserialize(bytes: ByteArray): RootAccessPolicy =
            deserializeRootAccessPolicy(bytes)
    }
}

internal fun ByteArray.toHexString(): String =
    joinToString("") { byte ->
        val hexChars = "0123456789abcdef"
        hexChars[(byte.toInt() ushr 4) and 0xF].toString() +
            hexChars[byte.toInt() and 0xF].toString()
    }

internal fun String.hexToByteArray(): ByteArray {
    require(length % 2 == 0) { "Hex string must have even length" }
    return chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
