package io.github.ptitjes.lava.core.document.text.mdld

import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.VersionVector

/**
 * Anchor payload for MD-LD (Markdown Linked Data) semantic annotations.
 *
 * Models the complete MD-LD grammar (`=IRI`/`=#fragment` persistent subjects, `+IRI` soft objects,
 * `p`/`?p`/`!p` directional predicates, `.Class` types, `-` retractions, `^^datatype`, `@lang`,
 * `label`, and `comment`) and implements [us.tractat.kuilt.crdt.Quilted] with commutative,
 * associative, idempotent join-semilattice composition.
 */
@Serializable
public data class MdLdPayload(
    public val iri: String = "",
    public val subjectKind: MdLdSubjectDeclarationKind? = null,
    public val predicates: List<MdLdPredicateSpec> = emptyList(),
    public val typeSpecs: Set<MdLdClassSpec> = emptySet(),
    public val datatype: String = "",
    public val lang: String = "",
    public val label: String = "",
    public val comment: String = "",
) : Quilted<MdLdPayload> {

    /** Asserted ontology class IRIs (`polarity == StatementPolarity.Assert`). */
    public val classes: Set<String>
        get() =
            typeSpecs
                .filter { it.polarity == MdLdStatementPolarity.Assert }
                .map { it.classIri }
                .toSet()

    /** Primary [MdLdSemanticRole] derived deterministically for UI styling and badge rendering. */
    public val semanticRole: MdLdSemanticRole
        get() =
            when {
                subjectKind == MdLdSubjectDeclarationKind.PersistentSubject ->
                    MdLdSemanticRole.Subject
                subjectKind == MdLdSubjectDeclarationKind.SoftObject || predicates.isNotEmpty() ->
                    MdLdSemanticRole.Predicate

                typeSpecs.isNotEmpty() -> MdLdSemanticRole.ClassAnnotation
                iri.isNotEmpty() -> MdLdSemanticRole.Subject
                else -> MdLdSemanticRole.Predicate
            }

    override fun piece(other: MdLdPayload): MdLdPayload {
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

        return MdLdPayload(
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
        a: List<MdLdPredicateSpec>,
        b: List<MdLdPredicateSpec>,
    ): List<MdLdPredicateSpec> {
        val combined = (a + b).distinct()
        val retractedKeys =
            combined
                .filter { it.polarity == MdLdStatementPolarity.Retract }
                .map { Triple(it.predicate, it.direction, it.explicitObject) }
                .toSet()
        return combined
            .filter {
                it.polarity == MdLdStatementPolarity.Retract ||
                    Triple(it.predicate, it.direction, it.explicitObject) !in retractedKeys
            }
            .sorted()
    }

    private fun mergePolarizedClasses(
        a: Set<MdLdClassSpec>,
        b: Set<MdLdClassSpec>,
    ): Set<MdLdClassSpec> {
        val combined = a + b
        val retractedClasses =
            combined
                .filter { it.polarity == MdLdStatementPolarity.Retract }
                .map { it.classIri }
                .toSet()
        return combined
            .filter {
                it.polarity == MdLdStatementPolarity.Retract || it.classIri !in retractedClasses
            }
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
