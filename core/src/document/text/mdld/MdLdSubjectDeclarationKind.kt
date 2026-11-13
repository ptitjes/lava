package io.github.ptitjes.lava.core.document.text.mdld

import kotlinx.serialization.Serializable

/** Subject declaration kind in an MD-LD `{...}` attribute block. */
@Serializable
public enum class MdLdSubjectDeclarationKind {
    /** `{=IRI}` or `{=#fragment}` — sets the persistent subject for subsequent statements. */
    PersistentSubject,

    /** `{+IRI}` or `{+#fragment}` — declares a soft/temporary object resource for the carrier. */
    SoftObject,
}
