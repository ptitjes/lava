package io.github.ptitjes.lava.ui.screens.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.editor.block.BlockDecomposer
import io.github.ptitjes.lava.core.editor.model.BlockType
import io.github.ptitjes.lava.core.editor.model.CalloutFlavor
import io.github.ptitjes.lava.core.editor.model.EditorBlock
import io.github.ptitjes.lava.core.editor.model.ImeCompositionState
import io.github.ptitjes.lava.core.editor.model.ListItemType
import io.github.ptitjes.lava.core.editor.model.SpanStyleType
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.ChangeBlockType
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.DeleteText
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.InsertText
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.SplitBlock
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.ToggleTaskItem
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.UpdateCaret
import io.github.ptitjes.lava.ui.theme.LavaColors
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlinx.coroutines.delay

/**
 * Synchronizes the block's local text selection with the document-level selection range.
 */
public fun syncBlockSelection(
    currentSelection: TextRange,
    blockTextLength: Int,
    baseOffset: Int,
    selectionRange: IntRange?,
    isActiveBlock: Boolean = false,
    caretUnicodeIndex: Int? = null,
): TextRange {
    val blockStart = baseOffset
    val blockEnd = baseOffset + blockTextLength

    return if (selectionRange != null && selectionRange.first <= blockEnd && selectionRange.last >= blockStart) {
        val s = (selectionRange.first - baseOffset).coerceIn(0, blockTextLength)
        val e = (selectionRange.last - baseOffset).coerceIn(0, blockTextLength)
        TextRange(s, e)
    } else if (selectionRange == null && isActiveBlock && caretUnicodeIndex != null && caretUnicodeIndex in blockStart..blockEnd) {
        val target = (caretUnicodeIndex - baseOffset).coerceIn(0, blockTextLength)
        TextRange(target)
    } else if (selectionRange == null && !currentSelection.collapsed) {
        TextRange(currentSelection.end)
    } else {
        currentSelection
    }
}

/**
 * Calculates document start offset for editable text content inside a block.
 */
public fun blockContentDocStart(block: EditorBlock): Int {
    return BlockDecomposer.contentDocStart(block.type, block.docStartIndex)
}

/**
 * Represents the local block edit operation computed between two [TextFieldValue] states.
 */
public data class BlockTextEditDiff(
    val offsetInBlock: Int,
    val deletedLength: Int,
    val insertedText: String,
)

/**
 * Computes the insertion and deletion delta between [oldValue] and [newValue],
 * bounded by the selection range so repeated characters in the middle of text
 * are attributed to the exact cursor position.
 */
public fun computeBlockTextEditDiff(
    oldValue: TextFieldValue,
    newValue: TextFieldValue,
): BlockTextEditDiff {
    val oldText = oldValue.text
    val newText = newValue.text
    val oldSel = oldValue.selection
    val newSel = newValue.selection

    val maxPrefix = minOf(oldSel.min, newSel.min).coerceAtLeast(0)
    var p = 0
    while (p < maxPrefix && p < oldText.length && p < newText.length && oldText[p] == newText[p]) {
        p++
    }

    val maxSuffix = minOf(
        oldText.length - oldSel.max,
        newText.length - newSel.max,
    ).coerceAtLeast(0)
    var s = 0
    while (
        s < maxSuffix &&
        s < (oldText.length - p) &&
        s < (newText.length - p) &&
        oldText[oldText.length - 1 - s] == newText[newText.length - 1 - s]
    ) {
        s++
    }

    val deletedLength = oldText.length - p - s
    val insertedText = newText.substring(p, newText.length - s)
    return BlockTextEditDiff(
        offsetInBlock = p,
        deletedLength = deletedLength,
        insertedText = insertedText,
    )
}

/**
 * Synchronizes the local [TextFieldValue] with incoming [newBlockText] from the presenter,
 * preserving local in-flight edits and caret positions during mid-text typing.
 */
