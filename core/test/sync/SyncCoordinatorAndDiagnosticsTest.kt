package io.github.ptitjes.lava.core.sync

import de.infix.testBalloon.framework.core.testSuite
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.mock
import dev.mokkery.verifySuspend
import io.github.ptitjes.lava.core.TestLavaWorkspace
import io.github.ptitjes.lava.core.access.AccessRole
import io.github.ptitjes.lava.core.document.text.TextRope
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.NetworkRoomManager
import io.github.ptitjes.lava.core.repository.DevicePairingState
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.NetworkSyncState
import io.github.ptitjes.lava.core.repository.NetworkTransportMode
import io.github.ptitjes.lava.core.repository.PeerMetricsState
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.tree.TreeStore
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import kotlinx.coroutines.flow.MutableStateFlow
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.session.Room
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

val SyncCoordinatorAndDiagnosticsTest by testSuite {

    testSuite("SyncCoordinator Reactive Weaving") {
        test("reactively weaves user catalog, tree, access policy, and document replication services.") {
            val loom = InMemoryMeshLoom(PeerId("peer-coord-1"))
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = ReplicaId("peer-coord-1"), loom = loom)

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
            val loomA = InMemoryMeshLoom(PeerId("peer-mux-a"))
            val loomB = InMemoryMeshLoom(PeerId("peer-mux-b"))
            val wsA = TestLavaWorkspace(store = InMemoryDurableStore(), peerId = ReplicaId("peer-mux-a"), loom = loomA)
            val wsB = TestLavaWorkspace(store = InMemoryDurableStore(), peerId = ReplicaId("peer-mux-b"), loom = loomB)

            try {
                val rootId = RootId("root-shared-mux")
                wsA.treeStore.createRoot("Shared", rootId = rootId)
                wsA.treeStore.setRootShared(rootId, true)
                val docId = DocId("doc-shared-mux")
                wsA.treeStore.createDocRef(
                    rootId = rootId,
                    docId = docId,
                    name = "Shared Doc",
                )

                wsB.treeStore.createRoot("Shared", rootId = rootId)
                wsB.treeStore.setRootShared(rootId, true)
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
                    until(10.seconds) {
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
    }

    testSuite("Key Epoch Rotation Cutover") {
        test("handles collaborator revocation by ratcheting epoch and broadcasting policy delta.") {
            val loom = InMemoryMeshLoom(PeerId("peer-epoch-1"))
            val ws = TestLavaWorkspace(store = InMemoryDurableStore(), peerId = ReplicaId("peer-epoch-1"), loom = loom)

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

            val wsHost = TestLavaWorkspace(store = InMemoryDurableStore(), peerId = ReplicaId("peer-pair-host"), loom = loomHost)
            val wsJoiner = TestLavaWorkspace(store = InMemoryDurableStore(), peerId = ReplicaId("peer-pair-joiner"), loom = loomJoiner)

            try {
                // Host generates payload
                val payload = wsHost.devicePairingCoordinator.generatePairingPayload()
                assertTrue(payload.rendezvousToken.isNotBlank())
                assertTrue(payload.sasCode.isNotBlank())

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
                assertEquals(hostIdentity.masterPublicKeyHex, joinerIdentity.masterPublicKeyHex)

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
                    channelMetrics = emptyList(),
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

            val diagService = LavaNetworkDiagnosticsService(
                syncCoordinator = syncCoordinator,
                networkRoomManager = networkRoomManager,
                treeStore = treeStore,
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
    }
}
