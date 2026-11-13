package io.github.ptitjes.lava.core.document.text.base

import kotlinx.serialization.Serializable

/**
 * First-class 0-based `(line, column)` coordinate pair used alongside character `index: Int` across
 * [io.github.ptitjes.lava.core.document.text.TextRope],
 * [io.github.ptitjes.lava.core.document.text.RichTextRope],
 * [io.github.ptitjes.lava.core.document.text.TextEditor], and
 * [io.github.ptitjes.lava.core.document.text.RichTextEditor].
 */
@Serializable
public data class Position(
    public val line: Int,
    public val column: Int,
) : Comparable<Position> {
    init {
        require(line >= 0) { "Position line must be non-negative, got $line" }
        require(column >= 0) { "Position column must be non-negative, got $column" }
    }

    override fun compareTo(other: Position): Int {
        val lineCmp = line.compareTo(other.line)
        return if (lineCmp != 0) lineCmp else column.compareTo(other.column)
    }

    override fun toString(): String = "($line:$column)"

    public companion object {
        public val ZERO: Position = Position(0, 0)
    }
}
