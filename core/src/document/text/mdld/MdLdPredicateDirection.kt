package io.github.ptitjes.lava.core.document.text.mdld

import kotlinx.serialization.Serializable

/** Direction of a predicate assertion in an MD-LD `{...}` attribute block. */
@Serializable
public enum class MdLdPredicateDirection {
    /** `p` (S -> L): Subject to Literal value extracted from the attached value carrier. */
    SubjectToLiteral,

    /** `?p` (S -> O): Subject to Object resource IRI (`+IRI` or link target). */
    SubjectToObject,

    /** `!p` (O -> S): Object resource IRI (`+IRI`) to active Subject (reverse relationship). */
    ObjectToSubject,
}