public fun syncBlockTextFieldValue(
    currentValue: TextFieldValue,
    newBlockText: String,
    lastBlockText: String,
    pendingLocalTexts: MutableList<String>,
): TextFieldValue {
    if (newBlockText == lastBlockText) {
        if (pendingLocalTexts.isNotEmpty() || currentValue.text == newBlockText) {
            return currentValue
        }
    }
    val pendingIdx = pendingLocalTexts.indexOf(newBlockText)
    if (pendingIdx >= 0) {
        repeat(pendingIdx + 1) {
            pendingLocalTexts.removeAt(0)
        }
        return currentValue
    }
    if (currentValue.text == newBlockText) {
        pendingLocalTexts.clear()
        return currentValue
    }

    pendingLocalTexts.clear()
    val oldText = currentValue.text
    val currentSel = currentValue.selection

    val newSelection = if (oldText.isEmpty()) {
        TextRange(
            currentSel.start.coerceIn(0, newBlockText.length),
            currentSel.end.coerceIn(0, newBlockText.length),
        )
    } else {
        var p = 0
        while (p < oldText.length && p < newBlockText.length && oldText[p] == newBlockText[p]) {
            p++
        }
        var s = 0
        while (
            s < (oldText.length - p) &&
            s < (newBlockText.length - p) &&
            oldText[oldText.length - 1 - s] == newBlockText[newBlockText.length - 1 - s]
        ) {
            s++
        }
        val oldEditEnd = oldText.length - s
        val newEditEnd = newBlockText.length - s
        val delta = newBlockText.length - oldText.length

        fun mapOffset(offset: Int): Int = when {
            offset <= p -> offset
            offset >= oldEditEnd -> (offset + delta).coerceIn(0, newBlockText.length)
            else -> newEditEnd.coerceIn(0, newBlockText.length)
        }

        TextRange(mapOffset(currentSel.start), mapOffset(currentSel.end))
    }

    return currentValue.copy(
        text = newBlockText,
        selection = newSelection,
    )
}

/**
 * Renders an editable text field for a document block with rich style transformations.
 */
