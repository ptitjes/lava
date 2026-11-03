package io.github.ptitjes.lava.core.crdt.span

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Discriminator between start and end anchors of a rich text span.
 */
@Serializable
public enum class AnchorType {
    Start,
    End,
}

/**
 * Peritext boundary expansion mode for formatting and semantic spans.
 */
@Serializable
public enum class ExpandBehavior {
    Before,
    After,
    Both,
    None,
}

/**
 * An item in the rich-text Fugue sequence.
 */
@Serializable
public sealed interface RichTextItem {

    @Serializable
    public data class Text(val char: Char) : RichTextItem

    @Serializable
    public data class Anchor(
        val spanId: SpanId,
        val type: AnchorType,
        val expand: ExpandBehavior = ExpandBehavior.Both,
    ) : RichTextItem

    /**
     * Zero-length marker placed immediately after a block-splitting `\n` character
     * (`leftOrigin = newlineId`) to distinguish block boundaries from intra-block line breaks.
     */
    @Serializable
    @SerialName("b")
    public data object BlockMarker : RichTextItem
}
