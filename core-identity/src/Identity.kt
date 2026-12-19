@file:Suppress("TooManyFunctions", "LongMethod")

package io.github.ptitjes.lava.core.identity

import dev.whyoleg.cryptography.BinarySize.Companion.bytes
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.AES
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDH
import dev.whyoleg.cryptography.algorithms.HKDF
import dev.whyoleg.cryptography.algorithms.SHA256
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.time.Clock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import us.tractat.kuilt.identity.DeviceKey
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.DidKey
import us.tractat.kuilt.identity.IdentityInternalApi
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.Inception
import us.tractat.kuilt.identity.KeyScheme
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.PersonaGraph
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.identity.PersonaStatement
import us.tractat.kuilt.identity.signApp
import us.tractat.kuilt.seal.SealPrivateKey
import us.tractat.kuilt.seal.SealPublicKey

/**
 * Local cryptographic keypair for a single physical device.
 *
 * Contains a Kuilt P-256 [DeviceKey] for signing and a Kuilt P-256 [SealPrivateKey] for
 * encryption/key exchange. Device keys are endorsed in the Persona's [PersonaGraph].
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

// -----------------------------------------------------------------------
// Contact Card & Peer Keyring
// -----------------------------------------------------------------------

private val contactCardJson = Json { ignoreUnknownKeys = true }

@OptIn(ExperimentalEncodingApi::class)
private val contactCardBase64Url = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

/**
 * A self-contained, exportable cryptographic identity credential containing a Persona's
 * [PersonaId], compact [Inception] statement wire bytes, display alias, active
 * [DeviceSealAnnouncement]s, and optional network rendezvous hint.
 *
 * Shared via QR code or `lava:user?...` URI for out-of-band exchange, enabling immediate offline
 * verification against Kuilt's [PersonaGraph] / [PersonaCache] and initial [EncryptedKeyBox]
 * sealing.
 */
@Serializable
public data class ContactCard(
    val personaId: String,
    val compactInception: ByteArray,
    val displayName: String,
    val activeDeviceSealAnnouncements: List<DeviceSealAnnouncement> = emptyList(),
    val rendezvousHint: String? = null,
    val verifiedAt: Long = 0L,
) {
    public val userId: String
        get() = personaId

    public val parsedPersonaId: PersonaId?
        get() = PersonaId.parse(personaId)

    public val compactInceptionHex: String
        get() = compactInception.toHexString()

    public fun toInception(): Inception? = runCatching {
        PersonaStatement.decode(compactInception) as? Inception
    }
        .getOrNull()

    /**
     * Verifies this ContactCard's [PersonaId], [Inception] signature, and every
     * [DeviceSealAnnouncement] against the decoded [Inception] graph (or an already-cached
     * [PersonaGraph] in [personaCache] when present).
     */
    @OptIn(IdentityInternalApi::class)
    public suspend fun verify(
        personaCache: PersonaCache? = null,
    ): Boolean {
        val parsedId = PersonaId.parse(personaId) ?: return false
        val inception = toInception() ?: return false
        if (inception.persona != parsedId) return false
        val inceptionGraph = PersonaGraph.of(inception, KeyScheme.P256) ?: return false
        val cachedGraph = personaCache?.graph(parsedId)
        val effectiveGraph =
            if (cachedGraph != null && cachedGraph.persona == parsedId) cachedGraph
            else inceptionGraph

        for (announcement in activeDeviceSealAnnouncements) {
            if (announcement.payload.personaId != personaId) return false
            if (!announcement.verify(graph = effectiveGraph)) return false
            val sealKeyValid = runCatching { announcement.sealPublicKey() }.isSuccess
            if (!sealKeyValid) return false
        }
        return true
    }

    /** Encode this [ContactCard] as a compact QR payload (`lava:user?...`). */
    public fun toQrString(): String = toUri()

    /** Serialize this [ContactCard] to JSON. */
    public fun toJson(): String = contactCardJson.encodeToString(serializer(), this)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ContactCard) return false
        return personaId == other.personaId &&
            compactInception.contentEquals(other.compactInception) &&
            displayName == other.displayName &&
            activeDeviceSealAnnouncements == other.activeDeviceSealAnnouncements &&
            rendezvousHint == other.rendezvousHint &&
            verifiedAt == other.verifiedAt
    }

    override fun hashCode(): Int {
        var result = personaId.hashCode()
        result = 31 * result + compactInception.contentHashCode()
        result = 31 * result + displayName.hashCode()
        result = 31 * result + activeDeviceSealAnnouncements.hashCode()
        result = 31 * result + (rendezvousHint?.hashCode() ?: 0)
        result = 31 * result + verifiedAt.hashCode()
        return result
    }

    public companion object {
        public fun of(
            personaId: PersonaId,
            inception: Inception,
            displayName: String,
            activeDeviceSealAnnouncements: List<DeviceSealAnnouncement> = emptyList(),
            rendezvousHint: String? = null,
            verifiedAt: Long = Clock.System.now().toEpochMilliseconds(),
        ): ContactCard =
            ContactCard(
                personaId = personaId.value,
                compactInception = inception.wire,
                displayName = displayName,
                activeDeviceSealAnnouncements = activeDeviceSealAnnouncements,
                rendezvousHint = rendezvousHint,
                verifiedAt = verifiedAt,
            )

        public fun parse(rawUriOrText: String): ContactCard {
            val trimmed = rawUriOrText.trim()
            if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                val card = runCatching {
                    contactCardJson.decodeFromString(serializer(), trimmed)
                }
                    .getOrNull()
                if (card != null) return card
                return contactCardJson
                    .decodeFromString(ContactCardState.serializer(), trimmed)
                    .toCard()
            }
            return parseContactCardUri(trimmed)
        }
    }
}

