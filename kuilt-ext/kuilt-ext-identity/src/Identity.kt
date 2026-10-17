package us.tractat.kuilt.ext.identity

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.EdDSA
import dev.whyoleg.cryptography.algorithms.XDH
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Permanent User Master Identity represented by a long-lived Ed25519 keypair.
 *
 * The master identity is the root of trust for all device delegations.
 * Losing a device never compromises the master identity.
 */
public class UserIdentity(
    public val keyPair: EdDSA.KeyPair,
) {
    private val eddsa = CryptographyProvider.Default.get(EdDSA)

    /**
     * The user's permanent Ed25519 public key (32 bytes raw).
     */
    public val publicKeyBytes: ByteArray =
        keyPair.publicKey.encodeToByteArrayBlocking(EdDSA.PublicKey.Format.RAW)

    /**
     * Human-readable identifier derived from the public key (first 16 hex chars).
     */
    public val userId: String = publicKeyBytes.toHexString().take(16)

    /**
     * Issue a [DeviceCertificate] delegating authority to a device's public key.
     *
     * The certificate is signed by the user's master private key, binding the
     * device's Ed25519 signing key and X25519 encryption key to this user identity.
     */
    public fun issueDeviceCertificate(
        deviceSigningPublicKey: EdDSA.PublicKey,
        deviceEncryptionPublicKey: XDH.PublicKey,
    ): DeviceCertificate {
        val certPayload = DeviceCertificatePayload(
            userId = userId,
            deviceSigningPublicKey = deviceSigningPublicKey.encodeToByteArrayBlocking(EdDSA.PublicKey.Format.RAW),
            deviceEncryptionPublicKey = deviceEncryptionPublicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW),
        )

        val payloadBytes = Json.encodeToString(certPayload).encodeToByteArray()
        val signatureBytes = keyPair.privateKey.signatureGenerator().generateSignatureBlocking(payloadBytes)

        return DeviceCertificate(
            payload = certPayload,
            signature = signatureBytes,
        )
    }

    /**
     * Verify a signature was produced by a device authorized by this user identity.
     *
     * The [certificate] must have been issued by this user (checked via signature
     * verification against the master public key).
     */
    public fun verifyDeviceSignature(
        data: ByteArray,
        signature: ByteArray,
        certificate: DeviceCertificate,
    ): Boolean {
        // Verify the certificate was signed by this master key
        if (!verifyCertificateSignature(certificate)) return false

        // Decode the device signing public key from the certificate
        val devicePublicKey = eddsa.publicKeyDecoder(EdDSA.Curve.Ed25519)
            .decodeFromByteArrayBlocking(EdDSA.PublicKey.Format.RAW, certificate.payload.deviceSigningPublicKey)

        return devicePublicKey.signatureVerifier().tryVerifySignatureBlocking(data, signature)
    }

    /**
     * Verify that a [DeviceCertificate] was signed by this user's master key.
     */
    public fun verifyCertificateSignature(certificate: DeviceCertificate): Boolean {
        val payloadBytes = Json.encodeToString(certificate.payload).encodeToByteArray()
        return keyPair.publicKey.signatureVerifier().tryVerifySignatureBlocking(payloadBytes, certificate.signature)
    }

    public companion object {
        /**
         * Generate a new User Master Identity with a fresh Ed25519 keypair.
         */
        public fun generate(): UserIdentity {
            val keyPair = CryptographyProvider.Default
                .get(EdDSA)
                .keyPairGenerator(EdDSA.Curve.Ed25519)
                .generateKeyBlocking()
            return UserIdentity(keyPair)
        }
    }
}

/**
 * Local cryptographic keypair for a single physical device.
 *
 * Contains an Ed25519 keypair for signing and an X25519 keypair for encryption/key exchange.
 * Device keys are delegated by the User Master Identity via a [DeviceCertificate].
 */
public class DeviceKeyPair(
    public val signingKeyPair: EdDSA.KeyPair,
    public val encryptionKeyPair: XDH.KeyPair,
) {
    /**
     * The device's Ed25519 signing public key (32 bytes raw).
     */
    public val signingPublicKeyBytes: ByteArray =
        signingKeyPair.publicKey.encodeToByteArrayBlocking(EdDSA.PublicKey.Format.RAW)

    /**
     * The device's X25519 encryption public key (32 bytes raw).
     */
    public val encryptionPublicKeyBytes: ByteArray =
        encryptionKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

    /**
     * Sign arbitrary data with the device's Ed25519 private key.
     */
    public fun sign(data: ByteArray): ByteArray {
        return signingKeyPair.privateKey.signatureGenerator().generateSignatureBlocking(data)
    }

    public companion object {
        /**
         * Generate a new Device KeyPair with fresh Ed25519 and X25519 keypairs.
         */
        public fun generate(): DeviceKeyPair {
            val signingKeyPair = CryptographyProvider.Default
                .get(EdDSA)
                .keyPairGenerator(EdDSA.Curve.Ed25519)
                .generateKeyBlocking()
            val encryptionKeyPair = CryptographyProvider.Default
                .get(XDH)
                .keyPairGenerator(XDH.Curve.X25519)
                .generateKeyBlocking()
            return DeviceKeyPair(signingKeyPair, encryptionKeyPair)
        }
    }
}

/**
 * Serializable payload carried in a [DeviceCertificate].
 *
 * Binds a device's signing and encryption public keys to a specific user identity.
 */
@Serializable
public data class DeviceCertificatePayload(
    val userId: String,
    val deviceSigningPublicKey: ByteArray,
    val deviceEncryptionPublicKey: ByteArray,
)

/**
 * Cryptographic attestation signed by a [UserIdentity] that delegates authoring
 * and replication authority to a specific [DeviceKeyPair].
 *
 * The certificate binds the device's Ed25519 signing key and X25519 encryption key
 * to the issuing user's master identity.
 */
public data class DeviceCertificate(
    val payload: DeviceCertificatePayload,
    val signature: ByteArray,
) {
    /**
     * The device's Ed25519 signing public key bytes from the certificate payload.
     */
    public val deviceSigningPublicKeyBytes: ByteArray
        get() = payload.deviceSigningPublicKey

    /**
     * The device's X25519 encryption public key bytes from the certificate payload.
     */
    public val deviceEncryptionPublicKeyBytes: ByteArray
        get() = payload.deviceEncryptionPublicKey
}

/**
 * A signed document commit or tree operation, authenticated by a device key
 * and accompanied by the device's certificate for chain verification.
 */
public data class SignedCommit(
    val data: ByteArray,
    val signature: ByteArray,
    val certificate: DeviceCertificate,
)

private fun ByteArray.toHexString(): String = joinToString("") { byte ->
    val hexChars = "0123456789abcdef"
    hexChars[(byte.toInt() ushr 4) and 0xF].toString() + hexChars[byte.toInt() and 0xF].toString()
}
