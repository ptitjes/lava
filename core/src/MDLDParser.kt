package io.github.ptitjes.lava.core

import kotlinx.serialization.Serializable
import us.tractat.kuilt.ext.richtext.ExpandBehavior
import us.tractat.kuilt.ext.richtext.Mergeable
import us.tractat.kuilt.ext.richtext.RichText
import us.tractat.kuilt.ext.richtext.RichTextItem

/**
 * Anchor payload for MD-LD (Markdown Linked Data) semantic annotations.
 *
 * Carries the IRI subject, optional predicate-object pairs, and type classes
 * for a Linked Data entity annotation.  Implements [Mergeable] so that
 * concurrent edits to entity attributes merge deterministically using
 * set-union semantics for predicates and classes.
 *
 * @param iri the primary IRI subject of the entity (e.g., `http://example.org/Concept`)
 * @param predicates list of predicate-object pairs (e.g., `rdf:type` -> `schema:Person`)
 * @param classes set of type classes (e.g., `schema:Person`)
 * @param label optional human-readable label
 * @param comment optional comment text
 */
@Serializable
public data class MDLDPayload(
    val iri: String = "",
    val predicates: List<MDLDPredicate> = emptyList(),
    val classes: Set<String> = emptySet(),
    val label: String = "",
    val comment: String = "",
) : Mergeable {
    override fun merge(other: Mergeable): Mergeable {
        val otherPayload = other as? MDLDPayload ?: return this

        // Merge IRIs: prefer non-empty
        val mergedIri = if (iri.isNotEmpty()) iri else otherPayload.iri

        // Merge predicates: union by predicate key, keeping all objects
        val mergedPredicates = predicates + otherPayload.predicates

        // Merge classes: set union
        val mergedClasses = classes + otherPayload.classes

        // Merge labels: prefer non-empty, deterministic tie-break
        val mergedLabel = if (label.isNotEmpty() && otherPayload.label.isNotEmpty()) {
            minOf(label, otherPayload.label)
        } else {
            label.ifEmpty { otherPayload.label }
        }

        // Merge comments: prefer non-empty, deterministic tie-break
        val mergedComment = if (comment.isNotEmpty() && otherPayload.comment.isNotEmpty()) {
            minOf(comment, otherPayload.comment)
        } else {
            comment.ifEmpty { otherPayload.comment }
        }

        return MDLDPayload(
            iri = mergedIri,
            predicates = mergedPredicates,
            classes = mergedClasses,
            label = mergedLabel,
            comment = mergedComment,
        )
    }
}

/**
 * A predicate-object pair in an MD-LD annotation.
 *
 * @param predicate the predicate IRI (e.g., `http://schema.org/name`)
 * @param object the object value (IRI or literal)
 */
@Serializable
public data class MDLDPredicate(
    val predicate: String,
    val `object`: String,
)

/**
 * Parses CommonMark MD-LD syntax and produces a [RichText] sequence.
 *
 * MD-LD syntax patterns:
 * - `{=IRI}` — entity definition with IRI subject (e.g., `{=http://example.org/Concept}`)
 * - `{+IRI ?pred}` — entity with predicate (e.g., `{+http://example.org/Concept ?http://schema.org/name}`)
 * - `{.Class}` — type class annotation (e.g., `{.schema:Person}`)
 *
 * The parser translates these patterns into [RichTextItem.Text] character sequences
 * and paired [RichTextItem.Anchor] tokens with [MDLDPayload] payloads.
 *
 * Example:
 * ```
 * Hello {=http://example.org/World}world{/}!
 * ```
 * Produces: "Hello " + anchor("world") + "!"
 * with the anchor carrying the IRI payload.
 */
public class MDLDParser {

    /**
     * Parse an MD-LD document string into a [RichText] sequence.
     *
     * @param replicaId the local peer identifier for CRDT operations
     * @param mdldText the CommonMark MD-LD text to parse
     * @return a [RichText] sequence with text characters and paired anchor payloads
     */
    public fun parse(replicaId: String, mdldText: String): RichText<MDLDPayload> {
        val richText = RichText<MDLDPayload>(replicaId = replicaId)
        val tokens = tokenize(mdldText)

        for (token in tokens) {
            when (token) {
                is Token.Text -> {
                    for (ch in token.text) {
                        richText.insertChar(richText.unicodeLength(), ch)
                    }
                }
                is Token.EntityStart -> {
                    // Insert the entity text carrier
                    for (ch in token.text) {
                        richText.insertChar(richText.unicodeLength(), ch)
                    }

                    // Build payload from the entity definition
                    val payload = buildPayload(token)

                    // Insert anchor pair around the entity text
                    val startIdx = richText.unicodeLength() - token.text.length
                    richText.insertAnchorPair(
                        spanId = token.spanId,
                        startUnicode = startIdx,
                        endUnicode = richText.unicodeLength(),
                        payload = payload,
                        expand = ExpandBehavior.None,
                    )
                }
                is Token.NewLine -> {
                    richText.insertChar(richText.unicodeLength(), '\n')
                }
            }
        }

        return richText
    }

