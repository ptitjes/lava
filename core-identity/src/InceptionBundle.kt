package io.github.ptitjes.lava.core.identity

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import us.tractat.kuilt.identity.Inception
import us.tractat.kuilt.identity.PersonaStatement

/**
 * Non-secret public Inception bundle exported alongside the 24-word Recovery Phrase.
 *
 * Contains the raw wire bytes of the Persona's Inception statement, allowing any replacement device
 * holding the 24-word Recovery Phrase to reconstruct the [Inception.salt], verify the
 * [RecordedRecovery.P256] commitment, and execute recovery endorsement via
 * [PersonaStore.endorseAsRecovery].
 */
@Serializable
public data class InceptionBundle(
    public val personaId: String,
    public val wireHex: String,
) {
    public val wire: ByteArray
        get() = wireHex.hexToByteArray()

    /** Decodes the underlying Kuilt [Inception] statement from the wire bytes. */
    public fun toInception(): Inception {
        val statement = PersonaStatement.decode(wire)
        check(statement is Inception) {
            "Inception bundle wire does not decode to a valid Inception statement"
        }
        return statement
    }

    public val salt: ByteArray
        get() = toInception().salt

    /** Formats the bundle as a human-readable / exportable JSON string. */
    public fun toText(): String = Json.encodeToString(serializer(), this)

    /** Formats the bundle as a compact string suitable for QR codes and deep links. */
    public fun toQrString(): String = "lava-inception-v1:$wireHex"

    public companion object {
        private const val QR_PREFIX = "lava-inception-v1:"
        private const val URI_PREFIX = "lava://inception"

        /** Constructs an [InceptionBundle] from a Kuilt [Inception] statement. */
        public fun of(inception: Inception): InceptionBundle =
            InceptionBundle(
                personaId = inception.persona.value,
                wireHex = inception.wire.toHexString(),
            )

        /** Parses an [InceptionBundle] from text, JSON, QR representation, or raw wire hex. */
        public fun parse(text: String): InceptionBundle {
            val trimmed = text.trim()
            if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                return Json.decodeFromString(serializer(), trimmed)
            }
            if (trimmed.startsWith(QR_PREFIX, ignoreCase = true)) {
                val hex = trimmed.substring(QR_PREFIX.length).trim()
                val statement = PersonaStatement.decode(hex.hexToByteArray())
                check(statement is Inception) {
                    "QR payload does not decode to Inception statement"
                }
                return of(statement)
            }
            if (trimmed.startsWith(URI_PREFIX, ignoreCase = true)) {
                val query = trimmed.substringAfter("?", "")
                val wireParam =
                    query.split("&").firstOrNull { it.startsWith("wire=") }?.substringAfter("wire=")
                if (wireParam != null) {
                    val statement = PersonaStatement.decode(wireParam.hexToByteArray())
                    check(statement is Inception) {
                        "URI wire payload does not decode to Inception statement"
                    }
                    return of(statement)
                }
            }
            // Fallback: try raw hex
            val bytes = trimmed.hexToByteArray()
            val statement = PersonaStatement.decode(bytes)
            check(statement is Inception) { "Hex payload does not decode to Inception statement" }
            return of(statement)
        }
    }
}
