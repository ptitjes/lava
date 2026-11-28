package io.github.ptitjes.lava.core.text.internals

import io.github.ptitjes.lava.core.text.TextRope
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.BlockRange
import io.github.ptitjes.lava.core.text.base.CaretAnchor
import io.github.ptitjes.lava.core.text.base.CaretBias
import io.github.ptitjes.lava.core.text.base.Position

/**
 * A [io.github.ptitjes.lava.core.text.TextRope] view that dynamically forwards queries to a
 * delegate provider.
 */
internal open class DelegatedTextRope<Block>(
    private val ropeProvider: () -> TextRope<Block>,
) : TextRope<Block> {
    override val length: Int
        get() = ropeProvider().length

    override val lineCount: Int
        get() = ropeProvider().lineCount

    override val blockCount: Int
        get() = ropeProvider().blockCount

    override fun text(range: IntRange): String = ropeProvider().text(range)

    override fun indexToPosition(index: Int): Position = ropeProvider().indexToPosition(index)

    override fun positionToIndex(position: Position): Int = ropeProvider().positionToIndex(position)

    override fun lineRange(line: Int): IntRange = ropeProvider().lineRange(line)

    override val blocks: List<BlockRange<Block>>
        get() = ropeProvider().blocks

    override val blockIds: Set<BlockId>
        get() = ropeProvider().blockIds

    override fun blockByIndex(blockIndex: Int): BlockRange<Block> =
        ropeProvider().blockByIndex(blockIndex)

    override fun blockAt(index: Int): BlockRange<Block> = ropeProvider().blockAt(index)

    override fun blockById(blockId: BlockId): BlockRange<Block>? = ropeProvider().blockById(blockId)

    override fun caretAnchorAt(index: Int, bias: CaretBias): CaretAnchor =
        ropeProvider().caretAnchorAt(index, bias)

    override fun resolveCaretAnchor(anchor: CaretAnchor): Int =
        ropeProvider().resolveCaretAnchor(anchor)

    override fun resolveCaretAnchorOrNull(anchor: CaretAnchor): Int? =
        ropeProvider().resolveCaretAnchorOrNull(anchor)

    override fun get(index: Int): Char = ropeProvider()[index]

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
        ropeProvider().subSequence(startIndex, endIndex)
}
