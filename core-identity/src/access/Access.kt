@file:Suppress("TooManyFunctions", "LongMethod")

package io.github.ptitjes.lava.core.access

import dev.whyoleg.cryptography.random.CryptographyRandom
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.toRootId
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
import us.tractat.kuilt.seal.SealPrivateKey
import us.tractat.kuilt.seal.SealPublicKey
import us.tractat.kuilt.seal.SealedBox

/** Role assigned to a member in a [RootAccessPolicy]. */
public typealias AccessRole = io.github.ptitjes.lava.core.foundation.AccessRole

/**
 * Policy entry for a single member recorded in a [RootAccessPolicy].
 *
 * The [role] determines what operations the member may perform on root content. [addedAt] is the
 * Lamport timestamp when the membership was created. [addedBy] identifies the owner who granted
 * this membership. [revokedAt] is the Lamport timestamp when the membership was revoked, or null if
 * active.
 */
@Serializable
public data class MemberPolicy(
    val role: AccessRole,
    val addedAt: Long,
    val addedBy: ByteArray,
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
 * A root-level replicated access control declaration defining authorized User Master Identities and
 * their assigned roles (Owner, Editor, Viewer).
 *
 * This CRDT uses an LWWMap to store member policies keyed by the hex-encoded User Master Public
 * Key. The most recent role assignment wins on concurrent updates, providing deterministic
 * convergence.
 *
 * [rootId] identifies the root this policy governs. [ownerId] is the hex-encoded User Master Public
 * Key of the root creator (immutable owner). [members] maps each member's hex-encoded public key to
 * their [MemberPolicy]. [activeEpoch] is the current key epoch generation number. [keyDistribution]
 * maps each member's hex-encoded public key to their [EncryptedKeyBox]. [lamportClock] tracks the
 * causal ordering of policy mutations.
 */
public data class RootAccessPolicy(
    public val rootId: RootId,
    public val ownerId: ByteArray,
    public var members: LWWMap<String, MemberPolicy> = LWWMap.empty(),
    public var activeEpoch: Long = 1L,
    public var deviceSealAnnouncements: Map<String, DeviceSealAnnouncement> = emptyMap(),
    @get:JvmName("keyDistributionMap")
    public var keyDistribution: Map<String, EncryptedKeyBox> = emptyMap(),
    public var lamportClock: Long = 0L,
    public var epochKeyStore: List<EpochKeyRecord> = emptyList(),
) : Quilted<RootAccessPolicy> {

    public fun getKeyDistribution(): Map<String, EncryptedKeyBox> = keyDistribution

    override fun causalDots(): Set<Dot> = members.causalDots()

    override fun causalFloor(): VersionVector = members.causalFloor()

    override fun piece(other: RootAccessPolicy): RootAccessPolicy {
        val mergedMembers = members.piece(other.members)
        val mergedEpoch = maxOf(activeEpoch, other.activeEpoch)
        val mergedLamport = maxOf(lamportClock, other.lamportClock)

        val combinedAnnouncements = (deviceSealAnnouncements + other.deviceSealAnnouncements)
        val announcementsByPersona = combinedAnnouncements.values.groupBy { it.payload.personaId }
        val cappedAnnouncements = mutableMapOf<String, DeviceSealAnnouncement>()
        for ((_, announcements) in announcementsByPersona) {
            val sortedAnnouncements =
                announcements
                    .sortedByDescending { it.payload.issuedAtMillis }
                    .take(MAX_ACTIVE_DEVICES_PER_USER)
            for (a in sortedAnnouncements) {
                cappedAnnouncements[a.payload.deviceDidKey] = a
            }
        }

        val allKeys = keyDistribution.keys + other.keyDistribution.keys
        val mergedDistribution = mutableMapOf<String, EncryptedKeyBox>()
        for (k in allKeys) {
            val a = keyDistribution[k]
            val b = other.keyDistribution[k]
            val chosen =
                when {
                    a == null -> b!!
                    b == null -> a
                    a.epoch > b.epoch -> a
                    b.epoch > a.epoch -> b
                    else -> {
                        val cmp = compareByteArrays(a.sealedBytes, b.sealedBytes)
                        if (cmp >= 0) a else b
                    }
                }
            mergedDistribution[k] = chosen
        }

        val mergedEpochKeys =
            (epochKeyStore + other.epochKeyStore).distinctBy { it.epoch }.sortedBy { it.epoch }

        return RootAccessPolicy(
            rootId = rootId,
            ownerId = ownerId,
            members = mergedMembers,
            activeEpoch = mergedEpoch,
            deviceSealAnnouncements = cappedAnnouncements,
            keyDistribution = mergedDistribution,
            lamportClock = mergedLamport,
            epochKeyStore = mergedEpochKeys,
        )
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RootAccessPolicy) return false
        if (rootId != other.rootId) return false
        if (!ownerId.contentEquals(other.ownerId)) return false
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
        result = 31 * result + ownerId.contentHashCode()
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

    /** The hex-encoded owner public key for display and serialization. */
    public val ownerIdHex: String = ownerId.toHexString()

    /** Current set of member public keys (hex-encoded). */
    public val memberKeys: Set<String>
        get() = members.entries.keys.toSet()

    /**
     * Add a member to this root's access policy with the specified role.
     *
     * This generates a new [EncryptedKeyBox] for the member by sealing the current Root Content Key
     * to their public sealing key using `kuilt-seal` SealedBox.
     *
     * @param replicaId the local replica identifier for CRDT ordering
     * @param memberEncryptionPublicKey the member's public sealing key (SEC1 uncompressed bytes)
     * @param role the access role to assign
     * @param rootContentKey the symmetric Root Content Key to encrypt for the member
     * @return the newly created [EncryptedKeyBox] for this member
     */
    public suspend fun addMember(
        replicaId: ReplicaId,
        memberEncryptionPublicKey: ByteArray,
        role: AccessRole,
        rootContentKey: ByteArray,
    ): EncryptedKeyBox {
        lamportClock++
        val memberKeyHex = memberEncryptionPublicKey.toHexString()

        val policy =
            MemberPolicy(
                role = role,
                addedAt = lamportClock,
                addedBy = ownerId,
            )
        val patch = members.set(replicaId, lamportClock, memberKeyHex, policy)
        members = members.piece(patch.delta)

        val keyBox = encryptKeyBox(rootContentKey, activeEpoch, memberEncryptionPublicKey)
        keyDistribution = keyDistribution + (memberKeyHex to keyBox)
        return keyBox
    }

    public suspend fun addMember(
        replicaId: String,
        memberEncryptionPublicKey: ByteArray,
        role: AccessRole,
        rootContentKey: ByteArray,
    ): EncryptedKeyBox =
        addMember(ReplicaId(replicaId), memberEncryptionPublicKey, role, rootContentKey)

    public suspend fun addMemberWithAnnouncements(
        replicaId: ReplicaId,
        memberMasterPublicKeyHex: String,
        announcements: List<DeviceSealAnnouncement>,
        role: AccessRole,
        rootContentKey: ByteArray,
        fallbackEncryptionPublicKey: ByteArray? = null,
    ): List<EncryptedKeyBox> {
        lamportClock++
        val policy =
            MemberPolicy(
                role = role,
                addedAt = lamportClock,
                addedBy = ownerId,
            )
        val patch = members.set(replicaId, lamportClock, memberMasterPublicKeyHex, policy)
        members = members.piece(patch.delta)

        val createdBoxes = mutableListOf<EncryptedKeyBox>()
        val newDist = keyDistribution.toMutableMap()
        val newAnnouncements = this.deviceSealAnnouncements.toMutableMap()

        var addedAnyAnnouncement = false
        for (announcement in announcements) {
            if (!announcement.verify()) continue
            val didKey = announcement.payload.deviceDidKey
            newAnnouncements[didKey] = announcement
            val keyBox =
                encryptKeyBox(
                    rootContentKey,
                    activeEpoch,
                    announcement.payload.sealPublicKeyHex.hexToByteArray(),
                )
            newDist[didKey] = keyBox
            createdBoxes.add(keyBox)
            addedAnyAnnouncement = true
        }

        if (!addedAnyAnnouncement && fallbackEncryptionPublicKey != null) {
            val memberKeyHex = fallbackEncryptionPublicKey.toHexString()
            val keyBox = encryptKeyBox(rootContentKey, activeEpoch, fallbackEncryptionPublicKey)
            newDist[memberKeyHex] = keyBox
            createdBoxes.add(keyBox)
        }

        this.deviceSealAnnouncements = newAnnouncements
        this.keyDistribution = newDist
        return createdBoxes
    }

    /**
     * Publish a collaborator's [DeviceSealAnnouncement] directly into the policy.
     *
     * Validates that the announcement signature is valid and that the persona does not exceed
     * [MAX_ACTIVE_DEVICES_PER_USER].
     */
    public suspend fun publishDeviceSealAnnouncement(
        announcement: DeviceSealAnnouncement,
    ): Boolean {
        if (!announcement.verify()) return false
        val personaId = announcement.payload.personaId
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
     * Update an existing member's role.
     *
     * @param replicaId the local replica identifier for CRDT ordering
     * @param memberKeyHex the hex-encoded member public key
     * @param newRole the new role to assign
     */
    public fun updateMemberRole(
        replicaId: ReplicaId,
        memberKeyHex: String,
        newRole: AccessRole,
    ) {
        lamportClock++
        val current =
            members[memberKeyHex]
                ?: throw IllegalArgumentException("Member not found: $memberKeyHex")

        val updated =
            MemberPolicy(
                role = newRole,
                addedAt = current.addedAt,
                addedBy = current.addedBy,
            )
        val patch = members.set(replicaId, lamportClock, memberKeyHex, updated)
        members = members.piece(patch.delta)
    }

    public fun updateMemberRole(
        replicaId: String,
        memberKeyHex: String,
        newRole: AccessRole,
    ) {
        updateMemberRole(ReplicaId(replicaId), memberKeyHex, newRole)
    }

    /**
     * Remove a member from this root's access policy.
     *
     * This removes the member's policy entry and their key box. For forward secrecy, prefer
     * [revokeMemberWithRatchet], which also advances the key epoch and re-encrypts for remaining
     * members.
     *
     * @param replicaId the local replica identifier for CRDT ordering
     * @param memberKeyHex the hex-encoded member public key to remove
     * @return true if the member was removed
     */
    public fun removeMember(
        replicaId: ReplicaId,
        memberKeyHex: String,
    ): Boolean {
        if (memberKeyHex !in members.entries) return false

        lamportClock++
        val patch = members.remove(replicaId, lamportClock, memberKeyHex)
        members = members.piece(patch.delta)
        keyDistribution = keyDistribution - memberKeyHex
        return true
    }

    public fun removeMember(
        replicaId: String,
        memberKeyHex: String,
    ): Boolean = removeMember(ReplicaId(replicaId), memberKeyHex)

    /**
     * Revoke a member and ratchet the key epoch for forward secrecy.
     *
     * This marks the member as revoked in the policy (instead of removing them), advances the key
     * epoch, generates a fresh Root Content Key, and produces new [EncryptedKeyBox] instances for
     * all remaining active members.
     *
     * The previous epoch key is preserved in [epochKeyStore] so that historical commits encrypted
     * under the old epoch remain decryptable.
     *
     * @param replicaId the local replica identifier for CRDT ordering
     * @param memberKeyHex the hex-encoded member public key to revoke
     * @param newRootContentKey the fresh symmetric key for the new epoch
     * @return a [KeyRatchetResult] containing the new epoch, new key, and key boxes for remaining
     *   members
     */
    @Suppress("CyclomaticComplexMethod")
    public suspend fun revokeMemberWithRatchet(
        replicaId: ReplicaId,
        memberKeyHex: String,
        newRootContentKey: ByteArray,
    ): KeyRatchetResult {
        val current =
            members[memberKeyHex]
                ?: members.entries.entries
                    .firstOrNull {
                        it.key.startsWith(memberKeyHex) ||
                            it.key.equals(memberKeyHex, ignoreCase = true)
                    }
                    ?.value
                ?: throw IllegalArgumentException("Member not found: $memberKeyHex")

        val actualMemberKey =
            members.entries.entries
                .firstOrNull {
                    it.key == memberKeyHex ||
                        it.key.startsWith(memberKeyHex) ||
                        it.key.equals(memberKeyHex, ignoreCase = true)
                }
                ?.key ?: memberKeyHex

        // Mark the member as revoked
        lamportClock++
        val revokedPolicy =
            MemberPolicy(
                role = current.role,
                addedAt = current.addedAt,
                addedBy = current.addedBy,
                revokedAt = lamportClock,
            )
        val patch = members.set(replicaId, lamportClock, actualMemberKey, revokedPolicy)
        members = members.piece(patch.delta)

        // Advance the epoch
        val previousEpoch = activeEpoch
        activeEpoch++

        // Clean up revoked device certs
        val masterPubKeyBytes =
            runCatching { actualMemberKey.hexToByteArray() }.getOrNull()
                ?: runCatching { memberKeyHex.hexToByteArray() }.getOrNull()

        val revokedUserDidKeys =
            findRevokedUserDidKeys(actualMemberKey, memberKeyHex, masterPubKeyBytes)
        deviceSealAnnouncements = deviceSealAnnouncements.filterKeys { it !in revokedUserDidKeys }

        // Generate new key boxes for all remaining active members' devices and direct keys
        val newKeyBoxes = mutableMapOf<String, EncryptedKeyBox>()
        newKeyBoxes.putAll(
            reencryptForActiveDevices(
                newRootContentKey = newRootContentKey,
                actualMemberKey = actualMemberKey,
                memberKeyHex = memberKeyHex,
                masterPubKeyBytes = masterPubKeyBytes,
            ),
        )
        newKeyBoxes.putAll(
            reencryptForDirectKeys(
                newRootContentKey = newRootContentKey,
                actualMemberKey = actualMemberKey,
                memberKeyHex = memberKeyHex,
            ),
        )

        keyDistribution = newKeyBoxes

        return KeyRatchetResult(
            newEpoch = activeEpoch,
            previousEpoch = previousEpoch,
            newRootContentKey = newRootContentKey,
            keyBoxes = newKeyBoxes,
            revokedMember = actualMemberKey,
        )
    }

    private fun findRevokedUserDidKeys(
        actualMemberKey: String,
        memberKeyHex: String,
        @Suppress("UnusedParameter") masterPubKeyBytes: ByteArray?,
    ): Set<String> =
        deviceSealAnnouncements
            .filter { (_, announcement) ->
                announcement.payload.personaId == actualMemberKey ||
                    announcement.payload.personaId == memberKeyHex
            }
            .keys

    private suspend fun reencryptForActiveDevices(
        newRootContentKey: ByteArray,
        actualMemberKey: String,
        memberKeyHex: String,
        @Suppress("UnusedParameter") masterPubKeyBytes: ByteArray?,
    ): Map<String, EncryptedKeyBox> {
        val result = mutableMapOf<String, EncryptedKeyBox>()
        for ((didKey, announcement) in deviceSealAnnouncements) {
            val isMemberRevoked =
                members.entries.any { (k, pol) ->
                    pol.revokedAt != null &&
                        (k == announcement.payload.personaId ||
                            k == announcement.payload.deviceDidKey)
                }
            if (
                announcement.payload.personaId == actualMemberKey ||
                    announcement.payload.personaId == memberKeyHex ||
                    isMemberRevoked
            ) {
                continue
            }

            result[didKey] =
                encryptKeyBox(
                    newRootContentKey,
                    activeEpoch,
                    announcement.payload.sealPublicKeyHex.hexToByteArray(),
                )
        }
        return result
    }

    private suspend fun reencryptForDirectKeys(
        newRootContentKey: ByteArray,
        actualMemberKey: String,
        memberKeyHex: String,
    ): Map<String, EncryptedKeyBox> {
        val result = mutableMapOf<String, EncryptedKeyBox>()
        for (entry in members.entries) {
            val keyHex = entry.key
            val policy = entry.value
            if (policy.revokedAt != null) continue
            if (keyHex == actualMemberKey || keyHex == memberKeyHex) continue

            val hasDeviceAnnouncements =
                deviceSealAnnouncements.values.any { it.payload.personaId == keyHex }
            if (hasDeviceAnnouncements) continue

            val recipientPublicKey = runCatching { keyHex.hexToByteArray() }.getOrNull()
            if (recipientPublicKey != null) {
                val box = runCatching {
                    encryptKeyBox(newRootContentKey, activeEpoch, recipientPublicKey)
                }
                    .getOrNull()
                if (box != null) {
                    result[keyHex] = box
                }
            }
        }
        return result
    }

    public suspend fun revokeMemberWithRatchet(
        replicaId: String,
        memberKeyHex: String,
        newRootContentKey: ByteArray,
    ): KeyRatchetResult =
        revokeMemberWithRatchet(ReplicaId(replicaId), memberKeyHex, newRootContentKey)

    /**
     * Verify that a commit author is authorized to write to this root.
     *
     * Checks the author's public key against the access policy:
     * - Non-members are rejected with [RejectionReason.NotMember].
     * - Viewers are rejected with [RejectionReason.ViewerCannotWrite].
     * - Revoked members are rejected with [RejectionReason.Revoked].
     * - Active Editors and Owners are authorized.
     *
     * @param authorPublicKeyHex the hex-encoded public key of the commit author
     * @return a [CommitAuthorizationResult] indicating whether the commit is authorized
     */
    public fun verifyCommitAuthorized(authorPublicKeyHex: String): CommitAuthorizationResult {
        val policy =
            members[authorPublicKeyHex]
                ?: return CommitAuthorizationResult.Rejected(RejectionReason.NotMember)

        if (policy.revokedAt != null) {
            return CommitAuthorizationResult.Rejected(RejectionReason.Revoked)
        }

        if (policy.role == AccessRole.Viewer) {
            return CommitAuthorizationResult.Rejected(RejectionReason.ViewerCannotWrite)
        }

        return CommitAuthorizationResult.Authorized
    }

    /** Get the active (non-revoked) member keys. */
    public val activeMemberKeys: Set<String>
        get() = members.entries.filter { it.value.revokedAt == null }.keys.toSet()

    /** Check if a member is active (not revoked). */
    public fun isActiveMember(memberKeyHex: String): Boolean {
        val policy = members[memberKeyHex] ?: return false
        return policy.revokedAt == null
    }

    /** Get the role assigned to a member, or null if they are not a member. */
    public fun getRole(memberKeyHex: String): AccessRole? = members[memberKeyHex]?.role

    /** Check if a member is authorized to access this root. */
    public fun isMember(memberKeyHex: String): Boolean = memberKeyHex in members.entries

    /**
     * Check if a member has write permission (Owner or Editor).
     *
     * Revoked members are always treated as unable to write, regardless of their assigned role.
     */
    public fun canWrite(memberKeyHex: String): Boolean {
        val policy = members[memberKeyHex] ?: return false
        if (policy.revokedAt != null) return false
        return policy.role == AccessRole.Owner || policy.role == AccessRole.Editor
    }

    /** Get the encrypted key box for a member, if one exists. */
    public fun getKeyBox(memberKeyHex: String): EncryptedKeyBox? = keyDistribution[memberKeyHex]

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
     * @param remoteDeviceCertificates the remote peer's device certificates (optional)
     * @param remoteDeviceRevocations the remote peer's device revocations (optional)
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
        val membersChanged = mergedMembers !== members

        val epochChanged = remoteEpoch > activeEpoch

        val combinedAnnouncements = (deviceSealAnnouncements + remoteDeviceSealAnnouncements)
        val announcementsByPersona = combinedAnnouncements.values.groupBy { it.payload.personaId }
        val cappedAnnouncements = mutableMapOf<String, DeviceSealAnnouncement>()
        for ((_, announcements) in announcementsByPersona) {
            val sortedAnnouncements =
                announcements
                    .sortedByDescending { it.payload.issuedAtMillis }
                    .take(MAX_ACTIVE_DEVICES_PER_USER)
            for (a in sortedAnnouncements) {
                cappedAnnouncements[a.payload.deviceDidKey] = a
            }
        }

        val announcementsChanged = cappedAnnouncements != deviceSealAnnouncements

        val distChanged =
            keyDistribution.entries.any { (k, v) ->
                remoteKeyDistribution[k] != v
            } || remoteKeyDistribution.any { (k, _) -> k !in keyDistribution }

        val mergedEpochKeys =
            (epochKeyStore + remoteEpochKeyStore).distinctBy { it.epoch }.sortedBy { it.epoch }
        val epochKeysChanged = mergedEpochKeys != epochKeyStore

        members = mergedMembers
        if (epochChanged) {
            activeEpoch = remoteEpoch
        }
        deviceSealAnnouncements = cappedAnnouncements
        keyDistribution = keyDistribution + remoteKeyDistribution
        epochKeyStore = mergedEpochKeys

        return membersChanged ||
            epochChanged ||
            distChanged ||
            epochKeysChanged ||
            announcementsChanged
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
            ownerId: ByteArray,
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
                            ownerId.toHexString(),
                            ownerPolicy,
                        )
                    policy.members = policy.members.piece(patch.delta)
                }
        }

        /** Generate a fresh 32-byte symmetric Root Content Key. */
        public suspend fun generateRootContentKey(): ByteArray {
            return CryptographyRandom.nextBytes(32)
        }

        /** Serialize the policy state to JSON bytes for durable storage or replication. */
        public fun serialize(policy: RootAccessPolicy): ByteArray {
            val state =
                PolicySnapshot(
                    rootId = policy.rootId.value,
                    ownerId = policy.ownerId.toHexString(),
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
                ownerId = state.ownerId.hexToByteArray(),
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
