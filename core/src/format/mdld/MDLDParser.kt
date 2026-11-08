package io.github.ptitjes.lava.core.format.mdld

import io.github.ptitjes.lava.core.crdt.NoBlock
import io.github.ptitjes.lava.core.crdt.RichText
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.crdt.span.RichTextItem
import io.github.ptitjes.lava.core.crdt.span.SpanId
import io.github.ptitjes.lava.core.editor.style.SemanticRole
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.VersionVector

/** Subject declaration kind in an MD-LD `{...}` attribute block. */
@Serializable
public enum class SubjectDeclarationKind {
    /** `{=IRI}` or `{=#fragment}` — sets the persistent subject for subsequent statements. */
    PersistentSubject,

    /** `{+IRI}` or `{+#fragment}` — declares a soft/temporary object resource for the carrier. */
    SoftObject,
}

/** Direction of a predicate assertion in an MD-LD `{...}` attribute block. */
@Serializable
public enum class PredicateDirection {
    /** `p` (S -> L): Subject to Literal value extracted from the attached value carrier. */
    SubjectToLiteral,

    /** `?p` (S -> O): Subject to Object resource IRI (`+IRI` or link target). */
    SubjectToObject,

    /** `!p` (O -> S): Object resource IRI (`+IRI`) to active Subject (reverse relationship). */
    ObjectToSubject,
}

/** Statement polarity (`+` assert vs `-` retract). */
@Serializable
public enum class StatementPolarity {
    /** `+` (default): Asserts the quad into the knowledge graph. */
    Assert,

    /** `-`: Retracts the quad (`-p`, `-?p`, `-!p`, `-.Class`). */
    Retract,
}

/** Directional predicate specification in an MD-LD annotation. */
@Serializable
public data class MDLDPredicateSpec(
    public val predicate: String,
    public val direction: PredicateDirection = PredicateDirection.SubjectToLiteral,
    public val explicitObject: String = "",
    public val datatype: String = "",
    public val lang: String = "",
    public val polarity: StatementPolarity = StatementPolarity.Assert,
) : Comparable<MDLDPredicateSpec> {
    public val `object`: String
        get() = explicitObject

    override fun compareTo(other: MDLDPredicateSpec): Int =
        compareValuesBy(
            this,
            other,
            { it.predicate },
            { it.direction },
            { it.explicitObject },
            { it.datatype },
            { it.lang },
            { it.polarity },
        )
}

/** Ontology class specification in an MD-LD annotation (`.Class` or `-.Class`). */
@Serializable
public data class MDLDClassSpec(
    public val classIri: String,
    public val polarity: StatementPolarity = StatementPolarity.Assert,
) : Comparable<MDLDClassSpec> {
    override fun compareTo(other: MDLDClassSpec): Int =
        compareValuesBy(this, other, { it.classIri }, { it.polarity })
}

/** Legacy predicate-object pair in an MD-LD annotation, retained for backwards compatibility. */
@Serializable
public data class MDLDPredicate(
    val predicate: String,
    val `object`: String = "",
) : Comparable<MDLDPredicate> {
    override fun compareTo(other: MDLDPredicate): Int {
        val pCmp = predicate.compareTo(other.predicate)
        return if (pCmp != 0) pCmp else `object`.compareTo(other.`object`)
    }
}

/**
 * Anchor payload for MD-LD (Markdown Linked Data) semantic annotations.
 *
 * Models the complete MD-LD grammar (`=IRI`/`=#fragment` persistent subjects, `+IRI` soft objects,
 * `p`/`?p`/`!p` directional predicates, `.Class` types, `-` retractions, `^^datatype`, `@lang`,
 * `label`, and `comment`) and implements [Quilted] with commutative, associative, idempotent
 * join-semilattice composition.
 */
