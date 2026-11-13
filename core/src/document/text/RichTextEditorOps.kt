package io.github.ptitjes.lava.core.document.text

import io.github.ptitjes.lava.core.document.text.base.BlockId
import io.github.ptitjes.lava.core.document.text.base.CaretBias
import io.github.ptitjes.lava.core.document.text.base.Position

/** Insert [text] at 0-based [position] `(line, column)` with [bias]. */
public fun RichTextEditor<*, *>.insert(
    position: Position,
    text: CharSequence,
    bias: CaretBias = CaretBias.Right,
) {
    insert(positionToIndex(position), text, bias)
}

/** Split the block at 0-based [position] `(line, column)` with [newBlockAttributes]. */
public fun <Block> RichTextEditor<Block, *>.splitBlock(
    position: Position,
    newBlockAttributes: Block,
): BlockId = splitBlock(positionToIndex(position), newBlockAttributes)
