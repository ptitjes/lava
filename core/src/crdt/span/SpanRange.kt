package io.github.ptitjes.lava.core.crdt.span

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Discriminator between start and end anchors of a rich text span. */
@Serializable
public enum class AnchorType {
    Start,
    End,
}

/** Peritext boundary expansion mode for formatting and semantic spans. */
@Serializable
public enum class ExpandBehavior {
    Before,
    After,
    Both,
    None,
}

/** An item in the rich-text Fugue sequence. */
@Serializable
public sealed interface RichTextItem {

    @Serializable public data class Text(val char: Char) : RichTextItem

    @Serializable
    public data class Anchor(
        val spanId: SpanId,
        val type: AnchorType,
        val expand: ExpandBehavior = ExpandBehavior.Both,
    ) : RichTextItem

    /**
     * Entity representing a block-splitting line break (`\n`) that opens a new block. Replaces the
     * former pair of `\n` Text entity + zero-length BlockMarker entity.
     */
    @Serializable @SerialName("b") public data object BlockBreak : RichTextItem
}
