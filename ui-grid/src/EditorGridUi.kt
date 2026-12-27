package io.github.ptitjes.lava.ui.grid

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen
import io.github.ptitjes.lava.ui.contracts.EditorTab

/** Top-level Circuit UI composable for the Binary Space Partitioning (BSP) Editor Grid. */
@CircuitInject(EditorGridScreen::class, AppScope::class)
@Composable
internal fun EditorGridUi(
    state: EditorGridScreen.State,
    modifier: Modifier = Modifier,
) {
    EditorGridUi(
        state = state,
        modifier = modifier,
        editorContent = null,
    )
}

/** Overload of [EditorGridUi] exposing the [editorContent] slot for tests and custom hosts. */
@Composable
internal fun EditorGridUi(
    state: EditorGridScreen.State,
    modifier: Modifier = Modifier,
    editorContent: (@Composable (tab: EditorTab) -> Unit)?,
) {
    MultiWindowEditorHost(
        state = state,
        modifier = modifier,
        editorContent = editorContent,
    )
}
