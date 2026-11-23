package io.github.ptitjes.lava.ui.screens.settings

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import io.github.ptitjes.lava.core.settings.ThemeMode
import kotlinx.serialization.Serializable

@Serializable
public data object AppearanceSettingsScreen : Screen {
    public sealed interface Event : CircuitUiEvent {
        public data class SelectThemeMode(val themeMode: ThemeMode) : Event
    }

    public data class State(
        val themeMode: ThemeMode,
        val eventSink: (Event) -> Unit,
    ) : CircuitUiState
}
