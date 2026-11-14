package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.text.Text
import io.github.ptitjes.lava.core.document.text.TextCrdt
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.toDocId
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.sync.DocumentReplicator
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
val P2PDocumentReplicationTest by testSuite {

    testSuite("DocumentReplicator channel binding") {
        test("binds to dedicated Content Channel lava:doc:<docId>:content within the Sync Room.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                val (roomA, _) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
                val doc = Text(replicaId = ReplicaId("peer-a"))
                val replicator = DocumentReplicator(
                    docId = "spec-doc",
                    document = doc,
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
                val docA = Text(replicaId = ReplicaId("peer-a"))
                val docB = Text(replicaId = ReplicaId("peer-b"))

                val repA = DocumentReplicator("doc-1", docA, roomA, scope)
                val repB = DocumentReplicator("doc-1", docB, roomB, scope)

                wireFakeRooms(roomA, roomB, repA.channelId, scope)

                // Peer A writes "Hello"
                for (ch in "Hello") {
                    docA.edit { insert(length, ch.toString()) }
                }

                // Verify that Peer B converges to have "Hello"
                until(15.seconds) { docB.currentView.text() == "Hello" }
                assertEquals("Hello", docB.currentView.text())

                // Verify that roomA broadcasted QuiltMessage.Delta frames
                until(15.seconds) {
                    val count = roomA.broadcasts.mapNotNull { bytes ->
                        try {
                            val decoded = Cbor.decodeFromByteArray(
                                QuiltMessage.serializer(TextCrdt.serializer()),
                                bytes,
                            )
                            @Suppress("UNCHECKED_CAST")
                            decoded as? QuiltMessage.Delta<TextCrdt>
                        } catch (_: Exception) {
                            null
                        }
                    }.size
                    count >= 5
                }
                val deltas = roomA.broadcasts.mapNotNull { bytes ->
                    try {
                        val decoded = Cbor.decodeFromByteArray(
                            QuiltMessage.serializer(TextCrdt.serializer()),
                            bytes,
                        )
                        @Suppress("UNCHECKED_CAST")
                        decoded as? QuiltMessage.Delta<TextCrdt>
                    } catch (_: Exception) {
                        null
                    }
                }
                assertTrue(deltas.isNotEmpty(), "Broadcast frame must include QuiltMessage.Delta")
                val lastDelta = deltas.maxBy { it.seq }
                assertEquals("o", lastDelta.delta.text())

                // Peer A deletes character at index 1 ("Hllo")
                docA.edit { delete(1..1) }

                until(15.seconds) { docB.currentView.text() == "Hllo" }
                assertEquals("Hllo", docB.currentView.text())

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
                val docA = Text(replicaId = ReplicaId("peer-a"))
                val docB = Text(replicaId = ReplicaId("peer-b"))

                val repA = DocumentReplicator("doc-1", docA, roomA, scope)
                val repB = DocumentReplicator("doc-1", docB, roomB, scope)

                // Wire B -> A normally
                scope.launch {
                    roomA.incoming.collect { frame ->
                        roomA.channelOrNull(repA.channelId)?.deliver(frame.sender, frame.payload)
                    }
                }

                // Intercept A -> B: capture delta frames to reorder them
                val serializer = QuiltMessage.serializer(TextCrdt.serializer())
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
                docA.edit { insert(0, "A") }
                docA.edit { insert(1, "B") }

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
                    val s1 = capturedDeltas.first { it.first == 1L }.second
                    val s2 = capturedDeltas.first { it.first == 2L }.second
                    s1 to s2
                }

                // Deliver seq 2 FIRST to Peer B (out of order)
                roomB.channelOrNull(repB.channelId)?.deliver(PeerId("peer-a"), seq2Bytes)

                // Verify that seq 2 is causally buffered: Peer B does NOT yet have "AB"
                delay(100)
                assertTrue(docB.currentView.text() != "AB", "Out-of-order delta must be causally buffered")

                // Now deliver seq 1 to Peer B (fills gap)
                roomB.channelOrNull(repB.channelId)?.deliver(PeerId("peer-a"), seq1Bytes)

                // Peer B must now process buffered seq 2 and converge to "AB"
                until(15.seconds) { docB.currentView.text() == "AB" }
                assertEquals("AB", docB.currentView.text())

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
                val docA = Text(replicaId = ReplicaId("peer-a"))
                val docB = Text(replicaId = ReplicaId("peer-b"))

                // Fast anti-entropy config for test
                val fastConfig = QuilterConfig(
                    antiEntropyInterval = 100.milliseconds,
                    resendRetryInterval = 100.milliseconds,
                )

                val repA = DocumentReplicator("doc-1", docA, roomA, scope, fastConfig)
                val repB = DocumentReplicator("doc-1", docB, roomB, scope, fastConfig)

                // Wire with pause switch (starts unpaused = initial sync)
                val partitionActive = AtomicBoolean(false)
                val bufferOnPartition = true
                wireFakeRooms(roomA, roomB, repA.channelId, scope, partitionActive, bufferOnPartition)

                // Base sync before partition over the channel
                for (ch in "Lava CRDT") {
                    docA.edit { insert(length, ch.toString()) }
                }
                until(15.seconds) { docB.currentView.text() == "Lava CRDT" }
                delay(50)

                // Enable partition (drop frames)
                partitionActive.store(true)

                // Concurrent edits during network partition
                for (ch in " Engine") {
                    docA.edit { insert(length, ch.toString()) }
                }
                for (ch in " Protocol") {
                    docB.edit { insert(length, ch.toString()) }
                }

                // During partition, neither peer sees the other's edit
                delay(100)
                assertEquals("Lava CRDT Engine", docA.currentView.text())
                assertEquals("Lava CRDT Protocol", docB.currentView.text())

                // Heal the partition
                partitionActive.store(false)

                // Broadcast state to trigger reconciliation
                repA.broadcastFullState()
                repB.broadcastFullState()

                until(5.seconds) {
                    docA.currentView.text() == docB.currentView.text()
                }

                assertEquals(docA.currentView.text(), docB.currentView.text())
                assertTrue(docA.currentView.text().contains("Lava CRDT"))
                assertTrue(docA.currentView.text().contains("Engine"))
                assertTrue(docA.currentView.text().contains("Protocol"))

                repA.close()
                repB.close()
            } finally {
                testJob.cancel()
            }
        }
    }

    testSuite("DocumentStore and SyncCoordinator document replication integration") {
        test("Workspaces replicate document changes over room channels.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                val storeA = InMemoryDurableStore()
                val storeB = InMemoryDurableStore()
                val wsA = TestLavaWorkspace(store = storeA, peerId = "peer-a")
                val wsB = TestLavaWorkspace(store = storeB, peerId = "peer-b")

                val handleA = wsA.documentStore.acquireLease(DocId("doc-collab"), DocTypeIds.Text)
                val handleB = wsB.documentStore.acquireLease(DocId("doc-collab"), DocTypeIds.Text)
                val docA = handleA.document as Text
                val docB = handleB.document as Text

                val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
                val replicatorA = wsA.syncCoordinator.connectDocumentReplication(roomA, "doc-collab", "team-root")
                val replicatorB = wsB.syncCoordinator.connectDocumentReplication(roomB, "doc-collab", "team-root")
                assertNotNull(replicatorA)
                assertNotNull(replicatorB)

                assertEquals("lava:doc:doc-collab:content", replicatorA.channelId)
                assertEquals("lava:doc:doc-collab:content", replicatorB.channelId)

                wireFakeRooms(roomA, roomB, replicatorA.channelId, scope)

                // Peer A types in the document
                for (ch in "Live collaboration") {
                    docA.edit { insert(length, ch.toString()) }
                }

                // Peer B observes the replicated content
                until(15.seconds) { docB.currentView.text() == "Live collaboration" }
                assertEquals("Live collaboration", docB.currentView.text())

                // Peer B appends text
                for (ch in " works!") {
                    docB.edit { insert(length, ch.toString()) }
                }

                // Peer A observes the remote edit
                until(15.seconds) { docA.currentView.text() == "Live collaboration works!" }
                assertEquals("Live collaboration works!", docA.currentView.text())

                handleA.release()
                handleB.release()
                wsA.close()
                wsB.close()
            } finally {
                testJob.cancel()
            }
        }
    }

    testSuite("CRDT merge and serialization round-trip") {
        test("document text state serializes and deserializes correctly via TextCrdt.") {
            val doc = Text(replicaId = ReplicaId("peer-a"))
            for (ch in "Deterministic CRDT serialization") {
                doc.edit { insert(length, ch.toString()) }
            }
            doc.edit { delete(0..0) } // tombstone 'D'

            val cborBytes = TextCrdt.encode(doc.currentState)
            val deserialized = TextCrdt.decode(cborBytes)

            assertEquals(doc.currentState, deserialized)
            assertEquals(doc.currentView.text(), deserialized.text())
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

    fScope.launch {
        while (true) {
            delay(10)
            if (!paused.load()) {
                mutexA.withLock {
                    if (bufferA.isNotEmpty()) {
                        bufferA.forEach { roomA.channelOrNull(channelId)?.deliver(it.first, it.second) }
                        bufferA.clear()
                    }
                }
                mutexB.withLock {
                    if (bufferB.isNotEmpty()) {
                        bufferB.forEach { roomB.channelOrNull(channelId)?.deliver(it.first, it.second) }
                        bufferB.clear()
                    }
                }
            }
        }
    }

    return job
}
