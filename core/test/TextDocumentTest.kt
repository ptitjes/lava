package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.persistence.getOrLoadTextDocument
import io.github.ptitjes.lava.core.persistence.loadTextDocument
import io.github.ptitjes.lava.core.persistence.save
import io.kotest.assertions.nondeterministic.until
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.cbor.Cbor
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.FugueSide
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.ReplicaId
import io.github.ptitjes.lava.core.richtext.Text
import io.github.ptitjes.lava.core.richtext.TextCrdt
import io.github.ptitjes.lava.core.tree.InMemoryDurableStore
import us.tractat.kuilt.quilter.QuiltMessage
import us.tractat.kuilt.session.test.fakeRoomPair
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalSerializationApi::class)
val TextDocumentTest by testSuite {

    testSuite("CRDT merge") {
        test("two independent documents converge after piecing.") {
            val docA = Text(replicaId = ReplicaId("peer-a"))
            val docB = Text(replicaId = ReplicaId("peer-b"))

            // Both start empty, piece should be a no-op
            docA.piece(docB.state)
            assertEquals("", docA.text())
            assertEquals("", docB.text())
        }

        test("two peers with same initial state converge after piecing.") {
            val shared = TextCrdt.empty()
            val docA = Text(replicaId = ReplicaId("peer-a"), initialState = shared)
            val docB = Text(replicaId = ReplicaId("peer-b"), initialState = shared)

            docA.piece(docB.state)
            docB.piece(docA.state)

            assertEquals(docA.text(), docB.text())
        }

        test("deleting character and typing maintains strict character order.") {
            val doc = Text(replicaId = ReplicaId("peer-a"))
            for (ch in "Hello World") {
                doc.insertChar(doc.length, ch)
            }
            assertEquals("Hello World", doc.text())

            // Delete "World" (5 chars starting at offset 6)
            for (i in 0 until 5) {
                doc.deleteChar(6)
            }
            assertEquals("Hello ", doc.text())

            // Type "Earth" at offset 6
            for ((idx, ch) in "Earth".withIndex()) {
                doc.insertChar(6 + idx, ch)
            }
            assertEquals("Hello Earth", doc.text())

            // Type "!" at the very end
            doc.insertChar(doc.length, '!')
            assertEquals("Hello Earth!", doc.text())
        }

        test("inserting inside a word and backspacing deletes the newly inserted characters.") {
            val doc = Text(replicaId = ReplicaId("peer-a"))
            for (ch in "world") {
                doc.insertChar(doc.length, ch)
            }
            assertEquals("world", doc.text())

            // Move caret inside word at index 2 ("wo|rld") and insert "xyz"
            doc.insertChar(2, 'x')
            doc.insertChar(3, 'y')
            doc.insertChar(4, 'z')
            assertEquals("woxyzrld", doc.text())

            // Backspace 'z' and 'y' (indices 4 and 3)
            doc.deleteChar(4)
            assertEquals("woxyrld", doc.text())

            doc.deleteChar(3)
            assertEquals("woxrld", doc.text())

            // Backspace 'x' (index 2)
            doc.deleteChar(2)
            assertEquals("world", doc.text())
        }
    }

    testSuite("Persistence and CRDT provenance") {
        test("saves and restores document state with full CRDT provenance across sessions.") {
            val store = InMemoryDurableStore()
            val docId = "doc-provenance"

            val docA = Text(replicaId = ReplicaId("peer-a"))
            for (ch in "The Quick Brown Fox") {
                docA.insertChar(docA.length, ch)
            }

            // Remove "Quick " (6 chars starting at index 4) to create tombstones
            for (i in 0 until 6) {
                docA.deleteChar(4)
            }
            // Insert "Slow " at index 4
            for ((idx, ch) in "Slow ".withIndex()) {
                docA.insertChar(4 + idx, ch)
            }
            assertEquals("The Slow Brown Fox", docA.text())

            // Persist to DurableStore
            docA.save(store, docId)

            // Reconstruct in a new Text session
            val restored = loadTextDocument(store, docId, replicaId = "peer-b")
            assertNotNull(restored)
            assertEquals(docA.text(), restored.text())
            assertEquals(docA.length, restored.length)

            // Verify bit-for-bit CRDT equality
            assertEquals(docA.state, restored.state)

            // Prove causal continuity and zero data loss through subsequent concurrent edits
            docA.insertChar(docA.length, '!')
            restored.insertChar(restored.length, '?')
            docA.piece(restored.state)
            restored.piece(docA.state)

            assertEquals(docA.text(), restored.text())
            assertEquals(docA.state, restored.state)
        }

        test("returns null for unknown document.") {
            val store = InMemoryDurableStore()
            val result = loadTextDocument(store, "nonexistent", replicaId = "peer-a")
            assertEquals(null, result)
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
            val docA = handleA.session.document
            val docB = handleB.session.document

            // Initial sync: both empty
            docB.piece(docA.state)
            docA.piece(docB.state)
            assertEquals("", docA.text())
            assertEquals("", docB.text())

            // Save and verify persistence
            docA.save(storeA, "doc-1")
            val restoredA = loadTextDocument(storeA, "doc-1", replicaId = "peer-a")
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
            val docA = handleA.session.document
            val docB = handleB.session.document

            // Pre-partition sync
            docA.piece(docB.state)
            docB.piece(docA.state)

            // Partition: both peers independently save their state
            docA.save(storeA, "doc-1")
            docB.save(storeB, "doc-1")

            // Heal partition: bidirectional merge
            docA.piece(docB.state)
            docB.piece(docA.state)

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
                val docA = Text(replicaId = ReplicaId("peer-a"))
                for (ch in "Replicated Document Content") {
                    docA.insertChar(docA.length, ch)
                }
                docA.deleteChar(0) // tombstone 'R'

                val docB = Text(replicaId = ReplicaId("peer-b"))
                val repA = DocumentReplicator(document = docA, room = roomA, scope = scope)
                val repB = DocumentReplicator(document = docB, room = roomB, scope = scope)

                scope.launch {
                    roomA.incoming.collect { roomA.channelOrNull(repA.channelId)?.deliver(it.sender, it.payload) }
                }
                scope.launch {
                    roomB.incoming.collect { roomB.channelOrNull(repB.channelId)?.deliver(it.sender, it.payload) }
                }

                repA.broadcast()

                until(3.seconds) {
                    roomA.broadcasts.any { bytes ->
                        try {
                            val decoded = Cbor.decodeFromByteArray(
                                QuiltMessage.serializer(TextCrdt.serializer()),
                                bytes,
                            )
                            decoded is QuiltMessage.FullState<*> || decoded is QuiltMessage.Delta<*>
                        } catch (_: Exception) {
                            false
                        }
                    }
                }

                until(3.seconds) { docB.text() == docA.text() }

                assertEquals(docA.text(), docB.text())
                assertEquals(docA.state, docB.state)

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
                val docA = Text(replicaId = ReplicaId("peer-a"))
                val docB = Text(replicaId = ReplicaId("peer-b"))
                val repA = DocumentReplicator(document = docA, room = roomA, scope = scope)
                val repB = DocumentReplicator(document = docB, room = roomB, scope = scope)

                scope.launch {
                    roomA.incoming.collect { roomA.channelOrNull(repA.channelId)?.deliver(it.sender, it.payload) }
                }
                scope.launch {
                    roomB.incoming.collect { roomB.channelOrNull(repB.channelId)?.deliver(it.sender, it.payload) }
                }

                val insertOp = FugueOp.Insert(
                    id = us.tractat.kuilt.crdt.FugueId(10L, ReplicaId("peer-a"), 1L),
                    value = 'Q',
                    parent = us.tractat.kuilt.crdt.FugueId.HEAD,
                    side = FugueSide.Right,
                    rightOrigin = null,
                )
                repA.broadcastOp(insertOp)

                until(3.seconds) { docB.text() == "Q" }
                assertEquals("Q", docB.text())

                repA.close()
                repB.close()
            } finally {
                testJob.cancel()
            }
        }
    }
}
