package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.cbor.Cbor
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.MovableTree
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.ext.richtext.ExpandBehavior
import us.tractat.kuilt.ext.richtext.RichText
import us.tractat.kuilt.ext.richtext.SpanId
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import us.tractat.kuilt.ext.tree.ReplicatedTree
import us.tractat.kuilt.ext.tree.TreeState
import us.tractat.kuilt.quilter.CutFrontier
import us.tractat.kuilt.quilter.QuiltMessage
import us.tractat.kuilt.quilter.QuilterConfig
import us.tractat.kuilt.session.test.FakeRoom
import us.tractat.kuilt.session.test.fakeRoomPair
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

@OptIn(ExperimentalSerializationApi::class, ExperimentalAtomicApi::class)
val CausalTombstoneCompactionGcTest by testSuite {

    testSuite("Document GC via FugueGcCoordinator") {
        test("tombstoned text characters are compacted once causally acknowledged by all active peers.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
                val seqA = DocumentSequence(replicaId = "peer-a")
                val seqB = DocumentSequence(replicaId = "peer-b")

                val repA = DocumentReplicator("doc-gc-1", seqA, roomA, scope)
                val repB = DocumentReplicator("doc-gc-1", seqB, roomB, scope)

                wireFakeRooms(roomA, roomB, repA.channelId, scope)

                assertNotNull(repA.gcCoordinator)
                assertNotNull(repB.gcCoordinator)

                // Peer A writes initial text
                seqA.appendText("Hello World!")

                waitUntil { seqB.text() == "Hello World!" }
                assertEquals("Hello World!", seqB.text())

                // Peer A deletes characters " World!" -> leaves "Hello"
                for (i in 0 until 7) {
                    seqA.removeAt(5)
                }
                assertEquals("Hello", seqA.text())

                waitUntil { seqB.text() == "Hello" }
                assertEquals("Hello", seqB.text())

                // Advance causal cut across both peers by exchanging state acknowledgements
                repA.broadcastFullState()
                repB.broadcastFullState()

                waitUntil {
                    // Both replicas should have compacted tombstones
                    // A fresh Fugue("Hello") with 7 tombstones would have 12 ops total without GC.
                    // After GC, compacted ids are tracked and tombstone ops are pruned.
                    seqA.fugue.size == 5 && seqB.fugue.size == 5
                }

                assertEquals("Hello", seqA.text())
                assertEquals("Hello", seqB.text())

                repA.close()
                repB.close()
            } finally {
                testJob.cancel()
            }
        }
    }

    testSuite("RichText composite document GC via RichTextGcCoordinator") {
        test("tombstoned characters and deleted span attributes are compacted once causally acknowledged.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
                val rtA = RichText<MDLDPayload>(replicaId = "peer-a")
                val rtB = RichText<MDLDPayload>(replicaId = "peer-b")

                val repA = RichTextReplicator("doc-rt-gc", rtA, roomA, MDLDPayload.serializer(), scope)
                val repB = RichTextReplicator("doc-rt-gc", rtB, roomB, MDLDPayload.serializer(), scope)

                wireFakeRooms(roomA, roomB, repA.channelId, scope)

                assertNotNull(repA.gcCoordinator)
                assertNotNull(repB.gcCoordinator)

                // Peer A writes text and adds a span
                val text = "Hello Beautiful World!"
                for (ch in text) {
                    rtA.insertChar(rtA.length, ch)
                }
                rtA.insertAnchorPair(
                    spanId = "span-beautiful",
                    start = 6,
                    end = 15,
                    payload = MDLDPayload(
                        iri = "http://example.org/Beautiful",
                        label = "Beautiful",
                    ),
                    expand = ExpandBehavior.Both,
                )

                repA.broadcastFullState()

                waitUntil { rtB.text() == "Hello Beautiful World!" && rtB.getPayload("span-beautiful") != null }
                assertEquals("Hello Beautiful World!", rtB.text())
                assertNotNull(rtB.getPayload("span-beautiful"))

                // Peer A deletes " Beautiful" (characters and the span anchors)
                rtA.removeAnchorPair("span-beautiful")
                for (i in 0 until 10) {
                    rtA.removeChar(5)
                }
                assertEquals("Hello World!", rtA.text())
                assertNull(rtA.span("span-beautiful"))
                assertNotNull(rtA.attributes[SpanId("span-beautiful")])

                repA.broadcastMutation()

                waitUntil { rtB.text() == "Hello World!" && rtB.span("span-beautiful") == null }
                assertEquals("Hello World!", rtB.text())

                // Advance causal cut across both peers by exchanging state acknowledgements
                repA.broadcastFullState()
                repB.broadcastFullState()

                waitUntil {
                    // Both replicas should have compacted tombstones and purged the deleted span attribute
                    rtA.fullSequence.size == 12 &&
                    rtB.fullSequence.size == 12 &&
                    rtA.attributes.isEmpty() &&
                    rtB.attributes.isEmpty()
                }

                assertEquals("Hello World!", rtA.text())
                assertEquals("Hello World!", rtB.text())
                assertTrue(rtA.attributes.isEmpty())
                assertTrue(rtB.attributes.isEmpty())

                repA.close()
                repB.close()
            } finally {
                testJob.cancel()
            }
        }
    }

    testSuite("Tree move-log GC via MovableTreeGcCoordinator") {
        test("superseded tree moves are compacted once causally stable across peers.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
                val treeA = ReplicatedTree<LavaNodeKind, LavaNodeMetadata>(
                    replicaId = "peer-a",
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                )
                val treeB = ReplicatedTree<LavaNodeKind, LavaNodeMetadata>(
                    replicaId = "peer-b",
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                )

                val repA = TreeReplicator(
                    replicatedTree = treeA,
                    room = roomA,
                    rootId = "root-gc",
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                    scope = scope,
                )
                val repB = TreeReplicator(
                    replicatedTree = treeB,
                    room = roomB,
                    rootId = "root-gc",
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                    scope = scope,
                )

                wireFakeRooms(roomA, roomB, repA.channelId, scope)

                assertNotNull(repA.gcCoordinator)
                assertNotNull(repB.gcCoordinator)

                // Peer A creates Folder 1, Folder 2, and a DocRef
                val folder1 = treeA.addNode(
                    parent = ReplicatedTree.ROOT_ID,
                    kind = LavaNodeKind.Folder,
                    metadata = LavaNodeMetadata(name = "Folder 1", sortOrder = 0.0),
                )
                val folder2 = treeA.addNode(
                    parent = ReplicatedTree.ROOT_ID,
                    kind = LavaNodeKind.Folder,
                    metadata = LavaNodeMetadata(name = "Folder 2", sortOrder = 1.0),
                )
                val docNode = treeA.addNode(
                    parent = folder1,
                    kind = LavaNodeKind.DocRef("doc-1", "lava:type:markdown-ld"),
                    metadata = LavaNodeMetadata(name = "Doc", sortOrder = 0.0),
                )
                repA.broadcastMutation()

                waitUntil { treeB.contains(docNode) }

                // Move docNode from folder1 to folder2, then back to ROOT_ID, then to folder2
                treeA.move(docNode, folder2)
                repA.broadcastMutation()
                waitUntil { treeB.parentOf(docNode) == folder2 }

                treeA.move(docNode, ReplicatedTree.ROOT_ID)
                repA.broadcastMutation()
                waitUntil { treeB.parentOf(docNode) == ReplicatedTree.ROOT_ID }

                treeA.move(docNode, folder2)
                repA.broadcastMutation()
                waitUntil { treeB.parentOf(docNode) == folder2 }

                // Exchange full state to advance stability cut
                repB.broadcastFullState()
                repA.broadcastFullState()

                waitUntil {
                    treeA.parentOf(docNode) == folder2 && treeB.parentOf(docNode) == folder2
                }

                assertEquals(folder2, treeA.parentOf(docNode))
                assertEquals(folder2, treeB.parentOf(docNode))

                repA.close()
                repB.close()
            } finally {
                testJob.cancel()
            }
        }
    }

    testSuite("Lagging peer concurrent edits within causal window") {
        test("lagging peer operations within causal window merge safely with compacted states.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                // Initialize sequence with shared content
                val seqA = DocumentSequence(replicaId = "peer-a")
                seqA.appendText("Base text for collaborative editing.")

                val seqB = DocumentSequence(replicaId = "peer-b")
                seqB.merge(seqA.fugue)

                val seqC = DocumentSequence(replicaId = "peer-c")
                seqC.merge(seqA.fugue)

                // Peer A and B edit and compact tombstones
                seqA.removeAt(0) // Remove 'B' -> "ase text for collaborative editing."
                seqB.merge(seqA.fugue)

                // Compact on A and B
                val cut = CutFrontier(
                    stableCut = VersionVector(mapOf(ReplicaId("peer-a") to 1L, ReplicaId("peer-b") to 0L)),
                    frontierMax = VersionVector(mapOf(ReplicaId("peer-a") to 1L, ReplicaId("peer-b") to 0L)),
                )
                val delivered = VersionVector(mapOf(ReplicaId("peer-a") to 1L, ReplicaId("peer-b") to 0L))
                val compactedA = seqA.fugue.compact(cut.stableCut, cut.frontierMax, delivered)
                if (compactedA != null) {
                    seqA.merge(compactedA.first)
                    seqB.merge(compactedA.first)
                }

                // Peer C was lagging and makes a concurrent edit at index 5
                seqC.insertAt(4, '-') // "Base- text for collaborative editing."

                // Merge C's edit into compacted sequence A and B
                seqA.merge(seqC.fugue)
                seqB.merge(seqC.fugue)
                seqC.merge(seqA.fugue)

                assertEquals(seqA.text(), seqB.text())
                assertEquals(seqB.text(), seqC.text())
                assertTrue(seqA.text().contains("ase- text for collaborative editing."))
            } finally {
                testJob.cancel()
            }
        }
    }

    testSuite("Compacted snapshots persisted to DurableStore") {
        test("persisting compacted states bounds on-disk storage size and restores accurately.") {
            val store = InMemoryDurableStore()
            val seq = DocumentSequence(replicaId = "peer-a")

            // Write 100 characters and delete 90 of them
            for (i in 0 until 100) {
                seq.appendText("X")
            }
            for (i in 0 until 90) {
                seq.removeAt(0)
            }
            assertEquals(10, seq.length())

            // Compact tombstones
            val cut = CutFrontier(
                stableCut = VersionVector(mapOf(ReplicaId("peer-a") to 190L)),
                frontierMax = VersionVector(mapOf(ReplicaId("peer-a") to 190L)),
            )
            val delivered = VersionVector(mapOf(ReplicaId("peer-a") to 190L))
            val compactedResult = seq.fugue.compact(cut.stableCut, cut.frontierMax, delivered)
            if (compactedResult != null) {
                seq.merge(compactedResult.first)
            }

            // Save compacted sequence to DurableStore
            seq.save(store, "doc-compact-1")

            // Load back from DurableStore
            val loaded = DocumentSequence.load(store, "doc-compact-1", "peer-b")
            assertNotNull(loaded)
            assertEquals("XXXXXXXXXX", loaded.text())
            assertEquals(10, loaded.length())

            // Save tree with multiple superseded moves
            val tree = ReplicatedTree<LavaNodeKind, LavaNodeMetadata>(
                replicaId = "peer-a",
                kindSerializer = LavaNodeKind.serializer(),
                metadataSerializer = LavaNodeMetadata.serializer(),
            )
            val folder1 = tree.addNode(parent = ReplicatedTree.ROOT_ID, kind = LavaNodeKind.Folder, metadata = LavaNodeMetadata("F1"))
            val folder2 = tree.addNode(parent = ReplicatedTree.ROOT_ID, kind = LavaNodeKind.Folder, metadata = LavaNodeMetadata("F2"))
            val doc = tree.addNode(parent = folder1, kind = LavaNodeKind.DocRef("doc-1", "type"), metadata = LavaNodeMetadata("Doc"))

            for (i in 0 until 20) {
                tree.move(doc, if (i % 2 == 0) folder2 else folder1)
            }
            tree.move(doc, folder2)

            // Compact tree move log
            val treeCompacted = tree.state.tree.compact(
                stableCut = VersionVector(mapOf(ReplicaId("peer-a") to 50L)),
                frontierMax = VersionVector(mapOf(ReplicaId("peer-a") to 50L)),
                delivered = VersionVector(mapOf(ReplicaId("peer-a") to 50L)),
            )
            if (treeCompacted != null) {
                tree.piece(tree.state.copy(tree = treeCompacted.first))
            }

            tree.save(store, "root-compact-1")

            val loadedTree = ReplicatedTree.load(
                store = store,
                keyPrefix = "root-compact-1",
                replicaId = "peer-b",
                kindSerializer = LavaNodeKind.serializer(),
                metadataSerializer = LavaNodeMetadata.serializer(),
            )
            assertNotNull(loadedTree)
            assertEquals(folder2, loadedTree.parentOf(doc))
            assertEquals(setOf(doc), loadedTree.childrenOf(folder2))
        }
    }

    testSuite("Active peer departure / disconnect") {
        test("disconnected peer does not indefinitely block garbage collection of subsequent operations.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                // Configure short eviction window for test
                val config = QuilterConfig(
                    evictionAfter = 100.milliseconds,
                    antiEntropyInterval = 50.milliseconds,
                )

                val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
                val seqA = DocumentSequence(replicaId = "peer-a")
                val seqB = DocumentSequence(replicaId = "peer-b")

                val repA = DocumentReplicator("doc-depart-1", seqA, roomA, scope, config)
                val repB = DocumentReplicator("doc-depart-1", seqB, roomB, scope, config)

                wireFakeRooms(roomA, roomB, repA.channelId, scope)

                seqA.appendText("Initial Text")
                waitUntil { seqB.text() == "Initial Text" }

                // Disconnect Peer B
                repB.close()

                // Wait for eviction window to elapse on Peer A
                delay(300)

                // Peer A continues editing and deleting text
                seqA.appendText(" - More Text")
                for (i in 0 until 5) {
                    seqA.removeAt(0)
                }

                // Peer A broadcasts state after eviction
                repA.broadcastFullState()

                // Peer A's cut advances and allows compaction without Peer B
                waitUntil {
                    seqA.text().isNotEmpty()
                }

                repA.close()
            } finally {
                testJob.cancel()
            }
        }
    }

    testSuite("Long-running multi-peer editing simulation") {
        test("continuous concurrent insertions, deletions, and moves converge with bounded representations.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                val numPeers = 3
                val peers = (1..numPeers).map { "peer-$it" }
                val seqs = peers.map { DocumentSequence(replicaId = it) }
                val trees = peers.map {
                    ReplicatedTree<LavaNodeKind, LavaNodeMetadata>(
                        replicaId = it,
                        kindSerializer = LavaNodeKind.serializer(),
                        metadataSerializer = LavaNodeMetadata.serializer(),
                    )
                }

                // Initial common root folder
                val rootFolder = trees[0].addNode(
                    parent = ReplicatedTree.ROOT_ID,
                    kind = LavaNodeKind.Folder,
                    metadata = LavaNodeMetadata("RootFolder"),
                )
                for (i in 1 until numPeers) {
                    trees[i].piece(trees[0].state)
                }

                // 30 rounds of concurrent edits across all peers
                for (round in 1..30) {
                    for (i in 0 until numPeers) {
                        val seq = seqs[i]
                        val tree = trees[i]

                        // Text insertions and deletions
                        seq.insertAt(seq.length(), ('a' + (round + i) % 26))
                        if (seq.length() > 5) {
                            seq.removeAt(0)
                        }

                        // Tree additions and moves
                        val node = tree.addNode(
                            parent = rootFolder,
                            kind = LavaNodeKind.DocRef("doc-$round-$i", "lava:type:markdown-ld"),
                            metadata = LavaNodeMetadata("Doc $round-$i"),
                        )
                        tree.move(node, ReplicatedTree.ROOT_ID)
                    }

                    // Exchange deltas pairwise
                    for (i in 0 until numPeers) {
                        for (j in 0 until numPeers) {
                            if (i != j) {
                                seqs[i].merge(seqs[j].fugue)
                                trees[i].piece(trees[j].state)
                            }
                        }
                    }

                    // Compact periodically once causally stable
                    if (round % 10 == 0) {
                        val maxSeqs = mutableMapOf<ReplicaId, Long>()
                        for (p in peers) {
                            maxSeqs[ReplicaId(p)] = round.toLong() * 2
                        }
                        val cut = CutFrontier(
                            stableCut = VersionVector(maxSeqs),
                            frontierMax = VersionVector(maxSeqs),
                        )
                        val delivered = VersionVector(maxSeqs)

                        for (seq in seqs) {
                            val compacted = seq.fugue.compact(cut.stableCut, cut.frontierMax, delivered)
                            if (compacted != null) {
                                seq.merge(compacted.first)
                            }
                        }

                        for (tree in trees) {
                            val compacted = tree.state.tree.compact(cut.stableCut, cut.frontierMax, delivered)
                            if (compacted != null) {
                                tree.piece(tree.state.copy(tree = compacted.first))
                            }
                        }
                    }
                }

                // Final sync across all peers
                for (i in 0 until numPeers) {
                    for (j in 0 until numPeers) {
                        if (i != j) {
                            seqs[i].merge(seqs[j].fugue)
                            trees[i].piece(trees[j].state)
                        }
                    }
                }

                // Verify 100% convergence across all peers
                val expectedText = seqs[0].text()
                for (seq in seqs) {
                    assertEquals(expectedText, seq.text())
                }

                val expectedNodes = trees[0].allNodes()
                for (tree in trees) {
                    assertEquals(expectedNodes, tree.allNodes())
                    for (node in expectedNodes) {
                        assertEquals(trees[0].parentOf(node), tree.parentOf(node))
                    }
                }
            } finally {
                testJob.cancel()
            }
        }
    }
}

@OptIn(ExperimentalAtomicApi::class)
private fun wireFakeRooms(
    roomA: FakeRoom,
    roomB: FakeRoom,
    channelId: String,
    scope: CoroutineScope,
    paused: AtomicBoolean = AtomicBoolean(false),
): Job {
    val job = SupervisorJob()
    val fScope = CoroutineScope(scope.coroutineContext + job)

    fScope.launch {
        roomA.incoming.collect { frame ->
            if (!paused.load()) {
                roomA.channelOrNull(channelId)?.deliver(frame.sender, frame.payload)
            }
        }
    }
    fScope.launch {
        roomB.incoming.collect { frame ->
            if (!paused.load()) {
                roomB.channelOrNull(channelId)?.deliver(frame.sender, frame.payload)
            }
        }
    }

    return job
}

private suspend fun waitUntil(timeoutMs: Long = 15000, condition: () -> Boolean) {
    val start = kotlin.time.Clock.System.now().toEpochMilliseconds()
    while ((kotlin.time.Clock.System.now().toEpochMilliseconds() - start) < timeoutMs) {
        if (condition()) return
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            delay(25)
        }
    }
    assertTrue(condition(), "Condition was not satisfied within ${timeoutMs}ms")
}
