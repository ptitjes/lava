package io.github.ptitjes.lava.ui.screens.grid

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope

/**
 * Top-level Circuit UI composable for the Binary Space Partitioning (BSP) Editor Grid.
 */
@CircuitInject(EditorGridScreen::class, AppScope::class)
@Composable
public fun EditorGridUi(
    state: EditorGridScreen.State,
    modifier: Modifier = Modifier,
) {
    MultiWindowEditorHost(
        state = state,
        modifier = modifier,
    )
}
