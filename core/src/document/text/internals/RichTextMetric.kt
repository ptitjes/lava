package io.github.ptitjes.lava.core.document.text.internals

import io.github.ptitjes.lava.core.document.text.base.BlockId
import io.github.ptitjes.lava.core.document.text.base.SpanId

/** Monoid summary for [BTreeRichTextRope] subtrees. */
internal data class RichTextMetric(
    override val entityCount: Int,
    override val charCount: Int,
    override val newlineCount: Int,
    override val blockCount: Int,
    val startSpanIds: Set<SpanId> = emptySet(),
    val endSpanIds: Set<SpanId> = emptySet(),
    override val openedBlockIds: Set<BlockId> = emptySet(),
    override val maxTag: Double = Double.NEGATIVE_INFINITY,
) : BaseTextMetric {
    val hasAnyAnchors: Boolean
        get() = startSpanIds.isNotEmpty() || endSpanIds.isNotEmpty()

    companion object {
        val ZERO: RichTextMetric =
            RichTextMetric(
                entityCount = 0,
                charCount = 0,
                newlineCount = 0,
                blockCount = 0,
                startSpanIds = emptySet(),
                endSpanIds = emptySet(),
                openedBlockIds = emptySet(),
                maxTag = Double.NEGATIVE_INFINITY,
            )
    }
}
