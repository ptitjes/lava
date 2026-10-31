package io.github.ptitjes.lava.core.format.mdld

import io.github.ptitjes.lava.core.crdt.RichText
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.crdt.span.RichTextItem
import io.github.ptitjes.lava.core.crdt.span.SpanId
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.VersionVector

/**
 * Anchor payload for MD-LD (Markdown Linked Data) semantic annotations.
 *
 * Carries the IRI subject, optional predicate-object pairs, and type classes
 * for a Linked Data entity annotation. Implements [Quilted] so that
 * concurrent edits to entity attributes merge deterministically using
 * join-semilattice composition with set-union semantics for predicates and classes.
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
) : Quilted<MDLDPayload> {

    override fun piece(other: MDLDPayload): MDLDPayload {
        // Merge IRIs: prefer non-empty, deterministic tie-break
        val mergedIri = when {
            iri.isEmpty() -> other.iri
            other.iri.isEmpty() -> iri
            iri == other.iri -> iri
            else -> minOf(iri, other.iri)
        }

        // Merge predicates: union preserving all distinct predicates, deterministically sorted
        val mergedPredicates = (predicates + other.predicates).distinct().sorted()

        // Merge classes: set union
        val mergedClasses = classes + other.classes

        // Merge labels: prefer non-empty, deterministic tie-break
        val mergedLabel = when {
            label.isEmpty() -> other.label
            other.label.isEmpty() -> label
            label == other.label -> label
            else -> minOf(label, other.label)
        }

        // Merge comments: prefer non-empty, deterministic tie-break
        val mergedComment = when {
            comment.isEmpty() -> other.comment
            other.comment.isEmpty() -> comment
            comment == other.comment -> comment
            else -> minOf(comment, other.comment)
        }

        return MDLDPayload(
            iri = mergedIri,
            predicates = mergedPredicates,
            classes = mergedClasses,
            label = mergedLabel,
            comment = mergedComment,
        )
    }

    override fun causalDots(): Set<Dot> = emptySet()
    override fun causalFloor(): VersionVector = VersionVector()

    @Deprecated("Use piece(other) instead", ReplaceWith("piece(other)"))
    public fun merge(other: MDLDPayload): MDLDPayload = piece(other)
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
) : Comparable<MDLDPredicate> {
    override fun compareTo(other: MDLDPredicate): Int {
        val pCmp = predicate.compareTo(other.predicate)
        return if (pCmp != 0) pCmp else `object`.compareTo(other.`object`)
    }
}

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
                        richText.insertChar(richText.length, ch)
                    }
                }
                is Token.EntityStart -> {
                    // Insert the entity text carrier
                    for (ch in token.text) {
                        richText.insertChar(richText.length, ch)
                    }

                    // Build payload from the entity definition
                    val payload = buildPayload(token)

                    // Insert anchor pair around the entity text
                    val startIdx = richText.length - token.text.length
                    richText.insertAnchorPair(
                        spanId = SpanId(token.spanId),
                        start = startIdx,
                        end = richText.length,
                        payload = payload,
                        expand = ExpandBehavior.None,
                    )
                }
                is Token.NewLine -> {
                    richText.insertChar(richText.length, '\n')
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
                        content.startsWith("?") -> {
                            // {?pred} pattern — predicate annotation with text carrier inside
                            val pred = content.substring(1).trim()
                            val closeTag = input.indexOf("{/}", end + 1)
                            val textCarrier = if (closeTag > end + 1) {
                                input.substring(end + 1, closeTag)
                            } else {
                                ""
                            }
                            spanCounter++
                            tokens.add(Token.EntityStart(
                                text = textCarrier,
                                spanId = "mdld-span-$spanCounter",
                                type = EntityType.Predicate,
                                value = pred,
                            ))
                            if (closeTag >= 0) {
                                i = closeTag + 3
                                continue
                            }
                        }
                        content.startsWith("=") -> {
                            // {=IRI} pattern — entity definition
                            val iri = content.substring(1).trim()
                            val closeTag = input.indexOf("{/}", end + 1)
                            val textCarrier = if (closeTag > end + 1) {
                                input.substring(end + 1, closeTag)
                            } else {
                                iri
                            }
                            spanCounter++
                            tokens.add(Token.EntityStart(
                                text = textCarrier,
                                spanId = "mdld-span-$spanCounter",
                                type = EntityType.IRI,
                                value = iri,
                            ))
                            if (closeTag >= 0) {
                                i = closeTag + 3
                                continue
                            }
                        }
                        content.startsWith("+") -> {
                            // {+IRI ?pred} pattern — entity with predicate
                            val parts = content.substring(1).trim().split(" ")
                            val iri = parts.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: ""
                            val pred = parts.drop(1).joinToString(" ").trim()
                            val closeTag = input.indexOf("{/}", end + 1)
                            val textCarrier = if (closeTag > end + 1) {
                                input.substring(end + 1, closeTag)
                            } else {
                                iri
                            }
                            spanCounter++
                            tokens.add(Token.EntityStart(
                                text = textCarrier,
                                spanId = "mdld-span-$spanCounter",
                                type = EntityType.Predicate,
                                value = pred,
                            ))
                            if (closeTag >= 0) {
                                i = closeTag + 3
                                continue
                            }
                        }
                        content.startsWith(".") -> {
                            // {.Class} pattern — type class
                            val className = content.substring(1).trim()
                            val closeTag = input.indexOf("{/}", end + 1)
                            val textCarrier = if (closeTag > end + 1) {
                                input.substring(end + 1, closeTag)
                            } else {
                                className
                            }
                            spanCounter++
                            tokens.add(Token.EntityStart(
                                text = textCarrier,
                                spanId = "mdld-span-$spanCounter",
                                type = EntityType.Class,
                                value = className,
                            ))
                            if (closeTag >= 0) {
                                i = closeTag + 3
                                continue
                            }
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
