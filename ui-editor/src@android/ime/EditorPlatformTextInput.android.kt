package io.github.ptitjes.lava.ui.editor.ime

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.PlatformTextInputSessionScope
import androidx.compose.ui.text.input.CommitTextCommand
import androidx.compose.ui.text.input.DeleteSurroundingTextCommand
import androidx.compose.ui.text.input.DeleteSurroundingTextInCodePointsCommand
import androidx.compose.ui.text.input.EditCommand
import androidx.compose.ui.text.input.FinishComposingTextCommand
import androidx.compose.ui.text.input.SetComposingRegionCommand
import androidx.compose.ui.text.input.SetComposingTextCommand
import androidx.compose.ui.text.input.SetSelectionCommand
import io.github.ptitjes.lava.core.editor.controller.BaseEditorController
import io.github.ptitjes.lava.core.editor.model.EditorMode

internal actual suspend fun PlatformTextInputSessionScope.startEditorTextInputSession(
    controller: BaseEditorController<*, *, *, *>,
    applyEditCommands: (List<EditCommand>) -> Unit,
): Nothing {
    val request = PlatformTextInputMethodRequest { outAttributes ->
        val selection = controller.selection.value
        outAttributes.inputType =
            InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        outAttributes.imeOptions =
            EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_FULLSCREEN
        outAttributes.initialSelStart = selection.minIndex
        outAttributes.initialSelEnd = selection.maxIndex
        EditorAndroidInputConnection(
            targetView = view,
            controller = controller,
            applyEditCommands = applyEditCommands,
        )
    }
    startInputMethod(request)
}

private class EditorAndroidInputConnection(
    private val targetView: View,
    private val controller: BaseEditorController<*, *, *, *>,
    private val applyEditCommands: (List<EditCommand>) -> Unit,
) : BaseInputConnection(targetView, false) {

    private var batchDepth: Int = 0

    override fun beginBatchEdit(): Boolean {
        batchDepth++
        return true
    }

    override fun endBatchEdit(): Boolean {
        if (batchDepth > 0) batchDepth--
        return batchDepth > 0
    }

    override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
        if (controller.mode.value != EditorMode.Edit) return false
        val committed = text?.toString().orEmpty()
        if (committed == "\n") {
            controller.insertNewline()
        } else {
            applyEditCommands(listOf(CommitTextCommand(committed, newCursorPosition)))
        }
        return true
    }

    override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
        if (controller.mode.value != EditorMode.Edit) return false
        applyEditCommands(
            listOf(SetComposingTextCommand(text?.toString().orEmpty(), newCursorPosition)),
        )
        return true
    }

    override fun setComposingRegion(start: Int, end: Int): Boolean {
        if (controller.mode.value != EditorMode.Edit) return false
        applyEditCommands(listOf(SetComposingRegionCommand(start, end)))
        return true
    }

    override fun finishComposingText(): Boolean {
        if (controller.mode.value != EditorMode.Edit) return false
        applyEditCommands(listOf(FinishComposingTextCommand()))
        return true
    }

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        if (controller.mode.value != EditorMode.Edit) return false
        applyEditCommands(listOf(DeleteSurroundingTextCommand(beforeLength, afterLength)))
        return true
    }

    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
        if (controller.mode.value != EditorMode.Edit) return false
        applyEditCommands(
            listOf(DeleteSurroundingTextInCodePointsCommand(beforeLength, afterLength)),
        )
        return true
    }

    override fun setSelection(start: Int, end: Int): Boolean {
        if (controller.mode.value != EditorMode.Edit) return false
        applyEditCommands(listOf(SetSelectionCommand(start, end)))
        return true
    }

    override fun sendKeyEvent(event: KeyEvent): Boolean {
        if (controller.mode.value != EditorMode.Edit) return super.sendKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DEL -> {
                    controller.deleteBackward()
                    return true
                }
                KeyEvent.KEYCODE_FORWARD_DEL -> {
                    controller.deleteForward()
                    return true
                }
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    controller.insertNewline()
                    return true
                }
            }
        }
        return super.sendKeyEvent(event)
    }

    override fun performContextMenuAction(id: Int): Boolean {
        val context = targetView.context
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        return when (id) {
            android.R.id.selectAll -> {
                controller.selectAll()
                true
            }
            android.R.id.cut -> {
                if (controller.mode.value != EditorMode.Edit) return false
                controller.cutSelection()?.let { text ->
                    clipboard?.setPrimaryClip(ClipData.newPlainText("", text))
                }
                true
            }
            android.R.id.copy -> {
                controller.copySelection()?.let { text ->
                    clipboard?.setPrimaryClip(ClipData.newPlainText("", text))
                }
                true
            }
            android.R.id.paste,
            android.R.id.pasteAsPlainText -> {
                if (controller.mode.value != EditorMode.Edit) return false
                val text =
                    clipboard
                        ?.primaryClip
                        ?.takeIf { it.itemCount > 0 }
                        ?.getItemAt(0)
                        ?.coerceToText(context)
                        ?.toString()
                if (text != null) {
                    controller.pastePlainText(text)
                }
                true
            }
            else -> super.performContextMenuAction(id)
        }
    }

    override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence {
        val rope = controller.rope.value
        val end = controller.selection.value.minIndex.coerceIn(0, rope.length)
        val start = (end - n.coerceAtLeast(0)).coerceAtLeast(0)
        return if (start < end) rope.text(start..<end) else ""
    }

    override fun getTextAfterCursor(n: Int, flags: Int): CharSequence {
        val rope = controller.rope.value
        val start = controller.selection.value.maxIndex.coerceIn(0, rope.length)
        val end = (start + n.coerceAtLeast(0)).coerceAtMost(rope.length)
        return if (start < end) rope.text(start..<end) else ""
    }

    override fun getSelectedText(flags: Int): CharSequence? {
        val selection = controller.selection.value
        if (selection.isCollapsed) return null
        val rope = controller.rope.value
        val start = selection.minIndex.coerceIn(0, rope.length)
        val end = selection.maxIndex.coerceIn(start, rope.length)
        return if (start < end) rope.text(start..<end) else null
    }

    override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText {
        val rope = controller.rope.value
        val selection = controller.selection.value
        return ExtractedText().apply {
            text = if (rope.length > 0) rope.text(0..<rope.length) else ""
            startOffset = 0
            selectionStart = selection.minIndex.coerceIn(0, rope.length)
            selectionEnd = selection.maxIndex.coerceIn(0, rope.length)
        }
    }
}
