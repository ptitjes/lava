package us.tractat.kuilt.ext.richtext

import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.VersionVector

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
}

/**
 * A resolved character-offset span with start and end bounds, formatting/semantic payload, and anchor IDs.
 */
@Serializable
public data class SpanRange<T>(
    public val spanId: SpanId,
    public val start: Int,
    public val end: Int,
    public val payload: T,
    public val expand: ExpandBehavior = ExpandBehavior.Both,
    public val startAnchorId: FugueId = FugueId.HEAD,
    public val endAnchorId: FugueId = FugueId.HEAD,
) {
    public companion object {
        public fun <T> of(
            spanId: String,
            start: Int,
            end: Int,
            payload: T,
            expand: ExpandBehavior = ExpandBehavior.Both,
            startAnchorId: FugueId = FugueId.HEAD,
            endAnchorId: FugueId = FugueId.HEAD,
        ): SpanRange<T> = SpanRange(
            spanId = SpanId(spanId),
            start = start,
            end = end,
            payload = payload,
            expand = expand,
            startAnchorId = startAnchorId,
            endAnchorId = endAnchorId,
        )
    }
}

/**
 * Legacy rich text span model with semilattice join.
 */
@Serializable
public data class RichTextSpan<T : Quilted<T>>(
    public val spanId: SpanId,
    public val payload: T,
    public val expand: ExpandBehavior = ExpandBehavior.Both,
    public val lamport: Long = 0L,
    public val peerId: String = "",
) : Quilted<RichTextSpan<T>> {

    override fun piece(other: RichTextSpan<T>): RichTextSpan<T> {
        val mergedPayload = payload.piece(other.payload)
        val (winnerExpand, winnerLamport, winnerPeer) = when {
            lamport > other.lamport -> Triple(expand, lamport, peerId)
            other.lamport > lamport -> Triple(other.expand, other.lamport, other.peerId)
            peerId > other.peerId -> Triple(expand, lamport, peerId)
            other.peerId > peerId -> Triple(other.expand, other.lamport, other.peerId)
            else -> Triple(expand, lamport, peerId)
        }
        return RichTextSpan(
            spanId = spanId,
            payload = mergedPayload,
            expand = winnerExpand,
            lamport = winnerLamport,
            peerId = winnerPeer,
        )
    }

    override fun causalDots(): Set<Dot> = emptySet()
    override fun causalFloor(): VersionVector = VersionVector()

    public companion object {
        public fun <T : Quilted<T>> of(
            spanId: String,
            payload: T,
            expand: ExpandBehavior = ExpandBehavior.Both,
            lamport: Long = 0L,
            peerId: String = "",
        ): RichTextSpan<T> = RichTextSpan(
            spanId = SpanId(spanId),
            payload = payload,
            expand = expand,
            lamport = lamport,
            peerId = peerId,
        )
    }
}
