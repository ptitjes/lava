package io.github.ptitjes.lava.core.document.text

import io.github.ptitjes.lava.core.document.text.base.SpanId
import io.github.ptitjes.lava.core.document.text.base.SpanRange

/**
 * Read-only augmented B-tree rope over a rich-text document with
 * [io.github.ptitjes.lava.core.document.text.base.BlockRange] and
 * [io.github.ptitjes.lava.core.document.text.base.SpanRange] queries.
 *
 * Does not require [Block] or [Span] to implement `Quilted`.
 */
public interface RichTextRope<out Block, out Span> : TextRope<Block> {
    public val spans: List<SpanRange<Span>>

    public fun spanById(spanId: SpanId): SpanRange<Span>?

    public fun spansAt(index: Int): List<SpanRange<Span>>

    public fun spansIn(range: IntRange): List<SpanRange<Span>>
}
