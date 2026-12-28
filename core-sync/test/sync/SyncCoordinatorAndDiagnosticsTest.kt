package io.github.ptitjes.lava.core.sync
import io.github.ptitjes.lava.core.text.Document

import de.infix.testBalloon.framework.core.testSuite
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.mock
import dev.mokkery.verifySuspend
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.di.createTestCoreGraph
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.identity.DevicePairingState
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.net.ChannelTrafficStats
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.NetworkRoomManager
import io.github.ptitjes.lava.core.settings.LavaSettingsStore
import io.github.ptitjes.lava.core.text.TextRope
import io.github.ptitjes.lava.core.tree.TreeStore
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.session.Room
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.store.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

val SyncCoordinatorAndDiagnosticsTest by testSuite {

    testSuite("SyncCoordinator Reactive Weaving") {
        test("reactively weaves user catalog, tree, access policy, and document replication services.") {
            val loom = InMemoryMeshLoom(PeerId("peer-coord-1"))
            val store = InMemoryDurableStore()
            val ws = createTestCoreGraph(store = store, peerId = "peer-coord-1", loom = loom)

            try {
                // Identity creation weaves user catalog
                val identity = ws.identityStore.getOrCreateIdentity()
                withClue("User catalog room weaved for local identity") {
                    until(5.seconds) {
                        ws.syncCoordinator.syncState.value.activeRooms.contains(
                            io.github.ptitjes.lava.core.net.NetworkRoomManager.userChannelId(identity.userId)
                        )
                    }
                }

                // Creating root and sharing root weaves root room
                val root = ws.treeStore.createRoot("Reactive Handbooks", rootId = RootId("root-react-1"))
                ws.treeStore.setRootShared(root.rootId, true)
                withClue("Shared root room weaved for shared root") {
                    until(5.seconds) {
                        ws.syncCoordinator.syncState.value.activeRooms.contains(
                            io.github.ptitjes.lava.core.net.NetworkRoomManager.rootChannelId(root.rootId.value)
                        )
                    }
                }

                // Acquiring document lease works without per-document replication service
                val lease = ws.documentStore.acquireLease(DocId("doc-reactive-1"))
                lease.release()
            } finally {
                ws.close()
            }
        }

        test("replicates document edits over MuxSeam across peers reactively.") {
            InMemoryMeshLoom.reset()
            val loomA = InMemoryMeshLoom(PeerId("peer-mux-a"))
            val loomB = InMemoryMeshLoom(PeerId("peer-mux-b"))
            val wsA = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-mux-a", loom = loomA)
            val wsB = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-mux-b", loom = loomB)

            try {
                val identA = wsA.identityStore.getOrCreateIdentity()
                val identB = wsB.identityStore.getOrCreateIdentity()
                val rootId = RootId("root-shared-mux")
                wsA.treeStore.createRoot("Shared", rootId = rootId)
                wsA.accessPolicyStore.grantAccess(rootId, identA.userId, AccessRole.Owner)
                wsA.accessPolicyStore.grantAccess(rootId, identB.userId, AccessRole.Editor)
                val docId = DocId("doc-shared-mux")
                wsA.treeStore.createDocRef(
                    rootId = rootId,
                    docId = docId,
                    name = "Shared Doc",
                )
                val inviteUri = wsA.syncCoordinator.hostSharedRoot(rootId)
                val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))

                wsB.syncCoordinator.joinSharedRoot(parsedInvite)
                wsB.treeStore.createDocRef(
                    rootId = rootId,
                    docId = docId,
                    name = "Shared Doc",
                )

                val leaseA = wsA.documentStore.acquireLease(docId)
                val leaseB = wsB.documentStore.acquireLease(docId)

                // Peer A writes
                wsA.documentStore.insertText(docId, 0, "Collaborative Reactive Content")

                // Peer B observes convergence
                withClue("Peer B receives edit via KeyedQuilter") {
                    until(15.seconds) {
                        (leaseB.document.currentView as TextRope<*>).text() == "Collaborative Reactive Content"
                    }
                }

                leaseA.release()
                leaseB.release()
            } finally {
                wsA.close()
                wsB.close()
            }
        }

        test("drops connectedPeerCount to zero when a peer leaves even as root updates trigger sync state refresh.") {
            val loomA = InMemoryMeshLoom(PeerId("peer-drop-a"))
            val loomB = InMemoryMeshLoom(PeerId("peer-drop-b"))
            val wsA = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-drop-a", loom = loomA)
            val wsB = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-drop-b", loom = loomB)

            try {
                val identA = wsA.identityStore.getOrCreateIdentity()
                val identB = wsB.identityStore.getOrCreateIdentity()
                val rootId = RootId("root-drop-1")
                wsA.treeStore.createRoot("Shared", rootId = rootId)
                wsA.accessPolicyStore.grantAccess(rootId, identA.userId, AccessRole.Owner)
                wsA.accessPolicyStore.grantAccess(rootId, identB.userId, AccessRole.Editor)
                val inviteUri = wsA.syncCoordinator.hostSharedRoot(rootId)
                val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))
                wsB.syncCoordinator.joinSharedRoot(parsedInvite)

                withClue("Peer A observes Peer B connected") {
                    until(15.seconds) { wsA.syncCoordinator.syncState.value.connectedPeerCount == 1 }
                }

                wsB.close()

                withClue("Peer A observes connectedPeerCount drop to 0 after Peer B closes") {
                    until(15.seconds) { wsA.syncCoordinator.syncState.value.connectedPeerCount == 0 }
                }

                // Trigger observeTreesAndSharedRoots() -> rootKeyedQuilters mutation + updateSyncState()
                val secondRoot = wsA.treeStore.createRoot("Another", rootId = RootId("root-drop-2"))
                wsA.treeStore.setRootShared(secondRoot.rootId, true)
                withClue("connectedPeerCount remains 0 after subsequent root room creation") {
                    until(5.seconds) {
                        val state = wsA.syncCoordinator.syncState.value
                        state.activeRooms.contains(NetworkRoomManager.rootChannelId(secondRoot.rootId)) &&
                            state.connectedPeerCount == 0
                    }
                }
            } finally {
                wsB.close()
                wsA.close()
            }
        }
    }

    testSuite("Key Epoch Rotation Cutover") {
        test("handles collaborator revocation by ratcheting epoch and broadcasting policy delta.") {
            val loom = InMemoryMeshLoom(PeerId("peer-epoch-1"))
            val ws = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-epoch-1", loom = loom)

            try {
                val root = ws.treeStore.createRoot("Secured Documents", rootId = RootId("root-sec-1"))
                ws.treeStore.setRootShared(root.rootId, true)

                // Add member
                val memberPubKey = "0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20"
                ws.accessPolicyStore.grantAccess(root.rootId, memberPubKey, AccessRole.Editor)

                val initialPolicy = ws.accessPolicyStore.getAccessPolicy(root.rootId)
                assertNotNull(initialPolicy)
                val initialEpoch = initialPolicy.activeEpoch

                // Revoke member with ratchet
                val ratchetResult = ws.accessPolicyStore.revokeAccess(root.rootId, memberPubKey)
                assertNotNull(ratchetResult)
                assertEquals(initialEpoch + 1, ratchetResult.newEpoch)

                val updatedPolicy = ws.accessPolicyStore.getAccessPolicy(root.rootId)
                assertNotNull(updatedPolicy)
                assertEquals(initialEpoch + 1, updatedPolicy.activeEpoch)
            } finally {
                ws.close()
            }
        }
    }

    testSuite("DevicePairingCoordinator") {
        test("generates pairing payload and coordinates host/joiner delegation sessions.") {
            val loomHost = InMemoryMeshLoom(PeerId("peer-pair-host"))
            val loomJoiner = InMemoryMeshLoom(PeerId("peer-pair-joiner"))

            val wsHost = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-pair-host", loom = loomHost)
            val wsJoiner = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-pair-joiner", loom = loomJoiner)

            try {
                // Host generates payload
                val payload = wsHost.devicePairingCoordinator.generatePairingPayload()
                assertTrue(payload.rendezvousToken.isNotBlank())
                assertTrue(payload.pairingUri.startsWith("lava:pair?"))

                // Host starts session
                val hostSession = wsHost.devicePairingCoordinator.startPairingHostSession(payload)

                // Joiner creates session
                val joinerSession = wsJoiner.devicePairingCoordinator.createPairingJoinerSession(payload)

                withClue("Joiner waits for confirmation") {
                    until(10.seconds) {
                        joinerSession.state.value is DevicePairingState.WaitingForConfirmation ||
                            joinerSession.state.value is DevicePairingState.Completed
                    }
                }

                if (joinerSession.state.value is DevicePairingState.WaitingForConfirmation) {
                    joinerSession.confirmDelegation("Secondary Laptop")
                }

                withClue("Both sessions complete successfully") {
                    until(10.seconds) {
                        hostSession.state.value is DevicePairingState.Completed &&
                            joinerSession.state.value is DevicePairingState.Completed
                    }
                }

                // Verify joiner imported identity and enrolled device
                val joinerIdentity = wsJoiner.identityStore.identityState.value
                val hostIdentity = wsHost.identityStore.identityState.value
                assertNotNull(joinerIdentity)
                assertNotNull(hostIdentity)
                assertEquals(hostIdentity.userId, joinerIdentity.userId)

                hostSession.close()
                joinerSession.close()
            } finally {
                wsHost.close()
                wsJoiner.close()
            }
        }
    }

    testSuite("NetworkDiagnosticsService") {
        test("tracks active rooms, peer metrics, and triggers anti-entropy resync.") {
            val channelId = NetworkRoomManager.rootChannelId(RootId("root-diag-1"))
            val syncStateFlow = MutableStateFlow(
                NetworkSyncState(
                    isConnected = false,
                    connectedPeerCount = 0,
                    activeRooms = emptyList(),
                    transportMode = NetworkTransportMode.Offline,
                    pendingSyncOperations = 0,
                ),
            )
            val room = mock<Room>(MockMode.autofill) {
                every { roster } returns MutableStateFlow(emptySet())
            }
            val activeRoomsFlow = MutableStateFlow<Map<String, Room>>(emptyMap())

            val syncCoordinator = mock<SyncCoordinator>(MockMode.autofill) {
                every { syncState } returns syncStateFlow
            }
            val networkRoomManager = mock<NetworkRoomManager>(MockMode.autofill) {
                every { activeRooms } returns activeRoomsFlow
            }
            val treeStore = mock<TreeStore>(MockMode.autofill)
            val settingsStore = LavaSettingsStore(InMemoryDurableStore(), LavaIdentityStore(InMemoryDurableStore()))

            val diagService = LavaNetworkDiagnosticsService(
                syncCoordinator = syncCoordinator,
                networkRoomManager = networkRoomManager,
                treeStore = treeStore,
                settingsStore = settingsStore,
            )

            try {
                // Simulate room opening
                activeRoomsFlow.value = mapOf(channelId to room)

                withClue("Diagnostics syncState observes active room") {
                    until(5.seconds) {
                        diagService.syncState.value.activeRooms.contains(channelId) &&
                            diagService.syncState.value.isConnected
                    }
                }

                // Update peer metrics
                diagService.updatePeerMetrics(
                    ReplicaId("peer-2"),
                    PeerMetricsState(
                        peerId = ReplicaId("peer-2"),
                        displayName = "Remote Peer 2",
                        isConnected = true,
                        rttMillis = 45L,
                        packetLossRate = 0.01,
                    ),
                )

                assertEquals(1, diagService.peerMetrics.value.size)
                assertEquals("Remote Peer 2", diagService.peerMetrics.value[ReplicaId("peer-2")]?.displayName)

                // Trigger force resync
                diagService.forceResync(RootId("root-diag-1"))
                verifySuspend { syncCoordinator.triggerAntiEntropyResync(RootId("root-diag-1")) }
            } finally {
                diagService.close()
            }
        }

        test("populates peerMetrics, connectedPeerCount, and channelMetrics from live room rosters and traffic.") {
            val loomA = InMemoryMeshLoom(PeerId("peer-diag-traffic-a"))
            val loomB = InMemoryMeshLoom(PeerId("peer-diag-traffic-b"))
            val wsA = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-diag-traffic-a", loom = loomA)
            val wsB = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-diag-traffic-b", loom = loomB)

            try {
                val identA = wsA.identityStore.getOrCreateIdentity()
                val identB = wsB.identityStore.getOrCreateIdentity()
                val rootId = RootId("root-diag-traffic-mesh")
                val channelId = NetworkRoomManager.rootChannelId(rootId)
                val hostRoot = wsA.treeStore.createRoot("Shared Diag", rootId = rootId)
                wsA.accessPolicyStore.grantAccess(hostRoot.rootId, identA.userId, AccessRole.Owner)
                wsA.accessPolicyStore.grantAccess(hostRoot.rootId, identB.userId, AccessRole.Editor)
                wsA.treeStore.createDocRef(hostRoot.rootId, DocId("doc-diag-1"), "Doc1.md")
                val inviteUri = wsA.syncCoordinator.hostSharedRoot(hostRoot.rootId)
                val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))
                wsB.syncCoordinator.joinSharedRoot(parsedInvite)
                wsB.treeStore.createDocRef(hostRoot.rootId, DocId("doc-diag-2"), "Doc2.md")
                wsB.presenceService.updateLocalCaret(DocId("doc-diag-1"), offset = 4)

                withClue("Both peers observe each other via Member.persona in peerMetrics, connectedPeerCount, presence, and channelMetrics") {
                    val keyA = ReplicaId(identA.userId)
                    val keyB = ReplicaId(identB.userId)
                    until(30.seconds) {
                        val stateA = wsA.networkDiagnosticsService.syncState.value
                        val stateB = wsB.networkDiagnosticsService.syncState.value
                        val peersA = wsA.networkDiagnosticsService.peerMetrics.value
                        val peersB = wsB.networkDiagnosticsService.peerMetrics.value
                        val chanA = wsA.networkDiagnosticsService.channelMetrics.value.find { it.channelId == channelId }
                        val chanB = wsB.networkDiagnosticsService.channelMetrics.value.find { it.channelId == channelId }
                        val presenceA = wsA.presenceService.observePresenceState(DocId("doc-diag-1")).value

                        peersA.containsKey(keyB) &&
                            peersA[keyB]?.personaId == identB.userId &&
                            peersA[keyB]?.isConnected == true &&
                            peersA[keyB]?.activeChannels?.contains(channelId) == true &&
                            peersB.containsKey(keyA) &&
                            peersB[keyA]?.personaId == identA.userId &&
                            peersB[keyA]?.isConnected == true &&
                            peersB[keyA]?.activeChannels?.contains(channelId) == true &&
                            presenceA.remoteCarets.any { it.personaId == identB.userId } &&
                            stateA.connectedPeerCount == 1 &&
                            stateB.connectedPeerCount == 1 &&
                            chanA != null &&
                            chanB != null &&
                            chanA.syncStatus == "Synced (1 peer)" &&
                            chanB.syncStatus == "Synced (1 peer)" &&
                            chanA.messagesSent > 0L &&
                            chanA.messagesReceived > 0L &&
                            chanB.messagesSent > 0L &&
                            chanB.messagesReceived > 0L
                    }
                }
            } finally {
                wsA.close()
                wsB.close()
            }
        }

        test("channelTraffic ticks update channelMetrics without emitting syncState or peerMetrics.") {
            val channelId = NetworkRoomManager.rootChannelId(RootId("root-diag-iso"))
            val syncStateFlow = MutableStateFlow(NetworkSyncState())
            val trafficFlow = MutableStateFlow<Map<String, ChannelTrafficStats>>(emptyMap())
            val room = mock<Room>(MockMode.autofill) {
                every { roster } returns MutableStateFlow(emptySet())
            }
            val activeRoomsFlow = MutableStateFlow<Map<String, Room>>(mapOf(channelId to room))

            val syncCoordinator = mock<SyncCoordinator>(MockMode.autofill) {
                every { syncState } returns syncStateFlow
            }
            val networkRoomManager = mock<NetworkRoomManager>(MockMode.autofill) {
                every { activeRooms } returns activeRoomsFlow
                every { channelTraffic } returns trafficFlow
            }
            val treeStore = mock<TreeStore>(MockMode.autofill)
            val settingsStore = LavaSettingsStore(InMemoryDurableStore(), LavaIdentityStore(InMemoryDurableStore()))

            val diagService = LavaNetworkDiagnosticsService(
                syncCoordinator = syncCoordinator,
                networkRoomManager = networkRoomManager,
                treeStore = treeStore,
                settingsStore = settingsStore,
            )

            val syncEmissions = mutableListOf<NetworkSyncState>()
            val peerEmissions = mutableListOf<Map<ReplicaId, PeerMetricsState>>()
            try {
                until(5.seconds) {
                    diagService.syncState.value.activeRooms.contains(channelId) &&
                        diagService.channelMetrics.value.any { it.channelId == channelId }
                }

                val syncJob = launch { diagService.syncState.collect { syncEmissions.add(it) } }
                val peerJob = launch { diagService.peerMetrics.collect { peerEmissions.add(it) } }
                try {
                    until(2.seconds) { syncEmissions.size == 1 && peerEmissions.size == 1 }

                    for (tick in 1L..5L) {
                        trafficFlow.value = mapOf(
                            channelId to ChannelTrafficStats(
                                messagesSent = tick,
                                messagesReceived = tick * 2,
                            ),
                        )
                    }

                    until(5.seconds) {
                        diagService.channelMetrics.value
                            .firstOrNull { it.channelId == channelId }
                            ?.messagesSent == 5L
                    }
                    delay(50.milliseconds)

                    assertEquals(1, syncEmissions.size, "channelTraffic ticks must not emit syncState")
                    assertEquals(1, peerEmissions.size, "channelTraffic ticks must not emit peerMetrics")
                } finally {
                    syncJob.cancel()
                    peerJob.cancel()
                }
            } finally {
                diagService.close()
            }
        }
    }
}
