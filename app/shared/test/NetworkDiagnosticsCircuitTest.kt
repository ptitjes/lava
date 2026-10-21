package io.github.ptitjes.lava.diagnostics

import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.TestEventSink
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.NetworkTransportMode
import io.github.ptitjes.lava.core.repository.PeerMetricsState
import io.github.ptitjes.lava.di.getPlatformAppGraph
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
                graph.engine.close()
            }
        }
    }

    testSuite("Presenter state emissions and intents") {
        test("emits initial state and observes sync telemetry changes.") {
            val graph = getPlatformAppGraph()
            try {
                val syncRepo = graph.syncRepository
                val presenter = NetworkDiagnosticsPresenter(syncRepo)

                presenter.test {
                    val initial = awaitItem()
                    assertFalse(initial.isOpen)
                    assertFalse(initial.isResyncing)
                    assertFalse(initial.isRebuildingProjections)
                    assertNull(initial.lastActionStatus)
                    assertTrue(initial.peerMetrics.isEmpty())

                    // Open drawer
                    initial.eventSink(NetworkDiagnosticsUiEvent.OpenDrawer)
                    val opened = awaitItem()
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

                    // Close drawer
                    current.eventSink(NetworkDiagnosticsUiEvent.CloseDrawer)
                    var closed = awaitItem()
                    while (closed.isOpen) {
                        closed = awaitItem()
                    }
                    assertFalse(closed.isOpen)
                }
            } finally {
                graph.engine.close()
            }
        }

        test("dispatches ForceAntiEntropyResync and updates action feedback.") {
            val graph = getPlatformAppGraph()
            try {
                val syncRepo = graph.syncRepository
                val presenter = NetworkDiagnosticsPresenter(syncRepo)

                presenter.test {
                    val initial = awaitItem()

                    initial.eventSink(NetworkDiagnosticsUiEvent.ForceAntiEntropyResync("test-root"))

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
                }
            } finally {
                graph.engine.close()
            }
        }

        test("dispatches RebuildDerivedProjections and updates action feedback.") {
            val graph = getPlatformAppGraph()
            try {
                val syncRepo = graph.syncRepository
                val presenter = NetworkDiagnosticsPresenter(syncRepo)

                presenter.test {
                    val initial = awaitItem()

                    initial.eventSink(NetworkDiagnosticsUiEvent.RebuildDerivedProjections)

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
                }
            } finally {
                graph.engine.close()
            }
        }
    }

    testSuite("Stateless UI event sink") {
        test("dispatches drawer toggle and action intents cleanly.") {
            val events = TestEventSink<NetworkDiagnosticsUiEvent>()
            val state = NetworkDiagnosticsUiState(
                isOpen = true,
                eventSink = { events(it) },
            )

            state.eventSink(NetworkDiagnosticsUiEvent.ForceAntiEntropyResync("root-x"))
            state.eventSink(NetworkDiagnosticsUiEvent.RebuildDerivedProjections)
            state.eventSink(NetworkDiagnosticsUiEvent.CloseDrawer)

            events.assertEvents(
                NetworkDiagnosticsUiEvent.ForceAntiEntropyResync("root-x"),
                NetworkDiagnosticsUiEvent.RebuildDerivedProjections,
                NetworkDiagnosticsUiEvent.CloseDrawer,
            )
        }
    }
}
