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
            when (cmd) {
                is SetComposingTextCommand -> {
                    controller.setImeComposingText(cmd.text)
                }
                is CommitTextCommand -> {
                    controller.commitImeText(cmd.text)
                }
                is FinishComposingTextCommand -> {
                    val active = controller.imeComposition.value
                    if (active != null) {
                        controller.commitImeText(active.composingText)
                    }
                }
                is DeleteSurroundingTextCommand -> {
                    controller.deleteSurroundingText(
                        beforeLength = cmd.lengthBeforeCursor,
                        afterLength = cmd.lengthAfterCursor,
                    )
                }
                is DeleteSurroundingTextInCodePointsCommand -> {
                    controller.deleteSurroundingText(
                        beforeLength = cmd.lengthBeforeCursor,
                        afterLength = cmd.lengthAfterCursor,
                    )
                }
                is DeleteAllCommand -> {
                    controller.selectAll()
                    controller.deleteBackward()
                }
                is SetSelectionCommand -> {
                    controller.setSelection(cmd.start, cmd.end)
                }
                is SetComposingRegionCommand -> {
                    val rope = controller.rope.value
                    val s = cmd.start.coerceIn(0, rope.length)
                    val e = cmd.end.coerceIn(s, rope.length)
                    if (s < e) {
                        val slice = rope.text(s..<e)
                        controller.setSelection(s, e, triggerInlineBarSettle = false)
                        controller.setImeComposingText(slice)
                    }
                }
            }
        }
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
