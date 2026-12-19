@file:Suppress("TooManyFunctions", "LongMethod")

package io.github.ptitjes.lava.core.access

import dev.whyoleg.cryptography.random.CryptographyRandom
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.toRootId
import io.github.ptitjes.lava.core.identity.ContactCard
import io.github.ptitjes.lava.core.identity.DeviceSealAnnouncement
import kotlin.jvm.JvmName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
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
import us.tractat.kuilt.seal.SealPublicKey
import us.tractat.kuilt.seal.SealedBox

/** Role assigned to a member in a [RootAccessPolicy]. */
public typealias AccessRole = io.github.ptitjes.lava.core.foundation.AccessRole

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
)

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
) : Quilted<RootAccessPolicy> {

    public val ownerPersonaId: PersonaId?
        get() = PersonaId.parse(ownerId)

    public fun getKeyDistribution(): Map<String, EncryptedKeyBox> = keyDistribution

    override fun causalDots(): Set<Dot> = members.causalDots()

    override fun causalFloor(): VersionVector = members.causalFloor()

    override fun piece(other: RootAccessPolicy): RootAccessPolicy {
        val mergedMembers = members.piece(other.members)
        val mergedEpoch = maxOf(activeEpoch, other.activeEpoch)
        val mergedLamport = maxOf(lamportClock, other.lamportClock)

        val mergedAnnouncements =
            mergeDeviceAnnouncements(
                local = deviceSealAnnouncements,
                remote = other.deviceSealAnnouncements,
                mergedMembers = mergedMembers,
            )
        val mergedDistribution =
            mergeKeyDistribution(
                local = keyDistribution,
                remote = other.keyDistribution,
                revokedDidKeys =
                    revokedDeviceKeys(
                        deviceSealAnnouncements + other.deviceSealAnnouncements,
                        mergedMembers,
                    ),
            )

        val mergedEpochKeys =
            (epochKeyStore + other.epochKeyStore).distinctBy { it.epoch }.sortedBy { it.epoch }

        return RootAccessPolicy(
            rootId = rootId,
            ownerId = ownerId,
            members = mergedMembers,
            activeEpoch = mergedEpoch,
            deviceSealAnnouncements = mergedAnnouncements,
            keyDistribution = mergedDistribution,
            lamportClock = mergedLamport,
            epochKeyStore = mergedEpochKeys,
        )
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
        return result
    }

    private fun compareByteArrays(a: ByteArray, b: ByteArray): Int {
        val minLen = minOf(a.size, b.size)
        for (i in 0 until minLen) {
            val cmp = (a[i].toInt() and 0xFF).compareTo(b[i].toInt() and 0xFF)
            if (cmp != 0) return cmp
        }
        return a.size.compareTo(b.size)
    }

    /** Current set of member Persona IDs. */
    public val memberIds: Set<String>
        get() = members.entries.keys.toSet()

    /** Current set of member keys (alias for [memberIds]). */
    public val memberKeys: Set<String>
        get() = memberIds

    /**
     * Add a member keyed by [memberPersonaId] and immediately seal initial [EncryptedKeyBox]es for
     * every verified [DeviceSealAnnouncement] (checked against [personaGraph] / [personaCache]).
     */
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
        val policy =
            MemberPolicy(
                role = role,
                addedAt = lamportClock,
                addedBy = ownerId,
            )
        val patch = members.set(replicaId, lamportClock, memberPersonaId, policy)
        members = members.piece(patch.delta)

        if (announcements.isEmpty() || rootContentKey.isEmpty()) {
            return emptyList()
        }

        val createdBoxes = mutableListOf<EncryptedKeyBox>()
        val newDist = keyDistribution.toMutableMap()
        val newAnnouncements = this.deviceSealAnnouncements.toMutableMap()

        for (announcement in announcements) {
            if (announcement.payload.personaId != memberPersonaId) continue
            if (!announcement.verify(graph = personaGraph, cache = personaCache)) continue
            val sealKey = runCatching { announcement.sealPublicKey() }.getOrNull() ?: continue
            val existingCount =
                newAnnouncements.values.count { it.payload.personaId == memberPersonaId }
            val didKey = announcement.payload.deviceDidKey
            if (
                existingCount >= MAX_ACTIVE_DEVICES_PER_USER &&
                    !newAnnouncements.containsKey(didKey)
            ) {
                continue
            }
            newAnnouncements[didKey] = announcement
            val keyBox = encryptKeyBox(rootContentKey, activeEpoch, sealKey.encoded())
            newDist[didKey] = keyBox
            createdBoxes.add(keyBox)
        }

        this.deviceSealAnnouncements = newAnnouncements
        this.keyDistribution = newDist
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

    /**
     * Publish a collaborator's [DeviceSealAnnouncement] directly into the policy.
     *
     * Validates that the persona is an active member, that the announcement signature and key
     * validity check out against [personaGraph] / [personaCache], and that the persona does not
     * exceed [MAX_ACTIVE_DEVICES_PER_USER].
     */
    public suspend fun publishDeviceSealAnnouncement(
        announcement: DeviceSealAnnouncement,
        personaGraph: PersonaGraph? = null,
        personaCache: PersonaCache? = null,
    ): Boolean {
        val personaId = announcement.payload.personaId
        if (!isActiveMember(personaId)) return false
        if (!announcement.verify(graph = personaGraph, cache = personaCache)) return false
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
     * Seal an [EncryptedKeyBox] at [activeEpoch] for any active member's verified
     * [DeviceSealAnnouncement] that does not yet have a box for the current epoch.
     */
    public suspend fun sealMissingKeyBoxesForActiveDevices(
        rootContentKey: ByteArray,
        personaCache: PersonaCache? = null,
        personaGraphs: Map<String, PersonaGraph> = emptyMap(),
    ): List<EncryptedKeyBox> {
        if (rootContentKey.isEmpty()) return emptyList()
        val created = mutableListOf<EncryptedKeyBox>()
        val newDist = keyDistribution.toMutableMap()
        val validAnnouncements = mutableMapOf<String, DeviceSealAnnouncement>()

        for ((didKey, announcement) in deviceSealAnnouncements) {
            val personaId = announcement.payload.personaId
            if (!isActiveMember(personaId)) continue
            val graph =
                personaGraphs[personaId] ?: announcement.personaId.let { personaCache?.graph(it) }
            if (!announcement.verify(graph = graph, cache = personaCache)) continue
            validAnnouncements[didKey] = announcement
            val existing = newDist[didKey]
            if (existing == null || existing.epoch < activeEpoch) {
                val sealKey = runCatching { announcement.sealPublicKey() }.getOrNull() ?: continue
                val box = encryptKeyBox(rootContentKey, activeEpoch, sealKey.encoded())
                newDist[didKey] = box
                created.add(box)
            }
        }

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
    @Suppress("CyclomaticComplexMethod")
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

        // Mark the member as revoked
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

        // Advance the epoch
        val previousEpoch = activeEpoch
        activeEpoch++

        // Remove all device seal announcements belonging to the revoked persona
        val revokedUserDidKeys =
            deviceSealAnnouncements
                .filter { (_, announcement) ->
                    announcement.payload.personaId == actualMemberId ||
                        announcement.payload.personaId == memberPersonaId
                }
                .keys
        deviceSealAnnouncements = deviceSealAnnouncements.filterKeys { it !in revokedUserDidKeys }

        // Verify remaining active device announcements against PersonaGraph / PersonaCache and
        // re-seal the fresh Root Content Key for each valid device.
        val verifiedAnnouncements = mutableMapOf<String, DeviceSealAnnouncement>()
        val newKeyBoxes = mutableMapOf<String, EncryptedKeyBox>()
        for ((didKey, announcement) in deviceSealAnnouncements) {
            val targetPersonaId = announcement.payload.personaId
            if (targetPersonaId == actualMemberId || targetPersonaId == memberPersonaId) continue
            if (!isActiveMember(targetPersonaId)) continue

            val graph =
                personaGraphs[targetPersonaId]
                    ?: runCatching { announcement.personaId }
                        .getOrNull()
                        ?.let { personaCache?.graph(it) }
            if (!announcement.verify(graph = graph, cache = personaCache)) continue

            val sealKey = runCatching { announcement.sealPublicKey() }.getOrNull() ?: continue
            verifiedAnnouncements[didKey] = announcement
            newKeyBoxes[didKey] = encryptKeyBox(newRootContentKey, activeEpoch, sealKey.encoded())
        }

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

    /** Verify that a commit author (by [PersonaId]) is authorized to write to this root. */
    public fun verifyCommitAuthorized(authorPersonaId: String): CommitAuthorizationResult {
        val policy =
            members[authorPersonaId]
                ?: return CommitAuthorizationResult.Rejected(RejectionReason.NotMember)

        if (policy.revokedAt != null) {
            return CommitAuthorizationResult.Rejected(RejectionReason.Revoked)
        }

        if (policy.role == AccessRole.Viewer) {
            return CommitAuthorizationResult.Rejected(RejectionReason.ViewerCannotWrite)
        }

        return CommitAuthorizationResult.Authorized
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

    /** Get the role assigned to a member, or null if they are not a member. */
    public fun getRole(memberPersonaId: String): AccessRole? = members[memberPersonaId]?.role

    /** Check if a member is authorized to access this root. */
    public fun isMember(memberPersonaId: String): Boolean = memberPersonaId in members.entries

    /**
     * Check if a member has write permission (Owner or Editor).
     *
     * Revoked members are always treated as unable to write, regardless of their assigned role.
     */
    public fun canWrite(memberPersonaId: String): Boolean {
        val policy = members[memberPersonaId] ?: return false
        if (policy.revokedAt != null) return false
        return policy.role == AccessRole.Owner || policy.role == AccessRole.Editor
    }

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
    ): Boolean {
        val mergedMembers = members.piece(remoteMembers)
        val membersChanged = mergedMembers != members
        val epochChanged = remoteEpoch > activeEpoch
        val cappedAnnouncements =
            mergeDeviceAnnouncements(
                local = deviceSealAnnouncements,
                remote = remoteDeviceSealAnnouncements,
                mergedMembers = mergedMembers,
            )
        val announcementsChanged = cappedAnnouncements != deviceSealAnnouncements
        val mergedDistribution =
            mergeKeyDistribution(
                local = keyDistribution,
                remote = remoteKeyDistribution,
                revokedDidKeys =
                    revokedDeviceKeys(
                        deviceSealAnnouncements + remoteDeviceSealAnnouncements,
                        mergedMembers,
                    ),
            )
        val distChanged = mergedDistribution != keyDistribution
        val mergedEpochKeys =
            (epochKeyStore + remoteEpochKeyStore).distinctBy { it.epoch }.sortedBy { it.epoch }
        val epochKeysChanged = mergedEpochKeys != epochKeyStore

        members = mergedMembers
        if (epochChanged) {
            activeEpoch = remoteEpoch
        }
        deviceSealAnnouncements = cappedAnnouncements
        keyDistribution = mergedDistribution
        epochKeyStore = mergedEpochKeys

        return membersChanged ||
            epochChanged ||
            distChanged ||
            epochKeysChanged ||
            announcementsChanged
    }

    private fun revokedDeviceKeys(
        allAnnouncements: Map<String, DeviceSealAnnouncement>,
        mergedMembers: LWWMap<String, MemberPolicy>,
    ): Set<String> =
        allAnnouncements.values
            .filter { mergedMembers[it.payload.personaId]?.revokedAt != null }
            .map { it.payload.deviceDidKey }
            .toSet()

    private fun mergeDeviceAnnouncements(
        local: Map<String, DeviceSealAnnouncement>,
        remote: Map<String, DeviceSealAnnouncement>,
        mergedMembers: LWWMap<String, MemberPolicy>,
    ): Map<String, DeviceSealAnnouncement> {
        val byDevice = mutableMapOf<String, DeviceSealAnnouncement>()
        for (didKey in local.keys + remote.keys) {
            val a = local[didKey]
            val b = remote[didKey]
            val chosen =
                when {
                    a == null -> b!!
                    b == null -> a
                    a.payload.issuedAtMillis > b.payload.issuedAtMillis -> a
                    b.payload.issuedAtMillis > a.payload.issuedAtMillis -> b
                    else -> if (a.signatureHex >= b.signatureHex) a else b
                }
            if (mergedMembers[chosen.payload.personaId]?.revokedAt == null) {
                byDevice[didKey] = chosen
            }
        }
        val announcementsByPersona = byDevice.values.groupBy { it.payload.personaId }
        val capped = mutableMapOf<String, DeviceSealAnnouncement>()
        for ((_, announcements) in announcementsByPersona) {
            announcements
                .sortedWith(
                    compareByDescending<DeviceSealAnnouncement> { it.payload.issuedAtMillis }
                        .thenBy { it.payload.deviceDidKey },
                )
                .take(MAX_ACTIVE_DEVICES_PER_USER)
                .forEach { capped[it.payload.deviceDidKey] = it }
        }
        return capped
    }

    private fun mergeKeyDistribution(
        local: Map<String, EncryptedKeyBox>,
        remote: Map<String, EncryptedKeyBox>,
        revokedDidKeys: Set<String> = emptySet(),
    ): Map<String, EncryptedKeyBox> {
        val merged = mutableMapOf<String, EncryptedKeyBox>()
        for (k in local.keys + remote.keys) {
            if (k in revokedDidKeys) continue
            val a = local[k]
            val b = remote[k]
            merged[k] =
                when {
                    a == null -> b!!
                    b == null -> a
                    a.epoch > b.epoch -> a
                    b.epoch > a.epoch -> b
                    else -> if (compareByteArrays(a.sealedBytes, b.sealedBytes) >= 0) a else b
                }
        }
        return merged
    }

    /**
     * Compact the policy state when operations are causally stable across active peers.
     *
     * Purges revoked members and outdated key allocations from operational memory.
     *
     * @param stableLamport the Lamport timestamp threshold for causal stability
     * @return true if any tombstoned state was purged
     */
    public fun compact(stableLamport: Long): Boolean {
        var changed = false
        val toRemove = mutableListOf<String>()
        for (entry in members.entries) {
            val policy = entry.value
            if (policy.revokedAt != null && policy.revokedAt <= stableLamport) {
                toRemove.add(entry.key)
            }
        }
        for (memberKeyHex in toRemove) {
            keyDistribution = keyDistribution - memberKeyHex
            val userDidKeys =
                deviceSealAnnouncements.filter { it.value.payload.personaId == memberKeyHex }.keys
            deviceSealAnnouncements = deviceSealAnnouncements.filterKeys { it !in userDidKeys }
            for (didKey in userDidKeys) {
                keyDistribution = keyDistribution - didKey
            }
            lamportClock++
            val patch = members.remove(ReplicaId("local"), lamportClock, memberKeyHex)
            members = members.piece(patch.delta)
            changed = true
        }
        return changed
    }

    // -- Internal crypto helpers --

    /** Encrypt the Root Content Key for a recipient using `kuilt-seal` SealedBox. */
    private suspend fun encryptKeyBox(
        rootContentKey: ByteArray,
        epoch: Long,
        recipientPublicKeyBytes: ByteArray,
    ): EncryptedKeyBox {
        val recipientPublicKey = SealPublicKey.decode(recipientPublicKeyBytes)
        val associatedData = "lava:root-key:${rootId.value}:$epoch".encodeToByteArray()
        val sealedBytes = SealedBox.seal(recipientPublicKey, rootContentKey, associatedData)
        return EncryptedKeyBox(
            epoch = epoch,
            sealedBytes = sealedBytes,
        )
    }

    public companion object {
        public const val MAX_ACTIVE_DEVICES_PER_USER: Int = 32

        private val json = Json { ignoreUnknownKeys = true }

        /** Create a new [RootAccessPolicy] with the owner as the sole initial member. */
        public fun create(
            replicaId: ReplicaId,
            rootId: RootId,
            ownerId: String,
        ): RootAccessPolicy {
            return RootAccessPolicy(
                    rootId = rootId,
                    ownerId = ownerId,
                )
                .also { policy ->
                    policy.lamportClock = 1
                    val ownerPolicy =
                        MemberPolicy(
                            role = AccessRole.Owner,
                            addedAt = 1,
                            addedBy = ownerId,
                        )
                    val patch =
                        policy.members.set(
                            replicaId,
                            1,
                            ownerId,
                            ownerPolicy,
                        )
                    policy.members = policy.members.piece(patch.delta)
                }
        }

        public fun create(
            replicaId: ReplicaId,
            rootId: RootId,
            ownerId: PersonaId,
        ): RootAccessPolicy = create(replicaId, rootId, ownerId.value)

        /** Generate a fresh 32-byte symmetric Root Content Key. */
        public suspend fun generateRootContentKey(): ByteArray {
            return CryptographyRandom.nextBytes(32)
        }

        /** Serialize the policy state to JSON bytes for durable storage or replication. */
        public fun serialize(policy: RootAccessPolicy): ByteArray {
            val state =
                PolicySnapshot(
                    rootId = policy.rootId.value,
                    ownerId = policy.ownerId,
                    membersJson =
                        json.encodeToString(
                            LWWMap.serializer(String.serializer(), MemberPolicy.serializer()),
                            policy.members,
                        ),
                    activeEpoch = policy.activeEpoch,
                    keyDistributionJson =
                        json.encodeToString(
                            MapSerializer(String.serializer(), EncryptedKeyBox.serializer()),
                            policy.keyDistribution,
                        ),
                    lamportClock = policy.lamportClock,
                    epochKeyStoreJson =
                        json.encodeToString(
                            ListSerializer(EpochKeyRecord.serializer()),
                            policy.epochKeyStore,
                        ),
                    deviceSealAnnouncementsJson =
                        json.encodeToString(
                            MapSerializer(String.serializer(), DeviceSealAnnouncement.serializer()),
                            policy.deviceSealAnnouncements,
                        ),
                )
            return json.encodeToString(state).encodeToByteArray()
        }

        /** Deserialize a [RootAccessPolicy] from JSON bytes. */
        public fun deserialize(bytes: ByteArray): RootAccessPolicy {
            val state = json.decodeFromString<PolicySnapshot>(bytes.decodeToString())
            val members =
                json.decodeFromString<LWWMap<String, MemberPolicy>>(
                    LWWMap.serializer(String.serializer(), MemberPolicy.serializer()),
                    state.membersJson,
                )
            val keyDistribution =
                json.decodeFromString<Map<String, EncryptedKeyBox>>(
                    MapSerializer(String.serializer(), EncryptedKeyBox.serializer()),
                    state.keyDistributionJson,
                )
            val epochKeyStore =
                json.decodeFromString<List<EpochKeyRecord>>(
                    ListSerializer(EpochKeyRecord.serializer()),
                    state.epochKeyStoreJson,
                )
            val deviceSealAnnouncements: Map<String, DeviceSealAnnouncement> =
                if (state.deviceSealAnnouncementsJson.isNotBlank()) {
                    runCatching {
                            json.decodeFromString(
                                MapSerializer(
                                    String.serializer(),
                                    DeviceSealAnnouncement.serializer(),
                                ),
                                state.deviceSealAnnouncementsJson,
                            )
                        }
                        .getOrDefault(emptyMap())
                } else {
                    emptyMap()
                }
            return RootAccessPolicy(
                rootId = state.rootId.toRootId(),
                ownerId = state.ownerId,
                members = members,
                activeEpoch = state.activeEpoch,
                deviceSealAnnouncements = deviceSealAnnouncements,
                keyDistribution = keyDistribution,
                lamportClock = state.lamportClock,
                epochKeyStore = epochKeyStore,
            )
        }
    }
}

@Serializable
private data class PolicySnapshot(
    val rootId: String,
    val ownerId: String,
    val membersJson: String,
    val activeEpoch: Long,
    val keyDistributionJson: String,
    val lamportClock: Long,
    val epochKeyStoreJson: String = "[]",
    val deviceSealAnnouncementsJson: String = "{}",
)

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
