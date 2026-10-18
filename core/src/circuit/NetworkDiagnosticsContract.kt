package io.github.ptitjes.lava.core.circuit

import io.github.ptitjes.lava.core.repository.NetworkSyncState
import io.github.ptitjes.lava.core.repository.PeerMetricsState
import io.github.ptitjes.lava.core.repository.SyncRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
public data object NetworkDiagnosticsScreen : CircuitScreen

public sealed interface NetworkDiagnosticsUiEvent : CircuitUiEvent {
    public data class ForceResync(val rootId: String) : NetworkDiagnosticsUiEvent
}

public data class NetworkDiagnosticsUiState(
    val syncState: NetworkSyncState = NetworkSyncState(),
    val peerMetrics: Map<String, PeerMetricsState> = emptyMap(),
    val isResyncing: Boolean = false,
    val eventSink: (NetworkDiagnosticsUiEvent) -> Unit,
) : CircuitUiState

public class NetworkDiagnosticsPresenter(
    private val repository: SyncRepository,
    private val screen: NetworkDiagnosticsScreen = NetworkDiagnosticsScreen,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : Presenter<NetworkDiagnosticsUiState> {

    override fun present(scope: CoroutineScope): StateFlow<NetworkDiagnosticsUiState> {
        val isResyncingFlow = MutableStateFlow(false)

        val eventSink: (NetworkDiagnosticsUiEvent) -> Unit = { event ->
            scope.launch(dispatcher) {
                when (event) {
                    is NetworkDiagnosticsUiEvent.ForceResync -> {
                        isResyncingFlow.value = true
                        repository.forceResync(event.rootId)
                        isResyncingFlow.value = false
                    }
                }
            }
        }

        val stateFlow = MutableStateFlow(
            NetworkDiagnosticsUiState(
                eventSink = eventSink,
            )
        )

        scope.launch(dispatcher) {
            combine(
                repository.syncState,
                repository.peerMetrics,
                isResyncingFlow,
            ) { syncState, peerMetrics, isResyncing ->
                NetworkDiagnosticsUiState(
                    syncState = syncState,
                    peerMetrics = peerMetrics,
                    isResyncing = isResyncing,
                    eventSink = eventSink,
                )
            }.collect { state ->
                stateFlow.value = state
            }
        }

        return stateFlow.asStateFlow()
    }
}
