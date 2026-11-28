package io.github.ptitjes.lava.core.text.internals

import io.github.ptitjes.lava.core.text.RichTextRope
import io.github.ptitjes.lava.core.text.base.SpanId
import io.github.ptitjes.lava.core.text.base.SpanRange

/**
 * A [io.github.ptitjes.lava.core.text.RichTextRope] view that dynamically forwards queries to a
 * delegate provider.
 */
internal open class DelegatedRichTextRope<Block, Span>(
    private val ropeProvider: () -> RichTextRope<Block, Span>,
) : DelegatedTextRope<Block>(ropeProvider), RichTextRope<Block, Span> {
    override val spans: List<SpanRange<Span>>
        get() = ropeProvider().spans

    override fun spanById(spanId: SpanId): SpanRange<Span>? = ropeProvider().spanById(spanId)

    override fun spansAt(index: Int): List<SpanRange<Span>> = ropeProvider().spansAt(index)

    override fun spansIn(range: IntRange): List<SpanRange<Span>> = ropeProvider().spansIn(range)
}
