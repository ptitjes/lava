package io.github.ptitjes.lava.core.document.text

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.UndoManager
import io.github.ptitjes.lava.core.document.UndoOperation
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.text.iterator

private enum class TestEditType {
    INSERT,
    DELETE,
    FORMAT,
}

private data class TestUndoEntry(
    override val kind: TestEditType,
    override val index: Int,
    override val timestamp: Long,
    override val text: String? = null,
    val fugueId: FugueId? = null,
    val value: Char? = null,
) : UndoOperation<TestEditType>

val UndoManagerTest by testSuite {

    testSuite("UndoStack bounds") {
        test("caps the undo stack at 200 groups.") {
            val manager = UndoManager<TestUndoEntry, TestEditType>()
            var ts = 0L
            repeat(250) {
                manager.record(
                    TestUndoEntry(
                        kind = TestEditType.INSERT,
                        fugueId = FugueId(lamport = it.toLong(), replicaId = ReplicaId("peer"), seq = 1L),
                        value = 'a',
                        text = "a",
                        index = it,
                        timestamp = ts,
                    ),
                )
                ts += 750L + 1
                manager.flushActiveGroup()
            }
            assertEquals(200, manager.undoStackDepth())
        }
    }

    testSuite("Keystroke coalescing") {
        test("rapid consecutive keystrokes coalesce into a single group.") {
            val manager = UndoManager<TestUndoEntry, TestEditType>()
            val ts = 1000L
            manager.record(
                TestUndoEntry(TestEditType.INSERT, 0, ts, "h", FugueId(1, ReplicaId("p"), 1), 'h'),
            )
            manager.record(
                TestUndoEntry(TestEditType.INSERT, 1, ts + 100, "e", FugueId(2, ReplicaId("p"), 2), 'e'),
            )
            manager.record(
                TestUndoEntry(TestEditType.INSERT, 2, ts + 200, "l", FugueId(3, ReplicaId("p"), 3), 'l'),
            )
            manager.flushActiveGroup()
            assertEquals(1, manager.undoStackDepth())
        }

        test("caret jumps break the coalescing group.") {
            val manager = UndoManager<TestUndoEntry, TestEditType>()
            val ts = 1000L
            manager.record(
                TestUndoEntry(TestEditType.INSERT, 0, ts, "a", FugueId(1, ReplicaId("p"), 1), 'a'),
            )
            // Jump from index 0 to index 5 — not contiguous
            manager.record(
                TestUndoEntry(TestEditType.INSERT, 5, ts + 100, "b", FugueId(2, ReplicaId("p"), 2), 'b'),
            )
            manager.flushActiveGroup()
            assertEquals(2, manager.undoStackDepth())
        }

        test("edit type changes break the coalescing group.") {
            val manager = UndoManager<TestUndoEntry, TestEditType>()
            val ts = 1000L
            manager.record(
                TestUndoEntry(TestEditType.INSERT, 0, ts, "a", FugueId(1, ReplicaId("p"), 1), 'a'),
            )
            manager.record(
                TestUndoEntry(TestEditType.DELETE, 0, ts + 100, "a", FugueId(1, ReplicaId("p"), 1), 'a'),
            )
            manager.flushActiveGroup()
            assertEquals(2, manager.undoStackDepth())
        }

        test("formatting actions break the coalescing group and form their own atomic group.") {
            val manager = UndoManager<TestUndoEntry, TestEditType>()
            val ts = 1000L
            manager.record(
                TestUndoEntry(TestEditType.INSERT, 0, ts, "a", FugueId(1, ReplicaId("p"), 1), 'a'),
            )
            manager.record(
                TestUndoEntry(
                    kind = TestEditType.FORMAT,
                    fugueId = FugueId(2, ReplicaId("p"), 2),
                    index = 0,
                    text = null,
                    timestamp = ts + 50,
                ),
            )
            manager.record(
                TestUndoEntry(TestEditType.INSERT, 1, ts + 100, "b", FugueId(4, ReplicaId("p"), 4), 'b'),
            )
            manager.flushActiveGroup()
            assertEquals(3, manager.undoStackDepth())
        }

        test("inactivity window longer than 750ms breaks the group.") {
            val manager = UndoManager<TestUndoEntry, TestEditType>()
            val ts = 1000L
            manager.record(
                TestUndoEntry(TestEditType.INSERT, 0, ts, "a", FugueId(1, ReplicaId("p"), 1), 'a'),
            )
            manager.record(
                TestUndoEntry(TestEditType.INSERT, 1, ts + 800, "b", FugueId(2, ReplicaId("p"), 2), 'b'),
            )
            manager.flushActiveGroup()
            assertEquals(2, manager.undoStackDepth())
        }

        test("word boundary (whitespace/punctuation) breaks insertion burst.") {
            val manager = UndoManager<TestUndoEntry, TestEditType>()
            val ts = 1000L
            manager.record(
                TestUndoEntry(TestEditType.INSERT, 0, ts, "h", FugueId(1, ReplicaId("p"), 1), 'h'),
            )
            manager.record(
                TestUndoEntry(TestEditType.INSERT, 1, ts + 50, "i", FugueId(2, ReplicaId("p"), 2), 'i'),
            )
            manager.record(
                TestUndoEntry(TestEditType.INSERT, 2, ts + 100, " ", FugueId(3, ReplicaId("p"), 3), ' '),
            )
            manager.record(
                TestUndoEntry(TestEditType.INSERT, 3, ts + 150, "t", FugueId(4, ReplicaId("p"), 4), 't'),
            )
            manager.flushActiveGroup()
            assertEquals(2, manager.undoStackDepth())
        }
    }

    testSuite("Transactional grouping") {
        test("transact groups multiple operations atomically into a single group.") {
            val manager = UndoManager<TestUndoEntry, TestEditType>()
            val ts = 1000L
            manager.transact {
                manager.record(TestUndoEntry(TestEditType.INSERT, 0, ts, "a", FugueId(1, ReplicaId("p"), 1), 'a'))
                manager.record(TestUndoEntry(TestEditType.INSERT, 5, ts + 100, "b", FugueId(2, ReplicaId("p"), 2), 'b'))
                manager.record(TestUndoEntry(TestEditType.DELETE, 2, ts + 200, "c", FugueId(3, ReplicaId("p"), 3), 'c'))
            }
            assertEquals(1, manager.undoStackDepth())
        }
    }

    testSuite("Topological text inversion and multi-peer deletion tracking with Text") {
        test("multi-peer simulation: Peer A types hello, Peer B deletes ll concurrently while Peer A types world, Peer B undos -> hello world converges deterministically.") {
            val seqA = Text(replicaId = ReplicaId("peer-a"))
            val seqB = Text(replicaId = ReplicaId("peer-b"))

            for (ch in "hello") {
                seqA.edit { insert(length, ch.toString()) }
            }
            seqB.piece(seqA.currentState)
            assertEquals("hello", seqB.currentRope.text())

            // Peer B deletes "ll"
            seqB.edit { delete(2..2) } // removes first 'l'
            seqB.edit { delete(2..2) } // removes second 'l'
            assertEquals("heo", seqB.currentRope.text())

            // Concurrently Peer A types " world"
            for (ch in " world") {
                seqA.edit { insert(length, ch.toString()) }
            }
            assertEquals("hello world", seqA.currentRope.text())

            // Sync
            seqA.piece(seqB.currentState)
            seqB.piece(seqA.currentState)
            assertEquals("heo world", seqA.currentRope.text())
            assertEquals("heo world", seqB.currentRope.text())

            // Peer B undos deletion
            assertTrue(seqB.undo())
            assertEquals("hello world", seqB.currentRope.text())

            // Sync to Peer A
            seqA.piece(seqB.currentState)
            assertEquals("hello world", seqA.currentRope.text())
            assertEquals("hello world", seqB.currentRope.text())
        }

        test("concurrent deletions from multiple peers require all peers to undo before character revives.") {
            val seqA = Text(replicaId = ReplicaId("peer-a"))
            val seqB = Text(replicaId = ReplicaId("peer-b"))

            seqA.edit { insert(0, "X") }
            seqB.piece(seqA.currentState)

            // Both peers delete 'X' concurrently
            seqA.edit { delete(0..0) }
            seqB.edit { delete(0..0) }

            seqA.piece(seqB.currentState)
            seqB.piece(seqA.currentState)
            assertEquals("", seqA.currentRope.text())
            assertEquals("", seqB.currentRope.text())

            // Peer A undos deletion — but Peer B's deletion is still active
            assertTrue(seqA.undo())
            assertEquals("", seqA.currentRope.text()) // still deleted because Peer B deletion is still active

            seqB.piece(seqA.currentState)
            assertEquals("", seqB.currentRope.text())

            // Now Peer B also undos deletion
            assertTrue(seqB.undo())
            assertEquals("X", seqB.currentRope.text())

            seqA.piece(seqB.currentState)
            assertEquals("X", seqA.currentRope.text())
        }
    }

    testSuite("Undo and Redo with Text") {
        test("undoing an insertion removes the text.") {
            val doc = Text(replicaId = ReplicaId("peer-a"))
            doc.edit { insert(0, "H") }
            doc.edit { insert(1, "i") }
            doc.flushActiveGroup()
            assertEquals("Hi", doc.currentRope.text())

            assertTrue(doc.undo())
            assertEquals("", doc.currentRope.text())
        }

        test("redoing restores the undone text.") {
            val doc = Text(replicaId = ReplicaId("peer-a"))
            doc.edit { insert(0, "H") }
            doc.edit { insert(1, "i") }
            doc.flushActiveGroup()

            doc.undo()
            assertEquals("", doc.currentRope.text())

            assertTrue(doc.redo())
            assertEquals("Hi", doc.currentRope.text())
        }

        test("new local edits clear the redo stack.") {
            val doc = Text(replicaId = ReplicaId("peer-a"))
            doc.edit { insert(0, "A") }
            doc.flushActiveGroup()

            doc.undo()
            assertTrue(doc.canRedo())

            doc.edit { insert(0, "B") }
            doc.flushActiveGroup()
            assertFalse(doc.canRedo())
        }

        test("undo returns false when stack is empty.") {
            val doc = Text(replicaId = ReplicaId("peer-a"))
            assertFalse(doc.undo())
        }

        test("redo returns false when stack is empty.") {
            val doc = Text(replicaId = ReplicaId("peer-a"))
            assertFalse(doc.redo())
        }
    }
}