@Serializable
public data class MDLDPayload(
    public val iri: String = "",
    public val subjectKind: SubjectDeclarationKind? = null,
    public val predicates: List<MDLDPredicateSpec> = emptyList(),
    public val typeSpecs: Set<MDLDClassSpec> = emptySet(),
    public val datatype: String = "",
    public val lang: String = "",
    public val label: String = "",
    public val comment: String = "",
) : Quilted<MDLDPayload> {

    public constructor(
        iri: String = "",
        predicates: List<MDLDPredicate> = emptyList(),
        classes: Set<String> = emptySet(),
        label: String = "",
        comment: String = "",
    ) : this(
        iri = iri,
        subjectKind = if (iri.isNotEmpty()) SubjectDeclarationKind.PersistentSubject else null,
        predicates =
            predicates.map { p ->
                MDLDPredicateSpec(
                    predicate = p.predicate,
                    direction =
                        if (p.`object`.isNotEmpty()) PredicateDirection.SubjectToObject
                        else PredicateDirection.SubjectToLiteral,
                    explicitObject = p.`object`,
                )
            },
        typeSpecs = classes.map { MDLDClassSpec(it) }.toSet(),
        label = label,
        comment = comment,
    )

    /** Asserted ontology class IRIs (`polarity == StatementPolarity.Assert`). */
    public val classes: Set<String>
        get() =
            typeSpecs.filter { it.polarity == StatementPolarity.Assert }.map { it.classIri }.toSet()

    /** Primary [SemanticRole] derived deterministically for UI styling and badge rendering. */
    public val semanticRole: SemanticRole
        get() =
            when {
                subjectKind == SubjectDeclarationKind.PersistentSubject -> SemanticRole.Subject
                subjectKind == SubjectDeclarationKind.SoftObject || predicates.isNotEmpty() ->
                    SemanticRole.Predicate
                typeSpecs.isNotEmpty() -> SemanticRole.ClassAnnotation
                iri.isNotEmpty() -> SemanticRole.Subject
                else -> SemanticRole.Predicate
            }

    override fun piece(other: MDLDPayload): MDLDPayload {
        val mergedIri = mergeStrings(iri, other.iri)
        val mergedSubjectKind =
            when {
                subjectKind == null -> other.subjectKind
                other.subjectKind == null -> subjectKind
                subjectKind == other.subjectKind -> subjectKind
                else -> minOf(subjectKind, other.subjectKind)
            }

        val mergedPredicates = mergePolarizedPredicates(predicates, other.predicates)
        val mergedTypeSpecs = mergePolarizedClasses(typeSpecs, other.typeSpecs)

        return MDLDPayload(
            iri = mergedIri,
            subjectKind = mergedSubjectKind,
            predicates = mergedPredicates,
            typeSpecs = mergedTypeSpecs,
            datatype = mergeStrings(datatype, other.datatype),
            lang = mergeStrings(lang, other.lang),
            label = mergeStrings(label, other.label),
            comment = mergeStrings(comment, other.comment),
        )
    }

    private fun mergePolarizedPredicates(
        a: List<MDLDPredicateSpec>,
        b: List<MDLDPredicateSpec>,
    ): List<MDLDPredicateSpec> {
        val combined = (a + b).distinct()
        val retractedKeys =
            combined
                .filter { it.polarity == StatementPolarity.Retract }
                .map { Triple(it.predicate, it.direction, it.explicitObject) }
                .toSet()
        return combined
            .filter {
                it.polarity == StatementPolarity.Retract ||
                    Triple(it.predicate, it.direction, it.explicitObject) !in retractedKeys
            }
            .sorted()
    }

    private fun mergePolarizedClasses(
        a: Set<MDLDClassSpec>,
        b: Set<MDLDClassSpec>,
    ): Set<MDLDClassSpec> {
        val combined = a + b
        val retractedClasses =
            combined.filter { it.polarity == StatementPolarity.Retract }.map { it.classIri }.toSet()
        return combined
            .filter { it.polarity == StatementPolarity.Retract || it.classIri !in retractedClasses }
            .sorted()
            .toSet()
    }

    private fun mergeStrings(a: String, b: String): String =
        when {
            a.isEmpty() -> b
            b.isEmpty() -> a
            a == b -> a
            else -> minOf(a, b)
        }

    override fun causalDots(): Set<Dot> = emptySet()

    override fun causalFloor(): VersionVector = VersionVector()

    @Deprecated("Use piece(other) instead", ReplaceWith("piece(other)"))
    public fun merge(other: MDLDPayload): MDLDPayload = piece(other)
}

/**
 * Parses CommonMark MD-LD syntax and produces a [RichText] sequence.
 *
 * MD-LD syntax patterns:
 * - `{=IRI}` — entity definition with IRI subject (e.g., `{=http://example.org/Concept}`)
 * - `{+IRI ?pred}` — entity with predicate (e.g., `{+http://example.org/Concept
 *   ?http://schema.org/name}`)
 * - `{.Class}` — type class annotation (e.g., `{.schema:Person}`)
 *
 * The parser translates these patterns into [RichTextItem.Text] character sequences and paired
 * [RichTextItem.Anchor] tokens with [MDLDPayload] payloads.
 *
 * Example:
 * ```
 * Hello {=http://example.org/World}world{/}!
 * ```
 *
 * Produces: "Hello " + anchor("world") + "!" with the anchor carrying the IRI payload.
 */
