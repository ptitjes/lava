@file:Suppress("TooManyFunctions", "LongMethod")

package io.github.ptitjes.lava.core.identity

import dev.whyoleg.cryptography.BinarySize.Companion.bytes
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.CryptographyProviderApi
import dev.whyoleg.cryptography.algorithms.AES
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDH
import dev.whyoleg.cryptography.algorithms.EdDSA
import dev.whyoleg.cryptography.algorithms.HKDF
import dev.whyoleg.cryptography.algorithms.SHA256
import kotlin.time.Clock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import us.tractat.kuilt.identity.DeviceKey
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.DidKey
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.signApp
import us.tractat.kuilt.identity.verifyApp
import us.tractat.kuilt.seal.SealPrivateKey
import us.tractat.kuilt.seal.SealPublicKey

/**
 * Permanent User Master Identity represented by a long-lived Ed25519 keypair.
 *
 * The master identity is the root of trust for all device delegations. Losing a device never
 * compromises the master identity.
 */
public class UserIdentity(
    public val keyPair: EdDSA.KeyPair?,
    public val publicKeyBytes: ByteArray,
    public val privateKeyBytes: ByteArray? = null,
) {
    private val eddsa = CryptographyProvider.Default.get(EdDSA)

    public val isReadOnly: Boolean
        get() = keyPair == null || privateKeyBytes == null

    /** Human-readable identifier derived from the public key (first 16 hex chars). */
    public val userId: String = publicKeyBytes.toHexString().take(16)

    /**
     * Issue a [DeviceCertificate] delegating authority to a device's DidKey and SealPublicKey.
     *
     * The certificate is signed by the user's master private key, binding the device's DidKey and
     * SealPublicKey to this user identity.
     */
    public suspend fun issueDeviceCertificate(
        deviceDidKey: String,
        deviceSealPublicKey: ByteArray,
        issuedAt: Long = Clock.System.now().toEpochMilliseconds(),
    ): DeviceCertificate {
        val signingKeyPair =
            checkNotNull(keyPair) { "Master private key required to issue device certificate" }
        val certPayload =
            DeviceCertificatePayload(
                userId = userId,
                deviceDidKey = deviceDidKey,
                deviceSealPublicKey = deviceSealPublicKey,
                issuedAt = issuedAt,
            )

        val payloadBytes = Json.encodeToString(certPayload).encodeToByteArray()
        val signatureBytes =
            signingKeyPair.privateKey.signatureGenerator().generateSignature(payloadBytes)

        return DeviceCertificate(
            payload = certPayload,
            signature = signatureBytes,
        )
    }

    public suspend fun issueDeviceCertificate(
        deviceDidKey: DidKey,
        deviceSealPublicKey: SealPublicKey,
        issuedAt: Long = Clock.System.now().toEpochMilliseconds(),
    ): DeviceCertificate =
        issueDeviceCertificate(
            deviceDidKey = deviceDidKey.value,
            deviceSealPublicKey = deviceSealPublicKey.encoded(),
            issuedAt = issuedAt,
        )

    public suspend fun issueDeviceCertificate(
        deviceKeyPair: DeviceKeyPair,
        issuedAt: Long = Clock.System.now().toEpochMilliseconds(),
    ): DeviceCertificate =
        issueDeviceCertificate(
            deviceDidKey = deviceKeyPair.didKey,
            deviceSealPublicKey = deviceKeyPair.sealPublicKey,
            issuedAt = issuedAt,
        )

    public suspend fun issueDeviceCertificate(
        deviceIdentity: DeviceIdentity,
        sealPublicKey: SealPublicKey,
        issuedAt: Long = Clock.System.now().toEpochMilliseconds(),
    ): DeviceCertificate =
        issueDeviceCertificate(
            deviceDidKey = deviceIdentity.didKey,
            deviceSealPublicKey = sealPublicKey,
            issuedAt = issuedAt,
        )

    /** Legacy overload for raw public key bytes. */
    public suspend fun issueDeviceCertificate(
        deviceSigningPublicKeyBytes: ByteArray,
        deviceEncryptionPublicKeyBytes: ByteArray,
    ): DeviceCertificate =
        issueDeviceCertificate(
            deviceDidKey =
                deviceSigningPublicKeyBytes.decodeToString().ifBlank {
                    deviceSigningPublicKeyBytes.toHexString()
                },
            deviceSealPublicKey = deviceEncryptionPublicKeyBytes,
        )

    public suspend fun issueDeviceCertificate(
        deviceSigningPublicKey: EdDSA.PublicKey,
        deviceEncryptionPublicKey: ECDH.PublicKey,
    ): DeviceCertificate =
        issueDeviceCertificate(
            deviceSigningPublicKeyBytes =
                deviceSigningPublicKey.encodeToByteArray(EdDSA.PublicKey.Format.RAW),
            deviceEncryptionPublicKeyBytes =
                deviceEncryptionPublicKey.encodeToByteArray(EC.PublicKey.Format.RAW),
        )

    /**
     * Verify a signature was produced by a device authorized by this user identity.
     *
     * The [certificate] must have been issued by this user (checked via signature verification
     * against the master public key), and the data signature is verified via Kuilt DidKey.
     */
    public suspend fun verifyDeviceSignature(
        data: ByteArray,
        signature: ByteArray,
        certificate: DeviceCertificate,
        context: String = DeviceIdentity.CONTEXT_COMMIT_V1,
    ): Boolean {
        // Verify the certificate was signed by this master key
        if (!verifyCertificateSignature(certificate)) return false

        val didKey = DidKey.parse(certificate.payload.deviceDidKey)
        return didKey.verifyApp(context, data, signature)
    }

    /** Verify that a [DeviceCertificate] was signed by this user's master key. */
    public suspend fun verifyCertificateSignature(certificate: DeviceCertificate): Boolean {
        return verifyCertificateSignature(publicKeyBytes, certificate)
    }

    public companion object {
        /** Generate a new User Master Identity with a fresh Ed25519 keypair. */
        public suspend fun generate(): UserIdentity {
            val keyPair =
                CryptographyProvider.Default.get(EdDSA)
                    .keyPairGenerator(EdDSA.Curve.Ed25519)
                    .generateKey()
            val publicKeyBytes = keyPair.publicKey.encodeToByteArray(EdDSA.PublicKey.Format.RAW)
            val privateKeyBytes = keyPair.privateKey.encodeToByteArray(EdDSA.PrivateKey.Format.RAW)
            return UserIdentity(keyPair, publicKeyBytes, privateKeyBytes)
        }

        /**
         * Generate a new User Master Identity together with its 24-word [RecoveryPhrase].
         *
         * The Ed25519 keypair is deterministically derived from the generated recovery phrase.
         */
        public suspend fun generateWithRecoveryPhrase(): Pair<UserIdentity, RecoveryPhrase> {
            val recoveryPhrase = RecoveryPhrase.generate()
            val identity = fromRecoveryPhrase(recoveryPhrase)
            return identity to recoveryPhrase
        }

        /** Deterministically derive a [UserIdentity] from a validated [RecoveryPhrase]. */
        @OptIn(CryptographyProviderApi::class)
        public suspend fun fromRecoveryPhrase(recoveryPhrase: RecoveryPhrase): UserIdentity {
            val seed = recoveryPhrase.deriveEd25519Seed()
            val publicKeyBytes = Ed25519PublicKeyDerivation.derivePublicKey(seed)
            return fromKeyBytes(privateKeyBytes = seed, publicKeyBytes = publicKeyBytes)
        }

        /**
         * Validate a 24-word recovery phrase string and deterministically derive the
         * [UserIdentity].
         *
         * @throws RecoveryPhraseException if the phrase is invalid.
         */
        public suspend fun fromRecoveryPhrase(phrase: String): UserIdentity =
            fromRecoveryPhrase(RecoveryPhrase.parse(phrase))

        public fun fromPublicKeyBytes(publicKeyBytes: ByteArray): UserIdentity =
            UserIdentity(keyPair = null, publicKeyBytes = publicKeyBytes, privateKeyBytes = null)

        /**
         * Restore a User Master Identity from raw Ed25519 private key seed and public key bytes.
         */
        @OptIn(CryptographyProviderApi::class)
        public suspend fun fromKeyBytes(
            privateKeyBytes: ByteArray?,
            publicKeyBytes: ByteArray,
        ): UserIdentity {
            if (
                privateKeyBytes == null ||
                    privateKeyBytes.isEmpty() ||
                    privateKeyBytes.all { it == 0.toByte() }
            ) {
                return fromPublicKeyBytes(publicKeyBytes)
            }
            val eddsa = CryptographyProvider.Default.get(EdDSA)
            val privateKey =
                eddsa
                    .privateKeyDecoder(EdDSA.Curve.Ed25519)
                    .decodeFromByteArray(EdDSA.PrivateKey.Format.RAW, privateKeyBytes)
            val publicKey =
                eddsa
                    .publicKeyDecoder(EdDSA.Curve.Ed25519)
                    .decodeFromByteArray(EdDSA.PublicKey.Format.RAW, publicKeyBytes)
            val keyPair =
                object : EdDSA.KeyPair {
                    override val publicKey: EdDSA.PublicKey = publicKey
                    override val privateKey: EdDSA.PrivateKey = privateKey
                }
            return UserIdentity(keyPair, publicKeyBytes, privateKeyBytes)
        }

        /** Restore a User Master Identity from a 32-byte raw Ed25519 private key seed. */
        public suspend fun fromPrivateKeyBytes(
            privateKeyBytes: ByteArray?,
            publicKeyBytes: ByteArray,
        ): UserIdentity {
            return fromKeyBytes(privateKeyBytes, publicKeyBytes)
        }

        /** Verify that a [DeviceCertificate] was signed by a user master public key. */
        public suspend fun verifyCertificateSignature(
            masterPublicKeyBytes: ByteArray,
            certificate: DeviceCertificate,
        ): Boolean {
            val eddsa = CryptographyProvider.Default.get(EdDSA)
            val publicKey =
                eddsa
                    .publicKeyDecoder(EdDSA.Curve.Ed25519)
                    .decodeFromByteArray(EdDSA.PublicKey.Format.RAW, masterPublicKeyBytes)
            val payloadBytes = Json.encodeToString(certificate.payload).encodeToByteArray()
            return publicKey
                .signatureVerifier()
                .tryVerifySignature(payloadBytes, certificate.signature)
        }

        public suspend fun verifyDeviceSignature(
            masterPublicKeyBytes: ByteArray,
            data: ByteArray,
            signature: ByteArray,
            certificate: DeviceCertificate,
            context: String = DeviceIdentity.CONTEXT_COMMIT_V1,
        ): Boolean {
            if (!verifyCertificateSignature(masterPublicKeyBytes, certificate)) return false
            val didKey = DidKey.parse(certificate.payload.deviceDidKey)
            return didKey.verifyApp(context, data, signature)
        }

        /** Verify that a [SignedDeviceRevocation] was signed by a user master public key. */
        public suspend fun verifyRevocationSignature(
            masterPublicKeyBytes: ByteArray,
            revocation: SignedDeviceRevocation,
        ): Boolean {
            val eddsa = CryptographyProvider.Default.get(EdDSA)
            val publicKey =
                eddsa
                    .publicKeyDecoder(EdDSA.Curve.Ed25519)
                    .decodeFromByteArray(EdDSA.PublicKey.Format.RAW, masterPublicKeyBytes)
            val payloadBytes = Json.encodeToString(revocation.revocation).encodeToByteArray()
            return publicKey
                .signatureVerifier()
                .tryVerifySignature(payloadBytes, revocation.signature)
        }
    }
}

