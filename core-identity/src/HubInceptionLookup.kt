package io.github.ptitjes.lava.core.identity

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import us.tractat.kuilt.identity.Commitment
import us.tractat.kuilt.identity.IdentityInternalApi
import us.tractat.kuilt.identity.Inception
import us.tractat.kuilt.identity.KeyScheme
import us.tractat.kuilt.identity.PersonaGraph
import us.tractat.kuilt.identity.PersonaStatement

/** Public persona record returned by a Hub's `/kuilt-persona/inceptions` endpoint. */
@Serializable
public data class HubPersonaRecord(
    public val personaId: String,
    public val inceptionWireHex: String,
    public val statementWiresHex: List<String> = emptyList(),
) {
    public fun toInceptionBundle(): InceptionBundle =
        InceptionBundle(personaId = personaId, wireHex = inceptionWireHex)
}

/** Locally verified Hub persona match ready for recovery endorsement. */
public data class VerifiedHubPersonaMatch(
    public val bundle: InceptionBundle,
    public val statementWiresHex: List<String>,
)

/** Thrown when a 24-word recovery phrase does not match an Inception's recovery commitment. */
public class RecoveryKeyMismatchException(
    message: String = "Recovery phrase does not match the Persona Inception commitment",
) : IllegalArgumentException(message)

/** Typed errors surfaced during Hub-backed public Inception lookup. */
public sealed class HubInceptionLookupException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    public class InvalidHubUrl(message: String) : HubInceptionLookupException(message)

    public class UnsupportedPinning(
        message: String,
        cause: Throwable? = null,
    ) : HubInceptionLookupException(message, cause)

    public class TlsPinMismatch(
        message: String,
        cause: Throwable? = null,
    ) : HubInceptionLookupException(message, cause)

    public class HubUnreachable(
        message: String,
        cause: Throwable? = null,
    ) : HubInceptionLookupException(message, cause)

    public class InvalidResponse(
        message: String,
        cause: Throwable? = null,
    ) : HubInceptionLookupException(message, cause)

    public class NotSupported(message: String) : HubInceptionLookupException(message)
}

/**
 * Fetches public Persona [Inception] records from a configured WebSocket/HTTPS Hub without ever
 * sending the 24-word recovery phrase or derived private keys over the network.
 */
public interface HubInceptionLookup {
    public suspend fun fetchInceptions(
        hubUrl: String,
        pinnedCaCertificate: String? = null,
        personaId: String? = null,
    ): List<HubPersonaRecord>

    public object Unsupported : HubInceptionLookup {
        override suspend fun fetchInceptions(
            hubUrl: String,
            pinnedCaCertificate: String?,
            personaId: String?,
        ): List<HubPersonaRecord> {
            throw HubInceptionLookupException.NotSupported(
                "Hub Inception lookup is not available in this environment",
            )
        }
    }
}

/** Derives HTTP(S) Inception lookup endpoint URLs from WebSocket or HTTP(S) Hub URLs. */
public object HubInceptionUrl {
    public const val INCEPTIONS_PATH: String = "/kuilt-persona/inceptions"

    @Suppress("ThrowsCount")
    public fun deriveInceptionsUrl(
        hubUrl: String,
        personaId: String? = null,
    ): String {
        val trimmed = hubUrl.trim()
        if (trimmed.isEmpty()) {
            throw HubInceptionLookupException.InvalidHubUrl("Hub URL must not be empty")
        }

        val schemeEnd = trimmed.indexOf("://")
        if (schemeEnd <= 0) {
            throw HubInceptionLookupException.InvalidHubUrl(
                "Hub URL must start with wss://, ws://, https://, or http://",
            )
        }

        val rawScheme = trimmed.substring(0, schemeEnd).lowercase()
        val httpScheme =
            when (rawScheme) {
                "wss",
                "https" -> "https"
                "ws",
                "http" -> "http"
                else ->
                    throw HubInceptionLookupException.InvalidHubUrl(
                        "Unsupported Hub URL scheme '$rawScheme' (expected wss, ws, https, or http)",
                    )
            }

        val afterScheme = trimmed.substring(schemeEnd + 3)
        val authorityEnd = afterScheme.indexOfAny(charArrayOf('/', '?', '#'))
        val authority =
            if (authorityEnd >= 0) afterScheme.substring(0, authorityEnd) else afterScheme
        if (authority.isBlank() || authority.startsWith(":")) {
            throw HubInceptionLookupException.InvalidHubUrl("Hub URL is missing a valid host")
        }

        val base = "$httpScheme://$authority$INCEPTIONS_PATH"
        val cleanPersonaId = personaId?.trim()?.takeIf { it.isNotEmpty() }
        return if (cleanPersonaId != null) {
            "$base?personaId=${encodeQueryComponent(cleanPersonaId)}"
        } else {
            base
        }
    }

    private fun encodeQueryComponent(value: String): String {
        val bytes = value.encodeToByteArray()
        val sb = StringBuilder(bytes.size)
        for (byte in bytes) {
            val code = byte.toInt() and 0xFF
            val ch = code.toChar()
            if (
                ch in 'a'..'z' ||
                    ch in 'A'..'Z' ||
                    ch in '0'..'9' ||
                    ch == '-' ||
                    ch == '_' ||
                    ch == '.' ||
                    ch == '~'
            ) {
                sb.append(ch)
            } else {
                sb.append('%')
                sb.append(HEX_DIGITS[(code ushr 4) and 0x0F])
                sb.append(HEX_DIGITS[code and 0x0F])
            }
        }
        return sb.toString()
    }

    private const val HEX_DIGITS = "0123456789ABCDEF"
}

