package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val UndoManagerTest by testSuite {

    testSuite("UndoStack bounds") {
        test("caps the undo stack at 200 groups.") {
            val manager = UndoManager()
            var ts = 0L
            repeat(250) {
                manager.record(
                    UndoEntry(
                        editType = EditType.INSERT,
                        fugueId = FugueId(lamport = it.toLong(), replicaId = ReplicaId("peer"), seq = 1L),
                        value = 'a',
                        index = it,
                        timestamp = ts,
                    ),
                )
                ts += COALESCE_WINDOW_MS + 1
                manager.flushActiveGroup()
            }
            assertEquals(MAX_UNDO_GROUPS, manager.undoStackDepth())
        }
    }

    testSuite("Keystroke coalescing") {
        test("rapid consecutive keystrokes coalesce into a single group.") {
            val manager = UndoManager()
            val ts = 1000L
            manager.record(
                UndoEntry(EditType.INSERT, FugueId(1, ReplicaId("p"), 1), 'h', 0, ts),
            )
            manager.record(
                UndoEntry(EditType.INSERT, FugueId(2, ReplicaId("p"), 2), 'e', 0, ts + 100),
            )
            manager.record(
                UndoEntry(EditType.INSERT, FugueId(3, ReplicaId("p"), 3), 'l', 0, ts + 200),
            )
            manager.flushActiveGroup()
            assertEquals(1, manager.undoStackDepth())
        }

        test("caret jumps break the coalescing group.") {
            val manager = UndoManager()
            val ts = 1000L
            manager.record(
                UndoEntry(EditType.INSERT, FugueId(1, ReplicaId("p"), 1), 'a', 0, ts),
            )
            // Jump from index 0 to index 5 — not contiguous
            manager.record(
                UndoEntry(EditType.INSERT, FugueId(2, ReplicaId("p"), 2), 'b', 5, ts + 100),
            )
            manager.flushActiveGroup()
            assertEquals(2, manager.undoStackDepth())
        }

        test("edit type changes break the coalescing group.") {
            val manager = UndoManager()
            val ts = 1000L
            manager.record(
                UndoEntry(EditType.INSERT, FugueId(1, ReplicaId("p"), 1), 'a', 0, ts),
            )
            manager.record(
                UndoEntry(EditType.DELETE, FugueId(1, ReplicaId("p"), 1), 'a', 0, ts + 100),
            )
            manager.flushActiveGroup()
            assertEquals(2, manager.undoStackDepth())
        }

        test("formatting actions break the coalescing group and form their own atomic group.") {
            val manager = UndoManager()
            val ts = 1000L
            manager.record(
                UndoEntry(EditType.INSERT, FugueId(1, ReplicaId("p"), 1), 'a', 0, ts),
            )
            manager.record(
                UndoEntry(
                    editType = EditType.FORMAT,
                    fugueId = FugueId(2, ReplicaId("p"), 2),
                    spanId = "bold-1",
                    startAnchorId = FugueId(2, ReplicaId("p"), 2),
                    endAnchorId = FugueId(3, ReplicaId("p"), 3),
                    payload = "bold",
                    timestamp = ts + 50,
                ),
            )
            manager.record(
                UndoEntry(EditType.INSERT, FugueId(4, ReplicaId("p"), 4), 'b', 1, ts + 100),
            )
            manager.flushActiveGroup()
            assertEquals(3, manager.undoStackDepth())
        }

        test("inactivity window longer than 750ms breaks the group.") {
            val manager = UndoManager()
            val ts = 1000L
            manager.record(
                UndoEntry(EditType.INSERT, FugueId(1, ReplicaId("p"), 1), 'a', 0, ts),
            )
            manager.record(
                UndoEntry(EditType.INSERT, FugueId(2, ReplicaId("p"), 2), 'b', 1, ts + 800),
            )
            manager.flushActiveGroup()
            assertEquals(2, manager.undoStackDepth())
        }
    }

    testSuite("Topological text inversion and multi-peer deletion tracking with DocumentSequence") {
        test("multi-peer simulation: Peer A types hello, Peer B deletes ll concurrently while Peer A types world, Peer B undos -> hello world converges deterministically.") {
            val seqA = DocumentSequence(replicaId = "peer-a")
            val seqB = DocumentSequence(replicaId = "peer-b")

            for (ch in "hello") {
                seqA.insertAt(seqA.length(), ch)
            }
            seqB.merge(seqA)
            assertEquals("hello", seqB.text())

            // Peer B deletes "ll"
            seqB.removeAt(2) // removes first 'l'
            seqB.removeAt(2) // removes second 'l'
            assertEquals("heo", seqB.text())

            // Concurrently Peer A types " world"
            for (ch in " world") {
                seqA.insertAt(seqA.length(), ch)
            }
            assertEquals("hello world", seqA.text())

            // Sync
            seqA.merge(seqB)
            seqB.merge(seqA)
            assertEquals("heo world", seqA.text())
            assertEquals("heo world", seqB.text())

            // Peer B undos deletion
            assertTrue(seqB.undo())
            assertEquals("hello world", seqB.text())

            // Sync to Peer A
            seqA.merge(seqB)
            assertEquals("hello world", seqA.text())
            assertEquals("hello world", seqB.text())
        }

        test("concurrent deletions from multiple peers require all peers to undo before character revives.") {
            val seqA = DocumentSequence(replicaId = "peer-a")
            val seqB = DocumentSequence(replicaId = "peer-b")

            seqA.insertAt(0, 'X')
            seqB.merge(seqA)

            // Both peers delete 'X' concurrently
            seqA.removeAt(0)
            seqB.removeAt(0)

            seqA.merge(seqB)
            seqB.merge(seqA)
            assertEquals("", seqA.text())
            assertEquals("", seqB.text())

            // Peer A undos deletion — but Peer B's deletion is still active
            assertTrue(seqA.undo())
            assertEquals("", seqA.text()) // still deleted because Peer B deletingPeers contains peer-b

            seqB.merge(seqA)
            assertEquals("", seqB.text())

            // Now Peer B also undos deletion
            assertTrue(seqB.undo())
            assertEquals("X", seqB.text())

            seqA.merge(seqB)
            assertEquals("X", seqA.text())
        }
    }

    testSuite("Undo and Redo") {
        test("undoing a typing burst removes the entire word.") {
            val seq = DocumentSequence(replicaId = "peer-a")
            seq.insertAt(0, 'H')
            seq.insertAt(1, 'i')
            assertEquals("Hi", seq.text())

            assertTrue(seq.undo())
            assertEquals("", seq.text())
        }

        test("redo restores the undone text.") {
            val seq = DocumentSequence(replicaId = "peer-a")
            seq.insertAt(0, 'H')
            seq.insertAt(1, 'i')
            seq.undo()
            assertEquals("", seq.text())

            assertTrue(seq.redo())
            assertEquals("Hi", seq.text())
        }

        test("new local edits clear the redo stack.") {
            val seq = DocumentSequence(replicaId = "peer-a")
            seq.insertAt(0, 'A')
            seq.undo()
            assertTrue(seq.undoManager.canRedo())

            seq.insertAt(0, 'B')
            assertFalse(seq.undoManager.canRedo())
        }

        test("undo returns false when stack is empty.") {
            val seq = DocumentSequence(replicaId = "peer-a")
            assertFalse(seq.undo())
        }

        test("redo returns false when stack is empty.") {
            val seq = DocumentSequence(replicaId = "peer-a")
            assertFalse(seq.redo())
        }

        test("multiple undo groups step back in logical increments.") {
            val seq = DocumentSequence(replicaId = "peer-a")
            // Type "Hi"
            seq.insertAt(0, 'H')
            seq.insertAt(1, 'i')
            // Force a new group by waiting
            seq.undoManager.flushActiveGroup()

            // Type "!" at a different index to create a new group
            seq.insertAt(2, '!')
            seq.undoManager.flushActiveGroup()

            assertEquals("Hi!", seq.text())

            // Undo "!"
            assertTrue(seq.undo())
            assertEquals("Hi", seq.text())

            // Undo "Hi"
            assertTrue(seq.undo())
            assertEquals("", seq.text())
        }
    }

    testSuite("DocumentSequence integration") {
        test("insertAt returns a valid FugueId.") {
            val seq = DocumentSequence(replicaId = "peer-a")
            val id = seq.insertAt(0, 'x')
            assertTrue(id.lamport > 0)
        }

        test("removeAt returns the tombstoned FugueId.") {
            val seq = DocumentSequence(replicaId = "peer-a")
            seq.insertAt(0, 'x')
            val id = seq.removeAt(0)
            assertTrue(id != null)
            assertEquals("", seq.text())
        }

        test("text() returns the visible content after inserts.") {
            val seq = DocumentSequence(replicaId = "peer-a")
            seq.insertAt(0, 'a')
            seq.insertAt(1, 'b')
            seq.insertAt(2, 'c')
            assertEquals("abc", seq.text())
        }

        test("length() returns the visible character count.") {
            val seq = DocumentSequence(replicaId = "peer-a")
            assertEquals(0, seq.length())
            seq.insertAt(0, 'a')
            assertEquals(1, seq.length())
        }
    }
}
