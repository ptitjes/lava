package io.github.ptitjes.lava.core.text

import io.github.ptitjes.lava.core.text.base.BlockRange
import io.github.ptitjes.lava.core.text.base.Position

/**
 * Resolve the [io.github.ptitjes.lava.core.text.base.BlockRange] containing 0-based [position]
 * `(line, column)`.
 */
public fun <Block> TextRope<Block>.blockAt(position: Position): BlockRange<Block> =
    blockAt(positionToIndex(position))
