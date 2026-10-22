package io.github.ptitjes.lava.ui.screens.diagnostics

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import io.github.ptitjes.lava.core.repository.NetworkSyncState
import io.github.ptitjes.lava.core.repository.NetworkTransportMode
import io.github.ptitjes.lava.core.repository.PeerMetricsState
import kotlinx.serialization.Serializable

@Serializable
public data class NetworkDiagnosticsScreen(val tag: String = "") : Screen {

    public sealed interface Event : CircuitUiEvent {
        public data class ForceAntiEntropyResync(val rootId: String = "default") : Event
        public data class ForceResync(val rootId: String = "default") : Event
        public data object RebuildDerivedProjections : Event
        public data object RebuildProjections : Event
        public data object ToggleDrawer : Event
        public data object CloseDrawer : Event
        public data object OpenDrawer : Event
        public data class SelectPeer(val peerId: String?) : Event
        public data class SetTransportMode(val mode: NetworkTransportMode) : Event
    }

    public data class State(
        val isOpen: Boolean = false,
        val syncState: NetworkSyncState = NetworkSyncState(),
        val peerMetrics: Map<String, PeerMetricsState> = emptyMap(),
        val isResyncing: Boolean = false,
        val isRebuildingProjections: Boolean = false,
        val lastActionStatus: String? = null,
        val selectedPeerId: String? = null,
        val eventSink: (Event) -> Unit,
    ) : CircuitUiState
}
