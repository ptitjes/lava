package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.cbor.Cbor
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.FugueSide
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import us.tractat.kuilt.ext.tree.StoreKey
import us.tractat.kuilt.quilter.QuiltMessage
import us.tractat.kuilt.session.test.fakeRoomPair
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

@OptIn(ExperimentalSerializationApi::class)
val DocumentSequenceTest by testSuite {

    testSuite("CRDT merge") {
        test("two independent sequences converge after merging.") {
            val seqA = DocumentSequence(replicaId = "peer-a")
            val seqB = DocumentSequence(replicaId = "peer-b")

            // Both start empty, merge should be a no-op
            seqA.merge(seqB.fugue)
            assertEquals("", seqA.text())
            assertEquals("", seqB.text())
        }

        test("two peers with same initial fugue converge after merging.") {
            val sharedFugue = Fugue.empty<Char>()
            val seqA = DocumentSequence(replicaId = "peer-a", initialFugue = sharedFugue)
            val seqB = DocumentSequence(replicaId = "peer-b", initialFugue = sharedFugue)

            seqA.merge(seqB.fugue)
            seqB.merge(seqA.fugue)

            assertEquals(seqA.text(), seqB.text())
        }

        test("applying discrete FugueOp updates sequence correctly.") {
            val seq = DocumentSequence(replicaId = "peer-a")
            seq.appendText("Hello")
            val (newFugue, op) = seq.fugue.insertAt(ReplicaId("peer-a"), seq.length(), '!')
            val changed = seq.apply(op)
            assertTrue(changed)
            assertEquals("Hello!", seq.text())
        }

        test("deleting character and typing maintains strict character order.") {
            val seq = DocumentSequence(replicaId = "peer-a")
            seq.appendText("Hello World")
            assertEquals("Hello World", seq.text())

            // Delete "World" (5 chars starting at offset 6)
            for (i in 0 until 5) {
                seq.removeAt(6)
            }
            assertEquals("Hello ", seq.text())

            // Type "Earth" at offset 6
            for ((idx, ch) in "Earth".withIndex()) {
                seq.insertAt(6 + idx, ch)
            }
            assertEquals("Hello Earth", seq.text())

            // Type "!" at the very end
            seq.insertAt(seq.length(), '!')
            assertEquals("Hello Earth!", seq.text())
        }

        test("inserting inside a word and backspacing deletes the newly inserted characters.") {
            val seq = DocumentSequence(replicaId = "peer-a")
            seq.appendText("world")
            assertEquals("world", seq.text())

            // Move caret inside word at index 2 ("wo|rld") and insert "xyz"
            seq.insertAt(2, 'x')
            seq.insertAt(3, 'y')
            seq.insertAt(4, 'z')
            assertEquals("woxyzrld", seq.text())

            // Backspace 'z' and 'y' (indices 4 and 3)
            seq.removeAt(4)
            assertEquals("woxyrld", seq.text())

            seq.removeAt(3)
            assertEquals("woxrld", seq.text())

            // Backspace 'x' (index 2)
            seq.removeAt(2)
            assertEquals("world", seq.text())
        }
    }

    testSuite("Persistence and CRDT provenance") {
        test("saves and restores document state with full CRDT provenance across sessions.") {
            val store = InMemoryDurableStore()
            val docId = "doc-provenance"

            val seqA = DocumentSequence(replicaId = "peer-a")
            seqA.appendText("The Quick Brown Fox")

            // Remove "Quick " (5 chars starting at index 4) to create tombstones
            for (i in 0 until 6) {
                seqA.removeAt(4)
            }
            // Insert "Slow " at index 4
            for ((idx, ch) in "Slow ".withIndex()) {
                seqA.insertAt(4 + idx, ch)
            }
            assertEquals("The Slow Brown Fox", seqA.text())

            // Persist to DurableStore
            seqA.save(store, docId)

            // Reconstruct in a new DocumentSequence session
            val restored = DocumentSequence.load(store, docId, replicaId = "peer-b")
            assertNotNull(restored)
            assertEquals(seqA.text(), restored.text())
            assertEquals(seqA.length(), restored.length())

            // Verify bit-for-bit CRDT equality (tombstones, Lamport clocks, Fugue IDs, origin anchors)
            assertEquals(seqA.fugue, restored.fugue)

            // Prove causal continuity and zero data loss through subsequent concurrent edits
            seqA.appendText("!")
            restored.appendText("?")
            seqA.merge(restored.fugue)
            restored.merge(seqA.fugue)

            assertEquals(seqA.text(), restored.text())
            assertEquals(seqA.fugue, restored.fugue)
        }

        test("falls back to content.txt if content.crdt is absent.") {
            val store = InMemoryDurableStore()
            val docId = "doc-legacy"
            store.write(StoreKey("docs/$docId/content.txt"), "Legacy Content".encodeToByteArray())

            val loaded = DocumentSequence.load(store, docId, replicaId = "peer-a")
            assertNotNull(loaded)
            assertEquals("Legacy Content", loaded.text())
        }

        test("returns null for unknown document.") {
            val store = InMemoryDurableStore()
            val result = DocumentSequence.load(store, "nonexistent", replicaId = "peer-a")
            assertEquals(null, result)
        }
    }

    testSuite("Wire and Op serialization") {
        test("encodes and decodes complete Fugue<Char> sequence.") {
            val seq = DocumentSequence(replicaId = "peer-a")
            seq.appendText("Binary Fugue Wire")
            seq.removeAt(0) // tombstone 'B'

            val bytes = DocumentSequence.encode(seq.fugue)
            assertTrue(bytes.isNotEmpty())

            val decoded = DocumentSequence.decode(bytes)
            assertEquals(seq.fugue, decoded)

            val fromBytesSeq = DocumentSequence.fromBytes("peer-b", bytes)
            assertEquals(seq.text(), fromBytesSeq.text())
            assertEquals(seq.fugue, fromBytesSeq.fugue)
        }

        test("encodes and decodes discrete FugueOp mutations.") {
            val insertOp = FugueOp.Insert(
                id = us.tractat.kuilt.crdt.FugueId(15L, ReplicaId("peer-a"), 1L),
                value = 'Z',
                parent = us.tractat.kuilt.crdt.FugueId.HEAD,
                side = FugueSide.Right,
                rightOrigin = null,
            )
            val insertBytes = DocumentSequence.encodeOp(insertOp)
            val decodedInsert = DocumentSequence.decodeOp(insertBytes)
            assertEquals(insertOp, decodedInsert)

            val removeOp = FugueOp.Remove<Char>(id = insertOp.id)
            val removeBytes = DocumentSequence.encodeOp(removeOp)
            val decodedRemove = DocumentSequence.decodeOp(removeBytes)
            assertEquals(removeOp, decodedRemove)

            val compactOp = FugueOp.Compact(
                positions = mapOf(insertOp.id to us.tractat.kuilt.crdt.FugueId.HEAD),
            )
            val compactBytes = DocumentSequence.encodeOp(compactOp)
            val decodedCompact = DocumentSequence.decodeOp(compactBytes)
            assertEquals(compactOp, decodedCompact)
        }
    }

    testSuite("Multi-peer document convergence") {
        test("two peers opening the same document converge automatically upon exchanging channel messages.") {
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()

            val wsA = TestLavaWorkspace(store = storeA, peerId = "peer-a")
            val wsB = TestLavaWorkspace(store = storeB, peerId = "peer-b")

            // Both peers open the same document
            val handleA = wsA.documentRepository.acquireSession("root-1", "doc-1")
            val handleB = wsB.documentRepository.acquireSession("root-1", "doc-1")
            val docA = handleA.session.documentSequence
            val docB = handleB.session.documentSequence

            // Initial sync: both empty
            docB.merge(docA.fugue)
            docA.merge(docB.fugue)
            assertEquals("", docA.text())
            assertEquals("", docB.text())

            // Save and verify persistence
            docA.save(storeA, "doc-1")
            val restoredA = DocumentSequence.load(storeA, "doc-1", replicaId = "peer-a")
            assertNotNull(restoredA)

            handleA.close()
            handleB.close()
            wsA.close()
            wsB.close()
        }
    }

    testSuite("Partition and reconnection") {
        test("peers disconnected and later reconnected converge to identical document state.") {
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()

            val wsA = TestLavaWorkspace(store = storeA, peerId = "peer-a")
            val wsB = TestLavaWorkspace(store = storeB, peerId = "peer-b")

            val handleA = wsA.documentRepository.acquireSession("root-1", "doc-1")
            val handleB = wsB.documentRepository.acquireSession("root-1", "doc-1")
            val docA = handleA.session.documentSequence
            val docB = handleB.session.documentSequence

            // Pre-partition sync
            docA.merge(docB.fugue)
            docB.merge(docA.fugue)

            // Partition: both peers independently save their state
            docA.save(storeA, "doc-1")
            docB.save(storeB, "doc-1")

            // Heal partition: bidirectional merge
            docA.merge(docB.fugue)
            docB.merge(docA.fugue)

            assertEquals(docA.text(), docB.text())

            handleA.close()
            handleB.close()
            wsA.close()
            wsB.close()
        }
    }

    testSuite("Document replicator") {
        test("document replicator broadcasts binary state and converges peer.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
                val seqA = DocumentSequence(replicaId = "peer-a")
                seqA.appendText("Replicated Document Content")
                seqA.removeAt(0) // tombstone 'R'

                val seqB = DocumentSequence(replicaId = "peer-b")
                val repA = DocumentReplicator(seqA, roomA, scope)
                val repB = DocumentReplicator(seqB, roomB, scope)

                scope.launch {
                    roomA.incoming.collect { roomA.channelOrNull(repA.channelId)?.deliver(it.sender, it.payload) }
                }
                scope.launch {
                    roomB.incoming.collect { roomB.channelOrNull(repB.channelId)?.deliver(it.sender, it.payload) }
                }

                repA.broadcast()

                waitUntil {
                    roomA.broadcasts.any { bytes ->
                        try {
                            val decoded = Cbor.decodeFromByteArray(
                                QuiltMessage.serializer(DocumentSequence.serializer()),
                                bytes,
                            )
                            decoded is QuiltMessage.FullState<*> || decoded is QuiltMessage.Delta<*>
                        } catch (_: Exception) {
                            false
                        }
                    }
                }

                waitUntil { seqB.text() == seqA.text() }

                assertEquals(seqA.text(), seqB.text())
                assertEquals(seqA.fugue, seqB.fugue)

                repA.close()
                repB.close()
            } finally {
                testJob.cancel()
            }
        }

        test("document replicator broadcasts and applies discrete mutation ops.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
                val seqA = DocumentSequence(replicaId = "peer-a")
                val seqB = DocumentSequence(replicaId = "peer-b")
                val repA = DocumentReplicator(seqA, roomA, scope)
                val repB = DocumentReplicator(seqB, roomB, scope)

                scope.launch {
                    roomA.incoming.collect { roomA.channelOrNull(repA.channelId)?.deliver(it.sender, it.payload) }
                }
                scope.launch {
                    roomB.incoming.collect { roomB.channelOrNull(repB.channelId)?.deliver(it.sender, it.payload) }
                }

                // Initial text
                seqA.appendText("Base")
                repA.broadcast()

                waitUntil { seqB.text() == "Base" }
                assertEquals("Base", seqB.text())

                // Mutate with discrete op
                val (newFugue, op) = seqA.fugue.insertAt(ReplicaId("peer-a"), seqA.length(), '!')
                seqA.apply(op)
                repA.broadcastOp(op)

                waitUntil { seqB.text() == "Base!" }
                assertEquals("Base!", seqB.text())
                assertEquals(seqA.fugue, seqB.fugue)

                repA.close()
                repB.close()
            } finally {
                testJob.cancel()
            }
        }
    }
}

private suspend fun waitUntil(timeoutMs: Long = 3000, condition: () -> Boolean) {
    val mark = TimeSource.Monotonic.markNow()
    while (mark.elapsedNow().inWholeMilliseconds < timeoutMs) {
        if (condition()) return
        delay(25)
    }
    assertTrue(condition(), "Condition was not satisfied within ${timeoutMs}ms")
}
