package io.github.ptitjes.lava.core.crdt.span

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.FugueId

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

/**
 * A resolved character-offset span with start and end bounds, formatting/semantic payload, and anchor IDs.
 */
@Serializable
public data class SpanRange<out T>(
    public val spanId: SpanId,
    public val start: Int,
    public val end: Int,
    public val payload: T,
    public val expand: ExpandBehavior = ExpandBehavior.Both,
    public val startAnchorId: FugueId = FugueId.HEAD,
    public val endAnchorId: FugueId = FugueId.HEAD,
)