@Composable
public fun EditableBlockText(
    block: EditorBlock,
    textStyle: TextStyle,
    modifier: Modifier = Modifier,
    eventSink: ((DocumentEditorScreen.Event) -> Unit)? = null,
    imeComposition: ImeCompositionState? = null,
    selectionRange: IntRange? = null,
    isActiveBlock: Boolean = false,
    singleLine: Boolean = false,
    allBlocks: List<EditorBlock> = emptyList(),
    caretUnicodeIndex: Int = 0,
    allowMultiline: Boolean = false,
) {
    val colors = LavaTheme.colors

    var isFocused by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(isActiveBlock) {
        if (isActiveBlock && !isFocused) {
            for (attempt in 0 until 5) {
                if (isFocused) break
                try {
                    focusRequester.requestFocus()
                    break
                } catch (_: Exception) {
                    delay(16)
                }
            }
        }
    }

    var lastBlockText by remember(block.id) {
        mutableStateOf(block.text)
    }

    val pendingLocalTexts = remember(block.id) {
        mutableListOf<String>()
    }

    val baseOffset = blockContentDocStart(block)

    var textFieldValue by remember(block.id) {
        val initialCaret = if (isActiveBlock && caretUnicodeIndex in baseOffset..(baseOffset + block.text.length)) {
            (caretUnicodeIndex - baseOffset).coerceIn(0, block.text.length)
        } else {
            block.text.length
        }
        mutableStateOf(TextFieldValue(text = block.text, selection = TextRange(initialCaret)))
    }

    if (block.text != lastBlockText || (pendingLocalTexts.isEmpty() && textFieldValue.text != block.text)) {
        val synced = syncBlockTextFieldValue(
            currentValue = textFieldValue,
            newBlockText = block.text,
            lastBlockText = lastBlockText,
            pendingLocalTexts = pendingLocalTexts,
        )
        lastBlockText = block.text
        if (synced != textFieldValue) {
            textFieldValue = synced
        }
    }

    val targetSelection = syncBlockSelection(
        currentSelection = textFieldValue.selection,
        blockTextLength = block.text.length,
        baseOffset = baseOffset,
        selectionRange = selectionRange,
        isActiveBlock = isActiveBlock,
        caretUnicodeIndex = caretUnicodeIndex,
    )

    if (targetSelection != textFieldValue.selection) {
        textFieldValue = textFieldValue.copy(selection = targetSelection)
    }

    val visualTransformation = remember(block.id, block.spans, colors, imeComposition, isFocused, selectionRange, isActiveBlock) {
        VisualTransformation { text ->
            val annotated = buildAnnotatedBlockText(
                block = block.copy(text = text.text),
                colors = colors,
                imeComposition = imeComposition,
            )
            val builder = AnnotatedString.Builder(annotated)
            if (!isFocused && selectionRange != null) {
                val s = (selectionRange.first - baseOffset).coerceIn(0, text.text.length)
                val e = (selectionRange.last - baseOffset).coerceIn(0, text.text.length)
                if (s < e) {
                    builder.addStyle(
                        SpanStyle(
                            background = colors.highlightBackground,
                            color = colors.highlightForeground,
                        ),
                        s,
                        e,
                    )
                }
            }
            TransformedText(builder.toAnnotatedString(), OffsetMapping.Identity)
        }
    }

    val currentBlockIndex = remember(allBlocks, block.id) {
        allBlocks.indexOfFirst { it.id == block.id }
    }
    val prevBlock = remember(allBlocks, currentBlockIndex) {
        if (currentBlockIndex > 0) allBlocks.getOrNull(currentBlockIndex - 1) else null
    }
    val nextBlock = remember(allBlocks, currentBlockIndex) {
        if (currentBlockIndex >= 0 && currentBlockIndex < allBlocks.size - 1) allBlocks.getOrNull(currentBlockIndex + 1) else null
    }

    BasicTextField(
        value = textFieldValue,
        onValueChange = { newValue ->
            val oldValue = textFieldValue
            textFieldValue = newValue

            if (newValue.text != oldValue.text) {
                if (selectionRange != null && selectionRange.first < selectionRange.last &&
                    (selectionRange.first < baseOffset || selectionRange.last > baseOffset + block.text.length)) {
                    val sel = selectionRange
                    eventSink?.invoke(DeleteText(offset = sel.first, length = sel.last - sel.first))
                    val inserted = if (newValue.text.length > oldValue.text.length) {
                        val diff = computeBlockTextEditDiff(oldValue, newValue)
                        diff.insertedText
                    } else ""
                    if (inserted.isNotEmpty()) {
                        eventSink?.invoke(InsertText(offset = sel.first, text = inserted))
                    }
                    return@BasicTextField
                }

                pendingLocalTexts.add(newValue.text)
                val diff = computeBlockTextEditDiff(oldValue, newValue)
                val editOffset = baseOffset + diff.offsetInBlock

                if (diff.deletedLength > 0) {
                    eventSink?.invoke(DeleteText(offset = editOffset, length = diff.deletedLength))
                }
                if (diff.insertedText.isNotEmpty()) {
                    eventSink?.invoke(InsertText(offset = editOffset, text = diff.insertedText))
                }

                val newSel = newValue.selection
                if (!newSel.collapsed) {
                    val caretOffset = baseOffset + newSel.end
                    val selStart = baseOffset + newSel.min
                    val selEnd = baseOffset + newSel.max
                    eventSink?.invoke(UpdateCaret(offset = caretOffset, selectionStart = selStart, selectionEnd = selEnd))
                }
            } else if (newValue.selection != oldValue.selection) {
                if (newValue.selection != targetSelection) {
                    val isCrossBlock = selectionRange != null &&
                        (selectionRange.first < baseOffset || selectionRange.last > baseOffset + block.text.length)
                    if (!isCrossBlock) {
                        val caretOffset = baseOffset + newValue.selection.end
                        val selStart = if (!newValue.selection.collapsed) baseOffset + newValue.selection.min else null
                        val selEnd = if (!newValue.selection.collapsed) baseOffset + newValue.selection.max else null
                        eventSink?.invoke(UpdateCaret(offset = caretOffset, selectionStart = selStart, selectionEnd = selEnd))
                    } else if (newValue.selection.collapsed) {
                        val caretOffset = baseOffset + newValue.selection.end
                        eventSink?.invoke(UpdateCaret(offset = caretOffset, selectionStart = null, selectionEnd = null))
                    }
                }
            }
        },
        textStyle = textStyle.copy(color = colors.textPrimary),
        cursorBrush = SolidColor(colors.accentPrimary),
        visualTransformation = visualTransformation,
        singleLine = singleLine,
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type == KeyEventType.KeyDown) {
                    when (keyEvent.key) {
                        Key.Enter, Key.NumPadEnter -> {
                            if (!allowMultiline) {
                                val sel = textFieldValue.selection
                                val splitOffset = sel.min
                                if (!sel.collapsed) {
                                    val delDocStart = baseOffset + sel.min
                                    eventSink?.invoke(DeleteText(offset = delDocStart, length = sel.length))
                                }
                                eventSink?.invoke(SplitBlock(blockId = block.id, offsetInBlock = splitOffset))
                                return@onPreviewKeyEvent true
                            }
                        }
                        Key.DirectionDown -> {
                            if (keyEvent.isShiftPressed) {
                                if (nextBlock != null && (textFieldValue.selection.end >= block.text.length || !allowMultiline)) {
                                    val anchor = if (selectionRange != null) {
                                        if (caretUnicodeIndex == selectionRange.first) selectionRange.last else selectionRange.first
                                    } else (baseOffset + textFieldValue.selection.start)
                                    val nextContentStart = blockContentDocStart(nextBlock)
                                    val targetOffset = minOf(textFieldValue.selection.end, nextBlock.text.length)
                                    val newCaret = nextContentStart + targetOffset
                                    val newStart = minOf(anchor, newCaret)
                                    val newEnd = maxOf(anchor, newCaret)
                                    eventSink?.invoke(UpdateCaret(offset = newCaret, selectionStart = newStart, selectionEnd = newEnd))
                                    return@onPreviewKeyEvent true
                                }
                            } else {
                                if (nextBlock != null && (textFieldValue.selection.end >= block.text.length || !allowMultiline)) {
                                    val nextContentStart = blockContentDocStart(nextBlock)
                                    val targetOffset = minOf(textFieldValue.selection.end, nextBlock.text.length)
                                    val newCaret = nextContentStart + targetOffset
                                    eventSink?.invoke(UpdateCaret(offset = newCaret, selectionStart = null, selectionEnd = null))
                                    return@onPreviewKeyEvent true
                                }
                            }
                        }
                        Key.DirectionUp -> {
                            if (keyEvent.isShiftPressed) {
                                if (prevBlock != null && (textFieldValue.selection.start <= 0 || !allowMultiline)) {
                                    val anchor = if (selectionRange != null) {
                                        if (caretUnicodeIndex == selectionRange.last) selectionRange.first else selectionRange.last
                                    } else (baseOffset + textFieldValue.selection.end)
                                    val prevContentStart = blockContentDocStart(prevBlock)
                                    val targetOffset = minOf(textFieldValue.selection.start, prevBlock.text.length)
                                    val newCaret = prevContentStart + targetOffset
                                    val newStart = minOf(anchor, newCaret)
                                    val newEnd = maxOf(anchor, newCaret)
                                    eventSink?.invoke(UpdateCaret(offset = newCaret, selectionStart = newStart, selectionEnd = newEnd))
                                    return@onPreviewKeyEvent true
                                }
                            } else {
                                if (prevBlock != null && (textFieldValue.selection.start <= 0 || !allowMultiline)) {
                                    val prevContentStart = blockContentDocStart(prevBlock)
                                    val targetOffset = minOf(textFieldValue.selection.start, prevBlock.text.length)
                                    val newCaret = prevContentStart + targetOffset
                                    eventSink?.invoke(UpdateCaret(offset = newCaret, selectionStart = null, selectionEnd = null))
                                    return@onPreviewKeyEvent true
                                }
                            }
                        }
                        Key.DirectionRight -> {
                            if (keyEvent.isShiftPressed) {
                                if (textFieldValue.selection.end >= block.text.length && nextBlock != null) {
                                    val anchor = if (selectionRange != null) {
                                        if (caretUnicodeIndex == selectionRange.first) selectionRange.last else selectionRange.first
                                    } else (baseOffset + textFieldValue.selection.start)
                                    val nextContentStart = blockContentDocStart(nextBlock)
                                    val newCaret = nextContentStart
                                    val newStart = minOf(anchor, newCaret)
                                    val newEnd = maxOf(anchor, newCaret)
                                    eventSink?.invoke(UpdateCaret(offset = newCaret, selectionStart = newStart, selectionEnd = newEnd))
                                    return@onPreviewKeyEvent true
                                }
                            } else {
                                if (textFieldValue.selection.end >= block.text.length && nextBlock != null) {
                                    val nextContentStart = blockContentDocStart(nextBlock)
                                    eventSink?.invoke(UpdateCaret(offset = nextContentStart, selectionStart = null, selectionEnd = null))
                                    return@onPreviewKeyEvent true
                                }
                            }
                        }
                        Key.DirectionLeft -> {
                            if (keyEvent.isShiftPressed) {
                                if (textFieldValue.selection.start <= 0 && prevBlock != null) {
                                    val anchor = if (selectionRange != null) {
                                        if (caretUnicodeIndex == selectionRange.last) selectionRange.first else selectionRange.last
                                    } else (baseOffset + textFieldValue.selection.end)
                                    val prevContentStart = blockContentDocStart(prevBlock)
                                    val newCaret = prevContentStart + prevBlock.text.length
                                    val newStart = minOf(anchor, newCaret)
                                    val newEnd = maxOf(anchor, newCaret)
                                    eventSink?.invoke(UpdateCaret(offset = newCaret, selectionStart = newStart, selectionEnd = newEnd))
                                    return@onPreviewKeyEvent true
                                }
                            } else {
                                if (textFieldValue.selection.start <= 0 && prevBlock != null) {
                                    val prevContentStart = blockContentDocStart(prevBlock)
                                    val targetPos = prevContentStart + prevBlock.text.length
                                    eventSink?.invoke(UpdateCaret(offset = targetPos, selectionStart = null, selectionEnd = null))
                                    return@onPreviewKeyEvent true
                                }
                            }
                        }
                        Key.Backspace -> {
                            if (selectionRange != null && selectionRange.first < selectionRange.last) {
                                val sel = selectionRange
                                eventSink?.invoke(DeleteText(offset = sel.first, length = sel.last - sel.first))
                                return@onPreviewKeyEvent true
                            }
                            if (!textFieldValue.selection.collapsed) {
                                val sel = textFieldValue.selection
                                val docStart = baseOffset + sel.min
                                eventSink?.invoke(DeleteText(offset = docStart, length = sel.length))
                                return@onPreviewKeyEvent true
                            }
                            if (textFieldValue.selection.start == 0) {
                                if (block.type !is BlockType.Paragraph) {
                                    eventSink?.invoke(ChangeBlockType(blockId = block.id, newType = BlockType.Paragraph))
                                    return@onPreviewKeyEvent true
                                } else if (prevBlock != null) {
                                    val prevContentStart = blockContentDocStart(prevBlock)
                                    val joinOffset = prevContentStart + prevBlock.text.length
                                    eventSink?.invoke(DeleteText(offset = joinOffset, length = 1))
                                    return@onPreviewKeyEvent true
                                }
                            }
                        }
                        Key.Delete -> {
                            if (selectionRange != null && selectionRange.first < selectionRange.last) {
                                val sel = selectionRange
                                eventSink?.invoke(DeleteText(offset = sel.first, length = sel.last - sel.first))
                                return@onPreviewKeyEvent true
                            }
                            if (!textFieldValue.selection.collapsed) {
                                val sel = textFieldValue.selection
                                val docStart = baseOffset + sel.min
                                eventSink?.invoke(DeleteText(offset = docStart, length = sel.length))
                                return@onPreviewKeyEvent true
                            }
                            if (textFieldValue.selection.end == block.text.length && nextBlock != null) {
                                val joinOffset = baseOffset + block.text.length
                                eventSink?.invoke(DeleteText(offset = joinOffset, length = 1))
                                return@onPreviewKeyEvent true
                            }
                        }
                        Key.A -> {
                            if (keyEvent.isCtrlPressed || keyEvent.isMetaPressed) {
                                val totalDocLen = allBlocks.sumOf { it.text.length + 1 }.coerceAtLeast(0)
                                eventSink?.invoke(
                                    UpdateCaret(
                                        offset = totalDocLen,
                                        selectionStart = 0,
                                        selectionEnd = totalDocLen,
                                    )
                                )
                                return@onPreviewKeyEvent true
                            }
                        }
                    }
                }
                false
            }
            .onFocusChanged { focusState ->
                isFocused = focusState.isFocused
                if (focusState.isFocused) {
                    val caretDocOffset = baseOffset + textFieldValue.selection.end
                    val selStart = if (!textFieldValue.selection.collapsed) baseOffset + textFieldValue.selection.min else null
                    val selEnd = if (!textFieldValue.selection.collapsed) baseOffset + textFieldValue.selection.max else null
                    eventSink?.invoke(
                        UpdateCaret(
                            offset = caretDocOffset,
                            selectionStart = selStart,
                            selectionEnd = selEnd,
                        )
                    )
                }
            },
    )
}

