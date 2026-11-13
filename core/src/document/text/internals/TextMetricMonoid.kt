package io.github.ptitjes.lava.core.document.text.internals

import io.github.ptitjes.lava.core.document.util.rope.Monoid

internal object TextMetricMonoid : Monoid<TextMetric> {
    override val zero: TextMetric = TextMetric.ZERO

    override fun combine(a: TextMetric, b: TextMetric): TextMetric {
        if (a === zero) return b
        if (b === zero) return a
        val mergedBlocks =
            when {
                a.openedBlockIds.isEmpty() -> b.openedBlockIds
                b.openedBlockIds.isEmpty() -> a.openedBlockIds
                else -> a.openedBlockIds + b.openedBlockIds
            }
        return TextMetric(
            entityCount = a.entityCount + b.entityCount,
            charCount = a.charCount + b.charCount,
            newlineCount = a.newlineCount + b.newlineCount,
            blockCount = a.blockCount + b.blockCount,
            openedBlockIds = mergedBlocks,
            maxTag = maxOf(a.maxTag, b.maxTag),
        )
    }
}
