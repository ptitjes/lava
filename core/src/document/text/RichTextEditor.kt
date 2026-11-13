package io.github.ptitjes.lava.core.document.text

import io.github.ptitjes.lava.core.document.text.base.BlockId
import io.github.ptitjes.lava.core.document.text.base.CaretBias
import io.github.ptitjes.lava.core.document.text.base.ExpandBehavior
import io.github.ptitjes.lava.core.document.text.base.ParsedRichBlock
import io.github.ptitjes.lava.core.document.text.base.SpanId

/**
 * Scoped transactional editing receiver for rich-text documents (`RichText.edit { ... }`).
 *
 * Does not require [Block] or [Span] to implement `Quilted`.
 */
public interface RichTextEditor<Block, Span> : TextEditor<Block>, RichTextRope<Block, Span> {
    public override fun insert(index: Int, text: CharSequence) =
        insert(index, text, CaretBias.Right)

    public override fun replace(range: IntRange, text: CharSequence) =
        replace(range, text, CaretBias.Right)

    public fun insert(index: Int, text: CharSequence, bias: CaretBias = CaretBias.Right)

    public fun replace(range: IntRange, text: CharSequence, bias: CaretBias = CaretBias.Right) {
        delete(range)
        insert(range.first, text, bias)
    }

    public fun splitBlock(index: Int, newBlockAttributes: Block): BlockId

    public fun joinBlock(blockId: BlockId): Boolean

    public fun updateBlock(blockId: BlockId, attributes: Block): Boolean

    public fun addSpan(
        range: IntRange,
        attributes: Span,
        expand: ExpandBehavior = ExpandBehavior.Both,
        spanId: SpanId = SpanId.random(),
    ): SpanId

    public fun removeSpan(spanId: SpanId): Boolean

    public fun updateSpan(spanId: SpanId, attributes: Span): Boolean

    /**
     * Insert a contiguous sequence of pre-parsed blocks and inline spans starting at [index] in a
     * single vectorized batch operation.
     *
     * When [splitBeforeFirstBlock] is `false`, the first block's text and inline spans are inserted
     * directly into the existing block at [index] without a leading block break; all subsequent
     * blocks (or all blocks when [splitBeforeFirstBlock] is `true`) are preceded by a `BlockBreak`
     * split carrying that block's attributes.
     *
     * @return the updated visible character cursor after all inserted blocks
     */
    public fun insertRichBlocks(
        index: Int,
        blocks: List<ParsedRichBlock<Block, Span>>,
        splitBeforeFirstBlock: Boolean = false,
        bias: CaretBias = CaretBias.Right,
    ): Int {
        var cursor = index.coerceIn(0, length)
        for ((idx, pBlock) in blocks.withIndex()) {
            if (idx > 0 || splitBeforeFirstBlock) {
                splitBlock(cursor, pBlock.block)
                cursor += 1
            }
            val blockInsertStart = cursor
            if (pBlock.plainText.isNotEmpty()) {
                insert(blockInsertStart, pBlock.plainText, bias)
                cursor += pBlock.plainText.length
            }
            for (span in pBlock.inlineSpans) {
                val s = (blockInsertStart + span.start).coerceIn(blockInsertStart, cursor)
                val e = (blockInsertStart + span.end).coerceIn(s, cursor)
                if (s < e) {
                    addSpan(
                        range = s..<e,
                        attributes = span.attributes,
                        expand = span.expand,
                        spanId = span.spanId,
                    )
                }
            }
        }
        return cursor
    }
}