/**
 * Local cryptographic keypair for a single physical device.
 *
 * Contains a Kuilt P-256 [DeviceKey] for signing and a Kuilt P-256 [SealPrivateKey] for
 * encryption/key exchange. Device keys are delegated by the User Master Identity via a
 * [DeviceCertificate].
 */
public class DeviceKeyPair(
    public val deviceIdentity: DeviceIdentity,
    public val sealPrivateKey: SealPrivateKey,
    public val sealPublicKey: SealPublicKey = sealPrivateKey.publicKey,
) {
    public val didKey: DidKey
        get() = deviceIdentity.didKey

    public val deviceKey: DeviceKey
        get() = deviceIdentity.deviceKey

    public val signingPublicKeyBytes: ByteArray
        get() = didKey.value.encodeToByteArray()

    public val signingPrivateKeyBytes: ByteArray
        get() = ByteArray(0)

    public suspend fun encodeEncryptionPrivateKey(): ByteArray = sealPrivateKey.encodePkcs8()

    public val encryptionPublicKeyBytes: ByteArray
        get() = sealPublicKey.encoded()

    /** Sign arbitrary data with the device's Kuilt DeviceKey. */
    public suspend fun sign(
        data: ByteArray,
        context: String = DeviceIdentity.CONTEXT_COMMIT_V1,
    ): ByteArray = deviceIdentity.signApp(context, data)

    public companion object {
        /** Generate a new Device KeyPair with Kuilt DeviceKey and SealPrivateKey. */
        public suspend fun generate(
            deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
            sealPrivateKey: SealPrivateKey? = null,
        ): DeviceKeyPair {
            val key = sealPrivateKey ?: SealPrivateKey.generate()
            return DeviceKeyPair(
                deviceIdentity = DeviceIdentity(deviceKeyStore.deviceKey()),
                sealPrivateKey = key,
                sealPublicKey = key.publicKey,
            )
        }

        /** Restore a Device KeyPair from SealPrivateKey PKCS8 bytes. */
        public suspend fun fromKeyBytes(
            deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
            encryptionPrivateKeyBytes: ByteArray,
            encryptionPublicKeyBytes: ByteArray? = null,
        ): DeviceKeyPair {
            val sealPriv = SealPrivateKey.decodePkcs8(encryptionPrivateKeyBytes)
            val sealPub =
                encryptionPublicKeyBytes?.let { SealPublicKey.decode(it) } ?: sealPriv.publicKey
            return DeviceKeyPair(
                deviceIdentity = DeviceIdentity(deviceKeyStore.deviceKey()),
                sealPrivateKey = sealPriv,
                sealPublicKey = sealPub,
            )
        }

        @Suppress("UnusedParameter")
        public suspend fun fromKeyBytes(
            signingPrivateKeyBytes: ByteArray,
            signingPublicKeyBytes: ByteArray,
            encryptionPrivateKeyBytes: ByteArray,
            encryptionPublicKeyBytes: ByteArray,
        ): DeviceKeyPair =
            fromKeyBytes(
                deviceKeyStore = InMemoryDeviceKeyStore(),
                encryptionPrivateKeyBytes = encryptionPrivateKeyBytes,
                encryptionPublicKeyBytes = encryptionPublicKeyBytes,
            )

        @Suppress("UnusedParameter")
        public suspend fun fromPrivateKeyBytes(
            signingPrivateKeyBytes: ByteArray,
            signingPublicKeyBytes: ByteArray,
            encryptionPrivateKeyBytes: ByteArray,
            encryptionPublicKeyBytes: ByteArray,
        ): DeviceKeyPair =
            fromKeyBytes(
                signingPrivateKeyBytes = signingPrivateKeyBytes,
                signingPublicKeyBytes = signingPublicKeyBytes,
                encryptionPrivateKeyBytes = encryptionPrivateKeyBytes,
                encryptionPublicKeyBytes = encryptionPublicKeyBytes,
            )
    }
}

