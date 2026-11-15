package io.github.ptitjes.lava.diagnostics

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.TestEventSink
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.ChannelSyncMetricsState
import io.github.ptitjes.lava.core.repository.NetworkSyncState
import io.github.ptitjes.lava.core.repository.NetworkTransportMode
import io.github.ptitjes.lava.core.repository.PeerMetricsState
import io.github.ptitjes.lava.core.repository.ProjectionPipeline
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.StoreKey
import io.github.ptitjes.lava.core.sync.NetworkDiagnosticsService
import io.github.ptitjes.lava.ui.di.getPlatformAppGraph
import io.github.ptitjes.lava.ui.screens.diagnostics.NetworkDiagnosticsPresenter
import io.github.ptitjes.lava.ui.screens.diagnostics.NetworkDiagnosticsScreen
import io.github.ptitjes.lava.ui.screens.diagnostics.NetworkDiagnosticsUi
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
            val graph = getPlatformAppGraph()
            try {
                val circuit = graph.circuit
                assertNotNull(circuit)

                val presenter = circuit.presenter(NetworkDiagnosticsScreen(), FakeNavigator(NetworkDiagnosticsScreen()))
                assertNotNull(presenter, "Circuit must resolve NetworkDiagnosticsPresenter from Metro multibindings")

                val ui = circuit.ui(NetworkDiagnosticsScreen())
                assertNotNull(ui, "Circuit must resolve NetworkDiagnosticsUi from Metro multibindings")
            } finally {
                graph.close()
            }
        }
    }

    testSuite("Presenter state emissions and intents") {
        test("emits initial state and observes sync telemetry changes.") {
            val graph = getPlatformAppGraph()
            try {
                val diagnosticsService = graph.networkDiagnosticsService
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
                    diagnosticsService.updatePeerMetrics(
                        ReplicaId("peer-1"),
                        PeerMetricsState(
                            peerId = ReplicaId("peer-1"),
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
                    assertEquals("Alice", current.peerMetrics[ReplicaId("peer-1")]?.displayName)

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                graph.close()
            }
        }

        test("dispatches ForceAntiEntropyResync and transitions through in-flight and completion.") {
            val graph = getPlatformAppGraph()
            try {
                val diagnosticsService = graph.networkDiagnosticsService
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

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                graph.close()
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
            val graph = getPlatformAppGraph()
            try {
                val diagnosticsService = graph.networkDiagnosticsService
                val presenter = NetworkDiagnosticsPresenter(diagnosticsService, graph.projectionPipeline)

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

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                graph.close()
            }
        }

        test("dispatches RebuildDerivedProjections and transitions to failure on error.") {
            val graph = getPlatformAppGraph()
            try {
                val failingStore = object : DurableStore {
                    override suspend fun read(key: StoreKey): ByteArray? = null
                    override suspend fun write(key: StoreKey, bytes: ByteArray) {}
                    override suspend fun delete(key: StoreKey) {}
                    override suspend fun list(prefix: String): List<StoreKey> {
                        throw IllegalStateException("SQLite disk full")
                    }
                }
                val failingPipeline = ProjectionPipeline(
                    store = failingStore,
                    treeStore = graph.treeStore,
                    documentStore = graph.documentStore,
                    peerId = ReplicaId("peer-test"),
                )
                try {
                    val presenter = NetworkDiagnosticsPresenter(
                        diagnosticsService = graph.networkDiagnosticsService,
                        projectionPipeline = failingPipeline,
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
                        cancelAndIgnoreRemainingEvents()
                    }
                } finally {
                    failingPipeline.close()
                }
            } finally {
                graph.close()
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
