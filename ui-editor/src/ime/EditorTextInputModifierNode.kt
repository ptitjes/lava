package io.github.ptitjes.lava.ui.editor.ime

import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.PlatformTextInputModifierNode
import androidx.compose.ui.platform.establishTextInputSession
import androidx.compose.ui.text.input.CommitTextCommand
import androidx.compose.ui.text.input.DeleteAllCommand
import androidx.compose.ui.text.input.DeleteSurroundingTextCommand
import androidx.compose.ui.text.input.DeleteSurroundingTextInCodePointsCommand
import androidx.compose.ui.text.input.EditCommand
import androidx.compose.ui.text.input.FinishComposingTextCommand
import androidx.compose.ui.text.input.SetComposingRegionCommand
import androidx.compose.ui.text.input.SetComposingTextCommand
import androidx.compose.ui.text.input.SetSelectionCommand
import io.github.ptitjes.lava.core.editor.controller.BaseEditorController
import io.github.ptitjes.lava.core.editor.model.EditorMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Single outer editor-level [PlatformTextInputModifierNode] that bridges OS/platform IME
 * [EditCommand] streams (`SetComposingTextCommand`, `CommitTextCommand`,
 * `FinishComposingTextCommand`, `DeleteSurroundingTextCommand`, etc.) directly to
 * [BaseEditorController] without mounting per-block `BasicTextField` instances.
 */
public class EditorTextInputModifierNode(
    public var controller: BaseEditorController<*, *, *, *>,
    public var enabled: Boolean,
) : Modifier.Node(), PlatformTextInputModifierNode, FocusEventModifierNode {

    private var isFocused: Boolean = false
    private var inputSessionJob: Job? = null

    override fun onFocusEvent(focusState: FocusState) {
        val nowFocused = focusState.isFocused
        if (nowFocused != isFocused) {
            isFocused = nowFocused
            syncInputSession()
        }
    }

    override fun onAttach() {
        super.onAttach()
        syncInputSession()
    }

    override fun onDetach() {
        stopInputSession()
        super.onDetach()
    }

    public fun update(
        newController: BaseEditorController<*, *, *, *>,
        newEnabled: Boolean,
    ) {
        val changed = controller !== newController || enabled != newEnabled
        controller = newController
        enabled = newEnabled
        if (!enabled) {
            controller.cancelImeComposition()
        }
        if (changed) {
            syncInputSession()
        }
    }

    private fun syncInputSession() {
        if (!isAttached) return
        if (isFocused && enabled && controller.mode.value == EditorMode.Edit) {
            if (inputSessionJob?.isActive != true) {
                inputSessionJob = coroutineScope.launch {
                    try {
                        establishTextInputSession {
                            startEditorTextInputSession(
                                controller = controller,
                                applyEditCommands = ::applyEditCommands,
                            )
                        }
                    } catch (c: CancellationException) {
                        throw c
                    } catch (_: Exception) {
                        // Headless test environments without a platform text input service ignore
                        // session start
                    }
                }
            }
        } else {
            stopInputSession()
        }
    }

    private fun stopInputSession() {
        inputSessionJob?.cancel()
        inputSessionJob = null
    }

    /** Apply a batch of platform IME [EditCommand]s to [controller]. */
    public fun applyEditCommands(commands: List<EditCommand>) {
        if (!enabled || controller.mode.value != EditorMode.Edit) return
        for (cmd in commands) {
            applyEditCommand(controller, cmd)
        }
    }
}

private fun applyEditCommand(
    controller: BaseEditorController<*, *, *, *>,
    cmd: EditCommand,
) {
    when (cmd) {
        is SetComposingTextCommand -> applySetComposingText(controller, cmd)
        is CommitTextCommand -> controller.commitImeText(cmd.text, cmd.newCursorPosition)
        is FinishComposingTextCommand -> commitActiveComposition(controller)
        is DeleteSurroundingTextCommand ->
            controller.deleteSurroundingText(
                beforeLength = cmd.lengthBeforeCursor,
                afterLength = cmd.lengthAfterCursor,
            )
        is DeleteSurroundingTextInCodePointsCommand ->
            applyDeleteSurroundingInCodePoints(controller, cmd)
        is DeleteAllCommand -> {
            controller.selectAll()
            controller.deleteBackward()
        }
        is SetSelectionCommand -> applySetSelection(controller, cmd)
        is SetComposingRegionCommand -> applySetComposingRegion(controller, cmd)
    }
}

