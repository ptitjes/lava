package io.github.ptitjes.lava.core.text.base

import kotlinx.serialization.Serializable

/** Peritext boundary expansion mode for formatting and semantic spans. */
@Serializable
public enum class ExpandBehavior {
    Before,
    After,
    Both,
    None,
}
