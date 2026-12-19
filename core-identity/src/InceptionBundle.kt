package io.github.ptitjes.lava.core.identity

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import us.tractat.kuilt.identity.Inception
import us.tractat.kuilt.identity.PersonaGraph
import us.tractat.kuilt.identity.PersonaStatement

/**
 * Non-secret public Inception bundle exported alongside the 24-word Recovery Phrase (or exported
 * from a collaborator's [PersonaCache] via "Export Contact's Public Persona").
 *
 * Contains the raw wire bytes of the Persona's Inception statement (plus optional subsequent
 * [PersonaStatement]s from [PersonaGraph]), allowing any replacement device holding the 24-word
 * Recovery Phrase to reconstruct the [Inception.salt], verify the [RecordedRecovery.P256]
 * commitment, and execute recovery endorsement via [PersonaStore.endorseAsRecovery].
 */
@Serializable
public data class InceptionBundle(
    public val personaId: String,
    public val wireHex: String,
    public val statementsWireHex: List<String> = emptyList(),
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

    /** Decodes all included [PersonaStatement]s (always starting with the [Inception]). */
    public fun toStatements(): List<PersonaStatement> {
        val inception = toInception()
        if (statementsWireHex.isEmpty()) return listOf(inception)
        val decoded = statementsWireHex.mapNotNull { hex ->
            runCatching { PersonaStatement.decode(hex.hexToByteArray()) }.getOrNull()
        }
        return if (decoded.any { it is Inception }) {
            listOf(inception) + decoded.filter { it !is Inception }
        } else {
            listOf(inception) + decoded
        }
    }

    public val salt: ByteArray
        get() = toInception().salt

    /** Formats the bundle as a human-readable / exportable JSON string. */
    public fun toText(): String = Json.encodeToString(serializer(), this)

    /** Formats the bundle as an exportable JSON string. */
    public fun toJson(): String = toText()

    /** Formats the bundle as a compact string suitable for QR codes and deep links. */
    public fun toQrString(): String =
        if (statementsWireHex.size <= 1) {
            "$QR_PREFIX$wireHex"
        } else {
            "$PERSONA_QR_PREFIX${statementsWireHex.joinToString(",")}"
        }

    public companion object {
        private const val QR_PREFIX = "lava-inception-v1:"
        private const val PERSONA_QR_PREFIX = "lava-persona-v1:"
        private const val URI_PREFIX = "lava://inception"

        /** Constructs an [InceptionBundle] from a Kuilt [Inception] statement. */
        public fun of(inception: Inception): InceptionBundle =
            InceptionBundle(
                personaId = inception.persona.value,
                wireHex = inception.wire.toHexString(),
                statementsWireHex = listOf(inception.wire.toHexString()),
            )

        /**
         * Constructs an [InceptionBundle] from a cached [PersonaGraph], preserving the [Inception]
         * and latest statements so recovery on a replacement device sees the full graph state.
         */
        public fun of(graph: PersonaGraph): InceptionBundle {
            val inception =
                graph.statements.filterIsInstance<Inception>().firstOrNull()
                    ?: error("PersonaGraph for ${graph.persona.value} has no Inception statement")
            val ordered = listOf(inception) + graph.statements.filter { it != inception }
            return InceptionBundle(
                personaId = graph.persona.value,
                wireHex = inception.wire.toHexString(),
                statementsWireHex = ordered.map { it.wire.toHexString() },
            )
        }

        /** Parses an [InceptionBundle] from text, JSON, QR representation, or raw wire hex. */
        public fun parse(text: String): InceptionBundle {
            val trimmed = text.trim()
            if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                return Json.decodeFromString(serializer(), trimmed)
            }
            if (trimmed.startsWith(PERSONA_QR_PREFIX, ignoreCase = true)) {
                val rawList = trimmed.substring(PERSONA_QR_PREFIX.length).trim()
                val hexes = rawList.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                val statements = hexes.mapNotNull { PersonaStatement.decode(it.hexToByteArray()) }
                val inception = statements.filterIsInstance<Inception>().firstOrNull()
                check(inception != null) {
                    "Persona QR payload does not contain a valid Inception statement"
                }
                val ordered = listOf(inception) + statements.filter { it != inception }
                return InceptionBundle(
                    personaId = inception.persona.value,
                    wireHex = inception.wire.toHexString(),
                    statementsWireHex = ordered.map { it.wire.toHexString() },
                )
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
