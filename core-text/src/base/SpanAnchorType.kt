package io.github.ptitjes.lava.core.text.base

import kotlinx.serialization.Serializable

/** Discriminator between start and end anchors of a rich text span. */
@Serializable
public enum class SpanAnchorType {
    Start,
    End,
}
