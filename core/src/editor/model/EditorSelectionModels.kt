package io.github.ptitjes.lava.core.editor.model

import io.github.ptitjes.lava.core.document.text.base.CaretBias
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.FugueId

/** Interactive mode of a prose document editor. */
@Serializable
public enum class EditorMode {
    Edit,
    View,
}

/**
 * Stable [FugueId]-anchored reference to a logical caret position across remote CRDT merges,
 * undo/redo, and causal compaction.
 */
@Serializable
public data class CaretAnchor(
    public val entityId: FugueId,
    public val bias: CaretBias = CaretBias.Right,
) {
    public companion object {
        public val START: CaretAnchor = CaretAnchor(FugueId.HEAD, CaretBias.Right)
    }
}

/**
 * Caret coordinate combining visible character [index] (`0..rope.length`), [CaretBias], and an
 * optional [CaretAnchor] for remote/compaction re-anchoring.
 */
@Serializable
public data class CaretPosition(
    public val index: Int,
    public val bias: CaretBias = CaretBias.Right,
    public val anchor: CaretAnchor? = null,
) {
    public companion object {
        public val ZERO: CaretPosition =
            CaretPosition(
                index = 0,
                bias = CaretBias.Right,
                anchor = CaretAnchor.START,
            )
    }
}

/**
 * Caret and selection state in a document editor, parameterized by [anchor], [focus], and optional
 * vertical navigation [preferredX] memory.
 */
@Serializable
public data class EditorSelection(
    public val anchor: CaretPosition,
    public val focus: CaretPosition,
    public val preferredX: Float? = null,
) {
    public val isCollapsed: Boolean
        get() = anchor.index == focus.index

    public val minIndex: Int
        get() = minOf(anchor.index, focus.index)

    public val maxIndex: Int
        get() = maxOf(anchor.index, focus.index)

    public val range: IntRange
        get() = minIndex..<maxIndex

    public companion object {
        public val ZERO: EditorSelection = collapsed(0)

        public fun collapsed(
            index: Int,
            bias: CaretBias = CaretBias.Right,
            anchor: CaretAnchor? = null,
            preferredX: Float? = null,
        ): EditorSelection {
            val pos = CaretPosition(index = index, bias = bias, anchor = anchor)
            return EditorSelection(anchor = pos, focus = pos, preferredX = preferredX)
        }
    }
}
