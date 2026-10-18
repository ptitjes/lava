package io.github.ptitjes.lava.core.circuit

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

/**
 * Marker interface for immutable, serializable Circuit screen routing keys.
 */
@Serializable
public sealed interface CircuitScreen

/**
 * Marker interface for immutable UI state models consumed by declarative Compose UIs.
 */
public interface CircuitUiState

/**
 * Marker interface for user actions and input intents dispatched to Circuit presenters.
 */
public interface CircuitUiEvent

/**
 * Circuit Presenter contract: connects domain repositories to reactive UI state flows.
 */
public interface Presenter<State : CircuitUiState> {
    public fun present(scope: CoroutineScope): StateFlow<State>
}
