package io.github.ptitjes.lava.core.document.text.md

import io.github.ptitjes.lava.core.document.text.RichTextRope
import io.github.ptitjes.lava.core.document.text.base.BlockRange

/**
 * Return all visible blocks overlapping [range] (or the single block at `range.first` when empty).
 */
public fun <B> RichTextRope<B, *>.blocksInRange(range: IntRange): List<BlockRange<B>> {
    if (range.isEmpty()) {
        return listOf(blockAt(range.first.coerceIn(0, length)))
    }
    val startBlock = blockAt(range.first.coerceIn(0, length))
    val endBlock = blockAt(range.last.coerceIn(0, length))
    return (startBlock.blockIndex..endBlock.blockIndex).map { blockByIndex(it) }
}
