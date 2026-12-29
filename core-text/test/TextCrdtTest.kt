package io.github.ptitjes.lava.core.text

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.LavaCbor
import io.github.ptitjes.lava.core.text.crdt.ReversibleDeletions
import io.github.ptitjes.lava.core.text.crdt.UndoableFugue
import io.github.ptitjes.lava.core.text.md.MdBlock
import io.github.ptitjes.lava.core.text.md.MdSpan
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val TextCrdtTest by testSuite {

    testSuite("ReversibleDeletions CRDT and Semilattice Semantics") {
        test("isDeleted and deletingPeers work in O(1) time across peers.") {
            val peerA = ReplicaId("peer-a")
            val peerB = ReplicaId("peer-b")
            val id1 = FugueId(1L, peerA, 1L)
            val id2 = FugueId(2L, peerA, 2L)

            var deletions = ReversibleDeletions.empty<FugueId>()
            assertFalse(deletions.isDeleted(id1))
            assertEquals(emptySet(), deletions.deletingPeers(id1))

            val (del1, patch1) = deletions.delete(peerA, 10L, id1)
            deletions = del1
            assertTrue(deletions.isDeleted(id1))
            assertEquals(setOf(peerA), deletions.deletingPeers(id1))
            assertFalse(deletions.isDeleted(id2))

            // Delta-mutator equivalence
            assertEquals(deletions, ReversibleDeletions.empty<FugueId>().piece(patch1.delta))

            // Peer B also deletes id1
            val (del2, patch2) = deletions.delete(peerB, 11L, id1)
            deletions = del2
            assertTrue(deletions.isDeleted(id1))
            assertEquals(setOf(peerA, peerB), deletions.deletingPeers(id1))

            // Peer A undeletes id1 -> id1 remains deleted because Peer B still deleted it
            val (undelA, patchUndelA) = deletions.undelete(peerA, 12L, id1)
            deletions = undelA
            assertTrue(deletions.isDeleted(id1))
            assertEquals(setOf(peerB), deletions.deletingPeers(id1))

            // Peer B undeletes id1 -> id1 is now active again
            val (undelB, patchUndelB) = deletions.undelete(peerB, 13L, id1)
            deletions = undelB
            assertFalse(deletions.isDeleted(id1))
            assertEquals(emptySet(), deletions.deletingPeers(id1))
        }

        test("ReversibleDeletions satisfies join-semilattice invariants.") {
            val peerA = ReplicaId("peer-a")
            val peerB = ReplicaId("peer-b")
            val peerC = ReplicaId("peer-c")
            val id = FugueId(1L, peerA, 1L)

            val d1 = ReversibleDeletions.of(id, peerA, deleted = true, lamport = 1L)
            val d2 = ReversibleDeletions.of(id, peerB, deleted = true, lamport = 2L)
            val d3 = ReversibleDeletions.of(id, peerC, deleted = false, lamport = 3L)

            // Idempotence: a.piece(a) == a
            assertEquals(d1, d1.piece(d1))

            // Commutativity: a.piece(b) == b.piece(a)
            assertEquals(d1.piece(d2), d2.piece(d1))

            // Associativity: (a.piece(b)).piece(c) == a.piece(b.piece(c))
            assertEquals((d1.piece(d2)).piece(d3), d1.piece(d2.piece(d3)))
        }

        test("ReversibleDeletions purge removes records during compaction.") {
            val peerA = ReplicaId("peer-a")
            val id1 = FugueId(1L, peerA, 1L)
            val id2 = FugueId(2L, peerA, 2L)

            val (del, _) = ReversibleDeletions.empty<FugueId>()
                .delete(peerA, 1L, id1).first
                .delete(peerA, 2L, id2)

            assertEquals(setOf(id1, id2), del.allDeleted())
            val purged = del.purge(setOf(id1))
            assertEquals(setOf(id2), purged.allDeleted())
            assertFalse(purged.isDeleted(id1))
            assertTrue(purged.isDeleted(id2))
        }
    }

    testSuite("UndoableFugue Insertion After Deletion Fix") {
        test("Inserting at entityIndex 0 after deleting first character places new character before deleted character.") {
            val peerA = ReplicaId("peer-a")
            var fugue = UndoableFugue.empty<Char>()

            // Type "abc"
            val (f1, opA) = fugue.insertAt(peerA, 0, 'a')
            val (f2, _) = f1.insertAt(peerA, 1, 'b')
            val (f3, _) = f2.insertAt(peerA, 2, 'c')
            fugue = f3
            assertEquals(listOf('a', 'b', 'c'), fugue.toList())

            // Delete 'a' by FugueId
            val (fDel, _) = fugue.delete(peerA, 10L, opA.id)
            fugue = fDel
            assertEquals(listOf('b', 'c'), fugue.toList())

            // Insert 'x' at entityIndex 0 (before deleted 'a')
            val (fIns, _) = fugue.insertAt(peerA, 0, 'x')
            fugue = fIns
            assertEquals(listOf('x', 'b', 'c'), fugue.toList())

            // Undelete 'a'
            val (fUndel, _) = fugue.undelete(peerA, 20L, opA.id)
            fugue = fUndel
            assertEquals(listOf('x', 'a', 'b', 'c'), fugue.toList())
        }

        test("baseSequence remains free of permanent FugueOp.Remove operations.") {
            val peerA = ReplicaId("peer-a")
            var fugue = UndoableFugue.empty<Char>()
            val (f1, opH) = fugue.insertAt(peerA, 0, 'h')
            val (f2, _) = f1.insertAt(peerA, 1, 'i')
            fugue = f2

            val (fDel, _) = fugue.delete(peerA, 10L, opH.id)
            assertEquals(1, fDel.size) // 1 visible item ('i')
            assertEquals(2, fDel.baseSequence.size) // base sequence still has 2 items ('h', 'i')
        }
    }

    testSuite("TextCrdt Pure CRDT and Delta-Mutator Law") {
        val peerA = ReplicaId("peer-a")
        val peerB = ReplicaId("peer-b")

        test("insertChar satisfies priorState.piece(patch.delta) == newState.") {
            val state0 = TextCrdt.empty()
            val res1 = state0.insertChar(peerA, 0, 'H')
            assertEquals("H", res1.state.text())
            assertEquals(res1.state, state0.piece(res1.patch.delta))

            val res2 = res1.state.insertChar(peerA, 1, 'i')
            assertEquals("Hi", res2.state.text())
            assertEquals(res2.state, res1.state.piece(res2.patch.delta))
        }

        test("insertText satisfies priorState.piece(patch.delta) == newState.") {
            val state0 = TextCrdt.empty()
            val res = state0.insertText(peerA, 0, "Hello World")
            assertEquals("Hello World", res.state.text())
            assertEquals(11, res.value.size)
            assertEquals(res.state, state0.piece(res.patch.delta))
        }

        test("deleteById and undeleteById satisfy priorState.piece(patch.delta) == newState.") {
            val ins = TextCrdt.empty().insertText(peerA, 0, "Hello")
            val state0 = ins.state
            val charEId = ins.value[1] // 'e'
            val res = state0.deleteById(peerA, charEId)
            assertEquals("Hllo", res.state.text())
            assertTrue(res.value)
            assertEquals(res.state, state0.piece(res.patch.delta))

            val resUndel = res.state.undeleteById(peerA, charEId)
            assertEquals("Hello", resUndel.state.text())
            assertEquals(resUndel.state, res.state.piece(resUndel.patch.delta))
        }

        test("insertChar at entityIndex after tombstone resolves origin against baseSequence.") {
            val ins = TextCrdt.empty().insertText(peerA, 0, "abc")
            // Delete 'b' (entityIndex 1)
            val afterDel = ins.state.deleteById(peerA, ins.value[1]).state
            assertEquals("ac", afterDel.text())
            assertEquals(3, afterDel.entityCount)

            // Insert 'x' at entityIndex 1 (immediately after 'a', before deleted 'b')
            val afterIns = afterDel.insertChar(peerA, 1, 'x')
            assertEquals("axc", afterIns.state.text())
            assertEquals(afterIns.state, afterDel.piece(afterIns.patch.delta))

            // Undelete 'b' -> 'x' was inserted before 'b', so result is "axbc"
            val afterUndel = afterIns.state.undeleteById(peerA, ins.value[1]).state
            assertEquals("axbc", afterUndel.text())
        }

        test("TextCrdt satisfies join-semilattice invariants.") {
            val s1 = TextCrdt.empty().insertText(peerA, 0, "A").state
            val s2 = TextCrdt.empty().insertText(peerB, 0, "B").state
            val s3 = TextCrdt.empty().insertText(ReplicaId("peer-c"), 0, "C").state

            // Idempotence
            assertEquals(s1, s1.piece(s1))

            // Commutativity
            assertEquals(s1.piece(s2), s2.piece(s1))

            // Associativity
            assertEquals((s1.piece(s2)).piece(s3), s1.piece(s2.piece(s3)))
        }

        test("Monotonic Lamport clock advances automatically without external parameters.") {
            var state = TextCrdt.empty()
            assertEquals(0L, state.maxLamport())

            val res1 = state.insertText(peerA, 0, "abc")
            state = res1.state
            assertTrue(state.maxLamport() >= 3L)

            val initialLamport = state.maxLamport()
            val bId = res1.value[1]
            val res2 = state.deleteById(peerA, bId)
            state = res2.state
            assertEquals(initialLamport + 1L, state.maxLamport())

            val res3 = state.undeleteById(peerA, bId)
            state = res3.state
            assertEquals(initialLamport + 2L, state.maxLamport())
        }
    }

    testSuite("Text Stateful Session, Undo/Redo, and Coalescing") {
        test("Basic typing and single-step undo and redo.") {
            val session = Text(ReplicaId("peer-a"))
            session.edit { insert(0, "Helo") }
            session.flushActiveGroup()
            assertEquals("Helo", session.currentView.text())

            // Correct typo: insert 'l' at index 3
            session.edit { insert(3, "l") }
            assertEquals("Hello", session.currentView.text())

            // Undo typing 'l'
            val undoRes = session.undo()
            assertTrue(undoRes)
            assertEquals("Helo", session.currentView.text())

            // Redo typing 'l'
            val redoRes = session.redo()
            assertTrue(redoRes)
            assertEquals("Hello", session.currentView.text())
        }

        test("Undoing deletion restores character.") {
            val session = Text(ReplicaId("peer-a"))
            session.edit { insert(0, "Hello World") }
            session.flushActiveGroup()

            session.edit { delete(5..5) } // remove space
            assertEquals("HelloWorld", session.currentView.text())

            session.undo()
            assertEquals("Hello World", session.currentView.text())
        }

        test("750ms Keystroke coalescing groups contiguous typing.") {
            var fakeTime = 1000L
            val session = Text(replicaId = ReplicaId("peer-a"), clock = { fakeTime })

            session.edit { insert(0, "a") }
            fakeTime += 100L
            session.edit { insert(1, "b") }
            fakeTime += 100L
            session.edit { insert(2, "c") }

            // All 3 keystrokes coalesce into 1 undo group
            assertEquals(1, session.undoStackDepth())
            assertEquals("abc", session.currentView.text())

            session.undo()
            assertEquals("", session.currentView.text())

            session.redo()
            assertEquals("abc", session.currentView.text())

            // Now wait > 750ms
            fakeTime += 800L
            session.edit { insert(3, "d") }
            assertEquals(2, session.undoStackDepth())
            assertEquals("abcd", session.currentView.text())

            session.undo()
            assertEquals("abc", session.currentView.text())
        }

        test("edit(coalesce = false) batches multiple operations into a single atomic undo group.") {
            val session = Text(ReplicaId("peer-a"))
            session.edit(coalesce = false) {
                insert(0, "First")
                insert(5, " Second")
                delete(0..<5)
            }

            assertEquals(" Second", session.currentView.text())
            assertEquals(1, session.undoStackDepth())

            session.undo()
            assertEquals("", session.currentView.text())

            session.redo()
            assertEquals(" Second", session.currentView.text())
        }

        test("Multi-peer concurrent editing and selective undo.") {
            val peerA = ReplicaId("peer-a")
            val peerB = ReplicaId("peer-b")

            val docA = Text(peerA)
            docA.edit { insert(0, "hello") }
            docA.flushActiveGroup()

            // Replicate to B
            val docB = Text(peerB, initialState = docA.currentState)

            // Peer B deletes "ll" at index 2..4
            docB.edit(coalesce = false) { delete(2..<4) }
            assertEquals("heo", docB.currentView.text())
            docB.flushActiveGroup()

            // Concurrently, Peer A types " world" at index 5
            docA.edit { insert(5, " world") }
            assertEquals("hello world", docA.currentView.text())
            docA.flushActiveGroup()

            // Merge B into A and A into B
            docA.piece(docB.currentState)
            docB.piece(docA.currentState)

            assertEquals("heo world", docA.currentView.text())
            assertEquals("heo world", docB.currentView.text())

            // Peer B undos their deletion -> "hello world"
            val undoB = docB.undo()
            assertTrue(undoB)
            assertEquals("hello world", docB.currentView.text())

            // Sync docB into docA
            docA.piece(docB.currentState)
            assertEquals("hello world", docA.currentView.text())
        }

        test("Concurrent multi-peer deletions require both peers to undo before reviving.") {
            val peerA = ReplicaId("peer-a")
            val peerB = ReplicaId("peer-b")

            var crdtA = TextCrdt.empty()
            val insRes = crdtA.insertText(peerA, 0, "ABC")
            crdtA = insRes.state
            var crdtB = crdtA
            val charId = insRes.value[1] // 'B'

            // Both peers delete 'B' concurrently on TextCrdt directly
            val delA = crdtA.deleteById(peerA, charId)
            crdtA = delA.state
            val delB = crdtB.deleteById(peerB, charId)
            crdtB = delB.state

            crdtA = crdtA.piece(crdtB)
            crdtB = crdtB.piece(crdtA)
            assertEquals("AC", crdtA.text())
            assertEquals("AC", crdtB.text())
            assertEquals(setOf(peerA, peerB), crdtA.deletingPeers(charId))

            // Peer A undos deletion -> still deleted because Peer B still deleted it
            val undelA = crdtA.undeleteById(peerA, charId)
            crdtA = undelA.state
            assertEquals("AC", crdtA.text())
            assertEquals(setOf(peerB), crdtA.deletingPeers(charId))

            crdtB = crdtB.piece(undelA.patch.delta)
            assertEquals("AC", crdtB.text())

            // Peer B undos deletion -> restored to "ABC"
            val undelB = crdtB.undeleteById(peerB, charId)
            crdtB = undelB.state
            assertEquals("ABC", crdtB.text())

            crdtA = crdtA.piece(undelB.patch.delta)
            assertEquals("ABC", crdtA.text())
        }
    }

    testSuite("Causal Compaction and Semilattice Invariants") {
        test("TextCrdt.compact emits minimal FugueOp.Compact delta and purges ReversibleDeletions.") {
            val peerA = ReplicaId("peer-a")
            val insResult = TextCrdt.empty().insertText(peerA, 0, "Hello World!")
            var text = insResult.state
            val insertedIds = insResult.value

            assertEquals("Hello World!", text.text())
            assertEquals(12, text.length)
            assertEquals(12, text.baseSequence.size)

            // Delete " World!" (indices 5..<12) by ID -> leaving "Hello"
            for (i in 5 until 12) {
                text = text.deleteById(peerA, insertedIds[i]).state
            }
            assertEquals("Hello", text.text())
            assertEquals(5, text.length)
            assertEquals(12, text.baseSequence.size)
            assertEquals(7, text.deletions.allDeleted().size)

            // Before compaction, causal dots/floor reflect base Fugue
            assertEquals(text.baseSequence.causalDots(), text.causalDots())
            assertEquals(text.baseSequence.causalFloor(), text.causalFloor())

            // Create a stable version vector that covers the inserted characters
            val vector = VersionVector(mapOf(peerA to 100L))
            val (compactedText, patch) = text.compact(vector, vector, vector)
            assertNotNull(compactedText)
            assertNotNull(patch)

            // Delta patch contains only FugueOp.Compact
            val compactOps = patch.delta.baseSequence.operations().filterIsInstance<us.tractat.kuilt.crdt.FugueOp.Compact>().toList()
            assertTrue(compactOps.isNotEmpty())
            assertTrue(patch.delta.deletions.records.isEmpty())

            // Compacted state has purged tombstones and cleared ReversibleDeletions for compacted elements
            assertEquals("Hello", compactedText.text())
            assertEquals(5, compactedText.length)
            assertEquals(5, compactedText.baseSequence.size)
            assertTrue(compactedText.deletions.records.isEmpty())
        }

        test("Uncompacted deleted elements remain in baseSequence and remain undoable.") {
            val peerA = ReplicaId("peer-a")
            val session = Text(peerA)

            session.edit { insert(0, "StableUnstable") }
            session.flushActiveGroup()

            // Delete "Unstable"
            session.edit(coalesce = false) { delete(6..<14) }
            assertEquals("Stable", session.currentView.text())
            session.flushActiveGroup()

            // Uncompacted deletion is undoable
            val undoRes = session.undo()
            assertTrue(undoRes)
            assertEquals("StableUnstable", session.currentView.text())

            // Redo deletion
            val redoRes = session.redo()
            assertTrue(redoRes)
            assertEquals("Stable", session.currentView.text())
        }

        test("Compacted peer and uncompacted peer satisfy commutativity, associativity, and idempotence.") {
            val peerA = ReplicaId("peer-a")
            val peerB = ReplicaId("peer-b")

            val insA = TextCrdt.empty().insertText(peerA, 0, "CompactedText")
            var docA = insA.state
            val ids = insA.value

            // Peer A deletes "Text" (indices 9..<13) and compacts it
            for (i in 9 until 13) {
                docA = docA.deleteById(peerA, ids[i]).state
            }
            val vector = VersionVector(mapOf(peerA to 100L))
            val (compactedA, _) = docA.compact(vector, vector, vector)
            assertNotNull(compactedA)

            // Peer B has an uncompacted state (just inserted and deleted without compacting)
            var docB = insA.state
            for (i in 9 until 13) {
                docB = docB.deleteById(peerB, ids[i]).state
            }

            // Commutativity: a.piece(b) == b.piece(a)
            val mergedAB = compactedA.piece(docB)
            val mergedBA = docB.piece(compactedA)
            assertEquals(mergedAB.text(), mergedBA.text())
            assertEquals(mergedAB.baseSequence, mergedBA.baseSequence)
            assertEquals(mergedAB.deletions, mergedBA.deletions)
            assertEquals(mergedAB, mergedBA)

            // Idempotence: a.piece(a) == a
            assertEquals(compactedA, compactedA.piece(compactedA))

            // Associativity: (a.piece(b)).piece(c) == a.piece(b.piece(c))
            var docC = TextCrdt.empty()
            docC = docC.insertChar(peerB, 0, 'Z').state
            val assoc1 = (compactedA.piece(docB)).piece(docC)
            val assoc2 = compactedA.piece(docB.piece(docC))
            assertEquals(assoc1, assoc2)
        }
    }

    testSuite("CBOR encoding and decoding") {
        @Serializable
        data class UnrelatedPayload(val foo: String, val count: Int)

        test("round-trips empty TextCrdt snapshot cleanly with LavaCbor.") {
            val empty = TextCrdt.empty()
            val encoded = TextCrdt.encode(empty)
            val decoded = TextCrdt.decode(encoded)

            assertEquals(empty, decoded)
            assertTrue(decoded.isEmpty())
            assertEquals("", decoded.text())
        }

        test("round-trips non-empty TextCrdt snapshot with insertions and deletions cleanly with LavaCbor.") {
            val peerA = ReplicaId("peer-a")
            val peerB = ReplicaId("peer-b")
            val inserted = TextCrdt.empty().insertText(peerA, 0, "Hello World!")
            val state = inserted.state.deleteById(peerB, inserted.value[5]).state

            val encoded = TextCrdt.encode(state)
            val decoded = TextCrdt.decode(encoded)

            assertEquals(state, decoded)
            assertEquals("HelloWorld!", decoded.text())
            assertEquals(setOf(peerB), decoded.deletingPeers(inserted.value[5]))
        }

        test("rejects non-empty RichTextCrdt CBOR payload instead of returning empty TextCrdt.") {
            val mdDoc = MdRichText(replicaId = ReplicaId("peer-a"))
            mdDoc.edit { insert(0, "Rich text content") }
            val richBytes = RichTextCrdt.encode(mdDoc.currentState, MdBlock.serializer(), MdSpan.serializer())

            assertFailsWith<SerializationException> {
                TextCrdt.decode(richBytes)
            }
        }

        test("rejects empty RichTextCrdt CBOR payload instead of returning empty TextCrdt.") {
            val emptyRich = RichTextCrdt.empty<MdBlock, MdSpan>()
            val richBytes = RichTextCrdt.encode(emptyRich, MdBlock.serializer(), MdSpan.serializer())

            assertFailsWith<SerializationException> {
                TextCrdt.decode(richBytes)
            }
        }

        test("rejects unrelated CBOR map instead of returning empty TextCrdt.") {
            val bytes = LavaCbor.encodeToByteArray(UnrelatedPayload.serializer(), UnrelatedPayload("bar", 42))

            assertFailsWith<SerializationException> {
                TextCrdt.decode(bytes)
            }
        }

        test("rejects empty CBOR map instead of returning empty TextCrdt.") {
            val bytes = LavaCbor.encodeToByteArray(MapSerializer(String.serializer(), String.serializer()), emptyMap())

            assertFailsWith<SerializationException> {
                TextCrdt.decode(bytes)
            }
        }

        test("rejects raw Fugue<Char> CBOR payload without TextCrdt envelope.") {
            val (fugue, _) = Fugue.empty<Char>().insertAt(ReplicaId("peer-a"), 0, 'A')
            val rawBytes = LavaCbor.encodeToByteArray(Fugue.wireSerializer(Char.serializer()), fugue)

            assertFailsWith<SerializationException> {
                TextCrdt.decode(rawBytes)
            }
        }

        test("rejects corrupted non-CBOR bytes.") {
            val garbage = byteArrayOf(0xFF.toByte(), 0x01, 0x02, 0x03)

            assertFailsWith<SerializationException> {
                TextCrdt.decode(garbage)
            }
        }
    }
}
