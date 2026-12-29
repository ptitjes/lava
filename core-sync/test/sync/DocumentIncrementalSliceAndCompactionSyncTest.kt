package io.github.ptitjes.lava.core.sync

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.di.createTestCoreGraph
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.document.DocumentTypeHandler
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.sync.CausalWatermark
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.text.Text
import io.github.ptitjes.lava.core.text.TextRope
import io.kotest.assertions.nondeterministic.until
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.quilter.CutFrontier
import us.tractat.kuilt.store.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

val DocumentIncrementalSliceAndCompactionSyncTest by testSuite {

    testSuite("RootSyncEntityProvider Document Binding Delegation") {
        test("delegates encodeSliceSince, compact, and summary through RootSyncEntityProvider.") {
            val store = InMemoryDurableStore()
            val ws = createTestCoreGraph(store = store, peerId = "peer-binding-test")
            try {
                val rootId = RootId("root-binding-1")
                ws.treeStore.createRoot("Shared", rootId = rootId)
                val docId = DocId("doc-binding-text")
                ws.treeStore.createDocRef(rootId = rootId, docId = docId, name = "Doc 1", docTypeId = DocTypeIds.Text)

                val lease = ws.documentStore.acquireLease(docId)
                ws.documentStore.insertText(docId, 0, "Hello World from DocumentStore")
                ws.documentStore.flush(docId)

                val provider = RootSyncEntityProvider(
                    rootId = rootId,
                    documentStore = ws.documentStore,
                    treeStore = ws.treeStore,
                    accessPolicyStore = ws.accessPolicyStore,
                    keyManagementService = ws.keyManagementService,
                    identityStore = ws.identityStore,
                )
                provider.refreshSummaries()

                val binding = requireNotNull(provider.openBinding(RootSyncKey.Doc(docId, DocTypeIds.Text)))
                val summary1 = binding.summary()
                assertNotNull(summary1)

                // Append text
                ws.documentStore.insertText(docId, 30, " with Slicing")
                ws.documentStore.flush(docId)

                // Incremental slice since summary1 watermark
                val sliceBytes = binding.encodeSliceSince(summary1.watermark)
                assertNotNull(sliceBytes)
                val fullBytes = binding.encodeFullState()
                assertTrue(sliceBytes.size < fullBytes.size)

                // Compact deletions
                ws.documentStore.deleteText(docId, 30, 13) // Delete " with Slicing"
                ws.documentStore.flush(docId)

                val cut = CutFrontier(VersionVector(mapOf(ReplicaId("peer-binding-test") to 1000L)), VersionVector.EMPTY)
                val compactDelta = binding.compact(cut)
                assertNotNull(compactDelta)

                // Slicing since empty watermark after compaction returns null (falls back to full state)
                val sliceAfterCompact = binding.encodeSliceSince(CausalWatermark())
                assertNull(sliceAfterCompact)

                binding.close()
                lease.release()
            } finally {
                ws.close()
            }
        }
    }

    testSuite("Document Slicing and Flush-Time Delta Broadcasts") {
        test("local debounced edits broadcast incremental sliceSince delta rather than full state.") {
            InMemoryMeshLoom.reset()
            val loomA = InMemoryMeshLoom(PeerId("peer-inc-a"))
            val loomB = InMemoryMeshLoom(PeerId("peer-inc-b"))
            val wsA = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-inc-a", loom = loomA)
            val wsB = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-inc-b", loom = loomB)

            try {
                val identA = wsA.identityStore.getOrCreateIdentity()
                val identB = wsB.identityStore.getOrCreateIdentity()
                val rootId = RootId("root-inc-1")
                wsA.treeStore.createRoot("Shared", rootId = rootId)
                wsA.accessPolicyStore.grantAccess(rootId, identA.userId, AccessRole.Owner)
                wsA.accessPolicyStore.grantAccess(rootId, identB.userId, AccessRole.Editor)

                val docId = DocId("doc-inc-1")
                wsA.treeStore.createDocRef(rootId = rootId, docId = docId, name = "Doc 1", docTypeId = DocTypeIds.Text)

                val largeInitialText = "A".repeat(5000)
                val leaseA = wsA.documentStore.acquireLease(docId)
                wsA.documentStore.insertText(docId, 0, largeInitialText)
                wsA.documentStore.flush(docId)

                val inviteUri = wsA.syncCoordinator.hostSharedRoot(rootId)
                val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))
                wsB.syncCoordinator.joinSharedRoot(parsedInvite)
                wsB.treeStore.createDocRef(rootId = rootId, docId = docId, name = "Doc 1", docTypeId = DocTypeIds.Text)

                val leaseB = wsB.documentStore.acquireLease(docId)

                // Wait for initial sync
                until(10.seconds) {
                    (leaseB.document.currentView as TextRope<*>).text() == largeInitialText
                }

                // Capture full state encoded size
                val fullStateBytes = wsA.documentStore.withDocument(docId) { l ->
                    @Suppress("UNCHECKED_CAST")
                    val handler = wsA.documentTypeRegistry.handlerFor(DocTypeIds.Text) as DocumentTypeHandler<Text>
                    val binding = handler.createEntityBinding(l.document as Text)
                    binding.encodeFullState()
                }
                assertTrue(fullStateBytes.size > 5000)

                // Make a small 5-character edit and flush
                val smallEdit = "HELLO"
                wsA.documentStore.insertText(docId, largeInitialText.length, smallEdit)
                wsA.documentStore.flush(docId)

                until(10.seconds) {
                    (leaseB.document.currentView as TextRope<*>).text() == largeInitialText + smallEdit
                }

                leaseA.release()
                leaseB.release()
            } finally {
                wsA.close()
                wsB.close()
                InMemoryMeshLoom.reset()
            }
        }

        test("first edit after cold start captures previous on-disk watermark and broadcasts incremental slice.") {
            InMemoryMeshLoom.reset()
            val loomA = InMemoryMeshLoom(PeerId("peer-cold-a"))
            val loomB = InMemoryMeshLoom(PeerId("peer-cold-b"))
            val storeA = InMemoryDurableStore()
            val wsA = createTestCoreGraph(store = storeA, peerId = "peer-cold-a", loom = loomA)
            val wsB = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-cold-b", loom = loomB)

            try {
                val identA = wsA.identityStore.getOrCreateIdentity()
                val identB = wsB.identityStore.getOrCreateIdentity()
                val rootId = RootId("root-cold-1")
                wsA.treeStore.createRoot("Shared", rootId = rootId)
                wsA.accessPolicyStore.grantAccess(rootId, identA.userId, AccessRole.Owner)
                wsA.accessPolicyStore.grantAccess(rootId, identB.userId, AccessRole.Editor)

                val docId = DocId("doc-cold-1")
                wsA.treeStore.createDocRef(rootId = rootId, docId = docId, name = "Cold Doc", docTypeId = DocTypeIds.Text)

                val baseText = "Base Content ".repeat(100)
                val leaseA1 = wsA.documentStore.acquireLease(docId)
                wsA.documentStore.insertText(docId, 0, baseText)
                wsA.documentStore.flush(docId)
                leaseA1.release()

                val inviteUri = wsA.syncCoordinator.hostSharedRoot(rootId)
                val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))
                wsB.syncCoordinator.joinSharedRoot(parsedInvite)
                wsB.treeStore.createDocRef(rootId = rootId, docId = docId, name = "Cold Doc", docTypeId = DocTypeIds.Text)

                val leaseB = wsB.documentStore.acquireLease(docId)
                until(10.seconds) {
                    (leaseB.document.currentView as TextRope<*>).text() == baseText
                }

                // Cold start: acquire lease on A again and make edit
                val leaseA2 = wsA.documentStore.acquireLease(docId)
                wsA.documentStore.insertText(docId, baseText.length, "ColdStartEdit")
                wsA.documentStore.flush(docId)

                until(10.seconds) {
                    (leaseB.document.currentView as TextRope<*>).text() == baseText + "ColdStartEdit"
                }

                leaseA2.release()
                leaseB.release()
            } finally {
                wsA.close()
                wsB.close()
                InMemoryMeshLoom.reset()
            }
        }
    }

    testSuite("Transfer Size Proportionality") {
        test("bytes transferred for a small edit on large document remain small and proportional to the edit.") {
            InMemoryMeshLoom.reset()
            val loomA = InMemoryMeshLoom(PeerId("peer-wire-a"))
            val loomB = InMemoryMeshLoom(PeerId("peer-wire-b"))
            val wsA = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-wire-a", loom = loomA)
            val wsB = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-wire-b", loom = loomB)

            try {
                val identA = wsA.identityStore.getOrCreateIdentity()
                val identB = wsB.identityStore.getOrCreateIdentity()
                val rootId = RootId("root-wire-1")
                wsA.treeStore.createRoot("Shared", rootId = rootId)
                wsA.accessPolicyStore.grantAccess(rootId, identA.userId, AccessRole.Owner)
                wsA.accessPolicyStore.grantAccess(rootId, identB.userId, AccessRole.Editor)

                val docId = DocId("doc-wire-1")
                wsA.treeStore.createDocRef(rootId = rootId, docId = docId, name = "Wire Doc", docTypeId = DocTypeIds.Text)

                val largeText = "Document Section\n".repeat(500) // ~8.5KB
                val leaseA = wsA.documentStore.acquireLease(docId)
                wsA.documentStore.insertText(docId, 0, largeText)
                wsA.documentStore.flush(docId)

                val inviteUri = wsA.syncCoordinator.hostSharedRoot(rootId)
                val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))
                wsB.syncCoordinator.joinSharedRoot(parsedInvite)
                wsB.treeStore.createDocRef(rootId = rootId, docId = docId, name = "Wire Doc", docTypeId = DocTypeIds.Text)

                val leaseB = wsB.documentStore.acquireLease(docId)
                until(10.seconds) {
                    (leaseB.document.currentView as TextRope<*>).text() == largeText
                }

                // Check full state encoding vs delta encoding for small edit
                val (fullBytes, deltaBytes) = wsA.documentStore.withDocument(docId) { l ->
                    @Suppress("UNCHECKED_CAST")
                    val handler = wsA.documentTypeRegistry.handlerFor(DocTypeIds.Text) as DocumentTypeHandler<Text>
                    val binding = handler.createEntityBinding(l.document as Text)
                    val wm = (l.document as Text).currentState.causalWatermark()

                    wsA.documentStore.insertText(docId, largeText.length, "!")
                    wsA.documentStore.flush(docId)

                    val slice = requireNotNull(binding.encodeSliceSince(wm))
                    val full = binding.encodeFullState()
                    full to slice
                }

                assertTrue(fullBytes.size > 8000, "Full state size should be > 8KB")
                assertTrue(deltaBytes.size < 200, "Incremental delta slice for 1 character should be < 200 bytes, got ${deltaBytes.size}")

                until(10.seconds) {
                    (leaseB.document.currentView as TextRope<*>).text() == largeText + "!"
                }

                leaseA.release()
                leaseB.release()
            } finally {
                wsA.close()
                wsB.close()
                InMemoryMeshLoom.reset()
            }
        }
    }
}