/**
 * Serializable payload carried in a [DeviceCertificate].
 *
 * Binds a device's DidKey and Seal public key to a specific user identity.
 */
@Serializable
public data class DeviceCertificatePayload(
    val userId: String,
    val deviceDidKey: String,
    val deviceSealPublicKey: ByteArray,
    val issuedAt: Long = 0L,
) {
    public val deviceSigningPublicKey: ByteArray
        get() = deviceDidKey.encodeToByteArray()

    public val deviceEncryptionPublicKey: ByteArray
        get() = deviceSealPublicKey

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DeviceCertificatePayload) return false
        if (userId != other.userId) return false
        if (deviceDidKey != other.deviceDidKey) return false
        if (!deviceSealPublicKey.contentEquals(other.deviceSealPublicKey)) return false
        if (issuedAt != other.issuedAt) return false
        return true
    }

    override fun hashCode(): Int {
        var result = userId.hashCode()
        result = 31 * result + deviceDidKey.hashCode()
        result = 31 * result + deviceSealPublicKey.contentHashCode()
        result = 31 * result + issuedAt.hashCode()
        return result
    }
}

/**
 * Cryptographic attestation signed by a [UserIdentity] that delegates authoring and replication
 * authority to a specific [DeviceKeyPair].
 *
 * The certificate binds the device's DidKey and Seal public key to the issuing user's master
 * identity.
 */
@Serializable
public data class DeviceCertificate(
    val payload: DeviceCertificatePayload,
    val signature: ByteArray,
) {
    public val deviceDidKey: String
        get() = payload.deviceDidKey

    public val deviceSealPublicKeyBytes: ByteArray
        get() = payload.deviceSealPublicKey

    public val issuedAt: Long
        get() = payload.issuedAt

    public val deviceSigningPublicKeyBytes: ByteArray
        get() = payload.deviceDidKey.encodeToByteArray()

    /** The device's P-256 encryption public key bytes from the certificate payload. */
    public val deviceEncryptionPublicKeyBytes: ByteArray
        get() = payload.deviceSealPublicKey

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DeviceCertificate) return false
        if (payload != other.payload) return false
        if (!signature.contentEquals(other.signature)) return false
        return true
    }

    override fun hashCode(): Int {
        var result = payload.hashCode()
        result = 31 * result + signature.contentHashCode()
        return result
    }
}

/**
 * A signed document commit or tree operation, authenticated by a device key and accompanied by the
 * device's certificate for chain verification.
 */
public data class SignedCommit(
    val data: ByteArray,
    val signature: ByteArray,
    val certificate: DeviceCertificate,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SignedCommit) return false
        if (!data.contentEquals(other.data)) return false
        if (!signature.contentEquals(other.signature)) return false
        if (certificate != other.certificate) return false
        return true
    }

    override fun hashCode(): Int {
        var result = data.contentHashCode()
        result = 31 * result + signature.contentHashCode()
        result = 31 * result + certificate.hashCode()
        return result
    }
}

internal fun ByteArray.toHexString(): String =
    joinToString("") { byte ->
        val hexChars = "0123456789abcdef"
        hexChars[(byte.toInt() ushr 4) and 0xF].toString() +
            hexChars[byte.toInt() and 0xF].toString()
    }

