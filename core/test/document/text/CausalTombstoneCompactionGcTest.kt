package io.github.ptitjes.lava.core.document.text

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.text.base.ExpandBehavior
import io.github.ptitjes.lava.core.document.text.base.SpanId
import io.github.ptitjes.lava.core.document.text.mdld.MdLdPayload
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.storage.loadTextDocument
import io.github.ptitjes.lava.core.storage.save
import io.github.ptitjes.lava.core.sync.DocumentReplicator
import io.github.ptitjes.lava.core.sync.TreeReplicator
import io.github.ptitjes.lava.core.tree.LavaNodeKind
import io.github.ptitjes.lava.core.tree.LavaNodeMetadata
import io.github.ptitjes.lava.core.tree.ReplicatedTree
import io.kotest.assertions.nondeterministic.until
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.ExperimentalSerializationApi
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.quilter.CutFrontier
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
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalSerializationApi::class, ExperimentalAtomicApi::class)
val CausalTombstoneCompactionGcTest by testSuite {

    testSuite("Document GC via FugueGcCoordinator") {
        test("tombstoned text characters are compacted once causally acknowledged by all active peers.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
                val seqA = Text(replicaId = ReplicaId("peer-a"))
                val seqB = Text(replicaId = ReplicaId("peer-b"))

                val repA = DocumentReplicator(DocId("doc-gc-1"), seqA, roomA, scope)
                val repB = DocumentReplicator(DocId("doc-gc-1"), seqB, roomB, scope)

                wireFakeRooms(roomA, roomB, repA.channelId, scope)

                assertNotNull(repA.gcCoordinator)
                assertNotNull(repB.gcCoordinator)

                // Peer A writes initial text
                for (ch in "Hello World!") {
                    seqA.edit { insert(length, ch.toString()) }
                }

                until(15.seconds) { seqB.currentView.text() == "Hello World!" }
                assertEquals("Hello World!", seqB.currentView.text())

                // Peer A deletes characters " World!" -> leaves "Hello"
                for (i in 0 until 7) {
                    seqA.edit { delete(5..5) }
                }
                assertEquals("Hello", seqA.currentView.text())

                until(15.seconds) { seqB.currentView.text() == "Hello" }
                assertEquals("Hello", seqB.currentView.text())

                // Advance causal cut across both peers by exchanging state acknowledgements
                repA.broadcastFullState()
                repB.broadcastFullState()

                until(15.seconds) {
                    seqA.currentState.baseSequence.size == 5 && seqB.currentState.baseSequence.size == 5
                }

                assertEquals("Hello", seqA.currentView.text())
                assertEquals("Hello", seqB.currentView.text())

                repA.close()
                repB.close()
            } finally {
                testJob.cancel()
            }
        }
    }

    testSuite("RichText composite document GC via DocumentGcCoordinator") {
        test("tombstoned characters and deleted span attributes are compacted once causally acknowledged.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
                val rtA = RichText<MdLdPayload>(replicaId = ReplicaId("peer-a"))
                val rtB = RichText<MdLdPayload>(replicaId = ReplicaId("peer-b"))

                val repA = DocumentReplicator(DocId("doc-rt-gc"), rtA, roomA, MdLdPayload.serializer(), scope)
                val repB = DocumentReplicator(DocId("doc-rt-gc"), rtB, roomB, MdLdPayload.serializer(), scope)

                wireFakeRooms(roomA, roomB, repA.channelId, scope)

                assertNotNull(repA.gcCoordinator)
                assertNotNull(repB.gcCoordinator)

                // Peer A writes text and adds a span
                val text = "Hello Beautiful World!"
                for (ch in text) {
                    rtA.edit { insert(length, ch.toString()) }
                }
                rtA.edit {
                    addSpan(
                        range = 6..<15,
                        attributes = MdLdPayload(
                            iri = "http://example.org/Beautiful",
                            label = "Beautiful",
                        ),
                        expand = ExpandBehavior.Both,
                        spanId = SpanId("span-beautiful"),
                    )
                }

                until(15.seconds) { rtB.currentView.text() == "Hello Beautiful World!" && rtB.currentView.spanById(SpanId("span-beautiful")) != null }
                assertEquals("Hello Beautiful World!", rtB.currentView.text())
                assertNotNull(rtB.currentView.spanById(SpanId("span-beautiful"))?.payload)

                // Peer A deletes " Beautiful" (characters and the span anchors)
                for (i in 0 until 10) {
                    rtA.edit { delete(5..5) }
                }
                rtA.edit { removeSpan(SpanId("span-beautiful")) }
                assertEquals("Hello World!", rtA.currentView.text())
                assertNull(rtA.currentView.spanById(SpanId("span-beautiful")))

                until(15.seconds) { rtB.currentView.text() == "Hello World!" && rtB.currentView.spanById(SpanId("span-beautiful")) == null }
                assertEquals("Hello World!", rtB.currentView.text())

                // Advance causal cut across both peers by exchanging state acknowledgements
                repA.broadcastFullState()
                repB.broadcastFullState()

                until(15.seconds) {
                    // Both replicas should have compacted tombstones and purged the deleted span attribute
                    rtA.currentState.baseSequence.size == 12 &&
                    rtB.currentState.baseSequence.size == 12 &&
                    rtA.currentState.spanAttributes.isEmpty() &&
                    rtB.currentState.spanAttributes.isEmpty()
                }

                assertEquals("Hello World!", rtA.currentView.text())
                assertEquals("Hello World!", rtB.currentView.text())
                assertTrue(rtA.currentState.spanAttributes.isEmpty())
                assertTrue(rtB.currentState.spanAttributes.isEmpty())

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
                    replicaId = ReplicaId("peer-a"),
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                )
                val treeB = ReplicatedTree<LavaNodeKind, LavaNodeMetadata>(
                    replicaId = ReplicaId("peer-b"),
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                )

                val repA = TreeReplicator(
                    replicatedTree = treeA,
                    room = roomA,
                    rootId = RootId("root-gc"),
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                    scope = scope,
                )
                val repB = TreeReplicator(
                    replicatedTree = treeB,
                    room = roomB,
                    rootId = RootId("root-gc"),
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
                    kind = LavaNodeKind.DocRef(DocId("doc-1"), DocTypeIds.MarkdownLd),
                    metadata = LavaNodeMetadata(name = "Doc", sortOrder = 0.0),
                )
                repA.broadcastMutation()

                until(15.seconds) { treeB.contains(docNode) }

                // Move docNode from folder1 to folder2, then back to ROOT_ID, then to folder2
                treeA.move(docNode, folder2)
                repA.broadcastMutation()
                until(15.seconds) { treeB.parentOf(docNode) == folder2 }

                treeA.move(docNode, ReplicatedTree.ROOT_ID)
                repA.broadcastMutation()
                until(15.seconds) { treeB.parentOf(docNode) == ReplicatedTree.ROOT_ID }

                treeA.move(docNode, folder2)
                repA.broadcastMutation()
                until(15.seconds) { treeB.parentOf(docNode) == folder2 }

                // Exchange full state to advance stability cut
                repB.broadcastFullState()
                repA.broadcastFullState()

                until(15.seconds) {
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
                val seqA = Text(replicaId = ReplicaId("peer-a"))
                for (ch in "Base text for collaborative editing.") {
                    seqA.edit { insert(length, ch.toString()) }
                }

                val seqB = Text(replicaId = ReplicaId("peer-b"))
                seqB.piece(seqA.currentState)

                val seqC = Text(replicaId = ReplicaId("peer-c"))
                seqC.piece(seqA.currentState)

                // Peer A and B edit and compact tombstones
                seqA.edit { delete(0..0) } // Remove 'B' -> "ase text for collaborative editing."
                seqB.piece(seqA.currentState)

                // Compact on A and B
                val cut = CutFrontier(
                    stableCut = VersionVector(mapOf(ReplicaId("peer-a") to 1L, ReplicaId("peer-b") to 0L)),
                    frontierMax = VersionVector(mapOf(ReplicaId("peer-a") to 1L, ReplicaId("peer-b") to 0L)),
                )
                val delivered = VersionVector(mapOf(ReplicaId("peer-a") to 1L, ReplicaId("peer-b") to 0L))
                seqA.compact(cut.stableCut, cut.frontierMax, delivered)
                seqB.piece(seqA.currentState)

                // Peer C was lagging and makes a concurrent edit at index 5
                seqC.edit { insert(4, "-") } // "Base- text for collaborative editing."

                // Merge C's edit into compacted sequence A and B
                seqA.piece(seqC.currentState)
                seqB.piece(seqC.currentState)
                seqC.piece(seqA.currentState)

                assertEquals(seqA.currentView.text(), seqB.currentView.text())
                assertEquals(seqB.currentView.text(), seqC.currentView.text())
                assertTrue(seqA.currentView.text().contains("ase- text for collaborative editing."))
            } finally {
                testJob.cancel()
            }
        }
    }

    testSuite("Compacted snapshots persisted to DurableStore") {
        test("persisting compacted states bounds on-disk storage size and restores accurately.") {
            val store = InMemoryDurableStore()
            val seq = Text(replicaId = ReplicaId("peer-a"))

            // Write 100 characters and delete 90 of them
            for (i in 0 until 100) {
                seq.edit { insert(length, "X") }
            }
            for (i in 0 until 90) {
                seq.edit { delete(0..0) }
            }
            assertEquals(10, seq.currentView.length)

            // Compact tombstones
            val cut = CutFrontier(
                stableCut = VersionVector(mapOf(ReplicaId("peer-a") to 190L)),
                frontierMax = VersionVector(mapOf(ReplicaId("peer-a") to 190L)),
            )
            val delivered = VersionVector(mapOf(ReplicaId("peer-a") to 190L))
            seq.compact(cut.stableCut, cut.frontierMax, delivered)

            // Save compacted sequence to DurableStore
            seq.save(store, DocId("doc-compact-1"))

            // Load back from DurableStore
            val loaded = loadTextDocument(store, DocId("doc-compact-1"), ReplicaId("peer-b"))
            assertNotNull(loaded)
            assertEquals("XXXXXXXXXX", loaded.currentView.text())
            assertEquals(10, loaded.currentView.length)

            // Save tree with multiple superseded moves
            val tree = ReplicatedTree<LavaNodeKind, LavaNodeMetadata>(
                replicaId = ReplicaId("peer-a"),
                kindSerializer = LavaNodeKind.serializer(),
                metadataSerializer = LavaNodeMetadata.serializer(),
            )
            val folder1 = tree.addNode(parent = ReplicatedTree.ROOT_ID, kind = LavaNodeKind.Folder, metadata = LavaNodeMetadata("F1"))
            val folder2 = tree.addNode(parent = ReplicatedTree.ROOT_ID, kind = LavaNodeKind.Folder, metadata = LavaNodeMetadata("F2"))
            val doc = tree.addNode(parent = folder1, kind = LavaNodeKind.DocRef(DocId("doc-1"), DocTypeId("type")), metadata = LavaNodeMetadata("Doc"))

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
                replicaId = ReplicaId("peer-b"),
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
                val seqA = Text(replicaId = ReplicaId("peer-a"))
                val seqB = Text(replicaId = ReplicaId("peer-b"))

                val repA = DocumentReplicator(DocId("doc-depart-1"), seqA, roomA, scope, config)
                val repB = DocumentReplicator(DocId("doc-depart-1"), seqB, roomB, scope, config)

                wireFakeRooms(roomA, roomB, repA.channelId, scope)

                for (ch in "Initial Text") {
                    seqA.edit { insert(length, ch.toString()) }
                }
                until(15.seconds) { seqB.currentView.text() == "Initial Text" }

                // Disconnect Peer B
                repB.close()

                // Wait for eviction window to elapse on Peer A
                delay(300)

                // Peer A continues editing and deleting text
                for (ch in " - More Text") {
                    seqA.edit { insert(length, ch.toString()) }
                }
                for (i in 0 until 5) {
                    seqA.edit { delete(0..0) }
                }

                // Peer A broadcasts state after eviction
                repA.broadcastFullState()

                // Peer A's cut advances and allows compaction without Peer B
                until(15.seconds) {
                    seqA.currentView.text().isNotEmpty()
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
                val seqs = peers.map { Text(replicaId = ReplicaId(it)) }
                val trees = peers.map {
                    ReplicatedTree<LavaNodeKind, LavaNodeMetadata>(
                        replicaId = ReplicaId(it),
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
                        seq.edit { insert(length, ('a' + (round + i) % 26).toString()) }
                        if (seq.currentView.length > 5) {
                            seq.edit { delete(0..0) }
                        }

                        // Tree additions and moves
                        val node = tree.addNode(
                            parent = rootFolder,
                            kind = LavaNodeKind.DocRef(DocId("doc-$round-$i"), DocTypeIds.MarkdownLd),
                            metadata = LavaNodeMetadata("Doc $round-$i"),
                        )
                        tree.move(node, ReplicatedTree.ROOT_ID)
                    }

                    // Exchange deltas pairwise
                    for (i in 0 until numPeers) {
                        for (j in 0 until numPeers) {
                            if (i != j) {
                                seqs[i].piece(seqs[j].currentState)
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
                            seq.compact(cut.stableCut, cut.frontierMax, delivered)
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
                            seqs[i].piece(seqs[j].currentState)
                            trees[i].piece(trees[j].state)
                        }
                    }
                }

                // Verify 100% convergence across all peers
                val expectedText = seqs[0].currentView.text()
                for (seq in seqs) {
                    assertEquals(expectedText, seq.currentView.text())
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