/**
 * Builds an [AnnotatedString] from block content, applying styling spans and IME composition highlights.
 */
public fun buildAnnotatedBlockText(
    block: EditorBlock,
    colors: LavaColors,
    imeComposition: ImeCompositionState? = null,
): AnnotatedString {
    val rawText = block.text
    val isHeading = block.type is BlockType.Heading

    return buildAnnotatedString {
        if (imeComposition == null || imeComposition.blockId != block.id) {
            append(rawText)
            for (span in block.spans) {
                val start = span.start.coerceIn(0, rawText.length)
                val end = span.end.coerceIn(start, rawText.length)
                if (start < end) {
                    val spanStyle = createSpanStyle(span.style, colors, isHeading = isHeading)
                    addStyle(spanStyle, start, end)
                }
            }
        } else {
            val offset = imeComposition.offsetInBlock.coerceIn(0, rawText.length)
            val composing = imeComposition.composingText
            val fullText = rawText.substring(0, offset) + composing + rawText.substring(offset)
            append(fullText)

            val shift = composing.length
            for (span in block.spans) {
                val origStart = span.start
                val origEnd = span.end
                val adjStart = if (origStart >= offset) origStart + shift else origStart
                val adjEnd = if (origEnd > offset) origEnd + shift else origEnd

                val start = adjStart.coerceIn(0, fullText.length)
                val end = adjEnd.coerceIn(start, fullText.length)
                if (start < end) {
                    val spanStyle = createSpanStyle(span.style, colors, isHeading = isHeading)
                    addStyle(spanStyle, start, end)
                }
            }

            // Visual underline for uncommitted IME candidate strokes
            val imeStart = offset.coerceIn(0, fullText.length)
            val imeEnd = (offset + shift).coerceIn(imeStart, fullText.length)
            if (imeStart < imeEnd) {
                addStyle(
                    SpanStyle(
                        textDecoration = TextDecoration.Underline,
                        color = colors.accentPrimary,
                        background = colors.accentMuted.copy(alpha = 0.25f),
                    ),
                    imeStart,
                    imeEnd,
                )
            }
        }
    }
}