internal fun String.hexToByteArray(): ByteArray {
    val clean = filter { it.isLetterOrDigit() }
    val result = ByteArray(clean.length / 2)
    for (i in result.indices) {
        val byteStr = clean.substring(i * 2, i * 2 + 2)
        result[i] = byteStr.toInt(16).toByte()
    }
    return result
}

// -----------------------------------------------------------------------
// Pairing QR Code
// -----------------------------------------------------------------------

/** Default TTL for a Pairing QR code: 60 seconds. */
public const val DEFAULT_PAIRING_TTL_MILLIS: Long = 60_000

/** Parsed components of an ephemeral pairing QR code URI. */
public data class PairingQRPayload(
    val ephemeralPublicKeyBase32: String,
    val rendezvous: String,
    val expiresAtMillis: Long,
) {
    /** Decode the raw ephemeral P-256 public key. */
    public fun decodePublicKeyBytes(): ByteArray = ephemeralPublicKeyBase32.fromBase32()

    /** Check if the QR payload is still within its validity period. */
    public fun isValid(): Boolean = Clock.System.now().toEpochMilliseconds() < expiresAtMillis
}

/**
 * Ephemeral Pairing QR code displayed by an existing or enrolling device.
 *
 * The payload is a low-density URI (`lava:pair?k=...&r=...&t=...`) containing:
 * - `k`: Base32-encoded ephemeral P-256 public key for the encrypted channel
 * - `r`: Rendezvous hint or user reference
 * - `t`: Expiration timestamp (epoch millis, base36)
 *
 * The QR code expires after the configured TTL to limit the window for replay attacks.
 */
public class PairingQRCode(
    public val encryptionKeyPair: ECDH.KeyPair,
    public val payload: String,
    private val expiresAtNanos: Long,
) {
    /** Returns true if this QR code has not yet expired. */
    public fun isValid(): Boolean =
        Clock.System.now().toEpochMilliseconds() * 1_000_000 < expiresAtNanos

    /** Parsed payload representation of this QR code. */
    public val parsed: PairingQRPayload
        get() = parsePayload(payload)

    public companion object {
        /**
         * Generate an ephemeral Pairing QR code for an enrolling device or local rendezvous.
         *
         * @param rendezvousHint rendezvous listener hint or address (default "local")
         * @param ttlMillis time-to-live in milliseconds (default 60s)
         */
        public suspend fun generate(
            rendezvousHint: String = "local",
            ttlMillis: Long = DEFAULT_PAIRING_TTL_MILLIS,
        ): PairingQRCode {
            val ecdh = CryptographyProvider.Default.get(ECDH)
            val encryptionKeyPair = ecdh.keyPairGenerator(EC.Curve.P256).generateKey()

            val ephemeralPubKey =
                encryptionKeyPair.publicKey.encodeToByteArray(EC.PublicKey.Format.RAW)
            val k = ephemeralPubKey.toBase32()
            val r = rendezvousHint
            val now = Clock.System.now().toEpochMilliseconds()
            val expiresAt = now + ttlMillis
            val t = expiresAt.toString(36)

            val payload = "lava:pair?k=$k&r=$r&t=$t"
            return PairingQRCode(encryptionKeyPair, payload, expiresAt * 1_000_000)
        }

        /**
         * Generate a fresh ephemeral Pairing QR code displayed by an existing authorized device.
         *
         * @param userIdentity the user's master identity
         * @param deviceKeyPair the existing device's keypair
         * @param ttlMillis time-to-live in milliseconds (default 60s)
         */
        public suspend fun generate(
            userIdentity: UserIdentity,
            @Suppress("UnusedParameter") deviceKeyPair: DeviceKeyPair,
            ttlMillis: Long = DEFAULT_PAIRING_TTL_MILLIS,
        ): PairingQRCode =
            generate(
                rendezvousHint = userIdentity.userId,
                ttlMillis = ttlMillis,
            )

        /** Parse a `lava:pair?...` URI into a [PairingQRPayload]. */
        public fun parsePayload(payload: String): PairingQRPayload {
            require(payload.startsWith("lava:pair?")) { "Invalid pairing URI scheme: $payload" }
            val query = payload.removePrefix("lava:pair?")
            val params =
                query.split('&').associate {
                    val parts = it.split('=', limit = 2)
                    parts[0] to (parts.getOrNull(1) ?: "")
                }
            val k = params["k"]
            val r = params["r"]
            val t = params["t"]
            require(k != null && r != null && t != null) {
                "Missing required parameter in pairing URI: $payload"
            }
            val expiresAtMillis = t.toLong(36)
            return PairingQRPayload(k, r, expiresAtMillis)
        }
    }
}

// -----------------------------------------------------------------------
// Short Authentication Code
// -----------------------------------------------------------------------

/**
 * An 8-character, grouped alphanumeric confirmation code derived from a shared secret.
 *
 * Used as a human-verifiable fallback during device pairing when optical scanning is unavailable.
 * Format: `XXXX-XXXX` (uppercase alphanumeric).
 */
public class ShortAuthenticationCode(
    public val display: String,
) {
    public companion object {
        private const val SAC_CHARSET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        private const val SAC_LENGTH = 8

        /**
         * Derive a deterministic Short Authentication Code from a shared secret.
         *
         * Uses a simple hash-based approach: sum the bytes modulo the charset size to produce each
         * character, ensuring deterministic output from identical input.
         */
        public fun from(sharedSecret: ByteArray): ShortAuthenticationCode {
            val chars = CharArray(SAC_LENGTH)
            var i = 0
            var pos = 0
            while (pos < SAC_LENGTH) {
                val byteIndex = i % sharedSecret.size
                val nextByte = (sharedSecret[byteIndex].toInt() and 0xFF)
                // Use a simple mixing function to spread entropy
                val mixed = (nextByte * 31 + (i * 17)) and 0xFF
                chars[pos] = SAC_CHARSET[mixed % SAC_CHARSET.length]
                pos++
                i++
            }
            val display =
                "${chars.copyOfRange(0, 4).concatToString()}-${chars.copyOfRange(4, 8).concatToString()}"
            return ShortAuthenticationCode(display)
        }
    }
}

// -----------------------------------------------------------------------
// Symmetric Root Content Key Distribution
// -----------------------------------------------------------------------

