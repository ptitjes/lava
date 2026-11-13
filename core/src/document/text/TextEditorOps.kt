package io.github.ptitjes.lava.core.document.text

import io.github.ptitjes.lava.core.document.text.base.Position

/** Insert [text] at 0-based [position] `(line, column)`. */
public fun TextEditor<*>.insert(position: Position, text: CharSequence) {
    insert(positionToIndex(position), text)
}

/** Delete [count] visible characters starting at 0-based [position] `(line, column)`. */
public fun TextEditor<*>.delete(position: Position, count: Int = 1) {
    require(count >= 0) { "Delete count must be non-negative, got $count" }
    val start = positionToIndex(position)
    require(start + count <= length) {
        "Delete count $count at $position (index $start) exceeds length $length"
    }
    delete(start..<(start + count))
}