private fun createSpanStyle(
    style: SpanStyleType,
    colors: LavaColors,
    isHeading: Boolean = false,
): SpanStyle {
    return when (style) {
        is SpanStyleType.Bold -> SpanStyle(fontWeight = if (isHeading) FontWeight.Black else FontWeight.Bold)
        is SpanStyleType.Italic -> SpanStyle(fontStyle = FontStyle.Italic)
        is SpanStyleType.Underline -> SpanStyle(textDecoration = TextDecoration.Underline)
        is SpanStyleType.Strikethrough -> SpanStyle(textDecoration = TextDecoration.LineThrough)
        is SpanStyleType.InlineCode -> SpanStyle(
            fontFamily = FontFamily.Monospace,
            background = colors.surfaceContainer,
        )
        is SpanStyleType.Link -> SpanStyle(
            color = colors.accentPrimary,
            textDecoration = TextDecoration.Underline,
        )
        is SpanStyleType.Subject -> SpanStyle(
            color = colors.pillSubjectForeground,
            background = colors.pillSubjectBackground,
            fontWeight = FontWeight.SemiBold,
        )
        is SpanStyleType.Predicate -> SpanStyle(
            color = colors.pillPredicateForeground,
            background = colors.pillPredicateBackground,
            fontWeight = FontWeight.SemiBold,
        )
        is SpanStyleType.ClassAnnotation -> SpanStyle(
            color = colors.pillClassForeground,
            background = colors.pillClassBackground,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
public fun ParagraphBlockView(
    block: EditorBlock,
    modifier: Modifier = Modifier,
    eventSink: ((DocumentEditorScreen.Event) -> Unit)? = null,
    imeComposition: ImeCompositionState? = null,
    selectionRange: IntRange? = null,
    isActiveBlock: Boolean = false,
    allBlocks: List<EditorBlock> = emptyList(),
    caretUnicodeIndex: Int = 0,
) {
    val typography = LavaTheme.typography

    EditableBlockText(
        block = block,
        textStyle = typography.bodyLarge,
        eventSink = eventSink,
        modifier = modifier,
        imeComposition = imeComposition,
        selectionRange = selectionRange,
        isActiveBlock = isActiveBlock,
        allBlocks = allBlocks,
        caretUnicodeIndex = caretUnicodeIndex,
        allowMultiline = false,
    )
}

@Composable
public fun HeadingBlockView(
    block: EditorBlock,
    level: Int,
    modifier: Modifier = Modifier,
    eventSink: ((DocumentEditorScreen.Event) -> Unit)? = null,
    imeComposition: ImeCompositionState? = null,
    selectionRange: IntRange? = null,
    isActiveBlock: Boolean = false,
    allBlocks: List<EditorBlock> = emptyList(),
    caretUnicodeIndex: Int = 0,
) {
    val headingStyle = when (level) {
        1 -> TextStyle(fontSize = 24.sp, fontWeight = FontWeight.SemiBold, lineHeight = 30.sp)
        2 -> TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, lineHeight = 26.sp)
        3 -> TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Medium, lineHeight = 22.sp)
        4 -> TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, lineHeight = 20.sp)
        5 -> TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, lineHeight = 18.sp)
        else -> TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal, lineHeight = 17.sp)
    }

    EditableBlockText(
        block = block,
        textStyle = headingStyle,
        eventSink = eventSink,
        modifier = modifier,
        imeComposition = imeComposition,
        selectionRange = selectionRange,
        isActiveBlock = isActiveBlock,
        allBlocks = allBlocks,
        caretUnicodeIndex = caretUnicodeIndex,
        allowMultiline = false,
    )
}

