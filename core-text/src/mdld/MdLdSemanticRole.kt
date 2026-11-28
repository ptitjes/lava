package io.github.ptitjes.lava.core.text.mdld

import kotlinx.serialization.Serializable

/** Semantic role classification for Linked Data (`MD-LD`) annotations. */
@Serializable
public enum class MdLdSemanticRole {
    Subject,
    Predicate,
    ClassAnnotation,
}
