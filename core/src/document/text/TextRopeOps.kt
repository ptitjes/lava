package io.github.ptitjes.lava.core.document.text

import io.github.ptitjes.lava.core.document.text.base.BlockRange
import io.github.ptitjes.lava.core.document.text.base.Position

/**
 * Resolve the [io.github.ptitjes.lava.core.document.text.base.BlockRange] containing 0-based
 * [position] `(line, column)`.
 */
public fun <Block> TextRope<Block>.blockAt(position: Position): BlockRange<Block> =
    blockAt(positionToIndex(position))