/** Symmetric root encryption key protecting workspace content. */
@Serializable
public data class RootContentKey(
    val rootId: String,
    val keyBytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RootContentKey) return false
        return rootId == other.rootId && keyBytes.contentEquals(other.keyBytes)
    }

    override fun hashCode(): Int {
        var result = rootId.hashCode()
        result = 31 * result + keyBytes.contentHashCode()
        return result
    }
}

/**
 * Encrypted envelope containing a symmetric Root Content Key, encrypted using AES-256-GCM with the
 * shared secret derived from the pairing handshake.
 */
@Serializable
public data class EncryptedRootKeyBox(
    val rootId: String,
    val ciphertext: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EncryptedRootKeyBox) return false
        return rootId == other.rootId && ciphertext.contentEquals(other.ciphertext)
    }

    override fun hashCode(): Int {
        var result = rootId.hashCode()
        result = 31 * result + ciphertext.contentHashCode()
        return result
    }
}

// -----------------------------------------------------------------------
// Pairing Protocol
// -----------------------------------------------------------------------

/**
 * Intermediate state from the initiator side of a pairing handshake, carrying the responder's
 * ephemeral public key for P-256 ECDH.
 */
public data class PairingHandshake(
    val responderEphemeralPubKey: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PairingHandshake) return false
        return responderEphemeralPubKey.contentEquals(other.responderEphemeralPubKey)
    }

    override fun hashCode(): Int = responderEphemeralPubKey.contentHashCode()
}

/**
 * Two-stage P-256 ECDH pairing protocol with HKDF-SHA-256 key derivation for mutual authentication.
 *
 * The initiator scans a PairingQRCode and performs an ECDH exchange to derive a shared secret. The
 * responder does the same. Both sides derive domain-separated keys for Short Authentication Codes
 * and payload encryption.
 */
public object PairingProtocol {
    public val PAIRING_INFO: ByteArray = "lava:pairing:v1".encodeToByteArray()
    public val SAS_INFO: ByteArray = "lava:pairing:v1:sas".encodeToByteArray()
    public val ENCRYPTION_INFO: ByteArray = "lava:pairing:v1:encryption".encodeToByteArray()

    /** Derive a 32-byte key from shared secret using HKDF-SHA-256. */
    public suspend fun deriveKey(
        sharedSecret: ByteArray,
        info: ByteArray = PAIRING_INFO,
        salt: ByteArray? = null,
    ): ByteArray {
        val hkdf = CryptographyProvider.Default.get(HKDF)
        return hkdf
            .secretDerivation(SHA256, 32.bytes, salt = salt, info = info)
            .deriveSecretToByteArray(sharedSecret)
    }

    /** Derive Short Authentication Code from shared secret. */
    public suspend fun deriveSas(sharedSecret: ByteArray): ShortAuthenticationCode {
        val sasKey = deriveKey(sharedSecret, SAS_INFO)
        return ShortAuthenticationCode.from(sasKey)
    }

    /** Encrypt arbitrary payload using AES-256-GCM with the derived shared secret. */
    public suspend fun encryptPayload(
        sharedSecret: ByteArray,
        payload: ByteArray,
    ): ByteArray {
        val keyBytes = deriveKey(sharedSecret, ENCRYPTION_INFO)
        val aes = CryptographyProvider.Default.get(AES.GCM)
        val cipher = aes.keyDecoder().decodeFromByteArray(AES.Key.Format.RAW, keyBytes).cipher()
        return cipher.encrypt(payload)
    }

    /** Decrypt arbitrary payload using AES-256-GCM with the derived shared secret. */
    public suspend fun decryptPayload(
        sharedSecret: ByteArray,
        ciphertext: ByteArray,
    ): ByteArray {
        val keyBytes = deriveKey(sharedSecret, ENCRYPTION_INFO)
        val aes = CryptographyProvider.Default.get(AES.GCM)
        val cipher = aes.keyDecoder().decodeFromByteArray(AES.Key.Format.RAW, keyBytes).cipher()
        return cipher.decrypt(ciphertext)
    }

    /** Encrypt a symmetric Root Content Key using AES-256-GCM with the derived shared secret. */
    public suspend fun encryptRootContentKey(
        sharedSecret: ByteArray,
        rootKey: RootContentKey,
    ): EncryptedRootKeyBox {
        val ciphertext = encryptPayload(sharedSecret, rootKey.keyBytes)
        return EncryptedRootKeyBox(rootKey.rootId, ciphertext)
    }

    /** Decrypt a symmetric Root Content Key using AES-256-GCM with the derived shared secret. */
    public suspend fun decryptRootContentKey(
        sharedSecret: ByteArray,
        box: EncryptedRootKeyBox,
    ): RootContentKey {
        val decrypted = decryptPayload(sharedSecret, box.ciphertext)
        return RootContentKey(box.rootId, decrypted)
    }

