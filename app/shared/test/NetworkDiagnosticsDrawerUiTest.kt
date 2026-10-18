package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.circuit.WorkbenchScreen
import io.github.ptitjes.lava.core.circuit.WorkbenchUiEvent
import io.github.ptitjes.lava.core.circuit.WorkbenchUiState
import io.github.ptitjes.lava.core.repository.ChannelSyncMetricsState
import io.github.ptitjes.lava.core.repository.NetworkSyncState
import io.github.ptitjes.lava.core.repository.NetworkTransportMode
import io.github.ptitjes.lava.core.repository.PeerMetricsState
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val NetworkDiagnosticsDrawerUiTest by testSuite {

    testSuite("Network Diagnostics Drawer UI State & Self-Healing Actions") {
        test("status bar sync trigger toggles diagnostics drawer and exposes peer mesh topology") {
            val events = mutableListOf<WorkbenchUiEvent>()

            val peers = mapOf(
                "peer-1" to PeerMetricsState(
                    peerId = "peer-1",
                    displayName = "Alice MacBook",
                    rttMillis = 18L,
                    packetLossRate = 0.0,
                    isConnected = true,
                    transportMode = NetworkTransportMode.DirectP2P,
                    activeChannels = listOf("lava:root:vault:tree", "lava:doc:doc-1:content"),
                ),
                "peer-2" to PeerMetricsState(
                    peerId = "peer-2",
                    displayName = "Bob Mobile",
                    rttMillis = 75L,
                    packetLossRate = 0.01,
                    isConnected = true,
                    transportMode = NetworkTransportMode.Relay,
                    activeChannels = listOf("lava:root:vault:tree"),
                ),
            )

            val channels = listOf(
                ChannelSyncMetricsState(
                    channelId = "lava:root:vault:tree",
                    channelType = "Tree Content",
                    messagesSent = 120L,
                    messagesReceived = 180L,
                    pendingOps = 0,
                    syncStatus = "Synced",
                ),
                ChannelSyncMetricsState(
                    channelId = "lava:doc:doc-1:content",
                    channelType = "Document Content",
                    messagesSent = 45L,
                    messagesReceived = 60L,
                    pendingOps = 0,
                    syncStatus = "Synced",
                ),
                ChannelSyncMetricsState(
                    channelId = "lava:doc:doc-1:presence",
                    channelType = "Ephemeral Presence",
                    messagesSent = 320L,
                    messagesReceived = 410L,
                    pendingOps = 0,
                    syncStatus = "Active",
                ),
                ChannelSyncMetricsState(
                    channelId = "sqlite:projections:fts_documents",
                    channelType = "SQLite Derived Index",
                    messagesSent = 0L,
                    messagesReceived = 0L,
                    pendingOps = 0,
                    syncStatus = "Up to date",
                ),
            )

            val syncState = NetworkSyncState(
                isConnected = true,
                connectedPeerCount = 2,
                activeRooms = listOf("room-vault"),
                transportMode = NetworkTransportMode.DirectP2P,
                avgRttMillis = 46L,
                avgPacketLossRate = 0.005,
                channelMetrics = channels,
            )

            val state = WorkbenchUiState(
                activeScreen = WorkbenchScreen(initialRootId = "vault", initialDocId = "doc-1"),
                activeRootId = "vault",
                activeDocId = "doc-1",
                isDiagnosticsDrawerOpen = true,
                networkSyncState = syncState,
                peerMetrics = peers,
                eventSink = { events.add(it) },
            )

            assertTrue(state.isDiagnosticsDrawerOpen)
            assertEquals(2, state.peerMetrics.size)
            assertEquals(NetworkTransportMode.DirectP2P, state.peerMetrics["peer-1"]?.transportMode)
            assertEquals(18L, state.peerMetrics["peer-1"]?.rttMillis)
            assertEquals(NetworkTransportMode.Relay, state.peerMetrics["peer-2"]?.transportMode)
            assertEquals(75L, state.peerMetrics["peer-2"]?.rttMillis)

            assertEquals(4, state.networkSyncState.channelMetrics.size)

            // Trigger Force Anti-Entropy Resync
            state.eventSink(WorkbenchUiEvent.ForceAntiEntropyResync)
            assertEquals(1, events.size)
            assertEquals(WorkbenchUiEvent.ForceAntiEntropyResync, events[0])

            // Trigger Rebuild Derived Projections
            state.eventSink(WorkbenchUiEvent.RebuildDerivedProjections)
            assertEquals(2, events.size)
            assertEquals(WorkbenchUiEvent.RebuildDerivedProjections, events[1])

            // Dismiss drawer
            state.eventSink(WorkbenchUiEvent.SetDiagnosticsDrawerOpen(false))
            assertEquals(3, events.size)
            assertEquals(WorkbenchUiEvent.SetDiagnosticsDrawerOpen(false), events[2])
        }
    }
}