@Composable
public fun ListItemBlockView(
    block: EditorBlock,
    itemType: ListItemType,
    checked: Boolean?,
    eventSink: ((DocumentEditorScreen.Event) -> Unit)?,
    modifier: Modifier = Modifier,
    imeComposition: ImeCompositionState? = null,
    selectionRange: IntRange? = null,
    isActiveBlock: Boolean = false,
    allBlocks: List<EditorBlock> = emptyList(),
    caretUnicodeIndex: Int = 0,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (itemType) {
            ListItemType.Bullet -> {
                Box(
                    modifier = Modifier
                        .padding(horizontal = spacing.sm, vertical = spacing.xs)
                        .size(6.dp)
                        .background(colors.accentPrimary, shape = CircleShape)
                )
            }
            ListItemType.Ordered -> {
                Text(
                    text = "•",
                    style = typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                    color = colors.accentPrimary,
                    modifier = Modifier.padding(end = spacing.sm),
                )
            }
            ListItemType.Task -> {
                Checkbox(
                    checked = checked == true,
                    onCheckedChange = {
                        eventSink?.invoke(ToggleTaskItem(block.id))
                    },
                    colors = CheckboxDefaults.colors(
                        checkedColor = colors.accentPrimary,
                        uncheckedColor = colors.borderStrong,
                        checkmarkColor = colors.textOnAccent,
                    ),
                    modifier = Modifier.size(24.dp).padding(end = spacing.xs),
                )
            }
        }

        EditableBlockText(
            block = block,
            textStyle = typography.bodyLarge.copy(
                color = if (checked == true) colors.textMuted else colors.textPrimary,
                textDecoration = if (checked == true) TextDecoration.LineThrough else TextDecoration.None,
            ),
            eventSink = eventSink,
            modifier = Modifier.weight(1f),
            imeComposition = imeComposition,
            selectionRange = selectionRange,
            isActiveBlock = isActiveBlock,
            allBlocks = allBlocks,
            caretUnicodeIndex = caretUnicodeIndex,
            allowMultiline = false,
        )
    }
}

