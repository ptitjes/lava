package io.github.ptitjes.lava.ui.screens.grid

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import io.github.ptitjes.lava.ui.workbench.DetachedWindow
import kotlinx.serialization.Serializable

/**
 * Circuit screen for an independent detached editor window backed by [WorkbenchWindowCoordinator].
 */
@Serializable
public data class DetachedEditorWindowScreen(val windowId: String) : Screen {
    public sealed interface Event : CircuitUiEvent {
        public data class GridEvent(val event: EditorGridScreen.Event) : Event

        public data object DockToMain : Event

        public data object CloseWindow : Event
    }

    public data class State(
        val window: DetachedWindow?,
        val eventSink: (Event) -> Unit,
    ) : CircuitUiState
}
