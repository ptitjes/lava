package io.github.ptitjes.lava.core.format.mdld

import io.github.ptitjes.lava.core.editor.style.SemanticRole
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.VersionVector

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
    public val subject: String,
    public val predicate: String,
    public val obj: String,
    public val graph: String,
)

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
}
