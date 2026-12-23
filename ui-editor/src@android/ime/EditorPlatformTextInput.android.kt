package io.github.ptitjes.lava.ui.editor.ime

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.SurroundingText
import androidx.annotation.RequiresApi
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
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.controller.MdLdEditorController
import io.github.ptitjes.lava.core.editor.model.EditorMode
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private const val INITIAL_SURROUNDING_RADIUS = 512

internal actual suspend fun PlatformTextInputSessionScope.startEditorTextInputSession(
    controller: BaseEditorController<*, *, *, *>,
    applyEditCommands: (List<EditCommand>) -> Unit,
): Nothing {
    val imm = view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
    var activeConnection: EditorAndroidInputConnection? = null
    val request = PlatformTextInputMethodRequest { outAttributes ->
        val snapshot = controller.buildImeSnapshot()
        outAttributes.inputType =
            InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        outAttributes.imeOptions =
            EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_FULLSCREEN
        outAttributes.initialSelStart = snapshot.selectionStart
        outAttributes.initialSelEnd = snapshot.selectionEnd
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val windowStart = (snapshot.selectionStart - INITIAL_SURROUNDING_RADIUS).coerceAtLeast(0)
            val windowEnd =
                (snapshot.selectionEnd + INITIAL_SURROUNDING_RADIUS).coerceAtMost(
                    snapshot.text.length,
                )
            outAttributes.setInitialSurroundingSubText(
                snapshot.text.substring(windowStart, windowEnd),
                windowStart,
            )
        }
        EditorAndroidInputConnection(
                targetView = view,
                imm = imm,
                controller = controller,
                initialSnapshot = snapshot,
                applyEditCommands = applyEditCommands,
            )
            .also { connection ->
                activeConnection = connection
                if (snapshot.candidatesStart >= 0) {
                    connection.notifySelectionIfChanged(snapshot)
                }
            }
    }
    coroutineScope {
        val syncJob = launch {
            combine(
                    controller.rope,
                    controller.selection,
                    controller.imeComposition,
                ) { rope, selection, imeComposition ->
                    buildEditorImeSnapshot(rope, selection, imeComposition)
                }
                .distinctUntilChanged()
                .collect { snapshot -> activeConnection?.notifySelectionIfChanged(snapshot) }
        }
        try {
            startInputMethod(request)
        } finally {
            syncJob.cancel()
        }
    }
}

private data class ReportedSelection(
    val selectionStart: Int,
    val selectionEnd: Int,
    val candidatesStart: Int,
    val candidatesEnd: Int,
)

