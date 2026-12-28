package io.github.ptitjes.lava.core.sync
import io.github.ptitjes.lava.core.text.Document

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.di.createTestCoreGraph
import io.github.ptitjes.lava.core.text.TextRope
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.store.InMemoryDurableStore

val KeyedSyncIntegrationTest by testSuite {
    testSuite("Multi-document convergence") {
        test("converges both cold-on-disk and open-leased documents over Shared Root KeyedQuilter.") {
            val loomA = InMemoryMeshLoom(PeerId("peer-k-a"))
            val loomB = InMemoryMeshLoom(PeerId("peer-k-b"))
            val wsA =
                createTestCoreGraph(
                    store = InMemoryDurableStore(),
                    peerId = "peer-k-a",
                    loom = loomA,
                )
            val wsB =
                createTestCoreGraph(
                    store = InMemoryDurableStore(),
                    peerId = "peer-k-b",
                    loom = loomB,
                )

            try {
                val identA = wsA.identityStore.getOrCreateIdentity()
                val identB = wsB.identityStore.getOrCreateIdentity()
                val rootId = RootId("root-conv-1")
                wsA.treeStore.createRoot("Shared", rootId = rootId)
                wsA.accessPolicyStore.grantAccess(rootId, identA.userId, AccessRole.Owner)
                wsA.accessPolicyStore.grantAccess(rootId, identB.userId, AccessRole.Editor)

                val coldDocId = DocId("doc-cold-1")
                val hotDocId = DocId("doc-hot-1")
                wsA.treeStore.createDocRef(rootId = rootId, docId = coldDocId, name = "Cold Doc")
                wsA.treeStore.createDocRef(rootId = rootId, docId = hotDocId, name = "Hot Doc")

                // Cold doc: edit and release lease before B joins
                val coldLeaseA = wsA.documentStore.acquireLease(coldDocId)
                wsA.documentStore.insertText(coldDocId, 0, "Cold Content")
                coldLeaseA.release()

                // Hot doc: keep lease open on both A and B
                val hotLeaseA = wsA.documentStore.acquireLease(hotDocId)
                wsA.documentStore.insertText(hotDocId, 0, "Hot Content")

                val inviteUri = wsA.syncCoordinator.hostSharedRoot(rootId)
                val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))
                wsB.syncCoordinator.joinSharedRoot(parsedInvite)
                wsB.treeStore.createDocRef(rootId = rootId, docId = coldDocId, name = "Cold Doc")
                wsB.treeStore.createDocRef(rootId = rootId, docId = hotDocId, name = "Hot Doc")

                val hotLeaseB = wsB.documentStore.acquireLease(hotDocId)

                until(30.seconds) {
                    val hotText = (hotLeaseB.document.currentView as TextRope<*>).text()
                    val coldText =
                        wsB.documentStore.withDocument(coldDocId) { lease ->
                            (lease.document.currentView as TextRope<*>).text()
                        }
                    hotText == "Hot Content" && coldText == "Cold Content"
                }

                hotLeaseA.release()
                hotLeaseB.release()
            } finally {
                wsA.close()
                wsB.close()
            }
        }
    }

    testSuite("Layer 5 reconnect catch-up") {
        test("catches up missed edits after peer reconnects on durable store.") {
            val storeB = InMemoryDurableStore()
            val deviceKeyStoreB = InMemoryDeviceKeyStore()
            val loomA = InMemoryMeshLoom(PeerId("peer-rc-a"))
            val loomB1 = InMemoryMeshLoom(PeerId("peer-rc-b"))
            val wsA =
                createTestCoreGraph(
                    store = InMemoryDurableStore(),
                    peerId = "peer-rc-a",
                    loom = loomA,
                )
            val wsB1 =
                createTestCoreGraph(
                    store = storeB,
                    peerId = "peer-rc-b",
                    loom = loomB1,
                    deviceKeyStore = deviceKeyStoreB,
                )

            val rootId = RootId("root-rc-1")
            val docId = DocId("doc-rc-1")
            try {
                val identA = wsA.identityStore.getOrCreateIdentity()
                val identB = wsB1.identityStore.getOrCreateIdentity()
                wsA.treeStore.createRoot("Shared", rootId = rootId)
                wsA.accessPolicyStore.grantAccess(rootId, identA.userId, AccessRole.Owner)
                wsA.accessPolicyStore.grantAccess(rootId, identB.userId, AccessRole.Editor)
                wsA.treeStore.createDocRef(rootId = rootId, docId = docId, name = "Reconnect Doc")
                val inviteUri = wsA.syncCoordinator.hostSharedRoot(rootId)
                val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))

                wsB1.syncCoordinator.joinSharedRoot(parsedInvite)
                wsB1.treeStore.createDocRef(rootId = rootId, docId = docId, name = "Reconnect Doc")

                wsA.documentStore.insertText(docId, 0, "Before")
                until(20.seconds) {
                    wsB1.documentStore.withDocument(docId) { lease ->
                        (lease.document.currentView as TextRope<*>).text() == "Before"
                    } && wsB1.keyManagementService.getRootContentKey(rootId, 1L) != null
                }
            } finally {
                wsB1.close()
            }

            // Wait for wsB1's async room teardown to propagate to wsA before editing offline & reconnecting
            withClue({
                val syncState = wsA.syncCoordinator.syncState.value
                val roomsDesc =
                    wsA.networkRoomManager.activeRooms.value.entries.joinToString { (k, r) ->
                        "$k(role=${r.role.value},roster=${r.roster.value.map { it.id.value to it.liveness }})"
                    }
                "Expected wsA connectedPeerCount to drop to 0 after wsB1.close() (syncState=$syncState, rooms=[$roomsDesc])"
            }) {
                until(15.seconds) { wsA.syncCoordinator.syncState.value.connectedPeerCount == 0 }
            }

            // Peer A edits while Peer B is offline
            wsA.documentStore.insertText(docId, 6, " & After")

            // Peer B reconnects on the same DurableStore
            val loomB2 = InMemoryMeshLoom(PeerId("peer-rc-b"))
            val wsB2 =
                createTestCoreGraph(
                    store = storeB,
                    peerId = "peer-rc-b",
                    loom = loomB2,
                    deviceKeyStore = deviceKeyStoreB,
                )
            try {
                until(30.seconds) {
                    wsB2.documentStore.withDocument(docId) { lease ->
                        (lease.document.currentView as TextRope<*>).text() == "Before & After"
                    }
                }
            } finally {
                wsA.close()
                wsB2.close()
            }
        }
    }

    testSuite("Presence routing") {
        test("routes shared-root presence to shared room peers and isolates personal-only presence.") {
            val loomA = InMemoryMeshLoom(PeerId("peer-pr-a"))
            val loomB = InMemoryMeshLoom(PeerId("peer-pr-b"))
            val wsA =
                createTestCoreGraph(
                    store = InMemoryDurableStore(),
                    peerId = "peer-pr-a",
                    userId = "user-pr-a",
                    loom = loomA,
                )
            val wsB =
                createTestCoreGraph(
                    store = InMemoryDurableStore(),
                    peerId = "peer-pr-b",
                    userId = "user-pr-b",
                    loom = loomB,
                )

            try {
                val identA = wsA.identityStore.getOrCreateIdentity()
                val identB = wsB.identityStore.getOrCreateIdentity()
                val sharedRootId = RootId("root-pr-shared")
                val personalRootId = RootId("root-pr-personal")
                val sharedDocId = DocId("doc-pr-shared")
                val personalDocId = DocId("doc-pr-personal")

                wsA.treeStore.createRoot("Shared", rootId = sharedRootId)
                wsA.accessPolicyStore.grantAccess(sharedRootId, identA.userId, AccessRole.Owner)
                wsA.accessPolicyStore.grantAccess(sharedRootId, identB.userId, AccessRole.Editor)
                wsA.treeStore.createDocRef(
                    rootId = sharedRootId,
                    docId = sharedDocId,
                    name = "Shared",
                )
                val inviteUri = wsA.syncCoordinator.hostSharedRoot(sharedRootId)
                val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))

                wsA.treeStore.createRoot("Personal", rootId = personalRootId)
                wsA.treeStore.createDocRef(
                    rootId = personalRootId,
                    docId = personalDocId,
                    name = "Personal",
                )

                wsB.syncCoordinator.joinSharedRoot(parsedInvite)
                wsB.treeStore.createDocRef(
                    rootId = sharedRootId,
                    docId = sharedDocId,
                    name = "Shared",
                )

                wsA.presenceService.updateLocalCaret(docId = sharedDocId, offset = 5)
                wsA.presenceService.updateLocalCaret(docId = personalDocId, offset = 3)

                until(20.seconds) {
                    wsB.presenceService.observePresence(sharedDocId).value.isNotEmpty()
                }
                assertEquals(
                    5,
                    wsB.presenceService.observePresence(sharedDocId).value.values.first().cursor.index,
                )
                assertTrue(
                    wsB.presenceService.observePresence(personalDocId).value.isEmpty()
                )
            } finally {
                wsA.close()
                wsB.close()
            }
        }
    }
}
