package io.github.ptitjes.lava.core.sync

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.di.createTestCoreGraph
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.document.DocumentTypeHandler
import io.github.ptitjes.lava.core.document.docMeta
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.foundation.sync.CausalWatermark
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.text.Text
import io.github.ptitjes.lava.core.text.TextRope
import io.kotest.assertions.nondeterministic.until
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.plusAssign
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.core.SeamState
import us.tractat.kuilt.core.Swatch
import us.tractat.kuilt.core.TransportCapability
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.quilter.CutFrontier
import us.tractat.kuilt.store.InMemoryDurableStore

@OptIn(ExperimentalAtomicApi::class)
private class CountingLoom(
    private val delegate: Loom,
) : Loom, AutoCloseable {
    val broadcastBytes = AtomicLong(0L)
    val sendBytes = AtomicLong(0L)
    private val frameMutex = Mutex()
    private val broadcastSizes = mutableListOf<Int>()

    fun broadcastByteCount(): Long = broadcastBytes.load()

    fun sendByteCount(): Long = sendBytes.load()

    suspend fun broadcastFrameSizes(): List<Int> = frameMutex.withLock { broadcastSizes.toList() }

    suspend fun resetCounts() {
        broadcastBytes.store(0L)
        sendBytes.store(0L)
        frameMutex.withLock { broadcastSizes.clear() }
    }

    override fun capability(): TransportCapability = delegate.capability()

    override suspend fun weave(rendezvous: Rendezvous): Seam {
        val inner = delegate.weave(rendezvous)
        return object : Seam {
            override val selfId: PeerId get() = inner.selfId
            override val peers: StateFlow<Set<PeerId>> get() = inner.peers
            override val state: StateFlow<SeamState> get() = inner.state
            override val incoming: Flow<Swatch> get() = inner.incoming

            override suspend fun sendTo(peer: PeerId, payload: ByteArray) {
                sendBytes.plusAssign(payload.size.toLong())
                inner.sendTo(peer, payload)
            }

            override suspend fun broadcast(payload: ByteArray) {
                broadcastBytes.plusAssign(payload.size.toLong())
                frameMutex.withLock { broadcastSizes.add(payload.size) }
                inner.broadcast(payload)
            }

            override suspend fun close(reason: CloseReason) {
                inner.close(reason)
            }
        }
    }

    override fun close() {
        (delegate as? AutoCloseable)?.close()
    }
}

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
            val loomA = CountingLoom(InMemoryMeshLoom(PeerId("peer-inc-a")))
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

                // Reset wire byte counters before small edit
                loomA.resetCounts()

                // Make a small 5-character edit and flush
                val smallEdit = "HELLO"
                wsA.documentStore.insertText(docId, largeInitialText.length, smallEdit)
                wsA.documentStore.flush(docId)

                until(10.seconds) {
                    (leaseB.document.currentView as TextRope<*>).text() == largeInitialText + smallEdit
                }

                val editWireBytes = loomA.broadcastByteCount()
                assertTrue(
                    editWireBytes > 0L && editWireBytes < fullStateBytes.size.toLong(),
                    "Expected incremental broadcast wire bytes ($editWireBytes) to be strictly less than full state (${fullStateBytes.size})",
                )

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
            val loomA1 = InMemoryMeshLoom(PeerId("peer-cold-a"))
            val loomB = InMemoryMeshLoom(PeerId("peer-cold-b"))
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()
            val deviceKeyStoreA = InMemoryDeviceKeyStore()
            val wsA1 =
                createTestCoreGraph(
                    store = storeA,
                    peerId = "peer-cold-a",
                    loom = loomA1,
                    deviceKeyStore = deviceKeyStoreA,
                )
            val wsB = createTestCoreGraph(store = storeB, peerId = "peer-cold-b", loom = loomB)
            var wsA2: io.github.ptitjes.lava.core.di.TestSyncGraph? = null

            try {
                val identA = wsA1.identityStore.getOrCreateIdentity()
                val identB = wsB.identityStore.getOrCreateIdentity()
                val rootId = RootId("root-cold-1")
                wsA1.treeStore.createRoot("Shared", rootId = rootId)
                wsA1.accessPolicyStore.grantAccess(rootId, identA.userId, AccessRole.Owner)
                wsA1.accessPolicyStore.grantAccess(rootId, identB.userId, AccessRole.Editor)

                val docId = DocId("doc-cold-1")
                wsA1.treeStore.createDocRef(rootId = rootId, docId = docId, name = "Cold Doc", docTypeId = DocTypeIds.Text)

                val baseText = "Base Content ".repeat(400) // ~5.2KB
                val leaseA1 = wsA1.documentStore.acquireLease(docId)
                wsA1.documentStore.insertText(docId, 0, baseText)
                wsA1.documentStore.flush(docId)
                val fullStateBytes = wsA1.documentStore.withDocument(docId) { l ->
                    @Suppress("UNCHECKED_CAST")
                    val handler = wsA1.documentTypeRegistry.handlerFor(DocTypeIds.Text) as DocumentTypeHandler<Text>
                    val binding = handler.createEntityBinding(l.document as Text)
                    binding.encodeFullState()
                }
                assertTrue(fullStateBytes.size > 5000)
                leaseA1.release()

                val inviteUri = wsA1.syncCoordinator.hostSharedRoot(rootId)
                val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))
                wsB.syncCoordinator.joinSharedRoot(parsedInvite)
                wsB.treeStore.createDocRef(rootId = rootId, docId = docId, name = "Cold Doc", docTypeId = DocTypeIds.Text)

                val leaseB = wsB.documentStore.acquireLease(docId)
                until(10.seconds) {
                    (leaseB.document.currentView as TextRope<*>).text() == baseText
                }

                // True cold start: close wsA1 completely and reopen wsA2 on the same durable storeA & deviceKeyStoreA
                wsA1.close()
                val loomA2 = CountingLoom(InMemoryMeshLoom(PeerId("peer-cold-a")))
                val reopenedA =
                    createTestCoreGraph(
                        store = storeA,
                        peerId = "peer-cold-a",
                        loom = loomA2,
                        deviceKeyStore = deviceKeyStoreA,
                    )
                wsA2 = reopenedA
                reopenedA.syncCoordinator.hostSharedRoot(rootId)
                reopenedA.treeStore.refreshRoots()

                // Wait for peer B and reopened A to actually connect over the mesh
                until(10.seconds) {
                    val aPeers = reopenedA.syncCoordinator.syncState.value.connectedPeerCount
                    val bPeers = wsB.syncCoordinator.syncState.value.connectedPeerCount
                    val hasDoc = reopenedA.treeStore.docIdsIncludingTrash(rootId).contains(docId)
                    assertTrue(
                        aPeers >= 1 && bPeers >= 1 && hasDoc,
                        "Waiting for reconnect: aPeers=$aPeers bPeers=$bPeers hasDoc=$hasDoc",
                    )
                    true
                }
                loomA2.resetCounts()

                val leaseA2 = reopenedA.documentStore.acquireLease(docId)
                val preLen = (leaseA2.document.currentView as TextRope<*>).length
                assertTrue(
                    preLen == baseText.length,
                    "Expected cold-start loaded doc length ${baseText.length}, got $preLen",
                )
                reopenedA.documentStore.insertText(docId, baseText.length, "ColdStartEdit")
                reopenedA.documentStore.flush(docId)

                until(10.seconds) {
                    val bText = (leaseB.document.currentView as TextRope<*>).text()
                    val aText = (leaseA2.document.currentView as TextRope<*>).text()
                    assertTrue(
                        bText == baseText + "ColdStartEdit",
                        "Waiting for ColdStartEdit: aLen=${aText.length} bLen=${bText.length} " +
                            "txBcast=${loomA2.broadcastByteCount()} txSend=${loomA2.sendByteCount()}",
                    )
                    true
                }

                val editWireBytes = loomA2.broadcastByteCount()
                assertTrue(
                    editWireBytes > 0L && editWireBytes < fullStateBytes.size.toLong(),
                    "Expected cold-start first edit broadcast ($editWireBytes) to be strictly less than full state (${fullStateBytes.size})",
                )

                leaseA2.release()
                leaseB.release()
            } finally {
                wsA2?.close()
                wsB.close()
                InMemoryMeshLoom.reset()
            }
        }
    }

    testSuite("Transfer Size Proportionality") {
        test("bytes transferred for a small edit on large document remain small and proportional to the edit.") {
            InMemoryMeshLoom.reset()
            val loomA = CountingLoom(InMemoryMeshLoom(PeerId("peer-wire-a")))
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

                // Check full state encoding vs actual broadcast wire bytes for a 1-character edit
                val (fullBytes, deltaBytes) = wsA.documentStore.withDocument(docId) { l ->
                    @Suppress("UNCHECKED_CAST")
                    val handler = wsA.documentTypeRegistry.handlerFor(DocTypeIds.Text) as DocumentTypeHandler<Text>
                    val binding = handler.createEntityBinding(l.document as Text)
                    val wm = (l.document as Text).currentState.causalWatermark()

                    loomA.resetCounts()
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

                val wireBytes = loomA.broadcastByteCount()
                val frameSizes = loomA.broadcastFrameSizes()
                assertTrue(
                    wireBytes > 0L && frameSizes.all { it < 1000 },
                    "Expected all broadcast frames for 1-char edit < 1000B, got total=$wireBytes frames=$frameSizes",
                )

                leaseA.release()
                leaseB.release()
            } finally {
                wsA.close()
                wsB.close()
                InMemoryMeshLoom.reset()
            }
        }
    }

    testSuite("Compaction Delta Broadcast Size") {
        test("CutFrontier compaction broadcasts minimal delta instead of full document state.") {
            InMemoryMeshLoom.reset()
            val loomA = CountingLoom(InMemoryMeshLoom(PeerId("peer-cmp-a")))
            val loomB = InMemoryMeshLoom(PeerId("peer-cmp-b"))
            val wsA = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-cmp-a", loom = loomA)
            val wsB = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-cmp-b", loom = loomB)

            try {
                val identA = wsA.identityStore.getOrCreateIdentity()
                val identB = wsB.identityStore.getOrCreateIdentity()
                val rootId = RootId("root-cmp-1")
                wsA.treeStore.createRoot("Shared", rootId = rootId)
                wsA.accessPolicyStore.grantAccess(rootId, identA.userId, AccessRole.Owner)
                wsA.accessPolicyStore.grantAccess(rootId, identB.userId, AccessRole.Editor)

                val docId = DocId("doc-cmp-1")
                wsA.treeStore.createDocRef(
                    rootId = rootId,
                    docId = docId,
                    name = "Compact Doc",
                    docTypeId = DocTypeIds.Text,
                )

                val baseText = "Section content ".repeat(150) // ~2.4 KB text, ~200 KB CBOR
                val leaseA = wsA.documentStore.acquireLease(docId)
                wsA.documentStore.insertText(docId, 0, baseText)
                wsA.documentStore.insertText(docId, baseText.length, "tombstone")
                wsA.documentStore.flush(docId)

                val inviteUri = wsA.syncCoordinator.hostSharedRoot(rootId)
                val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))
                wsB.syncCoordinator.joinSharedRoot(parsedInvite)
                wsB.treeStore.createDocRef(
                    rootId = rootId,
                    docId = docId,
                    name = "Compact Doc",
                    docTypeId = DocTypeIds.Text,
                )

                val leaseB = wsB.documentStore.acquireLease(docId)
                until(10.seconds) {
                    val bText = (leaseB.document.currentView as TextRope<*>).text()
                    assertTrue(
                        bText == baseText + "tombstone",
                        "initial sync timeout: bLen=${bText.length}, expected=${baseText.length + 9}",
                    )
                    true
                }

                // Delete trailing "tombstone" and wait for peers to converge & compact
                wsA.documentStore.deleteText(docId, baseText.length, "tombstone".length)
                wsA.documentStore.flush(docId)
                until(10.seconds) {
                    val bText = (leaseB.document.currentView as TextRope<*>).text()
                    assertTrue(
                        bText == baseText,
                        "delete sync timeout: bLen=${bText.length}, expected=${baseText.length}",
                    )
                    true
                }

                val fullStateBytes = wsA.documentStore.withDocument(docId) { l ->
                    @Suppress("UNCHECKED_CAST")
                    val handler = wsA.documentTypeRegistry.handlerFor(DocTypeIds.Text) as DocumentTypeHandler<Text>
                    handler.createEntityBinding(l.document as Text).encodeFullState()
                }
                assertTrue(fullStateBytes.size > 50_000, "Expected full CBOR > 50KB, got ${fullStateBytes.size}")

                // Trigger compaction genuinely through KeyedQuilter.handleDelivered via Delivered gossip
                loomA.resetCounts()
                until(10.seconds) {
                    val hasCompact =
                        (leaseA.document as Text)
                            .currentState
                            .baseSequence
                            .operations()
                            .any { it is FugueOp.Compact }
                    assertTrue(
                        hasCompact,
                        "Expected KeyedQuilter.handleDelivered to compact doc-cmp-1 on peer A; " +
                            "txBcast=${loomA.broadcastByteCount()} txSend=${loomA.sendByteCount()}",
                    )
                    true
                }

                // Wait for peer B to receive the compaction op as well
                until(10.seconds) {
                    (leaseB.document as Text)
                        .currentState
                        .baseSequence
                        .operations()
                        .any { it is FugueOp.Compact }
                }

                val compactWireBytes = loomA.broadcastByteCount()
                val compactFrames = loomA.broadcastFrameSizes()
                assertTrue(
                    compactWireBytes > 0L && compactWireBytes < fullStateBytes.size / 10,
                    "Expected KeyedQuilter compaction broadcast ($compactWireBytes B, frames=$compactFrames) " +
                        "to be < 10% of full state (${fullStateBytes.size} B)",
                )

                // Routine small edit after compaction must also broadcast minimal incremental wire bytes
                loomA.resetCounts()
                val preEditWm = (leaseA.document as Text).currentState.causalWatermark()
                wsA.documentStore.insertText(docId, baseText.length, "!")
                wsA.documentStore.flush(docId)
                val postEditSlice =
                    wsA.documentStore.withDocument(docId) { l ->
                        @Suppress("UNCHECKED_CAST")
                        val handler = wsA.documentTypeRegistry.handlerFor(DocTypeIds.Text) as DocumentTypeHandler<Text>
                        handler.createEntityBinding(l.document as Text).encodeSliceSince(preEditWm)
                    }
                assertNotNull(postEditSlice)
                assertTrue(
                    postEditSlice.size < 1000,
                    "Expected post-compaction edit slice < 1000B, got ${postEditSlice.size}B",
                )

                // Wait for peer B to receive the edit
                until(10.seconds) {
                    val bText = (leaseB.document.currentView as TextRope<*>).text()
                    val aText = (leaseA.document.currentView as TextRope<*>).text()
                    assertTrue(
                        bText == baseText + "!",
                        "post-compact edit sync timeout: aLen=${aText.length} bLen=${bText.length} " +
                            "expected=${baseText.length + 1} txBcast=${loomA.broadcastByteCount()} " +
                            "txSend=${loomA.sendByteCount()} compactBcast=$compactWireBytes " +
                            "postEditSlice=${postEditSlice.size} " +
                            "bOps=${(leaseB.document as Text).currentState.baseSequence.operations().groupingBy { it::class.simpleName }.eachCount()}",
                    )
                    true
                }

                val postEditWireBytes = loomA.broadcastByteCount()
                val postEditFrames = loomA.broadcastFrameSizes()
                assertTrue(
                    postEditWireBytes > 0L && postEditWireBytes < fullStateBytes.size / 10 &&
                        postEditFrames.all { it < 1000 },
                    "Expected post-compaction edit broadcast ($postEditWireBytes B, frames=$postEditFrames) " +
                        "to be incremental and < 10% of full state (${fullStateBytes.size} B)",
                )

                leaseA.release()
                leaseB.release()
            } finally {
                wsA.close()
                wsB.close()
                InMemoryMeshLoom.reset()
            }
        }

        test("merging an empty 32 B slice into a compacted MdLd document reports no change.") {
            val store = InMemoryDurableStore()
            val ws = createTestCoreGraph(store = store, peerId = "peer-empty-slice")
            try {
                val rootId = RootId("root-empty-slice")
                ws.treeStore.createRoot("Shared", rootId = rootId)
                val docId = DocId("doc-empty-slice")
                ws.treeStore.createDocRef(
                    rootId = rootId,
                    docId = docId,
                    name = "Empty Slice Doc",
                    docTypeId = DocTypeIds.MarkdownLd,
                )

                val body = "Paragraph text. ".repeat(50)
                val lease = ws.documentStore.acquireLease(docId, DocTypeIds.MarkdownLd)
                ws.documentStore.insertText(docId, 0, body)
                ws.documentStore.insertText(docId, body.length, "obsolete")
                ws.documentStore.deleteText(docId, body.length, "obsolete".length)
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
                val binding = requireNotNull(provider.openBinding(RootSyncKey.Doc(docId, DocTypeIds.MarkdownLd)))
                val cut = CutFrontier(
                    stableCut = VersionVector(mapOf(ReplicaId("peer-empty-slice") to 100_000L)),
                    frontierMax = VersionVector(mapOf(ReplicaId("peer-empty-slice") to 100_000L)),
                )
                val compactDelta = binding.compact(cut)
                assertNotNull(compactDelta)

                val summary = binding.summary()
                val emptySliceBytes = binding.encodeSliceSince(summary.watermark)
                assertNotNull(emptySliceBytes)
                assertTrue(emptySliceBytes.size == 32, "Expected 32 B empty MdLd slice, got ${emptySliceBytes.size}B")

                val mergeOutcome = binding.decodeAndMerge(emptySliceBytes)
                assertTrue(!mergeOutcome.changed, "Expected merging empty 32 B slice into compacted MdLd doc to report changed == false")

                binding.close()
                lease.release()
            } finally {
                ws.close()
            }
        }
    }
}
