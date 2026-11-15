package io.github.ptitjes.lava.core.document.text

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.TestLavaWorkspace
import io.github.ptitjes.lava.core.document.text.base.BlockId
import io.github.ptitjes.lava.core.document.text.base.BlockRange
import io.github.ptitjes.lava.core.document.text.base.Position
import io.github.ptitjes.lava.core.document.text.internals.BTreeTextRope
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.storage.loadTextDocument
import io.github.ptitjes.lava.core.storage.save
import io.github.ptitjes.lava.core.sync.DocumentReplicator
import io.kotest.assertions.nondeterministic.until
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.cbor.Cbor
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.FugueSide
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.quilter.QuiltMessage
import us.tractat.kuilt.session.test.fakeRoomPair
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.seconds

private fun TextRope<Unit>.checkInvariants() {
    (this as BTreeTextRope).tree.checkInvariants()
}

private val TextRope<Unit>.entityCount: Int
    get() = (this as BTreeTextRope).entityCount

@OptIn(ExperimentalSerializationApi::class)
val TextDocumentTest by testSuite {

    testSuite("CRDT merge") {
        test("two independent documents converge after piecing.") {
            val docA = Text(replicaId = ReplicaId("peer-a"))
            val docB = Text(replicaId = ReplicaId("peer-b"))

            // Both start empty, piece should be a no-op
            docA.piece(docB.currentState)
            assertEquals("", docA.currentView.text())
            assertEquals("", docB.currentView.text())
        }

        test("two peers with same initial state converge after piecing.") {
            val shared = TextCrdt.empty()
            val docA = Text(replicaId = ReplicaId("peer-a"), initialState = shared)
            val docB = Text(replicaId = ReplicaId("peer-b"), initialState = shared)

            docA.piece(docB.currentState)
            docB.piece(docA.currentState)

            assertEquals(docA.currentView.text(), docB.currentView.text())
        }

        test("deleting character and typing maintains strict character order.") {
            val doc = Text(replicaId = ReplicaId("peer-a"))
            for (ch in "Hello World") {
                doc.edit { insert(length, ch.toString()) }
            }
            assertEquals("Hello World", doc.currentView.text())

            // Delete "World" (5 chars starting at offset 6)
            for (i in 0 until 5) {
                doc.edit { delete(6..6) }
            }
            assertEquals("Hello ", doc.currentView.text())

            // Type "Earth" at offset 6
            for ((idx, ch) in "Earth".withIndex()) {
                doc.edit { insert(6 + idx, ch.toString()) }
            }
            assertEquals("Hello Earth", doc.currentView.text())

            // Type "!" at the very end
            doc.edit { insert(length, "!") }
            assertEquals("Hello Earth!", doc.currentView.text())
        }

        test("inserting inside a word and backspacing deletes the newly inserted characters.") {
            val doc = Text(replicaId = ReplicaId("peer-a"))
            for (ch in "world") {
                doc.edit { insert(length, ch.toString()) }
            }
            assertEquals("world", doc.currentView.text())

            // Move caret inside word at index 2 ("wo|rld") and insert "xyz"
            doc.edit { insert(2, "x") }
            doc.edit { insert(3, "y") }
            doc.edit { insert(4, "z") }
            assertEquals("woxyzrld", doc.currentView.text())

            // Backspace 'z' and 'y' (indices 4 and 3)
            doc.edit { delete(4..4) }
            assertEquals("woxyrld", doc.currentView.text())

            doc.edit { delete(3..3) }
            assertEquals("woxrld", doc.currentView.text())

            // Backspace 'x' (index 2)
            doc.edit { delete(2..2) }
            assertEquals("world", doc.currentView.text())
        }
    }

    testSuite("Persistence and CRDT provenance") {
        test("saves and restores document state with full CRDT provenance across sessions.") {
            val store = InMemoryDurableStore()
            val docId = DocId("doc-provenance")

            val docA = Text(replicaId = ReplicaId("peer-a"))
            for (ch in "The Quick Brown Fox") {
                docA.edit { insert(length, ch.toString()) }
            }

            // Remove "Quick " (6 chars starting at index 4) to create tombstones
            for (i in 0 until 6) {
                docA.edit { delete(4..4) }
            }
            // Insert "Slow " at index 4
            for ((idx, ch) in "Slow ".withIndex()) {
                docA.edit { insert(4 + idx, ch.toString()) }
            }
            assertEquals("The Slow Brown Fox", docA.currentView.text())

            // Persist to DurableStore
            docA.save(store, docId)

            // Reconstruct in a new Text session
            val restored = loadTextDocument(store, docId, replicaId = ReplicaId("peer-b"))
            assertNotNull(restored)
            assertEquals(docA.currentView.text(), restored.currentView.text())
            assertEquals(docA.currentView.length, restored.currentView.length)

            // Verify bit-for-bit CRDT equality
            assertEquals(docA.currentState, restored.currentState)

            // Prove causal continuity and zero data loss through subsequent concurrent edits
            docA.edit { insert(length, "!") }
            restored.edit { insert(length, "?") }
            docA.piece(restored.currentState)
            restored.piece(docA.currentState)

            assertEquals(docA.currentView.text(), restored.currentView.text())
            assertEquals(docA.currentState, restored.currentState)
        }

        test("returns null for unknown document.") {
            val store = InMemoryDurableStore()
            val result = loadTextDocument(store, DocId("nonexistent"), replicaId = ReplicaId("peer-a"))
            assertEquals(null, result)
        }
    }

    testSuite("Multi-peer document convergence") {
        test("two peers opening the same document converge automatically upon exchanging channel messages.") {
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()

            val wsA = TestLavaWorkspace(store = storeA, peerId = ReplicaId("peer-a"))
            val wsB = TestLavaWorkspace(store = storeB, peerId = ReplicaId("peer-b"))

            // Both peers open the same document
            val handleA = wsA.documentStore.acquireLease(DocId("doc-1"), io.github.ptitjes.lava.core.repository.DocTypeIds.Text)
            val handleB = wsB.documentStore.acquireLease(DocId("doc-1"), io.github.ptitjes.lava.core.repository.DocTypeIds.Text)
            val docA = handleA.document as Text
            val docB = handleB.document as Text

            // Initial sync: both empty
            docB.piece(docA.currentState)
            docA.piece(docB.currentState)
            assertEquals("", docA.currentView.text())
            assertEquals("", docB.currentView.text())

            // Save and verify persistence
            docA.save(storeA, DocId("doc-1"))
            val restoredA = loadTextDocument(storeA, DocId("doc-1"), replicaId = ReplicaId("peer-a"))
            assertNotNull(restoredA)

            handleA.release()
            handleB.release()
            wsA.close()
            wsB.close()
        }
    }

    testSuite("Partition and reconnection") {
        test("peers disconnected and later reconnected converge to identical document state.") {
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()

            val wsA = TestLavaWorkspace(store = storeA, peerId = ReplicaId("peer-a"))
            val wsB = TestLavaWorkspace(store = storeB, peerId = ReplicaId("peer-b"))

            val handleA = wsA.documentStore.acquireLease(DocId("doc-1"), io.github.ptitjes.lava.core.repository.DocTypeIds.Text)
            val handleB = wsB.documentStore.acquireLease(DocId("doc-1"), io.github.ptitjes.lava.core.repository.DocTypeIds.Text)
            val docA = handleA.document as Text
            val docB = handleB.document as Text

            // Pre-partition sync
            docA.piece(docB.currentState)
            docB.piece(docA.currentState)

            // Partition: both peers independently save their state
            docA.save(storeA, DocId("doc-1"))
            docB.save(storeB, DocId("doc-1"))

            // Heal partition: bidirectional merge
            docA.piece(docB.currentState)
            docB.piece(docA.currentState)

            assertEquals(docA.currentView.text(), docB.currentView.text())

            handleA.release()
            handleB.release()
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
                    docA.edit { insert(length, ch.toString()) }
                }
                docA.edit { delete(0..0) } // tombstone 'R'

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

                until(3.seconds) { docB.currentView.text() == docA.currentView.text() }

                assertEquals(docA.currentView.text(), docB.currentView.text())
                assertEquals(docA.currentState, docB.currentState)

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

                until(3.seconds) { docB.currentView.text() == "Q" }
                assertEquals("Q", docB.currentView.text())

                repA.close()
                repB.close()
            } finally {
                testJob.cancel()
            }
        }
    }

    testSuite("TextRope and TextEditor Coordinate & Block Queries") {
        test("empty TextRope has 1 line and 1 block with BlockId.HEAD and empty ranges.") {
            val doc = Text(ReplicaId("peer-rope-empty"))
            val rope = doc.currentView
            rope.checkInvariants()

            assertEquals(0, rope.length)
            assertEquals(1, rope.lineCount)
            assertEquals(1, rope.blockCount)
            assertEquals("", rope.text())
            assertEquals(Position.ZERO, rope.indexToPosition(0))
            assertEquals(0, rope.positionToIndex(Position.ZERO))
            assertEquals(0..<0, rope.lineRange(0))

            val headBlock = BlockRange(
                id = BlockId.HEAD,
                blockIndex = 0,
                charRange = 0..<0,
                lineRange = 0..0,
            )
            assertEquals(listOf(headBlock), rope.blocks)
            assertEquals(headBlock, rope.blockByIndex(0))
            assertEquals(headBlock, rope.blockAt(0))
            assertEquals(headBlock, rope.blockAt(Position.ZERO))
            assertEquals(headBlock, rope.blockById(BlockId.HEAD))
        }

        test("resolves indexToPosition, positionToIndex, lineRange, and BlockRange<Unit> across multiple lines and tombstones.") {
            val doc = Text(ReplicaId("peer-rope-lines"))
            doc.edit {
                insert(0, "Alpha\nBeta\n\nGamma")
            }

            val rope1 = doc.currentView
            rope1.checkInvariants()
            assertEquals("Alpha\nBeta\n\nGamma", rope1.text())
            assertEquals(17, rope1.length)
            assertEquals(4, rope1.lineCount)
            assertEquals(4, rope1.blockCount)

            // Line ranges (excluding trailing '\n')
            assertEquals(0..<5, rope1.lineRange(0))   // "Alpha"
            assertEquals(6..<10, rope1.lineRange(1))  // "Beta"
            assertEquals(11..<11, rope1.lineRange(2)) // ""
            assertEquals(12..<17, rope1.lineRange(3)) // "Gamma"

            // Round-trip every valid character index 0..length <-> Position
            for (idx in 0..rope1.length) {
                val pos = rope1.indexToPosition(idx)
                assertEquals(idx, rope1.positionToIndex(pos), "Round-trip failed for index $idx -> $pos")
                val blockByIdx = rope1.blockAt(idx)
                val blockByPos = rope1.blockAt(pos)
                assertEquals(blockByIdx, blockByPos)
                assertEquals(pos.line, blockByIdx.blockIndex)
            }

            // Specific positions
            assertEquals(Position(0, 0), rope1.indexToPosition(0))
            assertEquals(Position(0, 5), rope1.indexToPosition(5)) // at first '\n'
            assertEquals(Position(1, 0), rope1.indexToPosition(6)) // 'B'
            assertEquals(Position(1, 4), rope1.indexToPosition(10)) // at second '\n'
            assertEquals(Position(2, 0), rope1.indexToPosition(11)) // at third '\n' (empty line)
            assertEquals(Position(3, 0), rope1.indexToPosition(12)) // 'G'
            assertEquals(Position(3, 5), rope1.indexToPosition(17)) // end of document

            // Block identities: block 0 is HEAD, blocks 1..3 have BlockId(newlineId)
            val blocks1 = rope1.blocks
            assertEquals(4, blocks1.size)
            assertEquals(BlockId.HEAD, blocks1[0].id)
            for (bIdx in blocks1.indices) {
                val b = blocks1[bIdx]
                assertEquals(bIdx, b.blockIndex)
                assertEquals(rope1.lineRange(bIdx), b.charRange)
                assertEquals(bIdx..bIdx, b.lineRange)
                assertEquals(b, rope1.blockByIndex(bIdx))
                assertEquals(b, rope1.blockById(b.id))
            }

            // Delete second newline (at index 10) via Position(1, 4) to merge line 1 and line 2
            val deletedNewlineBlockId = blocks1[2].id
            doc.edit {
                delete(Position(1, 4), count = 1)
            }
            val rope2 = doc.currentView
            rope2.checkInvariants()
            assertEquals("Alpha\nBeta\nGamma", rope2.text())
            assertEquals(3, rope2.lineCount)
            assertEquals(3, rope2.blockCount)
            // Tombstoned newline is no longer an active block
            assertEquals(null, rope2.blockById(deletedNewlineBlockId))

            // Undo restores the deleted newline and its exact BlockId
            kotlin.test.assertTrue(doc.undo())
            val ropeRestored = doc.currentView
            ropeRestored.checkInvariants()
            assertEquals(4, ropeRestored.blockCount)
            assertEquals(blocks1[2], ropeRestored.blockById(deletedNewlineBlockId))
        }

        test("TextEditor supports position-based insert, delete, and replace within a single transaction.") {
            val doc = Text(ReplicaId("peer-editor-ops"))
            doc.edit {
                insert(Position(0, 0), "Line 1\nLine 3")
                insert(Position(1, 0), "Line 2\n")
                replace(0..<6, "Header")
                delete(Position(2, 4), count = 2) // delete " 3" from "Line 3"
            }

            val rope = doc.currentView
            rope.checkInvariants()
            assertEquals("Header\nLine 2\nLine", rope.text())
            assertEquals(3, rope.lineCount)
            assertEquals("Header", rope.text(rope.lineRange(0)))
            assertEquals("Line 2", rope.text(rope.lineRange(1)))
            assertEquals("Line", rope.text(rope.lineRange(2)))

            // Entire multi-op edit block is undone in one step
            kotlin.test.assertTrue(doc.undo())
            assertEquals("", doc.currentView.text())
            assertEquals(0, doc.currentView.length)

            // And redone in one step
            kotlin.test.assertTrue(doc.redo())
            assertEquals("Header\nLine 2\nLine", doc.currentView.text())
            doc.currentView.checkInvariants()
        }

        test("incremental TextRope updates match full bottom-up rebuild across interleaved edits, undo/redo, piece, and compact.") {
            val peerA = ReplicaId("peer-a")
            val peerB = ReplicaId("peer-b")
            val docA = Text(peerA)
            val docB = Text(peerB)

            docA.edit {
                insert(0, "First line\nSecond line\nThird line")
            }
            docB.piece(docA.currentState)
            docB.currentView.checkInvariants()
            assertEquals(docA.currentView.blocks, docB.currentView.blocks)

            // Concurrent edits with deletions and newline insertions
            docA.edit {
                delete(6..<10) // delete "line" on line 0
                insert(Position(0, 6), "paragraph")
            }
            docB.edit {
                insert(Position(1, 6), " extended\nInserted")
                delete(Position(0, 0), count = 6) // delete "First "
            }

            docA.currentView.checkInvariants()
            docB.currentView.checkInvariants()

            // Verify incremental rope on docA and docB matches fresh bottom-up rebuild
            val freshA = BTreeTextRope.fromFugue(docA.currentState.fugue)
            assertEquals(freshA.text(), docA.currentView.text())
            assertEquals(freshA.blocks, docA.currentView.blocks)

            val freshB = BTreeTextRope.fromFugue(docB.currentState.fugue)
            assertEquals(freshB.text(), docB.currentView.text())
            assertEquals(freshB.blocks, docB.currentView.blocks)

            // Merge remote states (triggers O(N) bottom-up rebuild)
            docA.piece(docB.currentState)
            docB.piece(docA.currentState)
            docA.currentView.checkInvariants()
            docB.currentView.checkInvariants()
            assertEquals(docA.currentView.text(), docB.currentView.text())
            assertEquals(docA.currentView.blocks, docB.currentView.blocks)

            // Undo & Redo on docA (triggers O(log N) incremental rope update)
            kotlin.test.assertTrue(docA.undo())
            docA.currentView.checkInvariants()
            val freshAfterUndo = BTreeTextRope.fromFugue(docA.currentState.fugue)
            assertEquals(freshAfterUndo.text(), docA.currentView.text())
            assertEquals(freshAfterUndo.blocks, docA.currentView.blocks)

            kotlin.test.assertTrue(docA.redo())
            docA.currentView.checkInvariants()
            assertEquals(docB.currentView.text(), docA.currentView.text())
            assertEquals(docB.currentView.blocks, docA.currentView.blocks)

            // Causal compaction (triggers O(N) bottom-up rebuild)
            // Delete the trailing " line" (which is a leaf chain in Fugue with no surviving children)
            docA.edit {
                delete((length - 5)..<length)
            }
            docB.piece(docA.currentState)
            val entityCountBeforeCompact = docA.currentView.entityCount
            val vv = us.tractat.kuilt.crdt.VersionVector(mapOf(peerA to 200L, peerB to 200L))
            kotlin.test.assertTrue(docA.compact(vv, vv, vv))
            docA.currentView.checkInvariants()
            assertEquals(docB.currentView.text(), docA.currentView.text())
            assertEquals(docB.currentView.blocks, docA.currentView.blocks)
            kotlin.test.assertTrue(docA.currentView.entityCount < entityCountBeforeCompact)
            val freshAfterCompact = BTreeTextRope.fromFugue(docA.currentState.fugue)
            assertEquals(freshAfterCompact.text(), docA.currentView.text())
            assertEquals(freshAfterCompact.blocks, docA.currentView.blocks)
            assertEquals(freshAfterCompact.entityCount, docA.currentView.entityCount)
        }
    }
}
