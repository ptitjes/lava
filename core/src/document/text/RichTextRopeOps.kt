package io.github.ptitjes.lava.core.document.text

import io.github.ptitjes.lava.core.document.text.base.Position
import io.github.ptitjes.lava.core.document.text.base.SpanRange

/** Return all active spans covering 0-based [position] `(line, column)`. */
public fun <Span> RichTextRope<*, Span>.spansAt(position: Position): List<SpanRange<Span>> =
    spansAt(positionToIndex(position))