@Composable
public fun CodeBlockView(
    block: EditorBlock,
    language: String,
    modifier: Modifier = Modifier,
    eventSink: ((DocumentEditorScreen.Event) -> Unit)? = null,
    imeComposition: ImeCompositionState? = null,
    selectionRange: IntRange? = null,
    isActiveBlock: Boolean = false,
    allBlocks: List<EditorBlock> = emptyList(),
    caretUnicodeIndex: Int = 0,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(colors.surfaceContainer)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(6.dp))
            .padding(spacing.md)
    ) {
        if (language.isNotEmpty()) {
            Text(
                text = language.uppercase(),
                style = typography.labelSmall,
                color = colors.accentPrimary,
                modifier = Modifier.padding(bottom = spacing.xs),
            )
        }
        EditableBlockText(
            block = block,
            textStyle = typography.codeMono,
            eventSink = eventSink,
            imeComposition = imeComposition,
            selectionRange = selectionRange,
            isActiveBlock = isActiveBlock,
            allBlocks = allBlocks,
            caretUnicodeIndex = caretUnicodeIndex,
            allowMultiline = true,
        )
    }
}

@Composable
public fun BlockquoteBlockView(
    block: EditorBlock,
    modifier: Modifier = Modifier,
    eventSink: ((DocumentEditorScreen.Event) -> Unit)? = null,
    imeComposition: ImeCompositionState? = null,
    selectionRange: IntRange? = null,
    isActiveBlock: Boolean = false,
    allBlocks: List<EditorBlock> = emptyList(),
    caretUnicodeIndex: Int = 0,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = spacing.xs)
    ) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .background(colors.accentPrimary, shape = RoundedCornerShape(2.dp))
        )
        EditableBlockText(
            block = block,
            textStyle = typography.bodyLarge.copy(color = colors.textSecondary),
            eventSink = eventSink,
            modifier = Modifier
                .padding(start = spacing.md)
                .weight(1f),
            imeComposition = imeComposition,
            selectionRange = selectionRange,
            isActiveBlock = isActiveBlock,
            allBlocks = allBlocks,
            caretUnicodeIndex = caretUnicodeIndex,
            allowMultiline = false,
        )
    }
}

