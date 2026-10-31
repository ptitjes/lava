package io.github.ptitjes.lava.core.richtext

import de.infix.testBalloon.framework.core.testSuite
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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
        test("Inserting at visible index 0 after deleting first character places new character at index 0.") {
            val peerA = ReplicaId("peer-a")
            var fugue = UndoableFugue.empty<Char>()

            // Type "abc"
            val (f1, opA) = fugue.insertAt(peerA, 0, 'a')
            val (f2, opB) = f1.insertAt(peerA, 1, 'b')
            val (f3, opC) = f2.insertAt(peerA, 2, 'c')
            fugue = f3
            assertEquals(listOf('a', 'b', 'c'), fugue.toList())

            // Delete 'a' at visible index 0
            val (fDel, _) = fugue.delete(peerA, 10L, opA.id)
            fugue = fDel
            assertEquals(listOf('b', 'c'), fugue.toList())

            // Insert 'x' at visible index 0 (before 'b')
            val (fIns, opX) = fugue.insertAt(peerA, 0, 'x')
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
            val (f1, _) = fugue.insertAt(peerA, 0, 'h')
            val (f2, _) = f1.insertAt(peerA, 1, 'i')
            fugue = f2

            val (fDel, _) = fugue.delete(peerA, 10L, fugue.idAt(0)!!)
            assertEquals(1, fDel.size) // active sequence has 1 item ('i')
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

        test("deleteChar and deleteById satisfy priorState.piece(patch.delta) == newState.") {
            val state0 = TextCrdt.empty().insertText(peerA, 0, "Hello").state
            val res = state0.deleteChar(peerA, 1) // remove 'e'
            assertEquals("Hllo", res.state.text())
            assertNotNull(res.value)
            assertEquals(res.state, state0.piece(res.patch.delta))

            val resUndel = res.state.undeleteById(peerA, res.value)
            assertEquals("Hello", resUndel.state.text())
            assertEquals(resUndel.state, res.state.piece(resUndel.patch.delta))
        }

        test("deleteRange satisfies priorState.piece(patch.delta) == newState.") {
            val state0 = TextCrdt.empty().insertText(peerA, 0, "Hello World").state
            val res = state0.deleteRange(peerA, 5, 11) // delete " World"
            assertEquals("Hello", res.state.text())
            assertEquals(6, res.value.size)
            assertEquals(res.state, state0.piece(res.patch.delta))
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
            val res2 = state.deleteChar(peerA, 1)
            state = res2.state
            assertEquals(initialLamport + 1L, state.maxLamport())

            val res3 = state.undeleteById(peerA, res2.value!!)
            state = res3.state
            assertEquals(initialLamport + 2L, state.maxLamport())
        }
    }

    testSuite("Text Stateful Session, Undo/Redo, and Coalescing") {
        test("Basic typing and single-step undo and redo.") {
            val session = Text(ReplicaId("peer-a"))
            session.insertText(0, "Helo")
            session.flushActiveGroup()
            assertEquals("Helo", session.text())

            // Correct typo: insert 'l' at index 3
            session.insertChar(3, 'l')
            assertEquals("Hello", session.text())

            // Undo typing 'l'
            val undoRes = session.undo()
            assertTrue(undoRes)
            assertEquals("Helo", session.text())

            // Redo typing 'l'
            val redoRes = session.redo()
            assertTrue(redoRes)
            assertEquals("Hello", session.text())
        }

        test("Undoing deletion restores character.") {
            val session = Text(ReplicaId("peer-a"))
            session.insertText(0, "Hello World")
            session.flushActiveGroup()

            session.deleteChar(5) // remove space
            assertEquals("HelloWorld", session.text())

            session.undo()
            assertEquals("Hello World", session.text())
        }

        test("750ms Keystroke coalescing groups contiguous typing.") {
            var fakeTime = 1000L
            val session = Text(replicaId = ReplicaId("peer-a"), clock = { fakeTime })

            session.insertChar(0, 'a')
            fakeTime += 100L
            session.insertChar(1, 'b')
            fakeTime += 100L
            session.insertChar(2, 'c')

            // All 3 keystrokes coalesce into 1 undo group
            assertEquals(1, session.undoStackDepth())
            assertEquals("abc", session.text())

            session.undo()
            assertEquals("", session.text())

            session.redo()
            assertEquals("abc", session.text())

            // Now wait > 750ms
            fakeTime += 800L
            session.insertChar(3, 'd')
            assertEquals(2, session.undoStackDepth())
            assertEquals("abcd", session.text())

            session.undo()
            assertEquals("abc", session.text())
        }

        test("transact batches multiple operations into a single atomic undo group.") {
            val session = Text(ReplicaId("peer-a"))
            session.transact {
                session.insertText(0, "First")
                session.insertText(5, " Second")
                session.deleteRange(0, 5)
            }

            assertEquals(" Second", session.text())
            assertEquals(1, session.undoStackDepth())

            session.undo()
            assertEquals("", session.text())

            session.redo()
            assertEquals(" Second", session.text())
        }

        test("Multi-peer concurrent editing and selective undo.") {
            val peerA = ReplicaId("peer-a")
            val peerB = ReplicaId("peer-b")

            val docA = Text(peerA)
            docA.insertText(0, "hello")
            docA.flushActiveGroup()

            // Replicate to B
            val docB = Text(peerB, initialState = docA.state)

            // Peer B deletes "ll" at index 2..4
            docB.deleteRange(2, 4)
            assertEquals("heo", docB.text())
            docB.flushActiveGroup()

            // Concurrently, Peer A types " world" at index 5
            docA.insertText(5, " world")
            assertEquals("hello world", docA.text())
            docA.flushActiveGroup()

            // Merge B into A and A into B
            docA.piece(docB.state)
            docB.piece(docA.state)

            assertEquals("heo world", docA.text())
            assertEquals("heo world", docB.text())

            // Peer B undos their deletion -> "hello world"
            val undoB = docB.undo()
            assertTrue(undoB)
            assertEquals("hello world", docB.text())

            // Sync docB into docA
            docA.piece(docB.state)
            assertEquals("hello world", docA.text())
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
            var text = TextCrdt.empty()

            // Insert "Hello World!"
            for ((idx, ch) in "Hello World!".withIndex()) {
                text = text.insertChar(peerA, idx, ch).state
            }
            assertEquals("Hello World!", text.text())
            assertEquals(12, text.length())
            assertEquals(12, text.baseSequence.size)

            // Delete " World!" (indices 5..12) -> leaving "Hello"
            val delResult = text.deleteRange(peerA, 5, 12)
            text = delResult.state
            assertEquals("Hello", text.text())
            assertEquals(5, text.length())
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
            assertEquals(5, compactedText.length())
            assertEquals(5, compactedText.baseSequence.size)
            assertTrue(compactedText.deletions.records.isEmpty())
        }

        test("Uncompacted deleted elements remain in baseSequence and remain undoable.") {
            val peerA = ReplicaId("peer-a")
            val session = Text(peerA)

            session.insertText(0, "StableUnstable")
            session.flushActiveGroup()

            // Delete "Unstable"
            session.deleteRange(6, 14)
            assertEquals("Stable", session.text())
            session.flushActiveGroup()

            // Uncompacted deletion is undoable
            val undoRes = session.undo()
            assertTrue(undoRes)
            assertEquals("StableUnstable", session.text())

            // Redo deletion
            val redoRes = session.redo()
            assertTrue(redoRes)
            assertEquals("Stable", session.text())
        }

        test("Compacted peer and uncompacted peer satisfy commutativity, associativity, and idempotence.") {
            val peerA = ReplicaId("peer-a")
            val peerB = ReplicaId("peer-b")

            var docA = TextCrdt.empty()
            for ((idx, ch) in "CompactedText".withIndex()) {
                docA = docA.insertChar(peerA, idx, ch).state
            }

            // Peer A deletes "Text" and compacts it
            docA = docA.deleteRange(peerA, 9, 13).state
            val vector = VersionVector(mapOf(peerA to 100L))
            val (compactedA, _) = docA.compact(vector, vector, vector)
            assertNotNull(compactedA)

            // Peer B has an uncompacted state (just inserted and deleted without compacting)
            var docB = TextCrdt.empty()
            for ((idx, ch) in "CompactedText".withIndex()) {
                docB = docB.insertChar(peerA, idx, ch).state
            }
            docB = docB.deleteRange(peerB, 9, 13).state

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
}