private class EditorAndroidInputConnection(
    private val targetView: View,
    private val imm: InputMethodManager?,
    private val controller: BaseEditorController<*, *, *, *>,
    initialSnapshot: EditorImeSnapshot,
    private val applyEditCommands: (List<EditCommand>) -> Unit,
) : BaseInputConnection(targetView, false) {

    private var batchDepth: Int = 0
    private var lastReportedSelection: ReportedSelection =
        ReportedSelection(
            selectionStart = initialSnapshot.selectionStart,
            selectionEnd = initialSnapshot.selectionEnd,
            candidatesStart = -1,
            candidatesEnd = -1,
        )

    fun notifySelectionIfChanged(snapshot: EditorImeSnapshot) {
        if (batchDepth > 0) return
        val next =
            ReportedSelection(
                selectionStart = snapshot.selectionStart,
                selectionEnd = snapshot.selectionEnd,
                candidatesStart = snapshot.candidatesStart,
                candidatesEnd = snapshot.candidatesEnd,
            )
        if (next == lastReportedSelection) return
        lastReportedSelection = next
        imm?.updateSelection(
            targetView,
            next.selectionStart,
            next.selectionEnd,
            next.candidatesStart,
            next.candidatesEnd,
        )
    }

    override fun beginBatchEdit(): Boolean {
        batchDepth++
        return true
    }

    override fun endBatchEdit(): Boolean {
        if (batchDepth > 0) batchDepth--
        if (batchDepth == 0) {
            notifySelectionIfChanged(controller.buildImeSnapshot())
        }
        return batchDepth > 0
    }

    private fun dispatchEditCommands(commands: List<EditCommand>) {
        applyEditCommands(commands)
        notifySelectionIfChanged(controller.buildImeSnapshot())
    }

    override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
        if (controller.mode.value != EditorMode.Edit) return false
        val committed = text?.toString().orEmpty()
        if (committed == "\n") {
            val active = controller.imeComposition.value
            if (active != null) {
                controller.commitImeText(active.composingText)
            }
            controller.insertNewline()
            notifySelectionIfChanged(controller.buildImeSnapshot())
        } else {
            dispatchEditCommands(listOf(CommitTextCommand(committed, newCursorPosition)))
        }
        return true
    }

    override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
        if (controller.mode.value != EditorMode.Edit) return false
        dispatchEditCommands(
            listOf(SetComposingTextCommand(text?.toString().orEmpty(), newCursorPosition)),
        )
        return true
    }

    override fun setComposingRegion(start: Int, end: Int): Boolean {
        if (controller.mode.value != EditorMode.Edit) return false
        dispatchEditCommands(listOf(SetComposingRegionCommand(start, end)))
        return true
    }

    override fun finishComposingText(): Boolean {
        if (controller.mode.value != EditorMode.Edit) return false
        dispatchEditCommands(listOf(FinishComposingTextCommand()))
        return true
    }

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        if (controller.mode.value != EditorMode.Edit) return false
        dispatchEditCommands(listOf(DeleteSurroundingTextCommand(beforeLength, afterLength)))
        return true
    }

    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
        if (controller.mode.value != EditorMode.Edit) return false
        dispatchEditCommands(
            listOf(DeleteSurroundingTextInCodePointsCommand(beforeLength, afterLength)),
        )
        return true
    }

    override fun setSelection(start: Int, end: Int): Boolean {
        if (controller.mode.value != EditorMode.Edit) return false
        dispatchEditCommands(listOf(SetSelectionCommand(start, end)))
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
                val text =
                    when (controller) {
                        is MdEditorController -> controller.cutSelectionMarkdown()
                        is MdLdEditorController -> controller.cutSelectionMdLd()
                        else -> controller.cutSelection()
                    }
                text?.let { clipboard?.setPrimaryClip(ClipData.newPlainText("", it)) }
                true
            }
            android.R.id.copy -> {
                val text =
                    when (controller) {
                        is MdEditorController -> controller.copySelectionMarkdown()
                        is MdLdEditorController -> controller.copySelectionMdLd()
                        else -> controller.copySelection()
                    }
                text?.let { clipboard?.setPrimaryClip(ClipData.newPlainText("", it)) }
                true
            }
            android.R.id.paste -> {
                if (controller.mode.value != EditorMode.Edit) return false
                val text =
                    clipboard
                        ?.primaryClip
                        ?.takeIf { it.itemCount > 0 }
                        ?.getItemAt(0)
                        ?.coerceToText(context)
                        ?.toString()
                if (text != null) {
                    when (controller) {
                        is MdEditorController -> controller.pasteMarkdown(text)
                        is MdLdEditorController -> controller.pasteMdLd(text)
                        else -> controller.pastePlainText(text)
                    }
                }
                true
            }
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

    override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence =
        controller.buildImeSnapshot().textBeforeCursor(n)

    override fun getTextAfterCursor(n: Int, flags: Int): CharSequence =
        controller.buildImeSnapshot().textAfterCursor(n)

    override fun getSelectedText(flags: Int): CharSequence? =
        controller.buildImeSnapshot().selectedText()

    @RequiresApi(Build.VERSION_CODES.S)
    override fun getSurroundingText(
        beforeLength: Int,
        afterLength: Int,
        flags: Int,
    ): SurroundingText {
        val snapshot = controller.buildImeSnapshot()
        val textLen = snapshot.text.length
        val selStart = snapshot.selectionStart.coerceIn(0, textLen)
        val selEnd = snapshot.selectionEnd.coerceIn(selStart, textLen)
        val start = (selStart - beforeLength.coerceAtLeast(0)).coerceAtLeast(0)
        val end = (selEnd + afterLength.coerceAtLeast(0)).coerceAtMost(textLen)
        return SurroundingText(
            snapshot.text.substring(start, end),
            selStart - start,
            selEnd - start,
            start,
        )
    }

    override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText {
        val snapshot = controller.buildImeSnapshot()
        return ExtractedText().apply {
            text = snapshot.text
            startOffset = 0
            selectionStart = snapshot.selectionStart
            selectionEnd = snapshot.selectionEnd
        }
    }
}
