package io.github.ptitjes.lava.core.text.md

import kotlinx.serialization.Serializable

/** List item flavor for [MdBlockWrapper.ListItem]. */
@Serializable
public enum class MdListKind {
    Bullet,
    Ordered,
    Task,
}
