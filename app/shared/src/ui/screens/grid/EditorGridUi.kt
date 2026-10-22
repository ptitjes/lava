package io.github.ptitjes.lava.ui.screens.grid

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.CircuitContext
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.runtime.ui.Ui
import com.slack.circuit.runtime.ui.ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject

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

@ContributesIntoSet(AppScope::class)
@Inject
public class EditorGridUiFactory : Ui.Factory {
    override fun create(screen: Screen, context: CircuitContext): Ui<*>? = when (screen) {
        is EditorGridScreen -> ui<EditorGridScreen.State> { state, modifier ->
            EditorGridUi(state, modifier)
        }
        else -> null
    }
}
