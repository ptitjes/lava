package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.circuit.NetworkDiagnosticsPresenter
import io.github.ptitjes.lava.core.circuit.NetworkDiagnosticsScreen
import io.github.ptitjes.lava.core.circuit.NetworkDiagnosticsUiEvent
import io.github.ptitjes.lava.core.circuit.WorkbenchPresenter
import io.github.ptitjes.lava.core.circuit.WorkbenchScreen
import io.github.ptitjes.lava.core.circuit.WorkbenchUiEvent
import io.github.ptitjes.lava.core.repository.ChannelSyncMetricsState
import io.github.ptitjes.lava.core.repository.NetworkSyncState
import io.github.ptitjes.lava.core.repository.NetworkTransportMode
import io.github.ptitjes.lava.core.repository.PeerMetricsState
import io.github.ptitjes.lava.core.repository.SyncRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import us.tractat.kuilt.session.Room
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class FakeSyncRepository : SyncRepository {
    private val _syncState = MutableStateFlow(
        NetworkSyncState(
            isConnected = true,
            connectedPeerCount = 2,
            activeRooms = listOf("room-1"),
            transportMode = NetworkTransportMode.DirectP2P,
            pendingSyncOperations = 0,
        )
    )
    override val syncState: StateFlow<NetworkSyncState> = _syncState.asStateFlow()

    private val _peerMetrics = MutableStateFlow<Map<String, PeerMetricsState>>(emptyMap())
    override val peerMetrics: StateFlow<Map<String, PeerMetricsState>> = _peerMetrics.asStateFlow()

    var forceResyncCalledCount: Int = 0
    var rebuildProjectionsCalledCount: Int = 0
    var lastResyncedRootId: String? = null

    override suspend fun connectRoom(roomId: String, room: Room) {}
    override suspend fun disconnectRoom(roomId: String) {}
    override suspend fun connectSharedRootRoom(rootId: String, room: Room) {}
    override suspend fun disconnectSharedRootRoom(rootId: String) {}

    override suspend fun forceResync(rootId: String) {
        forceResyncCalledCount++
        lastResyncedRootId = rootId
        _syncState.value = _syncState.value.copy(
            lastResyncTimestamp = 123456789L,
        )
    }

    override suspend fun rebuildProjections() {
        rebuildProjectionsCalledCount++
        _syncState.value = _syncState.value.copy(
            lastProjectionRebuildTimestamp = 987654321L,
        )
    }

    override suspend fun updatePeerMetrics(peerId: String, metrics: PeerMetricsState) {
        val map = _peerMetrics.value.toMutableMap()
        map[peerId] = metrics
        _peerMetrics.value = map
    }

    override suspend fun updateChannelMetrics(channelMetrics: List<ChannelSyncMetricsState>) {
        _syncState.value = _syncState.value.copy(channelMetrics = channelMetrics)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
val NetworkDiagnosticsAndSelfHealingTest by testSuite {

    testSuite("Network Diagnostics Presenter & Live Telemetry") {
        test("presents live peer mesh topology with transport modes and round-trip ping latencies") {
            runTest {
                val repository = FakeSyncRepository()
                val presenter = NetworkDiagnosticsPresenter(
                    repository = repository,
                    screen = NetworkDiagnosticsScreen,
                    dispatcher = Dispatchers.Unconfined,
                )

                val stateFlow = presenter.present(backgroundScope)
                advanceUntilIdle()

                // Update peer metrics
                val peer1 = PeerMetricsState(
                    peerId = "peer-alice",
                    displayName = "Alice MacBook",
                    rttMillis = 28L,
                    packetLossRate = 0.0,
                    isConnected = true,
                    transportMode = NetworkTransportMode.DirectP2P,
                    activeChannels = listOf("lava:root:main:tree", "lava:doc:doc-1:content"),
                )
                val peer2 = PeerMetricsState(
                    peerId = "peer-bob",
                    displayName = "Bob Phone",
                    rttMillis = 95L,
                    packetLossRate = 0.02,
                    isConnected = true,
                    transportMode = NetworkTransportMode.Relay,
                    activeChannels = listOf("lava:root:main:tree"),
                )

                repository.updatePeerMetrics("peer-alice", peer1)
                repository.updatePeerMetrics("peer-bob", peer2)
                advanceUntilIdle()

                val state = stateFlow.value
                assertEquals(2, state.peerMetrics.size)
                assertEquals(NetworkTransportMode.DirectP2P, state.peerMetrics["peer-alice"]?.transportMode)
                assertEquals(28L, state.peerMetrics["peer-alice"]?.rttMillis)
                assertEquals(0.0, state.peerMetrics["peer-alice"]?.packetLossRate)

                assertEquals(NetworkTransportMode.Relay, state.peerMetrics["peer-bob"]?.transportMode)
                assertEquals(95L, state.peerMetrics["peer-bob"]?.rttMillis)
                assertEquals(0.02, state.peerMetrics["peer-bob"]?.packetLossRate)
            }
        }

        test("presents per-channel replication metrics across tree, document, and presence channels") {
            runTest {
                val repository = FakeSyncRepository()
                val channels = listOf(
                    ChannelSyncMetricsState(
                        channelId = "lava:root:main:tree",
                        channelType = "Tree Content",
                        messagesSent = 150L,
                        messagesReceived = 200L,
                        pendingOps = 0,
                        syncStatus = "Synced",
                    ),
                    ChannelSyncMetricsState(
                        channelId = "lava:doc:doc-1:content",
                        channelType = "Document Content",
                        messagesSent = 80L,
                        messagesReceived = 110L,
                        pendingOps = 2,
                        syncStatus = "Syncing",
                    ),
                    ChannelSyncMetricsState(
                        channelId = "lava:doc:doc-1:presence",
                        channelType = "Ephemeral Presence",
                        messagesSent = 500L,
                        messagesReceived = 700L,
                        pendingOps = 0,
                        syncStatus = "Active",
                    ),
                )

                repository.updateChannelMetrics(channels)

                val presenter = NetworkDiagnosticsPresenter(
                    repository = repository,
                    screen = NetworkDiagnosticsScreen,
                    dispatcher = Dispatchers.Unconfined,
                )

                val stateFlow = presenter.present(backgroundScope)
                advanceUntilIdle()

                val state = stateFlow.value
                assertEquals(3, state.syncState.channelMetrics.size)
                assertEquals("Tree Content", state.syncState.channelMetrics[0].channelType)
                assertEquals("Synced", state.syncState.channelMetrics[0].syncStatus)
                assertEquals(2, state.syncState.channelMetrics[1].pendingOps)
                assertEquals("Syncing", state.syncState.channelMetrics[1].syncStatus)
            }
        }

        test("triggers non-destructive Force Anti-Entropy Resync to reconcile Merkle trees") {
            runTest {
                val repository = FakeSyncRepository()
                val presenter = NetworkDiagnosticsPresenter(
                    repository = repository,
                    screen = NetworkDiagnosticsScreen,
                    dispatcher = Dispatchers.Unconfined,
                )

                val stateFlow = presenter.present(backgroundScope)
                advanceUntilIdle()

                stateFlow.value.eventSink(NetworkDiagnosticsUiEvent.ForceResync("vault-root"))
                advanceUntilIdle()

                assertEquals(1, repository.forceResyncCalledCount)
                assertEquals("vault-root", repository.lastResyncedRootId)
                assertTrue(stateFlow.value.lastActionStatus?.contains("completed successfully") == true)
            }
        }

        test("triggers one-click Rebuild Derived Projections to reconstruct SQLite indices") {
            runTest {
                val repository = FakeSyncRepository()
                val presenter = NetworkDiagnosticsPresenter(
                    repository = repository,
                    screen = NetworkDiagnosticsScreen,
                    dispatcher = Dispatchers.Unconfined,
                )

                val stateFlow = presenter.present(backgroundScope)
                advanceUntilIdle()

                stateFlow.value.eventSink(NetworkDiagnosticsUiEvent.RebuildProjections)
                advanceUntilIdle()

                assertEquals(1, repository.rebuildProjectionsCalledCount)
                assertTrue(stateFlow.value.lastActionStatus?.contains("rebuilt successfully") == true)
            }
        }
    }

    testSuite("WorkbenchPresenter Diagnostics Drawer Integration") {
        test("toggles diagnostics drawer state and handles resync and projection rebuild events") {
            runTest {
                val repository = FakeSyncRepository()
                val presenter = WorkbenchPresenter(
                    initialScreen = WorkbenchScreen(initialRootId = "my-root", initialDocId = "doc.md"),
                    syncRepository = repository,
                    dispatcher = Dispatchers.Unconfined,
                )

                val stateFlow = presenter.present(backgroundScope)
                advanceUntilIdle()

                assertFalse(stateFlow.value.isDiagnosticsDrawerOpen)

                // Toggle drawer open
                stateFlow.value.eventSink(WorkbenchUiEvent.ToggleDiagnosticsDrawer)
                advanceUntilIdle()
                assertTrue(stateFlow.value.isDiagnosticsDrawerOpen)

                // Force Anti-Entropy Resync from workbench
                stateFlow.value.eventSink(WorkbenchUiEvent.ForceAntiEntropyResync)
                advanceUntilIdle()
                assertEquals(1, repository.forceResyncCalledCount)
                assertEquals("my-root", repository.lastResyncedRootId)

                // Rebuild Projections from workbench
                stateFlow.value.eventSink(WorkbenchUiEvent.RebuildDerivedProjections)
                advanceUntilIdle()
                assertEquals(1, repository.rebuildProjectionsCalledCount)

                // Toggle drawer closed
                stateFlow.value.eventSink(WorkbenchUiEvent.SetDiagnosticsDrawerOpen(false))
                advanceUntilIdle()
                assertFalse(stateFlow.value.isDiagnosticsDrawerOpen)
            }
        }
    }
}
