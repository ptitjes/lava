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
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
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
import kotlin.time.TimeSource

@OptIn(ExperimentalSerializationApi::class, ExperimentalAtomicApi::class)
val P2PDocumentReplicationTest by testSuite {

    testSuite("DocumentReplicator channel binding") {
        test("binds to dedicated Content Channel lava:doc:<docId>:content within the Sync Room.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                val (roomA, _) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
                val seq = DocumentSequence(replicaId = "peer-a")
                val replicator = DocumentReplicator(
                    docId = "spec-doc",
                    documentSequence = seq,
                    room = roomA,
                    scope = scope,
                )

                assertEquals("lava:doc:spec-doc:content", replicator.channelId)
                assertNotNull(replicator.quilter)
                replicator.close()
            } finally {
                testJob.cancel()
            }
        }
    }

    testSuite("Incremental QuiltMessage.Delta transmission") {
        test("local text mutations produce incremental delta operations and apply directly to remote sequence.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
                val seqA = DocumentSequence(replicaId = "peer-a")
                val seqB = DocumentSequence(replicaId = "peer-b")

                val repA = DocumentReplicator("doc-1", seqA, roomA, scope)
                val repB = DocumentReplicator("doc-1", seqB, roomB, scope)

                wireFakeRooms(roomA, roomB, repA.channelId, scope)

                // Peer A writes "Hello"
                seqA.appendText("Hello")

                // Verify that Peer B converges to have "Hello"
                waitUntil { seqB.text() == "Hello" }
                assertEquals("Hello", seqB.text())

                // Verify that roomA broadcasted QuiltMessage.Delta frames
                waitUntil {
                    val count = roomA.broadcasts.mapNotNull { bytes ->
                        try {
                            val decoded = Cbor.decodeFromByteArray(
                                QuiltMessage.serializer(DocumentSequence.serializer()),
                                bytes
                            )
                            @Suppress("UNCHECKED_CAST")
                            decoded as? QuiltMessage.Delta<us.tractat.kuilt.ext.richtext.TextCrdt>
                        } catch (_: Exception) {
                            null
                        }
                    }.size
                    count >= 5
                }
                val deltas = roomA.broadcasts.mapNotNull { bytes ->
                    try {
                        val decoded = Cbor.decodeFromByteArray(
                            QuiltMessage.serializer(DocumentSequence.serializer()),
                            bytes
                        )
                        @Suppress("UNCHECKED_CAST")
                        decoded as? QuiltMessage.Delta<us.tractat.kuilt.ext.richtext.TextCrdt>
                    } catch (_: Exception) {
                        null
                    }
                }
                assertTrue(deltas.isNotEmpty(), "Broadcast frame must include QuiltMessage.Delta")
                val lastDelta = deltas.maxBy { it.seq }
                assertEquals("o", lastDelta.delta.text())

                // Peer A deletes character at index 1 ("Hllo")
                seqA.removeAt(1)

                waitUntil { seqB.text() == "Hllo" }
                assertEquals("Hllo", seqB.text())

                repA.close()
                repB.close()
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
                val seqA = DocumentSequence(replicaId = "peer-a")
                val seqB = DocumentSequence(replicaId = "peer-b")

                val repA = DocumentReplicator("doc-1", seqA, roomA, scope)
                val repB = DocumentReplicator("doc-1", seqB, roomB, scope)

                // Wire B -> A normally
                scope.launch {
                    roomA.incoming.collect { frame ->
                        roomA.channelOrNull(repA.channelId)?.deliver(frame.sender, frame.payload)
                    }
                }

                // Intercept A -> B: capture delta frames to reorder them
                val serializer = QuiltMessage.serializer(DocumentSequence.serializer())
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
                                roomB.channelOrNull(repB.channelId)?.deliver(frame.sender, frame.payload)
                            }
                        } catch (_: Exception) {
                            roomB.channelOrNull(repB.channelId)?.deliver(frame.sender, frame.payload)
                        }
                    }
                }

                // Peer A inserts 'A' (seq 1) and 'B' (seq 2)
                seqA.insertAt(0, 'A')
                seqA.insertAt(1, 'B')

                // Wait until both deltas are captured
                waitUntil {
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
                    val s1 = capturedDeltas.first { it.first == 1L }.second
                    val s2 = capturedDeltas.first { it.first == 2L }.second
                    s1 to s2
                }

                // Deliver seq 2 FIRST to Peer B (out of order)
                roomB.channelOrNull(repB.channelId)?.deliver(PeerId("peer-a"), seq2Bytes)

                // Verify that seq 2 is causally buffered: Peer B does NOT yet have "AB"
                delay(100)
                assertTrue(seqB.text() != "AB", "Out-of-order delta must be causally buffered")

                // Now deliver seq 1 to Peer B (fills gap)
                roomB.channelOrNull(repB.channelId)?.deliver(PeerId("peer-a"), seq1Bytes)

                // Peer B must now process buffered seq 2 and converge to "AB"
                waitUntil { seqB.text() == "AB" }
                assertEquals("AB", seqB.text())

                repA.close()
                repB.close()
            } finally {
                testJob.cancel()
            }
        }
    }

    testSuite("Partition healing and Merkle anti-entropy reconciliation") {
        test("partitioned replicas reconcile diverging edits upon reconnect via anti-entropy.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
                val seqA = DocumentSequence(replicaId = "peer-a")
                val seqB = DocumentSequence(replicaId = "peer-b")

                // Fast anti-entropy config for test
                val fastConfig = QuilterConfig(
                    antiEntropyInterval = 100.milliseconds,
                    resendRetryInterval = 100.milliseconds,
                )

                val repA = DocumentReplicator("doc-1", seqA, roomA, scope, fastConfig)
                val repB = DocumentReplicator("doc-1", seqB, roomB, scope, fastConfig)

                // Wire with pause switch (starts unpaused = initial sync)
                val partitionActive = AtomicBoolean(false)
                val bufferOnPartition = true
                wireFakeRooms(roomA, roomB, repA.channelId, scope, partitionActive, bufferOnPartition)

                // Base sync before partition over the channel
                seqA.appendText("Lava CRDT")
                waitUntil { seqB.text() == "Lava CRDT" }
                delay(50)

                // Enable partition (drop frames)
                partitionActive.store(true)

                // Concurrent edits during network partition
                seqA.appendText(" Engine")
                seqB.appendText(" Protocol")

                // During partition, neither peer sees the other's edit
                delay(100)
                assertEquals("Lava CRDT Engine", seqA.text())
                assertEquals("Lava CRDT Protocol", seqB.text())

                // Heal the partition
                partitionActive.store(false)

                // Broadcast state to trigger reconciliation
                repA.broadcastFullState()
                repB.broadcastFullState()

                waitUntil(timeoutMs = 5000) {
                    seqA.text() == seqB.text()
                }

                assertEquals(seqA.text(), seqB.text())
                assertTrue(seqA.text().contains("Lava CRDT"))
                assertTrue(seqA.text().contains("Engine"))
                assertTrue(seqA.text().contains("Protocol"))

                repA.close()
                repB.close()
            } finally {
                testJob.cancel()
            }
        }
    }

    testSuite("DocumentRepository and SyncRepository document replication integration") {
        test("Workspaces replicate document changes over room channels.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                val storeA = InMemoryDurableStore()
                val storeB = InMemoryDurableStore()
                val wsA = TestLavaWorkspace(store = storeA, peerId = "peer-a")
                val wsB = TestLavaWorkspace(store = storeB, peerId = "peer-b")
                val syncRepoA = wsA.syncRepository
                val syncRepoB = wsB.syncRepository

                val handleA = wsA.documentRepository.acquireSession("team-root", "doc-collab")
                val handleB = wsB.documentRepository.acquireSession("team-root", "doc-collab")
                val docA = handleA.session.documentSequence
                val docB = handleB.session.documentSequence

                val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
                val replicatorA = syncRepoA.connectDocumentChannel(roomA, "doc-collab")
                val replicatorB = syncRepoB.connectDocumentChannel(roomB, "doc-collab")
                assertNotNull(replicatorA)
                assertNotNull(replicatorB)

                assertEquals("lava:doc:doc-collab:content", replicatorA.channelId)
                assertEquals("lava:doc:doc-collab:content", replicatorB.channelId)

                wireFakeRooms(roomA, roomB, replicatorA.channelId, scope)

                // Peer A types in the document
                docA.appendText("Live collaboration")

                // Peer B observes the replicated content
                waitUntil { docB.text() == "Live collaboration" }
                assertEquals("Live collaboration", docB.text())

                // Peer B appends text
                docB.appendText(" works!")

                // Peer A observes the remote edit
                waitUntil { docA.text() == "Live collaboration works!" }
                assertEquals("Live collaboration works!", docA.text())

                handleA.close()
                handleB.close()
                wsA.close()
                wsB.close()
            } finally {
                testJob.cancel()
            }
        }
    }

    testSuite("CRDT merge and serialization round-trip") {
        test("document fugue state serializes and deserializes correctly via wireSerializer.") {
            val seq = DocumentSequence(replicaId = "peer-a")
            seq.appendText("Deterministic CRDT serialization")
            seq.removeAt(0) // tombstone 'D'

            val serializer = DocumentSequence.wireSerializer()
            val cborBytes = Cbor.encodeToByteArray(serializer, seq.fugue)
            val deserialized = Cbor.decodeFromByteArray(serializer, cborBytes)

            assertEquals(seq.fugue.toList(), deserialized.toList())
            assertEquals(seq.text(), deserialized.toList().joinToString(""))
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

private suspend fun waitUntil(timeoutMs: Long = 15000, condition: () -> Boolean) {
    val mark = TimeSource.Monotonic.markNow()
    while (mark.elapsedNow().inWholeMilliseconds < timeoutMs) {
        if (condition()) return
        delay(25)
    }
    assertTrue(condition(), "Condition was not satisfied within ${timeoutMs}ms")
}
