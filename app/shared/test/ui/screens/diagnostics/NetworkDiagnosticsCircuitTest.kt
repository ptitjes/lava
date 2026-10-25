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
import io.github.ptitjes.lava.ui.di.JvmAppGraphs
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.screens.diagnostics.NetworkDiagnosticsPresenter
import io.github.ptitjes.lava.ui.screens.diagnostics.NetworkDiagnosticsScreen
import io.github.ptitjes.lava.ui.screens.diagnostics.NetworkDiagnosticsUi
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

val NetworkDiagnosticsCircuitTest by testSuite {
    testSuite("Circuit DI resolution") {
        test("AppGraph.circuit resolves both NetworkDiagnosticsPresenter and NetworkDiagnosticsUi.") {
            val graph = JvmAppGraphs.createInMemory()
            try {
                val circuit = graph.circuit
                assertNotNull(circuit)

                val presenter = circuit.presenter(NetworkDiagnosticsScreen(), FakeNavigator(NetworkDiagnosticsScreen()))
                assertNotNull(presenter, "Circuit must resolve NetworkDiagnosticsPresenter from Metro multibindings")

                val ui = circuit.ui(NetworkDiagnosticsScreen())
                assertNotNull(ui, "Circuit must resolve NetworkDiagnosticsUi from Metro multibindings")
            } finally {
                graph.engine.close()
            }
        }
    }

    testSuite("Presenter state emissions and intents") {
        test("emits initial state and observes sync telemetry changes.") {
            val graph = JvmAppGraphs.createInMemory()
            try {
                val syncRepo = graph.syncRepository
                val presenter = NetworkDiagnosticsPresenter(syncRepo)

                presenter.test {
                    val initial = awaitItem()
                    assertTrue(initial.isOpen)
                    assertFalse(initial.isResyncing)
                    assertFalse(initial.isRebuildingProjections)
                    assertNull(initial.lastActionStatus)
                    assertTrue(initial.peerMetrics.isEmpty())

                    // Close drawer
                    initial.eventSink(NetworkDiagnosticsScreen.Event.CloseDrawer)
                    var closed = awaitItem()
                    while (closed.isOpen) {
                        closed = awaitItem()
                    }
                    assertFalse(closed.isOpen)

                    // Open drawer
                    closed.eventSink(NetworkDiagnosticsScreen.Event.OpenDrawer)
                    var opened = awaitItem()
                    while (!opened.isOpen) {
                        opened = awaitItem()
                    }
                    assertTrue(opened.isOpen)

                    // Update peer telemetry
                    syncRepo.updatePeerMetrics(
                        "peer-1",
                        PeerMetricsState(
                            peerId = "peer-1",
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
                    assertEquals("Alice", current.peerMetrics["peer-1"]?.displayName)

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                graph.engine.close()
            }
        }

        test("dispatches ForceAntiEntropyResync and updates action feedback.") {
            val graph = JvmAppGraphs.createInMemory()
            try {
                val syncRepo = graph.syncRepository
                val presenter = NetworkDiagnosticsPresenter(syncRepo)

                presenter.test(timeout = 15.seconds) {
                    val initial = awaitItem()

                    initial.eventSink(NetworkDiagnosticsScreen.Event.ForceAntiEntropyResync("test-root"))

                    // Transition to resyncing
                    val resyncing = awaitItem()
                    assertTrue(resyncing.isResyncing)
                    assertEquals("Executing Merkle anti-entropy resync...", resyncing.lastActionStatus)

                    // Consume until completed
                    var completed = awaitItem()
                    while (completed.isResyncing) {
                        completed = awaitItem()
                    }
                    assertFalse(completed.isResyncing)
                    assertTrue(completed.lastActionStatus?.contains("completed successfully") == true)
                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                graph.engine.close()
            }
        }

        test("dispatches RebuildDerivedProjections and updates action feedback.") {
            val graph = JvmAppGraphs.createInMemory()
            try {
                val syncRepo = graph.syncRepository
                val presenter = NetworkDiagnosticsPresenter(syncRepo)

                presenter.test(timeout = 15.seconds) {
                    val initial = awaitItem()

                    initial.eventSink(NetworkDiagnosticsScreen.Event.RebuildDerivedProjections)

                    // Transition to rebuilding
                    val rebuilding = awaitItem()
                    assertTrue(rebuilding.isRebuildingProjections)
                    assertEquals("Reconstructing SQLite indices from authoritative CRDT snapshots...", rebuilding.lastActionStatus)

                    // Consume until completed
                    var completed = awaitItem()
                    while (completed.isRebuildingProjections) {
                        completed = awaitItem()
                    }
                    assertFalse(completed.isRebuildingProjections)
                    assertTrue(completed.lastActionStatus?.contains("rebuilt successfully") == true)
                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                graph.engine.close()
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
                    "peer-custom-node" to PeerMetricsState(
                        peerId = "peer-custom-node",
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
    }
}
