package io.github.ptitjes.lava.ui.editor.ime

import androidx.compose.ui.platform.PlatformTextInputSessionScope
import androidx.compose.ui.text.input.EditCommand
import io.github.ptitjes.lava.core.editor.controller.BaseEditorController
import kotlinx.coroutines.awaitCancellation

internal actual suspend fun PlatformTextInputSessionScope.startEditorTextInputSession(
    controller: BaseEditorController<*, *, *, *>,
    applyEditCommands: (List<EditCommand>) -> Unit,
): Nothing {
    awaitCancellation()
}
