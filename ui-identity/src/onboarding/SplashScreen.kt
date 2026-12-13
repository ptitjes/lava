package io.github.ptitjes.lava.ui.identity.onboarding

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope

@CircuitSerializable(AppScope::class)
public data object SplashScreen : Screen {
    public data class State(
        val isChecking: Boolean = true,
        val eventSink: (Event) -> Unit = {},
    ) : CircuitUiState

    public sealed interface Event : CircuitUiEvent
}
