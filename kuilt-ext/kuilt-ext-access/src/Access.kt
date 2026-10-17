package us.tractat.kuilt.ext.access

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.ChaCha20Poly1305
import dev.whyoleg.cryptography.algorithms.XDH
import kotlinx.io.bytestring.ByteString
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.random.Random

/**
 * Role assigned to a member in a [RootAccessPolicy].
 */
public enum class AccessRole {
    Owner,
    Editor,
    Viewer,
}

/**
 * Policy entry for a single member recorded in a [RootAccessPolicy].
 *
 * The [role] determines what operations the member may perform on root content.
 * [addedAt] is the Lamport timestamp when the membership was created.
 * [addedBy] identifies the owner who granted this membership.
 */
@Serializable
public data class MemberPolicy(
    val role: AccessRole,
    val addedAt: Long,
    val addedBy: ByteArray,
)

/**
 * An X25519-encapsulated symmetric payload distributing the active Root Content Key
 * to an authorized collaborator's User Master Public Key.
 *
 * The sender performs an X25519 ECDH with the recipient's public key to derive a shared
 * secret, then encrypts the Root Content Key with ChaCha20-Poly1305 using that shared secret.
 *
 * [epoch] is the monotonically increasing generation number for the Root Content Key.
 * [ephemeralSenderPubKey] is the sender's X25519 ephemeral public key used for this encapsulation.
 * [ciphertext] is the ChaCha20-Poly1305 encrypted Root Content Key (includes authentication tag).
 * [nonce] is the 12-byte IV used for the AEAD encryption.
 */
@Serializable
public data class EncryptedKeyBox(
    val epoch: Long,
    val ephemeralSenderPubKey: ByteArray,
    val ciphertext: ByteArray,
    val nonce: ByteArray,
)

/**
 * A root-level replicated access control declaration defining authorized User Master Identities
 * and their assigned roles (Owner, Editor, Viewer).
 *
 * This CRDT uses an LWWMap to store member policies keyed by the hex-encoded User Master Public Key.
 * The most recent role assignment wins on concurrent updates, providing deterministic convergence.
 *
 * [rootId] identifies the root this policy governs.
 * [ownerId] is the hex-encoded User Master Public Key of the root creator (immutable owner).
 * [members] maps each member's hex-encoded public key to their [MemberPolicy].
 * [activeEpoch] is the current key epoch generation number.
 * [keyDistribution] maps each member's hex-encoded public key to their [EncryptedKeyBox].
 * [lamportClock] tracks the causal ordering of policy mutations.
 */
