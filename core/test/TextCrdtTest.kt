package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import kotlinx.serialization.cbor.Cbor
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

val TextCrdtTest by testSuite {

    testSuite("Pure CRDT mutation methods") {
        test("insertAt and removeAt return Pair with new immutable state and result.") {
            val replica = ReplicaId("peer-a")
            var state = TextCrdt.empty()

            val (s1, id1) = state.insertAt(replica, 0, 'H')
            val (s2, id2) = s1.insertAt(replica, 1, 'i')
            state = s2

            assertEquals("Hi", state.text())
            assertEquals(2, state.length())
            assertEquals(2, state.fullSequence.size)

            // Remove 'H' at index 0
            val (s3, removedId) = state.removeAt(replica, 1L, 0, "peer-a")
            assertEquals(id1, removedId)
            state = s3

            assertEquals("i", state.text())
            assertEquals(1, state.length())
            assertEquals(2, state.fullSequence.size) // fullSequence retains inserted node

            // Undelete 'H'
            val (s4, undeleted) = state.undeleteText(replica, 2L, id1, "peer-a")
            assertTrue(undeleted)
            state = s4

            assertEquals("Hi", state.text())
            assertEquals(2, state.length())

            // Out-of-bounds remove returns null and unchanged state
            val (s5, nullId) = state.removeAt(replica, 3L, 99, "peer-a")
            assertNull(nullId)
            assertEquals("Hi", s5.text())
        }

        test("discrete FugueOp apply updates fullSequence and active sequence.") {
            val replica = ReplicaId("peer-a")
            var state = TextCrdt.empty()
            val (s1, _) = state.insertAt(replica, 0, 'A')
            state = s1

            val (newFugue, insertOp) = state.fullSequence.insertAt(replica, 1, 'B')
            val (s2, changed) = state.apply(insertOp)
            assertTrue(changed)
            assertEquals("AB", s2.text())

            val removeOp = FugueOp.Remove<Char>(insertOp.id)
            val (s3, removeChanged) = s2.apply(removeOp)
            assertTrue(removeChanged)
            assertEquals("A", s3.text())
        }
    }

    testSuite("Semilattice properties (piece)") {
        test("satisfies commutativity, associativity, and idempotence.") {
            val replicaA = ReplicaId("peer-a")
            val replicaB = ReplicaId("peer-b")

            val (baseA, idA) = TextCrdt.empty().insertAt(replicaA, 0, 'X')
            val (baseB, idB) = TextCrdt.empty().insertAt(replicaB, 0, 'Y')

            val (delA, _) = baseA.deleteText(replicaA, 1L, idA, "peer-a")
            val (delB, _) = baseB.deleteText(replicaB, 1L, idB, "peer-b")

            // Commutativity: a.piece(b) == b.piece(a)
            val mergedAB = delA.piece(delB)
            val mergedBA = delB.piece(delA)
            assertEquals(mergedAB.text(), mergedBA.text())
            assertEquals(mergedAB.fullSequence, mergedBA.fullSequence)
            assertEquals(mergedAB.deletions.entries, mergedBA.deletions.entries)
            assertEquals(mergedAB, mergedBA)

            // Idempotence: a.piece(a) == a
            val idempA = delA.piece(delA)
            assertEquals(delA, idempA)

            // Associativity: (a.piece(b)).piece(c) == a.piece(b.piece(c))
            val (stateC, _) = TextCrdt.empty().insertAt(replicaA, 0, 'Z')
            val assoc1 = (delA.piece(delB)).piece(stateC)
            val assoc2 = delA.piece(delB.piece(stateC))
            assertEquals(assoc1, assoc2)
        }
    }

    testSuite("Multi-peer concurrent deletion resolution") {
        test("character remains hidden until all deleting peers undelete.") {
            val replicaA = ReplicaId("peer-a")
            val replicaB = ReplicaId("peer-b")

            var state = TextCrdt.empty()
            val (s1, charId) = state.insertAt(replicaA, 0, 'X')
            state = s1
            assertEquals("X", state.text())

            // Peer A and Peer B both concurrently delete character 'X'
            val (stateDelA, _) = state.deleteText(replicaA, 1L, charId, "peer-a")
            val (stateDelB, _) = state.deleteText(replicaB, 1L, charId, "peer-b")

            val merged = stateDelA.piece(stateDelB)
            assertEquals("", merged.text())
            assertEquals(setOf("peer-a", "peer-b"), merged.deletingPeers(charId))
            assertTrue(merged.isDeleted(charId))

            // Peer A undeletes character 'X' (e.g. via local Undo)
            val (stateUndelA, _) = merged.undeleteText(replicaA, 2L, charId, "peer-a")
            // Character should STILL be hidden because Peer B has not undeleted it
            assertEquals("", stateUndelA.text())
            assertEquals(setOf("peer-b"), stateUndelA.deletingPeers(charId))
            assertTrue(stateUndelA.isDeleted(charId))

            // Peer B also undeletes character 'X'
            val (stateUndelB, _) = stateUndelA.undeleteText(replicaB, 2L, charId, "peer-b")
            // Now character reappears!
            assertEquals("X", stateUndelB.text())
            assertEquals(emptySet(), stateUndelB.deletingPeers(charId))
            assertFalse(stateUndelB.isDeleted(charId))
        }
    }

    testSuite("Serialization round-trip") {
        test("encodes and decodes TextCrdt with deletions and fullSequence.") {
            val replica = ReplicaId("peer-a")
            var state = TextCrdt.empty()
            val (s1, id1) = state.insertAt(replica, 0, 'A')
            val (s2, id2) = s1.insertAt(replica, 1, 'B')
            val (s3, _) = s2.deleteText(replica, 1L, id1, "peer-a")

            val encoded = TextCrdt.encode(s3)
            val decoded = TextCrdt.decode(encoded)

            assertEquals(s3.text(), decoded.text())
            assertEquals(s3.length(), decoded.length())
            assertEquals(s3.fullSequence, decoded.fullSequence)
            assertEquals(s3.deletions.entries, decoded.deletions.entries)
            assertEquals(s3, decoded)
        }
    }

    testSuite("Deletions and subsequent insertions preserve order") {
        test("deleting character and inserting does not misplace characters.") {
            val replica = ReplicaId("peer-a")
            var state = TextCrdt.empty()
            // Type "abc"
            state = state.insertAt(replica, 0, 'a').first
            state = state.insertAt(replica, 1, 'b').first
            state = state.insertAt(replica, 2, 'c').first
            assertEquals("abc", state.text())

            // Delete 'b' at index 1 -> leaves "ac"
            state = state.removeAt(replica, 1L, 1, "peer-a").first
            assertEquals("ac", state.text())

            // Insert 'x' at index 1 -> should become "axc"
            state = state.insertAt(replica, 1, 'x').first
            assertEquals("axc", state.text())

            // Insert 'y' at index 2 (after 'x') -> should become "axyc"
            state = state.insertAt(replica, 2, 'y').first
            assertEquals("axyc", state.text())

            // Insert 'z' at index 4 (at the end) -> should become "axycz"
            state = state.insertAt(replica, 4, 'z').first
            assertEquals("axycz", state.text())
        }

        test("inserting inside a word and backspacing deletes the newly inserted characters.") {
            val replica = ReplicaId("peer-a")
            var state = TextCrdt.empty()
            for ((idx, ch) in "hello".withIndex()) {
                state = state.insertAt(replica, idx, ch).first
            }
            assertEquals("hello", state.text())

            // Go inside the word at index 2 ("he|llo") and insert "abc" -> "heabcllo"
            state = state.insertAt(replica, 2, 'a').first
            state = state.insertAt(replica, 3, 'b').first
            state = state.insertAt(replica, 4, 'c').first
            assertEquals("heabcllo", state.text())

            // Type backspace 3 times (deleting at index 4, 3, 2)
            state = state.removeAt(replica, 1L, 4, "peer-a").first
            assertEquals("heabllo", state.text())

            state = state.removeAt(replica, 2L, 3, "peer-a").first
            assertEquals("heallo", state.text())

            state = state.removeAt(replica, 3L, 2, "peer-a").first
            assertEquals("hello", state.text())
        }
    }
}
