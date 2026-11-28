package io.github.ptitjes.lava.core.text.md

import kotlinx.serialization.Serializable

/** Callout admonition flavor for [MdBlockWrapper.Callout]. */
@Serializable
public enum class MdCalloutKind {
    Note,
    Tip,
    Info,
    Warning,
    Danger,
}
