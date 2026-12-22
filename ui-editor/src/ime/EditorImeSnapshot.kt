package io.github.ptitjes.lava.ui.editor.ime

import io.github.ptitjes.lava.core.editor.controller.BaseEditorController
import io.github.ptitjes.lava.core.editor.model.EditorSelection
import io.github.ptitjes.lava.core.editor.model.RopeImeCompositionState
import io.github.ptitjes.lava.core.text.TextRope

/**
 * Unified snapshot of editor text, selection, and composing range as observed by platform IMEs
 * (including uncommitted buffered [RopeImeCompositionState] text).
 */
internal data class EditorImeSnapshot(
    val text: String,
    val selectionStart: Int,
    val selectionEnd: Int,
    val composingStart: Int,
    val composingEnd: Int,
) {
    /** Start offset for `InputMethodManager.updateSelection`, or `-1` when no composing span. */
    val candidatesStart: Int
        get() = if (composingStart in 0..<composingEnd) composingStart else -1

    /** End offset for `InputMethodManager.updateSelection`, or `-1` when no composing span. */
    val candidatesEnd: Int
        get() = if (composingStart in 0..<composingEnd) composingEnd else -1

    fun textBeforeCursor(n: Int): String {
        val end = selectionStart.coerceIn(0, text.length)
        val start = (end - n.coerceAtLeast(0)).coerceAtLeast(0)
        return if (start < end) text.substring(start, end) else ""
    }

    fun textAfterCursor(n: Int): String {
        val start = selectionEnd.coerceIn(0, text.length)
        val end = (start + n.coerceAtLeast(0)).coerceAtMost(text.length)
        return if (start < end) text.substring(start, end) else ""
    }

    fun selectedText(): String? {
        val start = selectionStart.coerceIn(0, text.length)
        val end = selectionEnd.coerceIn(start, text.length)
        return if (start < end) text.substring(start, end) else null
    }
}

internal fun BaseEditorController<*, *, *, *>.buildImeSnapshot(): EditorImeSnapshot =
    buildEditorImeSnapshot(
        rope = rope.value,
        selection = selection.value,
        imeComposition = imeComposition.value,
    )

internal fun buildEditorImeSnapshot(
    rope: TextRope<*>,
    selection: EditorSelection,
    imeComposition: RopeImeCompositionState?,
): EditorImeSnapshot {
    val ropeText = if (rope.length > 0) rope.text(0..<rope.length) else ""
    if (imeComposition == null) {
        val selStart = selection.minIndex.coerceIn(0, ropeText.length)
        val selEnd = selection.maxIndex.coerceIn(selStart, ropeText.length)
        return EditorImeSnapshot(
            text = ropeText,
            selectionStart = selStart,
            selectionEnd = selEnd,
            composingStart = -1,
            composingEnd = -1,
        )
    }

    val fallbackOffset =
        (rope.blockById(imeComposition.blockId)?.charRange?.first ?: 0) +
            imeComposition.offsetInBlock
    val compStart =
        (rope.resolveCaretAnchorOrNull(imeComposition.anchor) ?: fallbackOffset).coerceIn(
            0,
            ropeText.length,
        )
    val composing = imeComposition.composingText
    val effectiveText = ropeText.substring(0, compStart) + composing + ropeText.substring(compStart)
    val compEnd = compStart + composing.length

    val rawSel = imeComposition.compositionSelection
    val selStart: Int
    val selEnd: Int
    if (rawSel.isEmpty()) {
        val c = compEnd.coerceIn(0, effectiveText.length)
        selStart = c
        selEnd = c
    } else if (rawSel.first == rawSel.last) {
        val c = (compStart + rawSel.first).coerceIn(0, effectiveText.length)
        selStart = c
        selEnd = c
    } else {
        selStart = (compStart + rawSel.first).coerceIn(0, effectiveText.length)
        selEnd = (compStart + rawSel.last).coerceIn(selStart, effectiveText.length)
    }

    return EditorImeSnapshot(
        text = effectiveText,
        selectionStart = selStart,
        selectionEnd = selEnd,
        composingStart = if (composing.isNotEmpty()) compStart else -1,
        composingEnd = if (composing.isNotEmpty()) compEnd else -1,
    )
}

internal fun computeImeCompositionRelativeCursor(textLength: Int, newCursorPosition: Int): Int =
    if (newCursorPosition > 0) {
        textLength + newCursorPosition - 1
    } else {
        newCursorPosition
    }

internal fun codePointCountToCharsBefore(text: String, cursor: Int, codePoints: Int): Int {
    var remaining = codePoints.coerceAtLeast(0)
    var index = cursor.coerceIn(0, text.length)
    while (remaining > 0 && index > 0) {
        index =
            if (
                index >= 2 && text[index - 1].isLowSurrogate() && text[index - 2].isHighSurrogate()
            ) {
                index - 2
            } else {
                index - 1
            }
        remaining--
    }
    return cursor.coerceIn(0, text.length) - index
}

internal fun codePointCountToCharsAfter(text: String, cursor: Int, codePoints: Int): Int {
    var remaining = codePoints.coerceAtLeast(0)
    val start = cursor.coerceIn(0, text.length)
    var index = start
    while (remaining > 0 && index < text.length) {
        index =
            if (
                index + 1 < text.length &&
                    text[index].isHighSurrogate() &&
                    text[index + 1].isLowSurrogate()
            ) {
                index + 2
            } else {
                index + 1
            }
        remaining--
    }
    return index - start
}