    /**
     * Initiator side: the device initiating the handshake.
     *
     * Holds the ephemeral keypair used for the ECDH exchange.
     */
    public class Initiator(
        deviceKeyPair: DeviceKeyPair,
        public val ephemeralKeyPair: ECDH.KeyPair,
    ) {
        private val ecdh = CryptographyProvider.Default.get(ECDH)

        /** Derive the shared secret from the handshake using P-256 ECDH and HKDF-SHA-256. */
        public suspend fun deriveSharedSecret(handshake: PairingHandshake): ByteArray {
            val responderPubKey =
                ecdh
                    .publicKeyDecoder(EC.Curve.P256)
                    .decodeFromByteArray(
                        EC.PublicKey.Format.RAW,
                        handshake.responderEphemeralPubKey,
                    )

            val rawSharedSecret =
                ephemeralKeyPair.privateKey
                    .sharedSecretGenerator()
                    .generateSharedSecret(responderPubKey)
                    .toByteArray()

            return deriveKey(rawSharedSecret, PAIRING_INFO)
        }

        /**
         * Encrypt a symmetric Root Content Key for transmission to the peer using the shared
         * secret.
         */
        public suspend fun encryptRootContentKey(
            sharedSecret: ByteArray,
            rootKey: RootContentKey,
        ): EncryptedRootKeyBox = PairingProtocol.encryptRootContentKey(sharedSecret, rootKey)

        /**
         * Decrypt a symmetric Root Content Key transmitted from the peer using the shared secret.
         */
        public suspend fun decryptRootContentKey(
            sharedSecret: ByteArray,
            box: EncryptedRootKeyBox,
        ): RootContentKey = PairingProtocol.decryptRootContentKey(sharedSecret, box)

        public companion object {
            /** Create an initiator and initiate a pairing handshake from a QR code. */
            public suspend fun initiate(
                qrCode: PairingQRCode,
                deviceKeyPair: DeviceKeyPair,
            ): Pair<Initiator, PairingHandshake> {
                require(qrCode.isValid()) { "QR code has expired" }

                val ecdh = CryptographyProvider.Default.get(ECDH)
                val ephemeralKeyPair = ecdh.keyPairGenerator(EC.Curve.P256).generateKey()

                val responderPubKeyBytes =
                    qrCode.encryptionKeyPair.publicKey.encodeToByteArray(
                        EC.PublicKey.Format.RAW,
                    )

                val initiator = Initiator(deviceKeyPair, ephemeralKeyPair)
                val handshake = PairingHandshake(responderPubKeyBytes)

                return Pair(initiator, handshake)
            }

            /** Create an initiator and initiate a pairing handshake from a parsed QR payload. */
            public suspend fun initiate(
                payload: PairingQRPayload,
                deviceKeyPair: DeviceKeyPair,
            ): Pair<Initiator, PairingHandshake> {
                require(payload.isValid()) { "QR code has expired" }

                val ecdh = CryptographyProvider.Default.get(ECDH)
                val ephemeralKeyPair = ecdh.keyPairGenerator(EC.Curve.P256).generateKey()

                val responderPubKeyBytes = payload.decodePublicKeyBytes()
                val initiator = Initiator(deviceKeyPair, ephemeralKeyPair)
                val handshake = PairingHandshake(responderPubKeyBytes)

                return Pair(initiator, handshake)
            }

            /** Create an initiator and initiate a pairing handshake from a QR code URI string. */
            public suspend fun initiate(
                uri: String,
                deviceKeyPair: DeviceKeyPair,
            ): Pair<Initiator, PairingHandshake> {
                return initiate(PairingQRCode.parsePayload(uri), deviceKeyPair)
            }
        }
    }

    /** Responder side: the device responding to the handshake. */
    public class Responder(
        private val deviceEncryptionPublicKeyBytes: ByteArray,
        public val ephemeralKeyPair: ECDH.KeyPair,
    ) {
        private val ecdh = CryptographyProvider.Default.get(ECDH)

        /**
         * Derive the shared secret from the initiator's ephemeral public key using P-256 ECDH and
         * HKDF-SHA-256.
         */
        public suspend fun deriveSharedSecret(initiatorEphemeralPubKey: ByteArray): ByteArray {
            val initiatorPubKey =
                ecdh
                    .publicKeyDecoder(EC.Curve.P256)
                    .decodeFromByteArray(EC.PublicKey.Format.RAW, initiatorEphemeralPubKey)

            val rawSharedSecret =
                ephemeralKeyPair.privateKey
                    .sharedSecretGenerator()
                    .generateSharedSecret(initiatorPubKey)
                    .toByteArray()

            return deriveKey(rawSharedSecret, PAIRING_INFO)
        }

        /**
         * Encrypt a symmetric Root Content Key for transmission to the peer using the shared
         * secret.
         */
        public suspend fun encryptRootContentKey(
            sharedSecret: ByteArray,
            rootKey: RootContentKey,
        ): EncryptedRootKeyBox = PairingProtocol.encryptRootContentKey(sharedSecret, rootKey)

        /**
         * Decrypt a symmetric Root Content Key transmitted from the peer using the shared secret.
         */
        public suspend fun decryptRootContentKey(
            sharedSecret: ByteArray,
            box: EncryptedRootKeyBox,
        ): RootContentKey = PairingProtocol.decryptRootContentKey(sharedSecret, box)
    }
}

// -----------------------------------------------------------------------
// Device Revocation
// -----------------------------------------------------------------------

/**
 * A signed statement from a [UserIdentity] revoking a specific device's certificate.
 *
 * Once published, replicators must reject any operations signed by the revoked device's signing
 * key, effectively excluding it from future replication.
 */
@Serializable
public data class DeviceRevocation(
    val userId: String,
    val revokedDeviceDidKey: String,
    val revocationTimestamp: Long,
) {
    public val revokedDeviceSigningPublicKey: ByteArray
        get() = revokedDeviceDidKey.encodeToByteArray()
}

/**
 * A signed [DeviceRevocation] statement that can be verified against the issuing user's master
 * public key.
 */
@Serializable
public data class SignedDeviceRevocation(
    val revocation: DeviceRevocation,
    val signature: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SignedDeviceRevocation) return false
        if (revocation != other.revocation) return false
        if (!signature.contentEquals(other.signature)) return false
        return true
    }

    override fun hashCode(): Int {
        var result = revocation.hashCode()
        result = 31 * result + signature.contentHashCode()
        return result
    }
}

/** Extension on [UserIdentity] to publish a signed revocation statement. */
public suspend fun UserIdentity.revokeDevice(
    deviceDidKey: String,
): SignedDeviceRevocation {
    val signingKeyPair = checkNotNull(keyPair) { "Master private key required to revoke device" }
    val revocation =
        DeviceRevocation(
            userId = userId,
            revokedDeviceDidKey = deviceDidKey,
            revocationTimestamp = Clock.System.now().toEpochMilliseconds(),
        )
    val payloadBytes = Json.encodeToString(revocation).encodeToByteArray()
    val signatureBytes =
        signingKeyPair.privateKey.signatureGenerator().generateSignature(payloadBytes)
    return SignedDeviceRevocation(revocation, signatureBytes)
}

public suspend fun UserIdentity.revokeDevice(
    deviceDidKey: DidKey,
): SignedDeviceRevocation = revokeDevice(deviceDidKey.value)

public suspend fun UserIdentity.revokeDevice(
    deviceSigningPublicKey: EdDSA.PublicKey,
): SignedDeviceRevocation =
    revokeDevice(deviceSigningPublicKey.encodeToByteArray(EdDSA.PublicKey.Format.RAW).toHexString())

/**
 * Verify that a [SignedDeviceRevocation] was signed by the user whose identity matches the
 * revocation's [DeviceRevocation.userId].
 */