@Composable
public fun CalloutBlockView(
    block: EditorBlock,
    flavor: CalloutFlavor,
    modifier: Modifier = Modifier,
    eventSink: ((DocumentEditorScreen.Event) -> Unit)? = null,
    imeComposition: ImeCompositionState? = null,
    selectionRange: IntRange? = null,
    isActiveBlock: Boolean = false,
    allBlocks: List<EditorBlock> = emptyList(),
    caretUnicodeIndex: Int = 0,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val (flavorColor, flavorTitle) = when (flavor) {
        CalloutFlavor.Note -> colors.accentPrimary to "NOTE"
        CalloutFlavor.Tip -> colors.syncConnected to "TIP"
        CalloutFlavor.Info -> colors.accentPrimary to "INFO"
        CalloutFlavor.Warning -> colors.warning to "WARNING"
        CalloutFlavor.Danger -> colors.error to "DANGER"
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(flavorColor.copy(alpha = 0.1f))
            .border(1.dp, flavorColor.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
            .padding(spacing.md)
    ) {
        Text(
            text = flavorTitle,
            style = typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = flavorColor,
            modifier = Modifier.padding(bottom = spacing.xs),
        )
        EditableBlockText(
            block = block,
            textStyle = typography.bodyLarge,
            eventSink = eventSink,
            imeComposition = imeComposition,
            selectionRange = selectionRange,
            isActiveBlock = isActiveBlock,
            allBlocks = allBlocks,
            caretUnicodeIndex = caretUnicodeIndex,
            allowMultiline = false,
        )
    }
}

@Composable
public fun TableBlockView(
    table: BlockType.Table,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .border(1.dp, colors.borderDefault, RoundedCornerShape(6.dp))
    ) {
        // Headers
        if (table.headers.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceContainer)
                    .padding(spacing.sm)
            ) {
                for (header in table.headers) {
                    Text(
                        text = header,
                        style = typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // Data Rows
        for (row in table.rows) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(0.5.dp, colors.borderSubtle)
                    .padding(spacing.sm)
            ) {
                for (cell in row) {
                    Text(
                        text = cell,
                        style = typography.bodyMedium,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