private fun commitActiveComposition(controller: BaseEditorController<*, *, *, *>) {
    val active = controller.imeComposition.value
    if (active != null) {
        controller.commitImeText(active.composingText)
    }
}

private fun applySetComposingText(
    controller: BaseEditorController<*, *, *, *>,
    cmd: SetComposingTextCommand,
) {
    if (cmd.text.isEmpty()) {
        controller.commitImeText("", cmd.newCursorPosition)
    } else {
        val relCursor =
            computeImeCompositionRelativeCursor(
                textLength = cmd.text.length,
                newCursorPosition = cmd.newCursorPosition,
            )
        controller.setImeComposingText(
            composingText = cmd.text,
            compositionSelection = relCursor..relCursor,
        )
    }
}

private fun applyDeleteSurroundingInCodePoints(
    controller: BaseEditorController<*, *, *, *>,
    cmd: DeleteSurroundingTextInCodePointsCommand,
) {
    val snapshot = controller.buildImeSnapshot()
    val beforeChars =
        codePointCountToCharsBefore(
            text = snapshot.text,
            cursor = snapshot.selectionStart,
            codePoints = cmd.lengthBeforeCursor,
        )
    val afterChars =
        codePointCountToCharsAfter(
            text = snapshot.text,
            cursor = snapshot.selectionEnd,
            codePoints = cmd.lengthAfterCursor,
        )
    controller.deleteSurroundingText(
        beforeLength = beforeChars,
        afterLength = afterChars,
    )
}

private fun applySetSelection(
    controller: BaseEditorController<*, *, *, *>,
    cmd: SetSelectionCommand,
) {
    val snapshot = controller.buildImeSnapshot()
    val s = cmd.start.coerceIn(0, snapshot.text.length)
    val e = cmd.end.coerceIn(0, snapshot.text.length)
    val min = minOf(s, e)
    val max = maxOf(s, e)
    if (min != snapshot.selectionStart || max != snapshot.selectionEnd) {
        commitActiveComposition(controller)
        controller.setSelection(s, e)
    }
}

private fun applySetComposingRegion(
    controller: BaseEditorController<*, *, *, *>,
    cmd: SetComposingRegionCommand,
) {
    val snapshot = controller.buildImeSnapshot()
    val textLen = snapshot.text.length
    val rawStart = minOf(cmd.start, cmd.end).coerceIn(0, textLen)
    val rawEnd = maxOf(cmd.start, cmd.end).coerceIn(rawStart, textLen)
    if (rawStart == rawEnd) {
        commitActiveComposition(controller)
        return
    }
    if (snapshot.candidatesStart == rawStart && snapshot.candidatesEnd == rawEnd) {
        // Already composing this exact region; keep buffered without touching CRDT.
        return
    }
    val cursor = snapshot.selectionEnd
    commitActiveComposition(controller)
    val rope = controller.rope.value
    val s = rawStart.coerceIn(0, rope.length)
    val e = rawEnd.coerceIn(s, rope.length)
    if (s < e) {
        val slice = rope.text(s..<e)
        val relCursor = cursor - s
        controller.setSelection(s, e, triggerInlineBarSettle = false)
        controller.setImeComposingText(
            composingText = slice,
            compositionSelection = relCursor..relCursor,
        )
    }
}

private data class EditorTextInputElement(
    val controller: BaseEditorController<*, *, *, *>,
    val enabled: Boolean,
) : ModifierNodeElement<EditorTextInputModifierNode>() {
    override fun create(): EditorTextInputModifierNode =
        EditorTextInputModifierNode(controller, enabled)

    override fun update(node: EditorTextInputModifierNode) {
        node.update(controller, enabled)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "editorTextInput"
        properties["enabled"] = enabled
    }
}

/** Attach the single outer [EditorTextInputModifierNode] to the editor viewport container. */
public fun Modifier.editorTextInput(
    controller: BaseEditorController<*, *, *, *>,
    enabled: Boolean = true,
): Modifier = this.then(EditorTextInputElement(controller, enabled))
