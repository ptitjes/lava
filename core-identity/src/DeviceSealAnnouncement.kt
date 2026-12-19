package io.github.ptitjes.lava.core.identity

import kotlin.time.Clock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import us.tractat.kuilt.identity.DeviceKey
import us.tractat.kuilt.identity.DidKey
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.PersonaGraph
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.identity.signApp
import us.tractat.kuilt.identity.verifyApp
import us.tractat.kuilt.seal.SealPublicKey

/**
 * Payload of a [DeviceSealAnnouncement], cryptographically binding a Persona, a device DidKey, a
 * device SealPublicKey, and a human-friendly device name.
 */
@Serializable
public data class DeviceSealAnnouncementPayload(
    public val personaId: String,
    public val deviceDidKey: String,
    public val sealPublicKeyHex: String,
    public val friendlyName: String,
    public val issuedAtMillis: Long,
) {
    public fun toSignedBytes(): ByteArray =
        Json.encodeToString(serializer(), this).encodeToByteArray()
}

/**
 * Signed Device Seal Announcement.
 *
 * Each device signs its announcement under the `"lava.seal-key.v1"` app context using its
 * [DeviceKey]. Verification ensures that:
 * 1. The signature is valid under the app context `"lava.seal-key.v1"` for the declared
 *    [deviceDidKey].
 * 2. If a [PersonaGraph] or [PersonaCache] is provided, the [deviceDidKey] is an active, valid key
 *    in the graph.
 */
@Serializable
public data class DeviceSealAnnouncement(
    public val payload: DeviceSealAnnouncementPayload,
    public val signatureHex: String,
) {
    public val signature: ByteArray
        get() = signatureHex.hexToByteArray()

    public val personaId: PersonaId
        get() =
            requireNotNull(PersonaId.parse(payload.personaId)) {
                "Invalid PersonaId: ${payload.personaId}"
            }

    public suspend fun deviceDidKey(): DidKey =
        requireNotNull(DidKey.parse(payload.deviceDidKey)) {
            "Invalid DidKey: ${payload.deviceDidKey}"
        }

    public suspend fun sealPublicKey(): SealPublicKey =
        SealPublicKey.decode(payload.sealPublicKeyHex.hexToByteArray())

    public val friendlyName: String
        get() = payload.friendlyName

    public val issuedAtMillis: Long
        get() = payload.issuedAtMillis

    /**
     * Verifies the cryptographic signature of this announcement and checks that the device is valid
     * in the given [graph] or [cache]. Fails closed when neither [graph] nor [cache] is provided.
     */
    public suspend fun verify(graph: PersonaGraph? = null, cache: PersonaCache? = null): Boolean {
        if (graph == null && cache == null) return false
        val didKey =
            try {
                DidKey.parse(payload.deviceDidKey)
            } catch (_: IllegalArgumentException) {
                return false
            }
        val pId = PersonaId.parse(payload.personaId) ?: return false
        if (graph != null) {
            if (graph.persona != pId || !graph.isValid(didKey)) {
                return false
            }
        }
        if (cache != null) {
            val cachedGraph = cache.graph(pId)
            if (cachedGraph == null) {
                if (graph == null) return false
            } else if (!cachedGraph.isValid(didKey)) {
                return false
            }
        }
        val signedBytes = payload.toSignedBytes()
        return didKey.verifyApp(CONTEXT_SEAL_KEY_V1, signedBytes, signature)
    }

    public companion object {
        public const val CONTEXT_SEAL_KEY_V1: String = "lava.seal-key.v1"

        /** Creates and signs a new [DeviceSealAnnouncement] using [deviceKey]. */
        public suspend fun create(
            deviceKey: DeviceKey,
            personaId: PersonaId,
            sealPublicKey: SealPublicKey,
            friendlyName: String,
            issuedAtMillis: Long = Clock.System.now().toEpochMilliseconds(),
        ): DeviceSealAnnouncement {
            val payload =
                DeviceSealAnnouncementPayload(
                    personaId = personaId.value,
                    deviceDidKey = deviceKey.id.value,
                    sealPublicKeyHex = sealPublicKey.encoded().toHexString(),
                    friendlyName = friendlyName,
                    issuedAtMillis = issuedAtMillis,
                )
            val signature = deviceKey.signApp(CONTEXT_SEAL_KEY_V1, payload.toSignedBytes())
            return DeviceSealAnnouncement(
                payload = payload,
                signatureHex = signature.toHexString(),
            )
        }
    }
}
