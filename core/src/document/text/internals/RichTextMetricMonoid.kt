package io.github.ptitjes.lava.core.document.text.internals

import io.github.ptitjes.lava.core.document.util.rope.Monoid

internal object RichTextMetricMonoid : Monoid<RichTextMetric> {
    override val zero: RichTextMetric = RichTextMetric.ZERO

    override fun combine(a: RichTextMetric, b: RichTextMetric): RichTextMetric {
        if (a === zero) return b
        if (b === zero) return a
        val mergedStarts =
            when {
                a.startSpanIds.isEmpty() -> b.startSpanIds
                b.startSpanIds.isEmpty() -> a.startSpanIds
                else -> a.startSpanIds + b.startSpanIds
            }
        val mergedEnds =
            when {
                a.endSpanIds.isEmpty() -> b.endSpanIds
                b.endSpanIds.isEmpty() -> a.endSpanIds
                else -> a.endSpanIds + b.endSpanIds
            }
        val mergedBlocks =
            when {
                a.openedBlockIds.isEmpty() -> b.openedBlockIds
                b.openedBlockIds.isEmpty() -> a.openedBlockIds
                else -> a.openedBlockIds + b.openedBlockIds
            }
        return RichTextMetric(
            entityCount = a.entityCount + b.entityCount,
            charCount = a.charCount + b.charCount,
            newlineCount = a.newlineCount + b.newlineCount,
            blockCount = a.blockCount + b.blockCount,
            startSpanIds = mergedStarts,
            endSpanIds = mergedEnds,
            openedBlockIds = mergedBlocks,
            maxTag = maxOf(a.maxTag, b.maxTag),
        )
    }
}
