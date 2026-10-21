package io.github.ptitjes.lava.diagnostics

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import io.github.ptitjes.lava.core.repository.NetworkSyncState
import io.github.ptitjes.lava.core.repository.NetworkTransportMode
import io.github.ptitjes.lava.core.repository.PeerMetricsState
import kotlinx.serialization.Serializable

@Serializable
public data class NetworkDiagnosticsScreen(val tag: String = "") : Screen

public sealed interface NetworkDiagnosticsUiEvent : CircuitUiEvent {
    public data class ForceAntiEntropyResync(val rootId: String = "default") : NetworkDiagnosticsUiEvent
    public data class ForceResync(val rootId: String = "default") : NetworkDiagnosticsUiEvent
    public data object RebuildDerivedProjections : NetworkDiagnosticsUiEvent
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
