package io.github.ptitjes.lava.core.sync

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.TestLavaWorkspace
import io.github.ptitjes.lava.core.access.AccessRole
import io.github.ptitjes.lava.core.document.text.TextRope
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.NetworkRoomManager
import io.github.ptitjes.lava.core.repository.DevicePairingState
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.PeerMetricsState
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import us.tractat.kuilt.core.PeerId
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
                withClue("User catalog service weaved for local identity") {
                    until(5.seconds) {
                        ws.syncCoordinator.activeUserReplicationServices.containsKey(identity.userId)
                    }
                }

                // Creating root weaves tree replication
                val root = ws.treeStore.createRoot("Reactive Handbooks", rootId = RootId("root-react-1"))
                withClue("Tree replication service weaved for root") {
                    until(5.seconds) {
                        ws.syncCoordinator.activeTreeReplicationServices.containsKey(root.rootId.value)
                    }
                }

                // Sharing root weaves access policy service
                ws.treeStore.setRootShared(root.rootId, true)
                withClue("Access policy service weaved for shared root") {
                    until(5.seconds) {
                        ws.syncCoordinator.activeAccessPolicyReplicationServices.containsKey(root.rootId.value)
                    }
                }

                // Acquiring document lease weaves document replication service
                val lease = ws.documentStore.acquireLease(DocId("doc-reactive-1"))
                withClue("Document replication service weaved for leased document") {
                    until(5.seconds) {
                        ws.syncCoordinator.activeDocumentReplicationServices.containsKey("doc-reactive-1")
                    }
                }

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
                // Both peers acquire lease for doc-shared-1
                val leaseA = wsA.documentStore.acquireLease(DocId("doc-shared-1"))
                val leaseB = wsB.documentStore.acquireLease(DocId("doc-shared-1"))

                withClue("Both peers active document services") {
                    until(5.seconds) {
                        wsA.syncCoordinator.activeDocumentReplicationServices.containsKey("doc-shared-1") &&
                            wsB.syncCoordinator.activeDocumentReplicationServices.containsKey("doc-shared-1")
                    }
                }

                // Peer A writes
                wsA.documentStore.insertText(DocId("doc-shared-1"), 0, "Collaborative Reactive Content")

                // Peer B observes convergence
                withClue("Peer B receives edit via reactive DocumentReplicationService") {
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
            val loom = InMemoryMeshLoom(PeerId("peer-diag-1"))
            val ws = TestLavaWorkspace(store = InMemoryDurableStore(), peerId = ReplicaId("peer-diag-1"), loom = loom)

            try {
                val diagService = ws.networkDiagnosticsService

                // Open room via NetworkRoomManager
                val channelId = NetworkRoomManager.rootChannelId(RootId("root-diag-1"))
                ws.networkRoomManager.getOrCreateRoom(channelId)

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
                    )
                )

                assertEquals(1, diagService.peerMetrics.value.size)
                assertEquals("Remote Peer 2", diagService.peerMetrics.value[ReplicaId("peer-2")]?.displayName)

                // Trigger force resync
                diagService.forceResync(RootId("root-diag-1"))
            } finally {
                ws.close()
            }
        }
    }
}
