package io.github.ptitjes.lava.core.text.base

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** An item in the rich-text Fugue sequence. */
@Serializable
public sealed interface RichTextItem {

    @Serializable @SerialName("t") public data class Text(val char: Char) : RichTextItem

    @Serializable
    @SerialName("a")
    public data class SpanAnchor(
        val spanId: SpanId,
        val type: SpanAnchorType,
        val expand: ExpandBehavior = ExpandBehavior.Both,
    ) : RichTextItem

    /**
     * Entity representing a block-splitting line break (`\n`) that opens a new block. Replaces the
     * former pair of `\n` Text entity + zero-length BlockMarker entity.
     */
    @Serializable @SerialName("b") public data object BlockBreak : RichTextItem
}