public fun ContactCard.toState(): ContactCardState =
    ContactCardState(
        personaId = personaId,
        compactInceptionHex = compactInceptionHex,
        displayName = displayName,
        activeDeviceSealAnnouncements = activeDeviceSealAnnouncements,
        rendezvousHint = rendezvousHint,
        verifiedAt = verifiedAt,
    )

public fun ContactCardState.toCard(): ContactCard =
    ContactCard(
        personaId = personaId,
        compactInception =
            if (compactInceptionHex.isBlank()) ByteArray(0)
            else compactInceptionHex.hexToByteArray(),
        displayName = displayName,
        activeDeviceSealAnnouncements = activeDeviceSealAnnouncements,
        rendezvousHint = rendezvousHint,
        verifiedAt = verifiedAt,
    )

/**
 * A local, append-only registry of trusted Persona identities and verified contact cards exchanged
 * via contact QR codes or URIs (`lava:user?...`).
 */
public class PeerKeyring(
    private val entries: List<ContactCardEntry> = emptyList(),
) {
    /** Add a verified contact card to the keyring. */
    public fun add(
        contactCard: ContactCard,
        verifiedAt: Long = Clock.System.now().toEpochMilliseconds(),
    ): PeerKeyring = PeerKeyring(entries + ContactCardEntry(contactCard, verifiedAt))

    /** Look up a contact card by Persona ID. */
    public fun findByPersonaId(personaId: String): ContactCard? =
        entries.lastOrNull { it.card.personaId == personaId }?.card

    /** Look up a contact card by user/persona ID. */
    public fun findByUserId(userId: String): ContactCard? = findByPersonaId(userId)

    /** Look up the [Inception] statement for a Persona ID. */
    public fun findInception(personaId: String): Inception? =
        findByPersonaId(personaId)?.toInception()

    /** Check whether a Persona ID is in the keyring. */
    public fun contains(personaId: String): Boolean = entries.any { it.card.personaId == personaId }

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

private fun encodeQueryComponent(value: String): String =
    buildString(value.length) {
        for (ch in value) {
            when (ch) {
                '%' -> append("%25")
                ' ' -> append("%20")
                '&' -> append("%26")
                '=' -> append("%3D")
                '+' -> append("%2B")
                '#' -> append("%23")
                '?' -> append("%3F")
                else -> append(ch)
            }
        }
    }

private fun decodeQueryComponent(value: String): String =
    buildString(value.length) {
        var i = 0
        while (i < value.length) {
            if (value[i] == '%' && i + 2 < value.length) {
                val hex = value.substring(i + 1, i + 3)
                val code = hex.toIntOrNull(16)
                if (code != null) {
                    append(code.toChar())
                    i += 3
                    continue
                }
            }
            append(value[i])
            i++
        }
    }

/**
 * Parse a `lava:user?...` URI into a [ContactCard].
 *
 * Expected format:
 * `lava:user?p=<personaId>&i=<base64UrlInception>&n=<displayName>[&a=<base64UrlAnnouncements>][&r=<rendezvousHint>]`
 */
@OptIn(ExperimentalEncodingApi::class)
public fun parseContactCardUri(uri: String): ContactCard {
    require(uri.startsWith("lava:user?")) { "Invalid contact card URI scheme: $uri" }
    val query = uri.removePrefix("lava:user?")
    val params =
        query.split('&').associate {
            val parts = it.split('=', limit = 2)
            parts[0] to (parts.getOrNull(1) ?: "")
        }
    val p = params["p"] ?: params["u"] ?: params["id"]
    val i = params["i"]
    val n = params["n"] ?: params["name"]
    require(p != null && i != null && n != null) {
        "Missing required parameter (personaId, compactInception, or displayName) in contact card URI: $uri"
    }
    val decodedName = decodeQueryComponent(n)
    val inceptionBytes = contactCardBase64Url.decode(i)
    val r =
        (params["r"] ?: params["rendezvous"])
            ?.takeIf { it.isNotBlank() }
            ?.let(::decodeQueryComponent)
    val announcements =
        params["a"]
            ?.takeIf { it.isNotBlank() }
            ?.let { encoded ->
                val jsonBytes = contactCardBase64Url.decode(encoded)
                contactCardJson.decodeFromString(
                    ListSerializer(DeviceSealAnnouncement.serializer()),
                    jsonBytes.decodeToString(),
                )
            } ?: emptyList()

    return ContactCard(
        personaId = p,
        compactInception = inceptionBytes,
        displayName = decodedName,
        activeDeviceSealAnnouncements = announcements,
        rendezvousHint = r,
    )
}

/** Encode a [ContactCard] as a self-contained `lava:user?...` URI. */
@OptIn(ExperimentalEncodingApi::class)
public fun ContactCard.toUri(): String {
    val encodedInception = contactCardBase64Url.encode(compactInception)
    val encodedName = encodeQueryComponent(displayName)
    val base = StringBuilder("lava:user?p=$personaId&i=$encodedInception&n=$encodedName")
    if (activeDeviceSealAnnouncements.isNotEmpty()) {
        val announcementsJson =
            contactCardJson.encodeToString(
                ListSerializer(DeviceSealAnnouncement.serializer()),
                activeDeviceSealAnnouncements,
            )
        val encodedAnnouncements =
            contactCardBase64Url.encode(announcementsJson.encodeToByteArray())
        base.append("&a=$encodedAnnouncements")
    }
    if (!rendezvousHint.isNullOrBlank()) {
        base.append("&r=${encodeQueryComponent(rendezvousHint)}")
    }
    return base.toString()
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
