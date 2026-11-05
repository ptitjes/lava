package io.github.ptitjes.lava.ui.screens.diagnostics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.retained.collectAsRetainedState
import com.slack.circuit.runtime.CircuitContext
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.runtime.screen.Screen
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.repository.NetworkSyncState
import io.github.ptitjes.lava.core.repository.ProjectionPipeline
import io.github.ptitjes.lava.core.repository.SyncRepository
import io.github.ptitjes.lava.core.sync.NetworkDiagnosticsService
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@CircuitInject(NetworkDiagnosticsScreen::class, AppScope::class)
@Inject
public class NetworkDiagnosticsPresenter(
    public val diagnosticsService: NetworkDiagnosticsService,
    public val projectionPipeline: ProjectionPipeline? = null,
    private val navigator: Navigator? = null,
) : Presenter<NetworkDiagnosticsScreen.State> {

    public constructor(
        repository: SyncRepository,
        navigator: Navigator? = null,
    ) : this(
        diagnosticsService = object : NetworkDiagnosticsService {
            override val syncState = repository.syncState
            override val peerMetrics = repository.peerMetrics
            override suspend fun forceResync(rootId: String?) = repository.forceResync(rootId ?: "")
            override suspend fun triggerAntiEntropyResync(rootId: String) = repository.forceResync(rootId)
            override suspend fun updatePeerMetrics(peerId: String, metrics: io.github.ptitjes.lava.core.repository.PeerMetricsState) = repository.updatePeerMetrics(peerId, metrics)
            override suspend fun removePeerMetrics(peerId: String) {}
            override suspend fun updateChannelMetrics(channelMetrics: List<io.github.ptitjes.lava.core.repository.ChannelSyncMetricsState>) = repository.updateChannelMetrics(channelMetrics)
        },
        projectionPipeline = null,
        navigator = navigator,
    )

    public val repository: SyncRepository? get() = null

    @ContributesIntoSet(AppScope::class)
    @Inject
    public class Factory(
        private val diagnosticsService: NetworkDiagnosticsService,
        private val projectionPipeline: ProjectionPipeline? = null,
    ) : Presenter.Factory {
        public constructor(repository: SyncRepository) : this(
            diagnosticsService = object : NetworkDiagnosticsService {
                override val syncState = repository.syncState
                override val peerMetrics = repository.peerMetrics
                override suspend fun forceResync(rootId: String?) = repository.forceResync(rootId ?: "")
                override suspend fun triggerAntiEntropyResync(rootId: String) = repository.forceResync(rootId)
                override suspend fun updatePeerMetrics(peerId: String, metrics: io.github.ptitjes.lava.core.repository.PeerMetricsState) = repository.updatePeerMetrics(peerId, metrics)
                override suspend fun removePeerMetrics(peerId: String) {}
                override suspend fun updateChannelMetrics(channelMetrics: List<io.github.ptitjes.lava.core.repository.ChannelSyncMetricsState>) = repository.updateChannelMetrics(channelMetrics)
            },
            projectionPipeline = null,
        )

        override fun create(
            screen: Screen,
            navigator: Navigator,
            context: CircuitContext,
        ): Presenter<*>? = when (screen) {
            is NetworkDiagnosticsScreen -> NetworkDiagnosticsPresenter(diagnosticsService, projectionPipeline, navigator)
            else -> null
        }
    }

    @Composable
    override fun present(): NetworkDiagnosticsScreen.State {
        val scope = rememberStableCoroutineScope()
        var isOpen by retain { mutableStateOf(true) }
        var isResyncing by retain { mutableStateOf(false) }
        var isRebuildingProjections by retain { mutableStateOf(false) }
        var lastActionStatus by retain { mutableStateOf<String?>(null) }
        var selectedPeerId by retain { mutableStateOf<String?>(null) }

        val syncState by diagnosticsService.syncState.collectAsRetainedState(NetworkSyncState())
        val peerMetrics by diagnosticsService.peerMetrics.collectAsRetainedState(emptyMap())

        return NetworkDiagnosticsScreen.State(
            isOpen = isOpen,
            syncState = syncState,
            peerMetrics = peerMetrics,
            isResyncing = isResyncing,
            isRebuildingProjections = isRebuildingProjections,
            lastActionStatus = lastActionStatus,
            selectedPeerId = selectedPeerId,
            eventSink = { event ->
                when (event) {
                    is NetworkDiagnosticsScreen.Event.ForceAntiEntropyResync -> {
                        scope.launch {
                            isResyncing = true
                            lastActionStatus = "Executing Merkle anti-entropy resync..."
                            try {
                                diagnosticsService.forceResync(event.rootId)
                                lastActionStatus = "Anti-entropy resync completed successfully for ${event.rootId}"
                            } catch (c: CancellationException) {
                                throw c
                            } catch (e: Exception) {
                                lastActionStatus = "Resync failed: ${e.message}"
                            } finally {
                                isResyncing = false
                            }
                        }
                    }
                    is NetworkDiagnosticsScreen.Event.ForceResync -> {
                        scope.launch {
                            isResyncing = true
                            lastActionStatus = "Executing Merkle anti-entropy resync..."
                            try {
                                diagnosticsService.forceResync(event.rootId)
                                lastActionStatus = "Anti-entropy resync completed successfully for ${event.rootId}"
                            } catch (c: CancellationException) {
                                throw c
                            } catch (e: Exception) {
                                lastActionStatus = "Resync failed: ${e.message}"
                            } finally {
                                isResyncing = false
                            }
                        }
                    }
                    is NetworkDiagnosticsScreen.Event.RebuildDerivedProjections -> {
                        scope.launch {
                            isRebuildingProjections = true
                            lastActionStatus = "Reconstructing SQLite indices from authoritative CRDT snapshots..."
                            try {
                                projectionPipeline?.rebuildAll()
                                lastActionStatus = "SQLite derived projections rebuilt successfully from Durable Store"
                            } catch (c: CancellationException) {
                                throw c
                            } catch (e: Exception) {
                                lastActionStatus = "Projection rebuild failed: ${e.message}"
                            } finally {
                                isRebuildingProjections = false
                            }
                        }
                    }
                    is NetworkDiagnosticsScreen.Event.RebuildProjections -> {
                        scope.launch {
                            isRebuildingProjections = true
                            lastActionStatus = "Reconstructing SQLite indices from authoritative CRDT snapshots..."
                            try {
                                projectionPipeline?.rebuildAll()
                                lastActionStatus = "SQLite derived projections rebuilt successfully from Durable Store"
                            } catch (c: CancellationException) {
                                throw c
                            } catch (e: Exception) {
                                lastActionStatus = "Projection rebuild failed: ${e.message}"
                            } finally {
                                isRebuildingProjections = false
                            }
                        }
                    }
                    is NetworkDiagnosticsScreen.Event.ToggleDrawer -> {
                        isOpen = !isOpen
                        if (!isOpen) {
                            navigator?.pop()
                        }
                    }
                    is NetworkDiagnosticsScreen.Event.CloseDrawer -> {
                        isOpen = false
                        navigator?.pop()
                    }
                    is NetworkDiagnosticsScreen.Event.OpenDrawer -> {
                        isOpen = true
                    }
                    is NetworkDiagnosticsScreen.Event.SelectPeer -> {
                        selectedPeerId = event.peerId
                    }
                    is NetworkDiagnosticsScreen.Event.SetTransportMode -> {
                        // Handled by network layers
                    }
                }
            },
        )
    }
}