public class MDLDParser {

    /**
     * Parse an MD-LD document string into a [RichText] sequence.
     *
     * @param replicaId the local peer identifier for CRDT operations
     * @param mdldText the CommonMark MD-LD text to parse
     * @return a [RichText] sequence with text characters and paired anchor payloads
     */
    public fun parse(replicaId: String, mdldText: String): RichText<NoBlock, MDLDPayload> {
        val richText = RichText<MDLDPayload>(replicaId = replicaId)
        val tokens = tokenize(mdldText)

        richText.edit(coalesce = false) {
            for (token in tokens) {
                when (token) {
                    is Token.Text -> {
                        insert(length, token.text)
                    }
                    is Token.EntityStart -> {
                        val startIdx = length
                        if (token.text.isNotEmpty()) {
                            insert(length, token.text)
                        }
                        val payload = buildPayload(token)
                        val endIdx = length
                        val range =
                            if (startIdx == endIdx) startIdx..<startIdx else startIdx..<endIdx
                        addSpan(
                            range = range,
                            attributes = payload,
                            expand = ExpandBehavior.None,
                            spanId = SpanId(token.spanId),
                        )
                    }
                    is Token.NewLine -> {
                        insert(length, "\n")
                    }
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
        IRI, // {=IRI}
        Predicate, // {+IRI ?pred}
        Class, // {.Class}
        Label, // {:label}
        Comment, // {#comment}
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
                            val textCarrier =
                                if (closeTag > end + 1) {
                                    input.substring(end + 1, closeTag)
                                } else {
                                    ""
                                }
                            spanCounter++
                            tokens.add(
                                Token.EntityStart(
                                    text = textCarrier,
                                    spanId = "mdld-span-$spanCounter",
                                    type = EntityType.Predicate,
                                    value = pred,
                                ),
                            )
                            if (closeTag >= 0) {
                                i = closeTag + 3
                                continue
                            }
                        }
                        content.startsWith("=") -> {
                            // {=IRI} pattern — entity definition
                            val iri = content.substring(1).trim()
                            val closeTag = input.indexOf("{/}", end + 1)
                            val textCarrier =
                                if (closeTag > end + 1) {
                                    input.substring(end + 1, closeTag)
                                } else {
                                    iri
                                }
                            spanCounter++
                            tokens.add(
                                Token.EntityStart(
                                    text = textCarrier,
                                    spanId = "mdld-span-$spanCounter",
                                    type = EntityType.IRI,
                                    value = iri,
                                ),
                            )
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
                            val textCarrier =
                                if (closeTag > end + 1) {
                                    input.substring(end + 1, closeTag)
                                } else {
                                    iri
                                }
                            spanCounter++
                            tokens.add(
                                Token.EntityStart(
                                    text = textCarrier,
                                    spanId = "mdld-span-$spanCounter",
                                    type = EntityType.Predicate,
                                    value = pred,
                                ),
                            )
                            if (closeTag >= 0) {
                                i = closeTag + 3
                                continue
                            }
                        }
                        content.startsWith(".") -> {
                            // {.Class} pattern — type class
                            val className = content.substring(1).trim()
                            val closeTag = input.indexOf("{/}", end + 1)
                            val textCarrier =
                                if (closeTag > end + 1) {
                                    input.substring(end + 1, closeTag)
                                } else {
                                    className
                                }
                            spanCounter++
                            tokens.add(
                                Token.EntityStart(
                                    text = textCarrier,
                                    spanId = "mdld-span-$spanCounter",
                                    type = EntityType.Class,
                                    value = className,
                                ),
                            )
                            if (closeTag >= 0) {
                                i = closeTag + 3
                                continue
                            }
                        }
                        content.startsWith(":") -> {
                            // {:label} pattern — label
                            val label = content.substring(1).trim()
                            spanCounter++
                            tokens.add(
                                Token.EntityStart(
                                    text = label,
                                    spanId = "mdld-span-$spanCounter",
                                    type = EntityType.Label,
                                    value = label,
                                ),
                            )
                        }
                        content.startsWith("#") -> {
                            // {#comment} pattern — comment
                            val comment = content.substring(1).trim()
                            spanCounter++
                            tokens.add(
                                Token.EntityStart(
                                    text = comment,
                                    spanId = "mdld-span-$spanCounter",
                                    type = EntityType.Comment,
                                    value = comment,
                                ),
                            )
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
