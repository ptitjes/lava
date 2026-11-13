package io.github.ptitjes.lava.core.document.text

import io.github.ptitjes.lava.core.document.DocumentView
import io.github.ptitjes.lava.core.document.text.base.BlockId
import io.github.ptitjes.lava.core.document.text.base.BlockRange
import io.github.ptitjes.lava.core.document.text.base.CaretBias
import io.github.ptitjes.lava.core.document.text.base.Position
import io.github.ptitjes.lava.core.editor.model.CaretAnchor

/**
 * Read-only augmented B-tree rope over a document partitioned into
 * [io.github.ptitjes.lava.core.document.text.base.BlockRange] blocks.
 *
 * Does not require [Block] to implement `Quilted`.
 */
public interface TextRope<out Block> : DocumentView, CharSequence {
    override val length: Int
    public val lineCount: Int
    public val blockCount: Int

    public fun text(range: IntRange = indices): String

    // Index <-> Position (line, column)
    public fun indexToPosition(index: Int): Position

    public fun positionToIndex(position: Position): Int

    public fun lineRange(line: Int): IntRange

    public val blocks: List<BlockRange<Block>>

    public val blockIds: Set<BlockId>
        get() = blocks.map { it.id }.toSet()

    public fun blockById(blockId: BlockId): BlockRange<Block>?

    public fun blockByIndex(blockIndex: Int): BlockRange<Block>

    public fun blockAt(index: Int): BlockRange<Block>

    public fun caretAnchorAt(index: Int, bias: CaretBias = CaretBias.Right): CaretAnchor

    public fun resolveCaretAnchor(anchor: CaretAnchor): Int = resolveCaretAnchorOrNull(anchor) ?: 0

    public fun resolveCaretAnchorOrNull(anchor: CaretAnchor): Int?
}
