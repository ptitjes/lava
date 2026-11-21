package io.github.ptitjes.lava.diagnostics

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.TestEventSink
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import dev.mokkery.answering.returns
import dev.mokkery.answering.throws
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verifySuspend
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.di.CoreGraph
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.repository.ChannelSyncMetricsState
import io.github.ptitjes.lava.core.repository.NetworkSyncState
import io.github.ptitjes.lava.core.repository.NetworkTransportMode
import io.github.ptitjes.lava.core.repository.PeerMetricsState
import io.github.ptitjes.lava.core.repository.ProjectionService
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.sync.NetworkDiagnosticsService
import io.github.ptitjes.lava.ui.di.AppGraph
import io.github.ptitjes.lava.ui.workbench.InMemoryWorkbenchGeometryStorage
import io.github.ptitjes.lava.ui.screens.diagnostics.NetworkDiagnosticsPresenter
import io.github.ptitjes.lava.ui.screens.diagnostics.NetworkDiagnosticsScreen
import io.github.ptitjes.lava.ui.screens.diagnostics.NetworkDiagnosticsUi
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.session.Room
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

val NetworkDiagnosticsCircuitTest by testSuite {
    testSuite("Circuit DI resolution") {
        test("AppGraph.circuit resolves both NetworkDiagnosticsPresenter and NetworkDiagnosticsUi.") {
            val coreGraph = createGraphFactory<CoreGraph.Factory>().create(
                store = InMemoryDurableStore(),
                projectionDriver = null,
                peerId = "peer-test-1",
                loom = InMemoryMeshLoom(selfPeerId = PeerId("peer-test-1")),
                dispatcher = Dispatchers.Default,
            )
            val appGraph =
                createGraphFactory<AppGraph.Factory>()
                    .create(
                        coreGraph = coreGraph,
                        workbenchGeometryStorage = InMemoryWorkbenchGeometryStorage(),
                    )
            coreGraph.start()
            try {
                val circuit = appGraph.circuit
                assertNotNull(circuit)

                val presenter = circuit.presenter(NetworkDiagnosticsScreen(), FakeNavigator(NetworkDiagnosticsScreen()))
                assertNotNull(presenter, "Circuit must resolve NetworkDiagnosticsPresenter from Metro multibindings")

                val ui = circuit.ui(NetworkDiagnosticsScreen())
                assertNotNull(ui, "Circuit must resolve NetworkDiagnosticsUi from Metro multibindings")
            } finally {
                appGraph.close()
                coreGraph.close()
            }
        }
    }

    testSuite("Presenter state emissions and intents") {
        test("emits initial state and observes sync telemetry changes.") {
            val syncStateFlow = MutableStateFlow(NetworkSyncState())
            val peerMetricsFlow = MutableStateFlow<Map<ReplicaId, PeerMetricsState>>(emptyMap())
            val diagnosticsService = mock<NetworkDiagnosticsService> {
                every { syncState } returns syncStateFlow
                every { peerMetrics } returns peerMetricsFlow
            }
            val presenter = NetworkDiagnosticsPresenter(diagnosticsService)

            presenter.test {
                val initial = awaitItem()
                assertTrue(initial.isOpen)
                assertEquals(NetworkDiagnosticsScreen.MaintenanceStatus.Idle, initial.maintenanceStatus)
                assertTrue(initial.peerMetrics.isEmpty())

                // Close drawer
                initial.eventSink(NetworkDiagnosticsScreen.Event.CloseDrawer)
                var closed = awaitItem()
                while (closed.isOpen) {
                    closed = awaitItem()
                }
                assertFalse(closed.isOpen)

                // Update peer telemetry
                val peerId = ReplicaId("peer-1")
                peerMetricsFlow.value = mapOf(
                    peerId to PeerMetricsState(
                        peerId = peerId,
                        displayName = "Alice",
                        rttMillis = 45L,
                        transportMode = NetworkTransportMode.DirectP2P,
                    ),
                )
                // Consume updates until peer is populated
                var current = awaitItem()
                while (current.peerMetrics.isEmpty()) {
                    current = awaitItem()
                }
                assertEquals(1, current.peerMetrics.size)
                assertEquals("Alice", current.peerMetrics[peerId]?.displayName)

                cancelAndIgnoreRemainingEvents()
            }
        }

        test("dispatches ForceAntiEntropyResync and transitions through in-flight and completion.") {
            val diagnosticsService = mock<NetworkDiagnosticsService> {
                every { syncState } returns MutableStateFlow(NetworkSyncState())
                every { peerMetrics } returns MutableStateFlow(emptyMap())
                everySuspend { forceResync(any()) } returns Unit
            }
            val presenter = NetworkDiagnosticsPresenter(diagnosticsService)

            presenter.test(timeout = 15.seconds) {
                val initial = awaitItem()
                assertEquals(NetworkDiagnosticsScreen.MaintenanceStatus.Idle, initial.maintenanceStatus)

                initial.eventSink(NetworkDiagnosticsScreen.Event.ForceAntiEntropyResync("test-root"))

                // In-flight transition
                var state = awaitItem()
                while (state.maintenanceStatus == NetworkDiagnosticsScreen.MaintenanceStatus.Idle) {
                    state = awaitItem()
                }
                assertTrue(
                    state.maintenanceStatus == NetworkDiagnosticsScreen.MaintenanceStatus.Resyncing ||
                        state.maintenanceStatus is NetworkDiagnosticsScreen.MaintenanceStatus.Completed,
                )

                // Completion transition
                while (state.maintenanceStatus !is NetworkDiagnosticsScreen.MaintenanceStatus.Completed) {
                    state = awaitItem()
                }
                val completed = state.maintenanceStatus
                assertTrue(completed.message.contains("completed successfully"))
                assertTrue(completed.message.contains("test-root"))
                verifySuspend { diagnosticsService.forceResync(RootId("test-root")) }

                cancelAndIgnoreRemainingEvents()
            }
        }

        test("dispatches ForceAntiEntropyResync and transitions to failure on error.") {
            val failingRepo = object : NetworkDiagnosticsService {
                override val syncState: StateFlow<NetworkSyncState> = MutableStateFlow(NetworkSyncState())
                override val peerMetrics: StateFlow<Map<ReplicaId, PeerMetricsState>> = MutableStateFlow(emptyMap())
                override suspend fun forceResync(rootId: RootId?): Unit = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    throw IllegalStateException("Merkle sync negotiation timeout")
                }
                override suspend fun triggerAntiEntropyResync(rootId: RootId) {}
                override suspend fun updatePeerMetrics(peerId: ReplicaId, metrics: PeerMetricsState) {}
                override suspend fun removePeerMetrics(peerId: ReplicaId) {}
                override suspend fun updateChannelMetrics(channelMetrics: List<ChannelSyncMetricsState>) {}
            }
            val presenter = NetworkDiagnosticsPresenter(failingRepo)

            presenter.test(timeout = 10.seconds) {
                val initial = awaitItem()
                initial.eventSink(NetworkDiagnosticsScreen.Event.ForceAntiEntropyResync("root-err"))

                // In-flight
                var state = awaitItem()
                while (state.maintenanceStatus == NetworkDiagnosticsScreen.MaintenanceStatus.Idle) {
                    state = awaitItem()
                }
                assertTrue(
                    state.maintenanceStatus == NetworkDiagnosticsScreen.MaintenanceStatus.Resyncing ||
                        state.maintenanceStatus is NetworkDiagnosticsScreen.MaintenanceStatus.Failed,
                )

                // Failure
                while (state.maintenanceStatus !is NetworkDiagnosticsScreen.MaintenanceStatus.Failed) {
                    state = awaitItem()
                }
                val failed = state.maintenanceStatus
                assertTrue(failed.message.contains("Resync failed: Merkle sync negotiation timeout"))
                cancelAndIgnoreRemainingEvents()
            }
        }

        test("dispatches RebuildDerivedProjections and transitions through in-flight and completion.") {
            val diagnosticsService = mock<NetworkDiagnosticsService> {
                every { syncState } returns MutableStateFlow(NetworkSyncState())
                every { peerMetrics } returns MutableStateFlow(emptyMap())
            }
            val projectionService = mock<ProjectionService> {
                everySuspend { rebuildAll() } returns Unit
            }
            val presenter = NetworkDiagnosticsPresenter(diagnosticsService, projectionService)

            presenter.test(timeout = 15.seconds) {
                val initial = awaitItem()
                assertEquals(NetworkDiagnosticsScreen.MaintenanceStatus.Idle, initial.maintenanceStatus)

                initial.eventSink(NetworkDiagnosticsScreen.Event.RebuildDerivedProjections)

                // In-flight transition
                var state = awaitItem()
                while (state.maintenanceStatus == NetworkDiagnosticsScreen.MaintenanceStatus.Idle) {
                    state = awaitItem()
                }
                assertTrue(
                    state.maintenanceStatus == NetworkDiagnosticsScreen.MaintenanceStatus.RebuildingProjections ||
                        state.maintenanceStatus is NetworkDiagnosticsScreen.MaintenanceStatus.Completed,
                )

                // Completion transition
                while (state.maintenanceStatus !is NetworkDiagnosticsScreen.MaintenanceStatus.Completed) {
                    state = awaitItem()
                }
                val completed = state.maintenanceStatus
                assertTrue(completed.message.contains("rebuilt successfully"))
                verifySuspend { projectionService.rebuildAll() }

                cancelAndIgnoreRemainingEvents()
            }
        }

        test("dispatches RebuildDerivedProjections and transitions to failure on error.") {
            val diagnosticsService = mock<NetworkDiagnosticsService> {
                every { syncState } returns MutableStateFlow(NetworkSyncState())
                every { peerMetrics } returns MutableStateFlow(emptyMap())
            }
            val projectionService = mock<ProjectionService> {
                everySuspend { rebuildAll() } throws IllegalStateException("SQLite disk full")
            }
            val presenter = NetworkDiagnosticsPresenter(
                diagnosticsService = diagnosticsService,
                projectionPipeline = projectionService,
            )

            presenter.test(timeout = 10.seconds) {
                val initial = awaitItem()
                initial.eventSink(NetworkDiagnosticsScreen.Event.RebuildDerivedProjections)

                // In-flight
                var state = awaitItem()
                while (state.maintenanceStatus == NetworkDiagnosticsScreen.MaintenanceStatus.Idle) {
                    state = awaitItem()
                }
                assertTrue(
                    state.maintenanceStatus == NetworkDiagnosticsScreen.MaintenanceStatus.RebuildingProjections ||
                        state.maintenanceStatus is NetworkDiagnosticsScreen.MaintenanceStatus.Failed,
                )

                // Failure
                while (state.maintenanceStatus !is NetworkDiagnosticsScreen.MaintenanceStatus.Failed) {
                    state = awaitItem()
                }
                val failed = state.maintenanceStatus
                assertTrue(failed.message.contains("Projection rebuild failed: SQLite disk full"))
                verifySuspend { projectionService.rebuildAll() }
                cancelAndIgnoreRemainingEvents()
            }
        }

        test("propagates CancellationException from forceResync without recording a Resync failed status.") {
            val cancellingRepo = object : NetworkDiagnosticsService {
                override val syncState: StateFlow<NetworkSyncState> = MutableStateFlow(NetworkSyncState())
                override val peerMetrics: StateFlow<Map<ReplicaId, PeerMetricsState>> = MutableStateFlow(emptyMap())
                override suspend fun forceResync(rootId: RootId?) {
                    throw CancellationException("Simulated UI scope cancellation")
                }
                override suspend fun triggerAntiEntropyResync(rootId: RootId) {
                    throw CancellationException("Simulated UI scope cancellation")
                }
                override suspend fun updatePeerMetrics(peerId: ReplicaId, metrics: PeerMetricsState) {}
                override suspend fun removePeerMetrics(peerId: ReplicaId) {}
                override suspend fun updateChannelMetrics(channelMetrics: List<ChannelSyncMetricsState>) {}
            }
            val presenter = NetworkDiagnosticsPresenter(cancellingRepo)

            presenter.test(timeout = 10.seconds) {
                val initial = awaitItem()
                assertEquals(NetworkDiagnosticsScreen.MaintenanceStatus.Idle, initial.maintenanceStatus)

                initial.eventSink(NetworkDiagnosticsScreen.Event.ForceAntiEntropyResync("root-cancel"))

                val state = awaitItem()
                assertFalse(
                    state.maintenanceStatus is NetworkDiagnosticsScreen.MaintenanceStatus.Failed,
                    "CancellationException must be rethrown and not caught as an error message",
                )
                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    testSuite("Stateless UI event sink") {
        test("dispatches close drawer intent when close button is clicked in UI.") {
            val events = TestEventSink<NetworkDiagnosticsScreen.Event>()
            val state = NetworkDiagnosticsScreen.State(
                isOpen = true,
                eventSink = events::invoke,
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        NetworkDiagnosticsUi(state = state)
                    }
                }

                onNodeWithText("✕").performClick()
                events.assertEvent(NetworkDiagnosticsScreen.Event.CloseDrawer)
            }
        }

        test("dispatches ForceAntiEntropyResync intent when force resync button is clicked in UI.") {
            val events = TestEventSink<NetworkDiagnosticsScreen.Event>()
            val state = NetworkDiagnosticsScreen.State(
                isOpen = true,
                eventSink = events::invoke,
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        NetworkDiagnosticsUi(state = state)
                    }
                }

                onNodeWithText("🔄 Force Anti-Entropy Resync").performClick()
                events.assertEvent(NetworkDiagnosticsScreen.Event.ForceAntiEntropyResync())
            }
        }

        test("dispatches RebuildDerivedProjections intent when rebuild projections button is clicked in UI.") {
            val events = TestEventSink<NetworkDiagnosticsScreen.Event>()
            val state = NetworkDiagnosticsScreen.State(
                isOpen = true,
                eventSink = events::invoke,
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        NetworkDiagnosticsUi(state = state)
                    }
                }

                onNodeWithText("Rebuild Derived Projections").performClick()
                events.assertEvent(NetworkDiagnosticsScreen.Event.RebuildDerivedProjections)
            }
        }

        test("renders empty state messages when peer and channel metrics are empty.") {
            val state = NetworkDiagnosticsScreen.State(
                isOpen = true,
                peerMetrics = emptyMap(),
                syncState = NetworkSyncState(channelMetrics = emptyList()),
                eventSink = {},
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        NetworkDiagnosticsUi(state = state)
                    }
                }

                onNodeWithText("Active Peer Mesh Topology (0 Peers)").assertExists()
                onNodeWithText("No active peers connected in mesh.").assertExists()
                onNodeWithText("Active Replication Channels (0)").assertExists()
                onNodeWithText("No active replication channels.").assertExists()
            }
        }

        test("renders live peer and channel metrics without fake fallback data.") {
            val state = NetworkDiagnosticsScreen.State(
                isOpen = true,
                peerMetrics = mapOf(
                    ReplicaId("peer-custom-node") to PeerMetricsState(
                        peerId = ReplicaId("peer-custom-node"),
                        displayName = "Node-X (Direct)",
                        rttMillis = 15L,
                        packetLossRate = 0.0,
                        isConnected = true,
                        transportMode = NetworkTransportMode.DirectP2P,
                        activeChannels = listOf("lava:root:team:tree"),
                    ),
                ),
                syncState = NetworkSyncState(
                    channelMetrics = listOf(
                        ChannelSyncMetricsState(
                            channelId = "lava:root:team:tree",
                            channelType = "Team Document Tree",
                            messagesSent = 10L,
                            messagesReceived = 8L,
                            pendingOps = 1,
                            syncStatus = "Syncing",
                        ),
                    ),
                ),
                eventSink = {},
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        NetworkDiagnosticsUi(state = state)
                    }
                }

                onNodeWithText("Active Peer Mesh Topology (1 Peers)").assertExists()
                onNodeWithText("Node-X (Direct)").assertExists()
                onNodeWithText("Active Replication Channels (1)").assertExists()
                onNodeWithText("Team Document Tree").assertExists()
            }
        }

        test("renders in-flight progress indicator when resyncing is active.") {
            val state = NetworkDiagnosticsScreen.State(
                isOpen = true,
                maintenanceStatus = NetworkDiagnosticsScreen.MaintenanceStatus.Resyncing,
                eventSink = {},
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        NetworkDiagnosticsUi(state = state)
                    }
                }

                onNodeWithText("Resyncing Merkle Trees...").assertExists()
                onNodeWithText("Executing Merkle anti-entropy resync...").assertExists()
            }
        }

        test("renders in-flight progress indicator when rebuilding projections is active.") {
            val state = NetworkDiagnosticsScreen.State(
                isOpen = true,
                maintenanceStatus = NetworkDiagnosticsScreen.MaintenanceStatus.RebuildingProjections,
                eventSink = {},
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        NetworkDiagnosticsUi(state = state)
                    }
                }

                onNodeWithText("Rebuilding SQLite...").assertExists()
                onNodeWithText("Reconstructing SQLite indices from authoritative CRDT snapshots...").assertExists()
            }
        }

        test("renders completed status banner message.") {
            val state = NetworkDiagnosticsScreen.State(
                isOpen = true,
                maintenanceStatus = NetworkDiagnosticsScreen.MaintenanceStatus.Completed("Anti-entropy resync completed successfully for default"),
                eventSink = {},
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        NetworkDiagnosticsUi(state = state)
                    }
                }

                onNodeWithText("Anti-entropy resync completed successfully for default").assertExists()
            }
        }

        test("renders failed status banner message.") {
            val state = NetworkDiagnosticsScreen.State(
                isOpen = true,
                maintenanceStatus = NetworkDiagnosticsScreen.MaintenanceStatus.Failed("Resync failed: peer unreachable"),
                eventSink = {},
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        NetworkDiagnosticsUi(state = state)
                    }
                }

                onNodeWithText("Resync failed: peer unreachable").assertExists()
            }
        }
    }
}