public suspend fun UserIdentity.verifyRevocation(revocation: SignedDeviceRevocation): Boolean {
    // The revocation must reference this user
    if (revocation.revocation.userId != userId) return false

    val payloadBytes = Json.encodeToString(revocation.revocation).encodeToByteArray()
    val eddsa = CryptographyProvider.Default.get(EdDSA)
    val publicKey =
        eddsa
            .publicKeyDecoder(EdDSA.Curve.Ed25519)
            .decodeFromByteArray(EdDSA.PublicKey.Format.RAW, publicKeyBytes)
    return publicKey.signatureVerifier().tryVerifySignature(payloadBytes, revocation.signature)
}

// -----------------------------------------------------------------------
// Revocation List
// -----------------------------------------------------------------------

/**
 * A local collection of active device revocations for a specific user.
 *
 * Provides fast lookup to determine whether a device signing key has been revoked.
 */
public class RevocationList(
    private val revocations: List<SignedDeviceRevocation> = emptyList(),
) {
    /** Add a verified revocation statement to the list. */
    public fun add(revocation: SignedDeviceRevocation): RevocationList =
        RevocationList(revocations + revocation)

    /** Check whether a device DidKey has been revoked. */
    public fun isRevoked(deviceDidKey: String): Boolean = revocations.any { r ->
        r.revocation.revokedDeviceDidKey == deviceDidKey ||
            r.revocation.revokedDeviceDidKey == deviceDidKey.encodeToByteArray().toHexString()
    }

    public fun isRevoked(deviceDidKey: DidKey): Boolean = isRevoked(deviceDidKey.value)

    /** Check whether a device signing public key has been revoked. */
    public fun isRevoked(deviceSigningPublicKey: ByteArray): Boolean =
        isRevoked(
            deviceSigningPublicKey.decodeToString().ifBlank {
                deviceSigningPublicKey.toHexString()
            },
        ) ||
            revocations.any {
                it.revocation.revokedDeviceSigningPublicKey.contentEquals(deviceSigningPublicKey)
            }

    /** Merge two revocation lists, keeping all unique revocations. */
    public fun merge(other: RevocationList): RevocationList =
        RevocationList(revocations + other.revocations)

    public val size: Int
        get() = revocations.size
}

/**
 * Verify a [SignedCommit] against a [RevocationList], rejecting commits from revoked devices.
 *
 * Returns `true` if the commit is from a non-revoked device and the signature verifies.
 */
public suspend fun RevocationList.verifyCommitNotRevoked(
    commit: SignedCommit,
    userIdentity: UserIdentity,
    context: String = DeviceIdentity.CONTEXT_COMMIT_V1,
): Boolean {
    val deviceDidKey = commit.certificate.payload.deviceDidKey
    if (isRevoked(deviceDidKey)) return false
    return userIdentity.verifyDeviceSignature(
        commit.data,
        commit.signature,
        commit.certificate,
        context,
    )
}

public fun DeviceCertificate.toState(deviceName: String? = null): DeviceCertificateState =
    DeviceCertificateState(
        userId = payload.userId,
        deviceDidKey = payload.deviceDidKey,
        deviceSigningPublicKeyHex = payload.deviceSigningPublicKey.toHexString(),
        deviceEncryptionPublicKeyHex = payload.deviceSealPublicKey.toHexString(),
        signatureHex = signature.toHexString(),
        issuedAt = payload.issuedAt,
        deviceName = deviceName,
    )

public fun DeviceCertificateState.toCertificate(): DeviceCertificate? = runCatching {
    val didKey = deviceDidKey ?: deviceSigningPublicKeyHex
    val sealPubKey = deviceEncryptionPublicKeyHex.hexToByteArray()
    val sig = signatureHex.hexToByteArray()
    DeviceCertificate(
        payload =
            DeviceCertificatePayload(
                userId = userId,
                deviceDidKey = didKey,
                deviceSealPublicKey = sealPubKey,
                issuedAt = issuedAt,
            ),
        signature = sig,
    )
}
    .getOrNull()

// -----------------------------------------------------------------------
// Contact Card & Peer Keyring
// -----------------------------------------------------------------------

/**
 * An exportable cryptographic identity credential containing a user's permanent [UserIdentity]
 * public key, display alias, and network rendezvous hints.
 *
 * Shared via QR code or `lava:user?...` URI for out-of-band exchange.
 */
@Serializable
public data class ContactCard(
    val userId: String,
    val masterPublicKey: ByteArray,
    val displayName: String,
    val rendezvousHint: String? = null,
    val encryptionPublicKey: ByteArray? = null,
    val activeDeviceCertificates: List<DeviceCertificate> = emptyList(),
    val verifiedAt: Long = 0L,
) {
    public val masterPublicKeyHex: String
        get() = masterPublicKey.toHexString()

    public val encryptionPublicKeyHex: String
        get() = encryptionPublicKey?.toHexString() ?: ""

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ContactCard) return false
        return userId == other.userId &&
            displayName == other.displayName &&
            masterPublicKey.contentEquals(other.masterPublicKey) &&
            rendezvousHint == other.rendezvousHint &&
            (if (encryptionPublicKey == null) other.encryptionPublicKey == null
            else
                other.encryptionPublicKey != null &&
                    encryptionPublicKey.contentEquals(other.encryptionPublicKey)) &&
            activeDeviceCertificates == other.activeDeviceCertificates &&
            verifiedAt == other.verifiedAt
    }

    override fun hashCode(): Int {
        var result = userId.hashCode()
        result = 31 * result + masterPublicKey.contentHashCode()
        result = 31 * result + displayName.hashCode()
        result = 31 * result + (rendezvousHint?.hashCode() ?: 0)
        result = 31 * result + (encryptionPublicKey?.contentHashCode() ?: 0)
        result = 31 * result + activeDeviceCertificates.hashCode()
        result = 31 * result + verifiedAt.hashCode()
        return result
    }
}

public fun ContactCard.toState(): ContactCardState =
    ContactCardState(
        userId = userId,
        displayName = displayName,
        masterPublicKeyHex = masterPublicKeyHex,
        encryptionPublicKeyHex = encryptionPublicKeyHex,
        rendezvousHint = rendezvousHint,
        activeDeviceCertificates = activeDeviceCertificates.map { it.toState() },
        verifiedAt = verifiedAt,
    )