    private fun buildPayload(token: Token.EntityStart): MDLDPayload {
        return when (token.type) {
            EntityType.IRI -> MDLDPayload(iri = token.value)
            EntityType.Predicate -> {
                // Parse predicate value: "?predicate"
                val pred = token.value.removePrefix("?")
                MDLDPayload(
                    predicates = listOf(MDLDPredicate(predicate = pred, `object` = "")),
                )
            }
            EntityType.Class -> MDLDPayload(classes = setOf(token.value))
            EntityType.Label -> MDLDPayload(label = token.value)
            EntityType.Comment -> MDLDPayload(comment = token.value)
        }
    }

    private enum class EntityType {
        IRI,       // {=IRI}
        Predicate, // {+IRI ?pred}
        Class,     // {.Class}
        Label,     // {:label}
        Comment,   // {#comment}
    }

    private sealed interface Token {
        data class Text(val text: String) : Token
        data class EntityStart(
            val text: String,
            val spanId: String,
            val type: EntityType,
            val value: String,
        ) : Token
        data object NewLine : Token
    }

    private fun tokenize(input: String): List<Token> {
        val tokens = mutableListOf<Token>()
        var i = 0
        var spanCounter = 0

        while (i < input.length) {
            when {
                input[i] == '{' -> {
                    // Find the closing brace
                    val end = input.indexOf('}', i)
                    if (end < 0) {
                        // No closing brace, treat as plain text
                        tokens.add(Token.Text("{"))
                        i++
                        continue
                    }

                    val content = input.substring(i + 1, end)

                    // Check for entity patterns
                    when {
                        content == "/" -> {
                            // {/} is a closing tag — skip it, handled by serializer
                        }
                        content.startsWith("=") -> {
                            // {=IRI} pattern — entity definition
                            val iri = content.substring(1).trim()
                            spanCounter++
                            tokens.add(Token.EntityStart(
                                text = iri,
                                spanId = "mdld-span-$spanCounter",
                                type = EntityType.IRI,
                                value = iri,
                            ))
                        }
                        content.startsWith("+") -> {
                            // {+IRI ?pred} pattern — entity with predicate
                            val parts = content.substring(1).trim().split(" ")
                            val iri = parts.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: ""
                            val pred = parts.drop(1).joinToString(" ").trim()
                            spanCounter++
                            tokens.add(Token.EntityStart(
                                text = iri,
                                spanId = "mdld-span-$spanCounter",
                                type = EntityType.Predicate,
                                value = pred,
                            ))
                        }
                        content.startsWith(".") -> {
                            // {.Class} pattern — type class
                            val className = content.substring(1).trim()
                            spanCounter++
                            tokens.add(Token.EntityStart(
                                text = className,
                                spanId = "mdld-span-$spanCounter",
                                type = EntityType.Class,
                                value = className,
                            ))
                        }
                        content.startsWith(":") -> {
                            // {:label} pattern — label
                            val label = content.substring(1).trim()
                            spanCounter++
                            tokens.add(Token.EntityStart(
                                text = label,
                                spanId = "mdld-span-$spanCounter",
                                type = EntityType.Label,
                                value = label,
                            ))
                        }
                        content.startsWith("#") -> {
                            // {#comment} pattern — comment
                            val comment = content.substring(1).trim()
                            spanCounter++
                            tokens.add(Token.EntityStart(
                                text = comment,
                                spanId = "mdld-span-$spanCounter",
                                type = EntityType.Comment,
                                value = comment,
                            ))
                        }
                        else -> {
                            // Unknown pattern, treat as plain text
                            tokens.add(Token.Text("{${content}}"))
                        }
                    }

                    i = end + 1
                }
                input[i] == '\n' -> {
                    tokens.add(Token.NewLine)
                    i++
                }
                else -> {
                    // Collect plain text until next special character
                    var j = i
                    while (j < input.length && input[j] != '{' && input[j] != '\n') {
                        j++
                    }
                    val text = input.substring(i, j)
                    if (text.isNotEmpty()) {
                        tokens.add(Token.Text(text))
                    }
                    i = j
                }
            }
        }

        return tokens
    }
}
