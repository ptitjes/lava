package io.github.ptitjes.lava.core.document.text.base

import kotlinx.serialization.Serializable

/**
 * Directional affiliation resolving whether an insertion at an anchor boundary falls to the left or
 * right of the boundary.
 */
@Serializable
public enum class CaretBias {
    Left,
    Right,
}
