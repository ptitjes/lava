package io.github.ptitjes.lava.core.circuit

import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.repository.NetworkSyncState
import io.github.ptitjes.lava.core.repository.NetworkTransportMode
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
    public data class ForceResync(val rootId: String = "default") : NetworkDiagnosticsUiEvent
    public data object RebuildProjections : NetworkDiagnosticsUiEvent
    public data object ToggleDrawer : NetworkDiagnosticsUiEvent
    public data object CloseDrawer : NetworkDiagnosticsUiEvent
    public data object OpenDrawer : NetworkDiagnosticsUiEvent
    public data class SelectPeer(val peerId: String?) : NetworkDiagnosticsUiEvent
    public data class SetTransportMode(val mode: NetworkTransportMode) : NetworkDiagnosticsUiEvent
}

public data class NetworkDiagnosticsUiState(
    val isOpen: Boolean = false,
    val syncState: NetworkSyncState = NetworkSyncState(),
    val peerMetrics: Map<String, PeerMetricsState> = emptyMap(),
    val isResyncing: Boolean = false,
    val isRebuildingProjections: Boolean = false,
    val lastActionStatus: String? = null,
    val selectedPeerId: String? = null,
    val eventSink: (NetworkDiagnosticsUiEvent) -> Unit,
) : CircuitUiState

public class NetworkDiagnosticsPresenter @AssistedInject constructor(
    private val repository: SyncRepository,
    @Assisted private val screen: NetworkDiagnosticsScreen,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : Presenter<NetworkDiagnosticsUiState> {

    public constructor(
        repository: SyncRepository,
    ) : this(repository, NetworkDiagnosticsScreen, Dispatchers.Default)

    @AssistedFactory
    public fun interface Factory {
        public fun create(screen: NetworkDiagnosticsScreen): NetworkDiagnosticsPresenter
    }

    override fun present(scope: CoroutineScope): StateFlow<NetworkDiagnosticsUiState> {
        val isOpenFlow = MutableStateFlow(false)
        val isResyncingFlow = MutableStateFlow(false)
        val isRebuildingProjectionsFlow = MutableStateFlow(false)
        val lastActionStatusFlow = MutableStateFlow<String?>(null)
        val selectedPeerIdFlow = MutableStateFlow<String?>(null)

        val eventSink: (NetworkDiagnosticsUiEvent) -> Unit = { event ->
            scope.launch(dispatcher) {
                when (event) {
                    is NetworkDiagnosticsUiEvent.ForceResync -> {
                        isResyncingFlow.value = true
                        lastActionStatusFlow.value = "Executing Merkle anti-entropy resync..."
                        try {
                            repository.forceResync(event.rootId)
                            lastActionStatusFlow.value = "Anti-entropy resync completed successfully for ${event.rootId}"
                        } catch (e: Exception) {
                            lastActionStatusFlow.value = "Resync failed: ${e.message}"
                        } finally {
                            isResyncingFlow.value = false
                        }
                    }
                    is NetworkDiagnosticsUiEvent.RebuildProjections -> {
                        isRebuildingProjectionsFlow.value = true
                        lastActionStatusFlow.value = "Reconstructing SQLite indices from authoritative CRDT snapshots..."
                        try {
                            repository.rebuildProjections()
                            lastActionStatusFlow.value = "SQLite derived projections rebuilt successfully from Durable Store"
                        } catch (e: Exception) {
                            lastActionStatusFlow.value = "Projection rebuild failed: ${e.message}"
                        } finally {
                            isRebuildingProjectionsFlow.value = false
                        }
                    }
                    is NetworkDiagnosticsUiEvent.ToggleDrawer -> {
                        isOpenFlow.value = !isOpenFlow.value
                    }
                    is NetworkDiagnosticsUiEvent.CloseDrawer -> {
                        isOpenFlow.value = false
                    }
                    is NetworkDiagnosticsUiEvent.OpenDrawer -> {
                        isOpenFlow.value = true
                    }
                    is NetworkDiagnosticsUiEvent.SelectPeer -> {
                        selectedPeerIdFlow.value = event.peerId
                    }
                    is NetworkDiagnosticsUiEvent.SetTransportMode -> {
                        // Handled by network layers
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
                isOpenFlow,
                repository.syncState,
                repository.peerMetrics,
                isResyncingFlow,
                isRebuildingProjectionsFlow,
                lastActionStatusFlow,
                selectedPeerIdFlow,
            ) { values ->
                val isOpen = values[0] as Boolean
                val syncState = values[1] as NetworkSyncState
                @Suppress("UNCHECKED_CAST")
                val peerMetrics = values[2] as Map<String, PeerMetricsState>
                val isResyncing = values[3] as Boolean
                val isRebuilding = values[4] as Boolean
                val status = values[5] as String?
                val selectedPeer = values[6] as String?

                NetworkDiagnosticsUiState(
                    isOpen = isOpen,
                    syncState = syncState,
                    peerMetrics = peerMetrics,
                    isResyncing = isResyncing,
                    isRebuildingProjections = isRebuilding,
                    lastActionStatus = status,
                    selectedPeerId = selectedPeer,
                    eventSink = eventSink,
                )
            }.collect { state ->
                stateFlow.value = state
            }
        }

        return stateFlow.asStateFlow()
    }
}
