package io.github.ptitjes.lava.core.text.internals

import io.github.ptitjes.lava.core.text.base.BlockId

/** Common monoid metric contract for [BTreeBaseTextRope] subtrees. */
internal interface BaseTextMetric {
    val entityCount: Int
    val charCount: Int
    val newlineCount: Int
    val blockCount: Int
    val openedBlockIds: Set<BlockId>
    val maxTag: Double
}
