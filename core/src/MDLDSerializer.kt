package io.github.ptitjes.lava.core

import kotlinx.serialization.Serializable
import us.tractat.kuilt.ext.richtext.AnchorType
import us.tractat.kuilt.ext.richtext.RichText
import us.tractat.kuilt.ext.richtext.RichTextItem
import us.tractat.kuilt.ext.richtext.SpanId

/**
 * Serializes a [RichText] sequence with [MDLDPayload] anchors back into
 * valid CommonMark MD-LD text for interoperability with external tools.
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
    public fun serialize(richText: RichText<MDLDPayload>): String {
        val items = richText.visibleItems()
        val sb = StringBuilder()

        // Track open spans for proper closing
        val openSpans = mutableListOf<RichTextItem.Anchor>()

        for (item in items) {
            when (item) {
                is RichTextItem.Text -> {
                    sb.append(item.char)
                }
                is RichTextItem.Anchor -> {
                    when (item.type) {
                        AnchorType.Start -> {
                            // Emit the opening MD-LD tag
                            val payload = richText.getPayload(item.spanId)
                            if (payload != null) {
                                sb.append(emitOpeningTag(payload))
                            }
                            openSpans.add(item)
                        }
                        AnchorType.End -> {
                            // Emit the closing tag
                            sb.append("{/}")
                            if (openSpans.isNotEmpty()) {
                                openSpans.removeAt(openSpans.lastIndex)
                            }
                        }
                    }
                }
            }
        }

        return sb.toString()
    }

    /**
     * Serialize a [RichText] sequence to a list of MD-LD quad tuples
     * for insertion into the Quad Store projection.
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
    public fun extractQuads(richText: RichText<MDLDPayload>, docId: String): List<Quad> {
        val quads = mutableListOf<Quad>()
        val items = richText.visibleItems()

        // Walk the sequence and collect active spans with their text carriers
        val spanTexts = mutableMapOf<SpanId, StringBuilder>()
        val activeSpans = mutableListOf<RichTextItem.Anchor>()

        for (item in items) {
            when (item) {
                is RichTextItem.Text -> {
                    // Add character to all active spans
                    for (anchor in activeSpans) {
                        spanTexts.getOrPut(anchor.spanId) { StringBuilder() }.append(item.char)
                    }
                }
                is RichTextItem.Anchor -> {
                    when (item.type) {
                        AnchorType.Start -> activeSpans.add(item)
                        AnchorType.End -> if (activeSpans.isNotEmpty()) activeSpans.removeAt(activeSpans.lastIndex)
                    }
                }
            }
        }

        // Generate quads for each span
        for (item in items) {
            if (item is RichTextItem.Anchor && item.type == AnchorType.Start) {
                val payload = richText.getPayload(item.spanId) ?: continue
                val subject = payload.iri.ifEmpty { item.spanId.value }
                val textCarrier = spanTexts[item.spanId]?.toString()?.trim().orEmpty()

                // Only emit quads if the text carrier is non-empty
                if (textCarrier.isEmpty()) continue

                // Add class quads
                for (cls in payload.classes) {
                    quads.add(Quad(
                        subject = subject,
                        predicate = "http://www.w3.org/1999/02/22-rdf-syntax-ns#type",
                        obj = cls,
                        graph = docId,
                    ))
                }

                // Add predicate quads
                for (pred in payload.predicates) {
                    quads.add(Quad(
                        subject = subject,
                        predicate = pred.predicate,
                        obj = pred.`object`.ifEmpty { textCarrier },
                        graph = docId,
                    ))
                }

                // Add label quad if present
                if (payload.label.isNotEmpty()) {
                    quads.add(Quad(
                        subject = subject,
                        predicate = "http://www.w3.org/2000/01/rdf-schema#label",
                        obj = payload.label,
                        graph = docId,
                    ))
                }

                // Add comment quad if present
                if (payload.comment.isNotEmpty()) {
                    quads.add(Quad(
                        subject = subject,
                        predicate = "http://www.w3.org/2000/01/rdf-schema#comment",
                        obj = payload.comment,
                        graph = docId,
                    ))
                }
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
