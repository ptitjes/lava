package io.github.ptitjes.lava.core.format.mdld

import io.github.ptitjes.lava.core.crdt.RichText
import kotlinx.serialization.Serializable

/**
 * Serializes a [RichText] sequence with [MDLDPayload] anchors back into valid CommonMark MD-LD text
 * for interoperability with external tools.
 *
 * The serializer walks the [RichText] sequence and emits:
 * - Plain text characters as-is
 * - Entity spans as `{=IRI}text{/}` patterns with embedded payload metadata
 * - Newline characters preserved from the sequence
 *
 * Example output:
 * ```
 * Hello {=http://example.org/World}world{/}!
 * ```
 */
public class MDLDSerializer {

    /**
     * Serialize a [RichText] sequence back into CommonMark MD-LD text.
     *
     * @param richText the rich-text sequence to serialize
     * @return the CommonMark MD-LD text representation
     */
    public fun serialize(richText: RichText<*, MDLDPayload>): String {
        val text = richText.text()
        val spans = richText.currentRope.spans
        if (spans.isEmpty()) return text

        val startsByPos = spans.groupBy { it.start }
        val endsByPos = spans.groupBy { it.end }

        val sb = StringBuilder()
        for (i in 0..text.length) {
            // First emit closing tags for spans ending at i
            endsByPos[i]?.forEach {
                sb.append("{/}")
            }
            // Then emit opening tags for spans starting at i
            startsByPos[i]?.forEach { span ->
                sb.append(emitOpeningTag(span.payload))
            }
            // Then emit character at i
            if (i < text.length) {
                sb.append(text[i])
            }
        }

        return sb.toString()
    }

    /**
     * Serialize a [RichText] sequence to a list of MD-LD quad tuples for insertion into the Quad
     * Store projection.
     *
     * Each active entity span produces quads based on its payload:
     * - Subject: the entity IRI
     * - Predicate: each predicate in the payload
     * - Object: the predicate's object value
     * - Graph: the document identifier
     *
     * @param richText the rich-text sequence to extract quads from
     * @param docId the document identifier for the graph context
     * @return list of (subject, predicate, object, graph) tuples
     */
    public fun extractQuads(richText: RichText<*, MDLDPayload>, docId: String): List<Quad> {
        val quads = mutableListOf<Quad>()
        val text = richText.text()
        val spans = richText.currentRope.spans

        for (span in spans) {
            val payload = span.payload
            val subject = payload.iri.ifEmpty { span.spanId.value }
            val startIdx = span.start.coerceIn(0, text.length)
            val endIdx = span.end.coerceIn(startIdx, text.length)
            val textCarrier = text.substring(startIdx, endIdx).trim()

            // Only emit quads if the text carrier is non-empty
            if (textCarrier.isEmpty()) continue

            // Add class quads
            for (cls in payload.classes) {
                quads.add(
                    Quad(
                        subject = subject,
                        predicate = "http://www.w3.org/1999/02/22-rdf-syntax-ns#type",
                        obj = cls,
                        graph = docId,
                    ),
                )
            }

            // Add predicate quads
            for (pred in payload.predicates) {
                quads.add(
                    Quad(
                        subject = subject,
                        predicate = pred.predicate,
                        obj = pred.explicitObject.ifEmpty { textCarrier },
                        graph = docId,
                    ),
                )
            }

            // Add label quad if present
            if (payload.label.isNotEmpty()) {
                quads.add(
                    Quad(
                        subject = subject,
                        predicate = "http://www.w3.org/2000/01/rdf-schema#label",
                        obj = payload.label,
                        graph = docId,
                    ),
                )
            }

            // Add comment quad if present
            if (payload.comment.isNotEmpty()) {
                quads.add(
                    Quad(
                        subject = subject,
                        predicate = "http://www.w3.org/2000/01/rdf-schema#comment",
                        obj = payload.comment,
                        graph = docId,
                    ),
                )
            }
        }

        return quads
    }

    private fun emitOpeningTag(payload: MDLDPayload): String {
        val parts = mutableListOf<String>()

        // Primary IRI
        if (payload.iri.isNotEmpty()) {
            parts.add("{=${payload.iri}")
        }

        // Classes
        for (cls in payload.classes) {
            parts.appendIfNotEmpty("{.$cls")
        }

        // Predicates
        for (pred in payload.predicates) {
            parts.appendIfNotEmpty("{+$pred")
        }

        // Label
        if (payload.label.isNotEmpty()) {
            parts.appendIfNotEmpty("{:${payload.label}")
        }

        // Comment
        if (payload.comment.isNotEmpty()) {
            parts.appendIfNotEmpty("{#${payload.comment}")
        }

        return if (parts.isNotEmpty()) {
            parts.joinToString("") + "}"
        } else {
            "{}"
        }
    }

    private fun MutableList<String>.appendIfNotEmpty(value: String) {
        if (value.isNotEmpty()) {
            add(value)
        }
    }
}

/**
 * An RDF quad tuple for the Quad Store projection.
 *
 * @param subject the subject IRI
 * @param predicate the predicate IRI
 * @param obj the object value (IRI or literal)
 * @param graph the graph context (document identifier)
 */
@Serializable
public data class Quad(
    val subject: String,
    val predicate: String,
    val obj: String,
    val graph: String,
)
