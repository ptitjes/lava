package io.github.ptitjes.lava.ui.workbench.diagnostics

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.core.sync.ChannelSyncMetricsState
import io.github.ptitjes.lava.core.sync.NetworkSyncState
import io.github.ptitjes.lava.core.sync.PeerMetricsState
import us.tractat.kuilt.crdt.ReplicaId

@CircuitSerializable(AppScope::class)
public data class NetworkDiagnosticsScreen(val tag: String = "") : Screen {

    public sealed interface MaintenanceStatus {
        public data object Idle : MaintenanceStatus

        public data object Resyncing : MaintenanceStatus

        public data object RebuildingProjections : MaintenanceStatus

        public data class Completed(val message: String) : MaintenanceStatus

        public data class Failed(val message: String, val cause: Throwable? = null) :
            MaintenanceStatus

        public val isBusy: Boolean
            get() = this is Resyncing || this is RebuildingProjections

        public val statusText: String?
            get() =
                when (this) {
                    is Idle -> null
                    is Resyncing -> "Executing Merkle anti-entropy resync..."
                    is RebuildingProjections ->
                        "Reconstructing SQLite indices from authoritative CRDT snapshots..."
                    is Completed -> message
                    is Failed -> message
                }
    }

    public sealed interface Event : CircuitUiEvent {
        public data class ForceAntiEntropyResync(val rootId: String = "default") : Event

        public data object RebuildDerivedProjections : Event

        public data object CloseDrawer : Event

        public data class SelectPeer(val peerId: ReplicaId?) : Event
    }

    public data class State(
        val isOpen: Boolean = true,
        val syncState: NetworkSyncState = NetworkSyncState(),
        val peerMetrics: Map<ReplicaId, PeerMetricsState> = emptyMap(),
        val channelMetrics: List<ChannelSyncMetricsState> = emptyList(),
        val maintenanceStatus: MaintenanceStatus = MaintenanceStatus.Idle,
        val selectedPeerId: ReplicaId? = null,
        val eventSink: (Event) -> Unit,
    ) : CircuitUiState
}
