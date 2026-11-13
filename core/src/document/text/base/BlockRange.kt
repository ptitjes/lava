package io.github.ptitjes.lava.core.document.text.base

/**
 * A resolved block range within a [io.github.ptitjes.lava.core.document.text.TextRope], carrying block-level [attributes] (`Unit` for
 * [io.github.ptitjes.lava.core.document.text.TextRope]).
 *
 * @property id stable [BlockId] of the block (`BlockId.HEAD` for the first block, or
 *   `BlockId(newlineId)`)
 * @property blockIndex 0-based index of the block in the document
 * @property charRange visible character offsets covered by this block (excluding the leading `\n`)
 * @property lineRange 0-based line numbers covered by this block
 * @property attributes block-level attributes (`Unit` for plain-text ropes)
 */
public data class BlockRange<out Block>(
    public val id: BlockId,
    public val blockIndex: Int,
    public val charRange: IntRange,
    public val lineRange: IntRange,
    public val attributes: Block,
) {
    public companion object {
        public operator fun invoke(
            id: BlockId,
            blockIndex: Int,
            charRange: IntRange,
            lineRange: IntRange,
        ): BlockRange<Unit> =
            BlockRange(
                id = id,
                blockIndex = blockIndex,
                charRange = charRange,
                lineRange = lineRange,
                attributes = Unit,
            )
    }
}