public fun ContactCardState.toCard(): ContactCard =
    ContactCard(
        userId = userId,
        masterPublicKey = masterPublicKeyHex.hexToByteArray(),
        displayName = displayName,
        rendezvousHint = rendezvousHint,
        encryptionPublicKey = encryptionPublicKeyHex.takeIf { it.isNotBlank() }?.hexToByteArray(),
        activeDeviceCertificates = activeDeviceCertificates.mapNotNull { it.toCertificate() },
        verifiedAt = verifiedAt,
    )

/**
 * A local, append-only registry of trusted user master public keys and verified contact cards
 * exchanged via contact QR codes or URIs (`lava:user?...`).
 */
public class PeerKeyring(
    private val entries: List<ContactCardEntry> = emptyList(),
) {
    /** Add a verified contact card to the keyring. */
    public fun add(
        contactCard: ContactCard,
        verifiedAt: Long = Clock.System.now().toEpochMilliseconds(),
    ): PeerKeyring = PeerKeyring(entries + ContactCardEntry(contactCard, verifiedAt))

    /** Look up a contact card by user ID. */
    public fun findByUserId(userId: String): ContactCard? =
        entries.lastOrNull { it.card.userId == userId }?.card

    /** Look up the master public key for a user ID. */
    public fun findPublicKey(userId: String): ByteArray? = findByUserId(userId)?.masterPublicKey

    /** Check whether a user ID is in the keyring. */
    public fun contains(userId: String): Boolean = entries.any { it.card.userId == userId }

    /** All stored contact cards. */
    public val cards: List<ContactCard>
        get() = entries.map { it.card }

    public val size: Int
        get() = entries.size
}

/** A keyring entry wrapping a [ContactCard] with the timestamp when it was verified. */
@Serializable
public data class ContactCardEntry(
    val card: ContactCard,
    val verifiedAt: Long,
)

/** Create a [ContactCard] from a [UserIdentity]. */
public fun UserIdentity.toContactCard(
    displayName: String,
    rendezvousHint: String? = null,
    encryptionPublicKey: ByteArray? = null,
    activeDeviceCertificates: List<DeviceCertificate> = emptyList(),
): ContactCard =
    ContactCard(
        userId = userId,
        masterPublicKey = publicKeyBytes,
        displayName = displayName,
        rendezvousHint = rendezvousHint,
        encryptionPublicKey = encryptionPublicKey,
        activeDeviceCertificates = activeDeviceCertificates,
    )

/**
 * Parse a `lava:user?...` URI into a [ContactCard].
 *
 * Expected format: `lava:user?u=<userId>&k=<base32PublicKey>&n=<displayName>&r=<rendezvousHint>`
 */
public fun parseContactCardUri(uri: String): ContactCard {
    require(uri.startsWith("lava:user?")) { "Invalid contact card URI scheme: $uri" }
    val query = uri.removePrefix("lava:user?")
    val params =
        query.split('&').associate {
            val parts = it.split('=', limit = 2)
            parts[0] to (parts.getOrNull(1) ?: "")
        }
    val u = params["u"] ?: params["id"]
    val k = params["k"] ?: params["key"]
    val n = params["n"] ?: params["name"]
    require(u != null && k != null && n != null) {
        "Missing required parameter (userId, publicKey, or displayName) in contact card URI: $uri"
    }
    val decodedName = n.replace("%20", " ")
    val pubKey = runCatching { k.fromBase32() }.getOrElse { _ -> k.hexToByteArray() }
    val r = (params["r"] ?: params["rendezvous"])?.replace("%20", " ")
    val enc =
        (params["enc"] ?: params["e"])
            ?.takeIf { it.isNotBlank() }
            ?.let {
                runCatching { it.hexToByteArray() }.getOrElse { _ -> it.fromBase32() }
            }
    val certsJson = params["certs"] ?: params["c"]
    val certs =
        certsJson
            ?.takeIf { it.isNotBlank() }
            ?.let {
                runCatching {
                    Json.decodeFromString<List<DeviceCertificate>>(it.replace("%20", " "))
                }
                    .getOrNull()
            } ?: emptyList()
    return ContactCard(
        userId = u,
        masterPublicKey = pubKey,
        displayName = decodedName,
        rendezvousHint = r,
        encryptionPublicKey = enc,
        activeDeviceCertificates = certs,
    )
}

/** Encode a [ContactCard] as a `lava:user?...` URI. */
public fun ContactCard.toUri(): String {
    val k = masterPublicKey.toBase32()
    val encodedName = displayName.replace(" ", "%20")
    var base = "lava:user?u=$userId&k=$k&n=$encodedName"
    if (rendezvousHint != null) {
        base += "&r=${rendezvousHint.replace(" ", "%20")}"
    }
    if (encryptionPublicKey != null) {
        base += "&enc=${encryptionPublicKey.toHexString()}"
    }
    if (activeDeviceCertificates.isNotEmpty()) {
        val certsStr = Json.encodeToString(activeDeviceCertificates).replace(" ", "%20")
        base += "&certs=$certsStr"
    }
    return base
}

// -----------------------------------------------------------------------
// Base32 Encoding / Decoding (RFC 4648 without padding)
// -----------------------------------------------------------------------

private const val BASE32_CHARSET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

private fun ByteArray.toBase32(): String {
    val bits = StringBuilder()
    for (byte in this) {
        val b = byte.toInt() and 0xFF
        repeat(8) {
            bits.append((b ushr (7 - it)) and 1)
        }
    }
    while (bits.length % 5 != 0) {
        bits.append('0')
    }
    val result = StringBuilder()
    var i = 0
    while (i < bits.length) {
        val chunk = bits.substring(i, i + 5)
        var value = 0
        for (c in chunk) {
            value = (value shl 1) or (c - '0')
        }
        result.append(BASE32_CHARSET[value])
        i += 5
    }
    return result.toString()
}

private fun String.fromBase32(): ByteArray {
    val bits = StringBuilder()
    for (char in this) {
        val index = BASE32_CHARSET.indexOf(char)
        require(index >= 0) { "Invalid Base32 character: $char" }
        for (i in 4 downTo 0) {
            bits.append((index ushr i) and 1)
        }
    }
    val byteCount = bits.length / 8
    val bytes = ByteArray(byteCount)
    for (i in 0 until byteCount) {
        var byteVal = 0
        for (j in 0 until 8) {
            byteVal = (byteVal shl 1) or (bits[i * 8 + j] - '0')
        }
        bytes[i] = byteVal.toByte()
    }
    return bytes
}
