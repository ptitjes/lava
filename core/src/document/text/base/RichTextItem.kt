package io.github.ptitjes.lava.core.document.text.base

import kotlinx.serialization.Serializable

/** An item in the rich-text Fugue sequence. */
@Serializable
public sealed interface RichTextItem {

    @Serializable public data class Text(val char: Char) : RichTextItem

    @Serializable
    public data class SpanAnchor(
        val spanId: SpanId,
        val type: SpanAnchorType,
        val expand: ExpandBehavior = ExpandBehavior.Both,
    ) : RichTextItem

    /**
     * Entity representing a block-splitting line break (`\n`) that opens a new block. Replaces the
     * former pair of `\n` Text entity + zero-length BlockMarker entity.
     */
    @Serializable public data object BlockBreak : RichTextItem
}
