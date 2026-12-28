package io.github.ptitjes.lava.ui.workbench.diagnostics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.retained.collectAsRetainedState
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.foundation.toRootId
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.sync.NetworkDiagnosticsService
import io.github.ptitjes.lava.core.sync.NetworkSyncState
import io.github.ptitjes.lava.core.tree.ProjectionService
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlinx.coroutines.launch
import us.tractat.kuilt.crdt.ReplicaId

@AssistedInject
internal class NetworkDiagnosticsPresenter(
    public val diagnosticsService: NetworkDiagnosticsService,
    public val projectionPipeline: ProjectionService? = null,
    @Suppress("UnusedPrivateProperty")
    @Assisted
    private val screen: NetworkDiagnosticsScreen = NetworkDiagnosticsScreen(),
    @Assisted private val navigator: Navigator? = null,
) : Presenter<NetworkDiagnosticsScreen.State> {

    @CircuitInject(NetworkDiagnosticsScreen::class, AppScope::class)
    @AssistedFactory
    internal fun interface Factory {
        fun create(
            screen: NetworkDiagnosticsScreen,
            navigator: Navigator?,
        ): NetworkDiagnosticsPresenter
    }

    @Composable
    override fun present(): NetworkDiagnosticsScreen.State {
        val scope = rememberStableCoroutineScope()
        var isOpen by retain { mutableStateOf(true) }
        var maintenanceStatus by retain {
            mutableStateOf<NetworkDiagnosticsScreen.MaintenanceStatus>(
                NetworkDiagnosticsScreen.MaintenanceStatus.Idle,
            )
        }
        var selectedPeerId by retain { mutableStateOf<ReplicaId?>(null) }

        val syncState by diagnosticsService.syncState.collectAsRetainedState(NetworkSyncState())
        val peerMetrics by diagnosticsService.peerMetrics.collectAsRetainedState(emptyMap())
        val channelMetrics by diagnosticsService.channelMetrics.collectAsRetainedState(emptyList())

        fun runMaintenance(
            inFlightStatus: NetworkDiagnosticsScreen.MaintenanceStatus,
            failurePrefix: String,
            action: suspend () -> String,
        ) {
            scope.launch {
                maintenanceStatus = inFlightStatus
                val result = runSuspendCatching { action() }
                result.fold(
                    onSuccess = { successMessage ->
                        maintenanceStatus =
                            NetworkDiagnosticsScreen.MaintenanceStatus.Completed(successMessage)
                    },
                    onFailure = { e ->
                        maintenanceStatus =
                            NetworkDiagnosticsScreen.MaintenanceStatus.Failed(
                                message = "$failurePrefix: ${e.message}",
                                cause = e,
                            )
                    },
                )
            }
        }

        return NetworkDiagnosticsScreen.State(
            isOpen = isOpen,
            syncState = syncState,
            peerMetrics = peerMetrics,
            channelMetrics = channelMetrics,
            maintenanceStatus = maintenanceStatus,
            selectedPeerId = selectedPeerId,
            eventSink = { event ->
                when (event) {
                    is NetworkDiagnosticsScreen.Event.ForceAntiEntropyResync -> {
                        runMaintenance(
                            inFlightStatus = NetworkDiagnosticsScreen.MaintenanceStatus.Resyncing,
                            failurePrefix = "Resync failed",
                        ) {
                            diagnosticsService.forceResync(event.rootId.toRootId())
                            "Anti-entropy resync completed successfully for ${event.rootId}"
                        }
                    }
                    is NetworkDiagnosticsScreen.Event.RebuildDerivedProjections -> {
                        runMaintenance(
                            inFlightStatus =
                                NetworkDiagnosticsScreen.MaintenanceStatus.RebuildingProjections,
                            failurePrefix = "Projection rebuild failed",
                        ) {
                            projectionPipeline?.rebuildAll()
                            "SQLite derived projections rebuilt successfully from Durable Store"
                        }
                    }
                    is NetworkDiagnosticsScreen.Event.CloseDrawer -> {
                        isOpen = false
                        navigator?.pop()
                    }
                    is NetworkDiagnosticsScreen.Event.SelectPeer -> {
                        selectedPeerId = event.peerId
                    }
                }
            },
        )
    }
}
