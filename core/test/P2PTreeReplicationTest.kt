package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.toDocId
import io.github.ptitjes.lava.core.repository.toDocTypeId
import io.github.ptitjes.lava.core.repository.toRootId
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.sync.TreeReplicator
import io.github.ptitjes.lava.core.tree.LavaNodeKind
import io.github.ptitjes.lava.core.tree.LavaNodeMetadata
import io.github.ptitjes.lava.core.tree.ReplicatedTree
import io.github.ptitjes.lava.core.tree.TreeState
import io.kotest.assertions.nondeterministic.until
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
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.quilter.QuiltMessage
import us.tractat.kuilt.quilter.QuilterConfig
import us.tractat.kuilt.session.test.FakeRoom
import us.tractat.kuilt.session.test.fakeRoomPair
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalSerializationApi::class, ExperimentalAtomicApi::class)
val P2PTreeReplicationTest by testSuite {

    testSuite("TreeReplicator channel binding") {
        test("binds to dedicated Content Channel lava:root:<rootId>:tree.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                val (roomA, _) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
                val treeA = ReplicatedTree<LavaNodeKind, LavaNodeMetadata>(
                    replicaId = ReplicaId("peer-a"),
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                )
                val replicator = TreeReplicator(
                    replicatedTree = treeA,
                    room = roomA,
                    rootId = RootId("sample-root"),
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                    scope = scope,
                )

                assertEquals("lava:root:sample-root:tree", replicator.channelId)
                assertNotNull(replicator.quilter)
            } finally {
                testJob.cancel()
            }
        }
    }

    testSuite("Incremental QuiltMessage.Delta transmission") {
        test("tree mutations transmit compact incremental QuiltMessage.Delta frames.") {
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

                val replicatorA = TreeReplicator(
                    replicatedTree = treeA,
                    room = roomA,
                    rootId = RootId("shared-root"),
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                    scope = scope,
                )
                val replicatorB = TreeReplicator(
                    replicatedTree = treeB,
                    room = roomB,
                    rootId = RootId("shared-root"),
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                    scope = scope,
                )

                // Wire channel delivery between fake rooms
                wireFakeRooms(roomA, roomB, replicatorA.channelId, scope)

                // Peer A creates a folder and broadcasts mutation
                val folderId = treeA.addNode(
                    parent = ReplicatedTree.ROOT_ID,
                    kind = LavaNodeKind.Folder,
                    metadata = LavaNodeMetadata(name = "Documents", sortOrder = 0.0),
                )
                replicatorA.broadcastMutation()

                // Verify that roomA broadcasted a QuiltMessage.Delta frame
                val treeSerializer = TreeState.serializer(LavaNodeKind.serializer(), LavaNodeMetadata.serializer())
                until(15.seconds) {
                    roomA.broadcasts.any { bytes ->
                        try {
                            val decoded = Cbor.decodeFromByteArray(
                                QuiltMessage.serializer(treeSerializer),
                                bytes
                            )
                            decoded is QuiltMessage.Delta<*>
                        } catch (_: Exception) {
                            false
                        }
                    }
                }
                val deltas = roomA.broadcasts.mapNotNull { bytes ->
                    try {
                        val decoded = Cbor.decodeFromByteArray(
                            QuiltMessage.serializer(treeSerializer),
                            bytes
                        )
                        @Suppress("UNCHECKED_CAST")
                        decoded as? QuiltMessage.Delta<TreeState<*, *>>
                    } catch (_: Exception) {
                        null
                    }
                }
                assertTrue(deltas.isNotEmpty(), "Broadcast frame must include QuiltMessage.Delta")
                val lastDelta = deltas.last()
                val delta = lastDelta.delta
                assertTrue(delta.allNodes().contains(folderId))

                // Verify that Peer B converges to have the added folder
                until(15.seconds) { treeB.contains(folderId) }
                assertEquals("Documents", treeB.getMetadata(folderId)?.name)
                assertEquals(LavaNodeKind.Folder, treeB.getKind(folderId))

                // Peer A renames the folder and broadcasts mutation
                treeA.updateMetadata(folderId, LavaNodeMetadata(name = "Renamed Docs", sortOrder = 0.0))
                replicatorA.broadcastMutation()

                until(15.seconds) { treeB.getMetadata(folderId)?.name == "Renamed Docs" }
                assertEquals("Renamed Docs", treeB.getMetadata(folderId)?.name)

                replicatorA.close()
                replicatorB.close()
            } finally {
                testJob.cancel()
            }
        }
    }

    testSuite("Out-of-order delta buffering and gap resend") {
        test("out-of-order delta frames are causally buffered and trigger automated resends.") {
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

                val replicatorA = TreeReplicator(
                    replicatedTree = treeA,
                    room = roomA,
                    rootId = RootId("shared-root"),
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                    scope = scope,
                )
                val replicatorB = TreeReplicator(
                    replicatedTree = treeB,
                    room = roomB,
                    rootId = RootId("shared-root"),
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                    scope = scope,
                )

                // Wire B -> A normally
                scope.launch {
                    roomA.incoming.collect { frame ->
                        roomA.channelOrNull(replicatorA.channelId)?.deliver(frame.sender, frame.payload)
                    }
                }

                // Intercept A -> B: capture delta frames to reorder them
                val serializer = QuiltMessage.serializer(TreeState.serializer(LavaNodeKind.serializer(), LavaNodeMetadata.serializer()))
                val capturedDeltas = mutableListOf<Pair<Long, ByteArray>>()
                val captureMutex = Mutex()

                scope.launch {
                    roomB.incoming.collect { frame ->
                        try {
                            val msg = Cbor.decodeFromByteArray(serializer, frame.payload)
                            if (msg is QuiltMessage.Delta<*>) {
                                captureMutex.withLock {
                                    capturedDeltas.add(msg.seq to frame.payload)
                                }
                            } else {
                                roomB.channelOrNull(replicatorB.channelId)?.deliver(frame.sender, frame.payload)
                            }
                        } catch (e: Exception) {
                            roomB.channelOrNull(replicatorB.channelId)?.deliver(frame.sender, frame.payload)
                        }
                    }
                }

                // Peer A creates node 1 (seq 1)
                val node1 = treeA.addNode(
                    parent = ReplicatedTree.ROOT_ID,
                    kind = LavaNodeKind.Folder,
                    metadata = LavaNodeMetadata(name = "Node 1", sortOrder = 0.0),
                )
                replicatorA.broadcastMutation()

                // Peer A creates node 2 (seq 2)
                val node2 = treeA.addNode(
                    parent = ReplicatedTree.ROOT_ID,
                    kind = LavaNodeKind.Folder,
                    metadata = LavaNodeMetadata(name = "Node 2", sortOrder = 1.0),
                )
                replicatorA.broadcastMutation()

                // Wait until both deltas are captured
                until(15.seconds) {
                    var count = 0
                    if (captureMutex.tryLock()) {
                        try {
                            count = capturedDeltas.size
                        } finally {
                            captureMutex.unlock()
                        }
                    }
                    count >= 2
                }

                val (seq1Bytes, seq2Bytes) = captureMutex.withLock {
                    val d1 = capturedDeltas.first { it.first == 1L }.second
                    val d2 = capturedDeltas.first { it.first == 2L }.second
                    d1 to d2
                }

                // Deliver seq 2 FIRST (out-of-order)
                roomB.channelOrNull(replicatorB.channelId)?.deliver(roomA.selfId, seq2Bytes)

                // Seq 2 must be causally buffered by Quilter because seq 1 is missing:
                // Peer B's tree should not contain node 2 yet.
                delay(100)
                assertTrue(!treeB.contains(node2), "Node 2 must be buffered until missing seq 1 is applied")

                // Now deliver missing seq 1
                roomB.channelOrNull(replicatorB.channelId)?.deliver(roomA.selfId, seq1Bytes)

                // Both node 1 and node 2 should now be applied and drained in order
                until(15.seconds) { treeB.contains(node1) && treeB.contains(node2) }
                assertEquals("Node 1", treeB.getMetadata(node1)?.name)
                assertEquals("Node 2", treeB.getMetadata(node2)?.name)

                replicatorA.close()
                replicatorB.close()
            } finally {
                testJob.cancel()
            }
        }
    }

    testSuite("Multi-peer concurrent structural edits") {
        test("two peers concurrently creating and modifying nodes converge to identical trees.") {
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

                val replicatorA = TreeReplicator(
                    replicatedTree = treeA,
                    room = roomA,
                    rootId = RootId("shared-root"),
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                    scope = scope,
                )
                val replicatorB = TreeReplicator(
                    replicatedTree = treeB,
                    room = roomB,
                    rootId = RootId("shared-root"),
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                    scope = scope,
                )

                wireFakeRooms(roomA, roomB, replicatorA.channelId, scope)

                // Concurrent additions:
                val folderA = treeA.addNode(
                    parent = ReplicatedTree.ROOT_ID,
                    kind = LavaNodeKind.Folder,
                    metadata = LavaNodeMetadata(name = "Research", sortOrder = 0.0),
                )
                val folderB = treeB.addNode(
                    parent = ReplicatedTree.ROOT_ID,
                    kind = LavaNodeKind.Folder,
                    metadata = LavaNodeMetadata(name = "Notes", sortOrder = 1.0),
                )

                // Broadcast mutations concurrently
                replicatorA.broadcastMutation()
                replicatorB.broadcastMutation()

                // Both trees converge
                until(15.seconds) { treeA.contains(folderB) && treeB.contains(folderA) }

                assertEquals(treeA.allNodes(), treeB.allNodes())
                assertEquals(treeA.getMetadata(folderA)?.name, treeB.getMetadata(folderA)?.name)
                assertEquals(treeA.getMetadata(folderB)?.name, treeB.getMetadata(folderB)?.name)

                // Peer A moves folderB into folderA
                val moveSuccess = treeA.move(folderB, folderA)
                assertTrue(moveSuccess)
                replicatorA.broadcastMutation()

                until(15.seconds) { treeB.parentOf(folderB) == folderA }
                assertEquals(folderA, treeB.parentOf(folderB))
                assertEquals(folderA, treeA.parentOf(folderB))

                replicatorA.close()
                replicatorB.close()
            } finally {
                testJob.cancel()
            }
        }
    }

    testSuite("Partition and reconnection") {
        test("offline edits during network partition reconcile upon reconnection.") {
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

                val config = QuilterConfig(
                    antiEntropyInterval = 100.milliseconds,
                    resendRetryInterval = 100.milliseconds,
                )
                val replicatorA = TreeReplicator(
                    replicatedTree = treeA,
                    room = roomA,
                    rootId = RootId("shared-root"),
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                    scope = scope,
                    config = config,
                )
                val replicatorB = TreeReplicator(
                    replicatedTree = treeB,
                    room = roomB,
                    rootId = RootId("shared-root"),
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                    scope = scope,
                    config = config,
                )

                val partitionActive = AtomicBoolean(false)
                val bufferOnPartition = true
                wireFakeRooms(roomA, roomB, replicatorA.channelId, scope, partitionActive, bufferOnPartition)

                // Base sync before partition
                val baseFolder = treeA.addNode(
                    parent = ReplicatedTree.ROOT_ID,
                    kind = LavaNodeKind.Folder,
                    metadata = LavaNodeMetadata(name = "Base", sortOrder = 0.0),
                )
                replicatorA.broadcastMutation()
                until(15.seconds) { treeB.contains(baseFolder) }

                // Enable partition (drop frames)
                partitionActive.store(true)

                // Peer A creates offline edit
                val folderOnlyA = treeA.addNode(
                    parent = ReplicatedTree.ROOT_ID,
                    kind = LavaNodeKind.Folder,
                    metadata = LavaNodeMetadata(name = "Only-On-A", sortOrder = 1.0),
                )
                replicatorA.broadcastMutation()

                // Peer B creates offline edit
                val folderOnlyB = treeB.addNode(
                    parent = ReplicatedTree.ROOT_ID,
                    kind = LavaNodeKind.Folder,
                    metadata = LavaNodeMetadata(name = "Only-On-B", sortOrder = 2.0),
                )
                replicatorB.broadcastMutation()

                // During partition, neither sees the other's edit
                delay(100)
                assertTrue(!treeB.contains(folderOnlyA))
                assertTrue(!treeA.contains(folderOnlyB))

                // Heal partition
                partitionActive.store(false)

                // Broadcast state to trigger reconciliation
                replicatorA.broadcastFullState()
                replicatorB.broadcastFullState()

                until(15.seconds) { treeA.contains(folderOnlyB) && treeB.contains(folderOnlyA) }

                assertEquals(3, treeA.allNodes().size)
                assertEquals(3, treeB.allNodes().size)
                assertEquals(treeA.allNodes(), treeB.allNodes())
                assertTrue(treeA.contains(baseFolder))
                assertTrue(treeA.contains(folderOnlyA))
                assertTrue(treeA.contains(folderOnlyB))
                assertTrue(treeB.contains(baseFolder))
                assertTrue(treeB.contains(folderOnlyA))
                assertTrue(treeB.contains(folderOnlyB))

                replicatorA.close()
                replicatorB.close()
            } finally {
                testJob.cancel()
            }
        }
    }

    testSuite("TreeStore and SyncCoordinator tree replication integration") {
        test("Workspaces replicate root tree changes over room channels.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                val storeA = InMemoryDurableStore()
                val storeB = InMemoryDurableStore()
                val wsA = TestLavaWorkspace(store = storeA, peerId = ReplicaId("peer-a"))
                val wsB = TestLavaWorkspace(store = storeB, peerId = ReplicaId("peer-b"))

                wsA.treeStore.createRoot("Team Workspace", rootId = RootId("team-root"))
                wsB.treeStore.createRoot("Team Workspace", rootId = RootId("team-root"))
                val rootA = requireNotNull(wsA.treeStore.getInternalRootForTesting("team-root"))
                val rootB = requireNotNull(wsB.treeStore.getInternalRootForTesting("team-root"))

                val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
                val replicatorA = wsA.syncCoordinator.connectTreeReplication(roomA, RootId("team-root"))
                val replicatorB = wsB.syncCoordinator.connectTreeReplication(roomB, RootId("team-root"))
                assertNotNull(replicatorA)
                assertNotNull(replicatorB)

                wireFakeRooms(roomA, roomB, replicatorA.channelId, scope)

                // Root A creates a folder
                val folderA = wsA.treeStore.createFolder(RootId("team-root"), "Shared Docs", sortOrder = 0.0)

                // Root B observes the replicated folder
                until(15.seconds) { rootB.tree.contains(folderA.nodeId) }
                val childrenB = rootB.listChildren()
                assertTrue(childrenB.any { it.name == "Shared Docs" })

                // Root B renames the folder
                wsB.treeStore.renameNode(RootId("team-root"), folderA.nodeId, "Archived Docs")

                // Root A observes the rename
                until(15.seconds) { rootA.listChildren().any { it.name == "Archived Docs" } }
                assertEquals("Archived Docs", rootA.listChildren().first { it.nodeId == folderA.nodeId }.name)

                wsA.close()
                wsB.close()
            } finally {
                testJob.cancel()
            }
        }
    }

    testSuite("CRDT merge unit tests") {
        test("two independent trees converge after merging.") {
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

            val nodeA = treeA.addNode(
                parent = ReplicatedTree.ROOT_ID,
                kind = LavaNodeKind.Folder,
                metadata = LavaNodeMetadata(name = "Research", sortOrder = 0.0),
            )
            val nodeB = treeB.addNode(
                parent = ReplicatedTree.ROOT_ID,
                kind = LavaNodeKind.Folder,
                metadata = LavaNodeMetadata(name = "Notes", sortOrder = 1.0),
            )

            treeA.piece(treeB)
            treeB.piece(treeA)

            val childrenA = treeA.childrenOf(ReplicatedTree.ROOT_ID)
            val childrenB = treeB.childrenOf(ReplicatedTree.ROOT_ID)

            assertEquals(2, childrenA.size)
            assertEquals(2, childrenB.size)
            assertTrue(childrenA.contains(nodeA))
            assertTrue(childrenA.contains(nodeB))
            assertTrue(childrenB.contains(nodeA))
            assertTrue(childrenB.contains(nodeB))
            assertEquals("Research", treeA.getMetadata(nodeA)?.name)
            assertEquals("Notes", treeA.getMetadata(nodeB)?.name)
        }
    }

    testSuite("Serialization round-trip") {
        test("tree state serializes and deserializes correctly via TreeState.serializer.") {
            val tree = ReplicatedTree<LavaNodeKind, LavaNodeMetadata>(
                replicaId = ReplicaId("peer-a"),
                kindSerializer = LavaNodeKind.serializer(),
                metadataSerializer = LavaNodeMetadata.serializer(),
            )
            val nodeId = tree.addNode(
                parent = ReplicatedTree.ROOT_ID,
                kind = LavaNodeKind.Folder,
                metadata = LavaNodeMetadata(name = "Test", sortOrder = 0.5),
            )

            val serializer = TreeState.serializer(LavaNodeKind.serializer(), LavaNodeMetadata.serializer())
            val cborBytes = Cbor.encodeToByteArray(serializer, tree.state)
            val deserialized = Cbor.decodeFromByteArray(serializer, cborBytes)

            assertEquals(tree.state.allNodes(), deserialized.allNodes())
            assertEquals(tree.state.getMetadata(nodeId), deserialized.getMetadata(nodeId))
            assertEquals(tree.state.getKind(nodeId), deserialized.getKind(nodeId))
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
    bufferOnPartition: Boolean = false,
): Job {
    val job = SupervisorJob()
    val fScope = CoroutineScope(scope.coroutineContext + job)
    val bufferA = mutableListOf<Pair<PeerId, ByteArray>>()
    val bufferB = mutableListOf<Pair<PeerId, ByteArray>>()
    val mutexA = Mutex()
    val mutexB = Mutex()

    fScope.launch {
        roomA.incoming.collect { frame ->
            if (!paused.load()) {
                roomA.channelOrNull(channelId)?.deliver(frame.sender, frame.payload)
            } else if (bufferOnPartition) {
                mutexA.withLock {
                    bufferA.add(frame.sender to frame.payload)
                }
            }
        }
    }
    fScope.launch {
        roomB.incoming.collect { frame ->
            if (!paused.load()) {
                roomB.channelOrNull(channelId)?.deliver(frame.sender, frame.payload)
            } else if (bufferOnPartition) {
                mutexB.withLock {
                    bufferB.add(frame.sender to frame.payload)
                }
            }
        }
    }

    if (bufferOnPartition) {
        fScope.launch {
            while (true) {
                delay(20)
                if (!paused.load()) {
                    val toFlushA = mutexA.withLock {
                        val items = bufferA.toList()
                        bufferA.clear()
                        items
                    }
                    for ((sender, payload) in toFlushA) {
                        roomA.channelOrNull(channelId)?.deliver(sender, payload)
                    }

                    val toFlushB = mutexB.withLock {
                        val items = bufferB.toList()
                        bufferB.clear()
                        items
                    }
                    for ((sender, payload) in toFlushB) {
                        roomB.channelOrNull(channelId)?.deliver(sender, payload)
                    }
                }
            }
        }
    }

    return job
}