public class RootAccessPolicy(
    public val rootId: String,
    public val ownerId: ByteArray,
    initialMembers: LWWMap<String, MemberPolicy> = LWWMap.empty(),
    initialActiveEpoch: Long = 1L,
    initialKeyDistribution: Map<String, EncryptedKeyBox> = emptyMap(),
    initialLamportClock: Long = 0L,
) {
    public var members: LWWMap<String, MemberPolicy> = initialMembers
        private set

    public var activeEpoch: Long = initialActiveEpoch
        private set

    private val keyDistribution: MutableMap<String, EncryptedKeyBox> =
        initialKeyDistribution.toMutableMap()

    public var lamportClock: Long = initialLamportClock
        private set

    private val xdh = CryptographyProvider.Default.get(XDH)
    private val chacha = CryptographyProvider.Default.get(ChaCha20Poly1305)

    /** The hex-encoded owner public key for display and serialization. */
    public val ownerIdHex: String = ownerId.toHexString()

    /** Current set of member public keys (hex-encoded). */
    public val memberKeys: Set<String>
        get() = members.entries.keys.toSet()

    /**
     * Add a member to this root's access policy with the specified role.
     *
     * This generates a new [EncryptedKeyBox] for the member by performing X25519 ECDH
     * with their public key and encrypting the current Root Content Key.
     *
     * @param replicaId the local replica identifier for CRDT ordering
     * @param memberEncryptionPublicKey the member's X25519 public key (raw bytes)
     * @param role the access role to assign
     * @param rootContentKey the symmetric Root Content Key to encrypt for the member
     * @return the newly created [EncryptedKeyBox] for this member
     */
    public fun addMember(
        replicaId: String,
        memberEncryptionPublicKey: ByteArray,
        role: AccessRole,
        rootContentKey: ByteArray,
    ): EncryptedKeyBox {
        lamportClock++
        val memberKeyHex = memberEncryptionPublicKey.toHexString()

        val policy = MemberPolicy(
            role = role,
            addedAt = lamportClock,
            addedBy = ownerId,
        )
        val patch = members.set(ReplicaId(replicaId), lamportClock, memberKeyHex, policy)
        members = members.piece(patch.delta)

        val keyBox = encryptKeyBox(rootContentKey, activeEpoch, memberEncryptionPublicKey)
        keyDistribution[memberKeyHex] = keyBox
        return keyBox
    }

    /**
     * Update an existing member's role.
     *
     * @param replicaId the local replica identifier for CRDT ordering
     * @param memberKeyHex the hex-encoded member public key
     * @param newRole the new role to assign
     */
    public fun updateMemberRole(
        replicaId: String,
        memberKeyHex: String,
        newRole: AccessRole,
    ) {
        lamportClock++
        val current = members[memberKeyHex]
            ?: throw IllegalArgumentException("Member not found: $memberKeyHex")

        val updated = MemberPolicy(
            role = newRole,
            addedAt = current.addedAt,
            addedBy = current.addedBy,
        )
        val patch = members.set(ReplicaId(replicaId), lamportClock, memberKeyHex, updated)
        members = members.piece(patch.delta)
    }

    /**
     * Remove a member from this root's access policy.
     *
     * This removes the member's policy entry and their key box.
     * Note: Full forward secrecy requires advancing the key epoch (ticket #13).
     *
     * @param replicaId the local replica identifier for CRDT ordering
     * @param memberKeyHex the hex-encoded member public key to remove
     * @return true if the member was removed
     */
    public fun removeMember(
        replicaId: String,
        memberKeyHex: String,
    ): Boolean {
        if (memberKeyHex !in members.entries) return false

        lamportClock++
        val patch = members.remove(ReplicaId(replicaId), lamportClock, memberKeyHex)
        members = members.piece(patch.delta)
        keyDistribution.remove(memberKeyHex)
        return true
    }

    /**
     * Get the role assigned to a member, or null if they are not a member.
     */
    public fun getRole(memberKeyHex: String): AccessRole? = members[memberKeyHex]?.role

    /**
     * Check if a member is authorized to access this root.
     */
    public fun isMember(memberKeyHex: String): Boolean = memberKeyHex in members.entries

    /**
     * Check if a member has write permission (Owner or Editor).
     */
    public fun canWrite(memberKeyHex: String): Boolean {
        val role = members[memberKeyHex]?.role ?: return false
        return role == AccessRole.Owner || role == AccessRole.Editor
    }

    /**
     * Get the encrypted key box for a member, if one exists.
     */
    public fun getKeyBox(memberKeyHex: String): EncryptedKeyBox? = keyDistribution[memberKeyHex]

    /**
     * Decrypt an [EncryptedKeyBox] using the recipient's X25519 private key
     * to recover the Root Content Key.
     *
     * @param keyBox the encrypted key box
     * @param recipientPrivateKey the recipient's X25519 private key
     * @return the decrypted Root Content Key bytes, or null if decryption fails
     */
    @OptIn(DelicateCryptographyApi::class)
    public fun decryptKeyBox(
        keyBox: EncryptedKeyBox,
        recipientPrivateKey: XDH.PrivateKey,
    ): ByteArray? {
        return try {
            val senderPublicKey = xdh.publicKeyDecoder(XDH.Curve.X25519)
                .decodeFromByteArrayBlocking(XDH.PublicKey.Format.RAW, keyBox.ephemeralSenderPubKey)

            val sharedSecret = recipientPrivateKey.sharedSecretGenerator()
                .generateSharedSecretBlocking(senderPublicKey)

            val contentKey = deriveContentKey(sharedSecret)
            val cipher = chacha.keyDecoder().decodeFromByteArrayBlocking(
                ChaCha20Poly1305.Key.Format.RAW,
                contentKey
            )

            cipher.cipher().decryptWithIvBlocking(keyBox.nonce, keyBox.ciphertext)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Merge remote policy state into this instance.
     *
     * This applies the union of both peers' member LWWMaps and key distributions,
     * ensuring deterministic convergence. The higher epoch value wins.
     *
     * @param remoteMembers the remote peer's member LWWMap
     * @param remoteEpoch the remote peer's active key epoch
     * @param remoteKeyDistribution the remote peer's key distribution map
     * @return true if any changes were applied during the merge
     */
    public fun merge(
        remoteMembers: LWWMap<String, MemberPolicy>,
        remoteEpoch: Long,
        remoteKeyDistribution: Map<String, EncryptedKeyBox>,
    ): Boolean {
        val mergedMembers = members.piece(remoteMembers)
        val membersChanged = mergedMembers !== members

        val epochChanged = remoteEpoch > activeEpoch

        val distChanged = keyDistribution.entries.any { (k, v) ->
            remoteKeyDistribution[k] != v
        } || remoteKeyDistribution.any { (k, _) -> k !in keyDistribution }

        members = mergedMembers
        if (epochChanged) {
            activeEpoch = remoteEpoch
        }
        keyDistribution.putAll(remoteKeyDistribution)

        return membersChanged || epochChanged || distChanged
    }

    /**
     * Return the key distribution map for merging purposes.
     */
    public fun getKeyDistribution(): Map<String, EncryptedKeyBox> = keyDistribution.toMap()

    // -- Internal crypto helpers --

    /**
     * Encrypt the Root Content Key for a recipient using X25519 ECDH + ChaCha20-Poly1305.
     */
    @OptIn(DelicateCryptographyApi::class)
    private fun encryptKeyBox(
        rootContentKey: ByteArray,
        epoch: Long,
        recipientPublicKeyBytes: ByteArray,
    ): EncryptedKeyBox {
        val ephemeralKeyPair = xdh.keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()

        val recipientPublicKey = xdh.publicKeyDecoder(XDH.Curve.X25519)
            .decodeFromByteArrayBlocking(XDH.PublicKey.Format.RAW, recipientPublicKeyBytes)

        val sharedSecret = ephemeralKeyPair.privateKey.sharedSecretGenerator()
            .generateSharedSecretBlocking(recipientPublicKey)

        val contentKey = deriveContentKey(sharedSecret)
        val cipher = chacha.keyDecoder().decodeFromByteArrayBlocking(
            ChaCha20Poly1305.Key.Format.RAW,
            contentKey
        )

        val nonceBytes = ByteArray(12).also { Random.nextBytes(it) }

        val ciphertext = cipher.cipher().encryptWithIvBlocking(nonceBytes, rootContentKey)

        return EncryptedKeyBox(
            epoch = epoch,
            ephemeralSenderPubKey = ephemeralKeyPair.publicKey.encodeToByteArrayBlocking(
                XDH.PublicKey.Format.RAW
            ),
            ciphertext = ciphertext,
            nonce = nonceBytes,
        )
    }

    /**
     * Derive a ChaCha20-Poly1305 content key (32 bytes) from an X25519 shared secret.
     *
     * Uses a simple truncation of the shared secret bytes, which is sufficient for
     * key encapsulation where the shared secret is already 32 bytes for X25519.
     * For production use, HKDF would be preferred.
     */
    private fun deriveContentKey(sharedSecret: ByteString): ByteArray {
        return sharedSecret.toByteArray()
    }

    public companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * Create a new [RootAccessPolicy] with the owner as the sole initial member.
         */
        public fun create(
            replicaId: String,
            rootId: String,
            ownerId: ByteArray,
        ): RootAccessPolicy {
            return RootAccessPolicy(
                rootId = rootId,
                ownerId = ownerId,
            ).also { policy ->
                policy.lamportClock = 1
                val ownerPolicy = MemberPolicy(
                    role = AccessRole.Owner,
                    addedAt = 1,
                    addedBy = ownerId,
                )
                val patch = policy.members.set(
                    ReplicaId(replicaId),
                    1,
                    ownerId.toHexString(),
                    ownerPolicy
                )
                policy.members = policy.members.piece(patch.delta)
            }
        }

        /**
         * Generate a fresh 32-byte symmetric Root Content Key.
         */
        public fun generateRootContentKey(): ByteArray {
            return chacha@CryptographyProvider.Default.get(ChaCha20Poly1305)
                .keyGenerator().generateKeyBlocking()
                .encodeToByteArrayBlocking(ChaCha20Poly1305.Key.Format.RAW)
        }

        /**
         * Serialize the policy state to JSON bytes for durable storage or replication.
         */
        public fun serialize(policy: RootAccessPolicy): ByteArray {
            val state = PolicySnapshot(
                rootId = policy.rootId,
                ownerId = policy.ownerId.toHexString(),
                membersJson = json.encodeToString(
                    LWWMap.serializer(String.serializer(), MemberPolicy.serializer()),
                    policy.members
                ),
                activeEpoch = policy.activeEpoch,
                keyDistributionJson = json.encodeToString(
                    MapSerializer(String.serializer(), EncryptedKeyBox.serializer()),
                    policy.getKeyDistribution()
                ),
                lamportClock = policy.lamportClock,
            )
            return json.encodeToString(state).encodeToByteArray()
        }

        /**
         * Deserialize a [RootAccessPolicy] from JSON bytes.
         */
        public fun deserialize(bytes: ByteArray): RootAccessPolicy {
            val state = json.decodeFromString<PolicySnapshot>(bytes.decodeToString())
            val members = json.decodeFromString<LWWMap<String, MemberPolicy>>(
                LWWMap.serializer(String.serializer(), MemberPolicy.serializer()),
                state.membersJson
            )
            val keyDistribution = json.decodeFromString<Map<String, EncryptedKeyBox>>(
                MapSerializer(String.serializer(), EncryptedKeyBox.serializer()),
                state.keyDistributionJson
            )
            return RootAccessPolicy(
                rootId = state.rootId,
                ownerId = state.ownerId.hexToByteArray(),
                initialMembers = members,
                initialActiveEpoch = state.activeEpoch,
                initialKeyDistribution = keyDistribution,
                initialLamportClock = state.lamportClock,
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
)

internal fun ByteArray.toHexString(): String = joinToString("") { byte ->
    val hexChars = "0123456789abcdef"
    hexChars[(byte.toInt() ushr 4) and 0xF].toString() + hexChars[byte.toInt() and 0xF].toString()
}

internal fun String.hexToByteArray(): ByteArray {
    require(length % 2 == 0) { "Hex string must have even length" }
    return chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