/**
 * Parses Hub lookup JSON payloads and verifies [Inception] recovery commitments locally against the
 * user's 24-word [RecoveryPhrase].
 */
public object HubInceptionVerifier {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Locally derives `RecordedRecovery.P256` from [recoveryPhrase] and [inception].salt and
     * verifies that the resulting commitment matches `inception.recoveryCommitments`.
     */
    public suspend fun verifyRecoveryCommitment(
        recoveryPhrase: RecoveryPhrase,
        inception: Inception,
    ): Boolean {
        val recordedRecovery =
            P256RecoveryKeyDerivation.deriveRecordedRecovery(
                entropy = recoveryPhrase.toEntropy(),
                salt = inception.salt,
            )
        if (recordedRecovery.method == inception.firstKey) return false
        val commitment = Commitment.of(recordedRecovery.method, inception.salt)
        return commitment in inception.recoveryCommitments
    }

    /**
     * Decodes each [HubPersonaRecord]'s [Inception], validates its signature via [PersonaGraph.of],
     * and returns the first record whose `RecordedRecovery.P256` commitment matches
     * [recoveryPhrase].
     */
    @OptIn(IdentityInternalApi::class)
    public suspend fun findMatchingPersona(
        recoveryPhrase: RecoveryPhrase,
        records: List<HubPersonaRecord>,
    ): VerifiedHubPersonaMatch? {
        val entropy = recoveryPhrase.toEntropy()
        for (record in records) {
            val inception =
                runCatching {
                    val decoded = PersonaStatement.decode(record.inceptionWireHex.hexToByteArray())
                    decoded as? Inception
                }
                    .getOrNull() ?: continue
            if (inception.persona.value != record.personaId) continue
            if (PersonaGraph.of(inception, KeyScheme.P256) == null) continue

            val recordedRecovery =
                P256RecoveryKeyDerivation.deriveRecordedRecovery(
                    entropy = entropy,
                    salt = inception.salt,
                )
            if (recordedRecovery.method == inception.firstKey) continue
            val commitment = Commitment.of(recordedRecovery.method, inception.salt)
            if (commitment in inception.recoveryCommitments) {
                return VerifiedHubPersonaMatch(
                    bundle = InceptionBundle.of(inception),
                    statementWiresHex = record.statementWiresHex,
                )
            }
        }
        return null
    }

    /**
     * Parses JSON returned by `/kuilt-persona/inceptions`. Accepts either a JSON array of `{
     * personaId, inceptionWireHex, statementWiresHex? }` or `{ personaId, wireHex }`, or an object
     * wrapper `{ "inceptions": [...] }` / `{ "personas": [...] }`.
     */
    @Suppress("ThrowsCount")
    public fun decodeRecordsJson(payload: String): List<HubPersonaRecord> {
        val trimmed = payload.trim()
        if (trimmed.isEmpty()) {
            throw HubInceptionLookupException.InvalidResponse("Hub returned an empty response")
        }
        val root =
            try {
                json.parseToJsonElement(trimmed)
            } catch (e: SerializationException) {
                throw HubInceptionLookupException.InvalidResponse(
                    "Invalid JSON response from Hub: ${e.message ?: e::class.simpleName}",
                    e,
                )
            } catch (e: IllegalArgumentException) {
                throw HubInceptionLookupException.InvalidResponse(
                    "Invalid JSON response from Hub: ${e.message ?: e::class.simpleName}",
                    e,
                )
            }

        return extractRecordArray(root).map(::decodeRecordObject)
    }

    @Suppress("ThrowsCount")
    private fun extractRecordArray(root: JsonElement): JsonArray =
        when (root) {
            is JsonArray -> root
            is JsonObject -> {
                val nested = root["inceptions"] ?: root["personas"]
                when {
                    nested is JsonArray -> nested
                    root.containsKey("personaId") -> JsonArray(listOf(root))
                    else ->
                        throw HubInceptionLookupException.InvalidResponse(
                            "Unexpected JSON object shape from Hub",
                        )
                }
            }
            else ->
                throw HubInceptionLookupException.InvalidResponse(
                    "Expected a JSON array from Hub",
                )
        }

    @Suppress("ThrowsCount")
    private fun decodeRecordObject(element: JsonElement): HubPersonaRecord {
        val obj =
            (element as? JsonObject)
                ?: throw HubInceptionLookupException.InvalidResponse(
                    "Expected JSON object entry in Hub response",
                )
        val personaId =
            extractNonBlankString(obj["personaId"])
                ?: throw HubInceptionLookupException.InvalidResponse(
                    "Hub persona record is missing 'personaId'",
                )
        val wireHex =
            extractNonBlankString(obj["inceptionWireHex"] ?: obj["wireHex"])
                ?: throw HubInceptionLookupException.InvalidResponse(
                    "Hub persona record for $personaId is missing 'inceptionWireHex'",
                )
        val statementWiresHex = extractStatementWiresHex(obj, personaId)
        return HubPersonaRecord(
            personaId = personaId,
            inceptionWireHex = wireHex,
            statementWiresHex = statementWiresHex,
        )
    }

    private fun extractNonBlankString(element: JsonElement?): String? =
        (element as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.contentOrNull
            ?.takeIf { it.isNotBlank() }

    private fun extractStatementWiresHex(obj: JsonObject, personaId: String): List<String> {
        val elem = obj["statementWiresHex"] ?: return emptyList()
        val arr =
            (elem as? JsonArray)
                ?: throw HubInceptionLookupException.InvalidResponse(
                    "Invalid 'statementWiresHex' array for $personaId",
                )
        return arr.map { item ->
            (item as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                ?: throw HubInceptionLookupException.InvalidResponse(
                    "Invalid statement hex entry for $personaId",
                )
        }
    }
}
