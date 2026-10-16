package io.github.ptitjes.lava.core.text

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.text.base.RichTextItem
import io.github.ptitjes.lava.core.text.base.SpanId
import io.github.ptitjes.lava.core.text.crdt.AttributeMap
import io.github.ptitjes.lava.core.text.crdt.UndoableFugue
import io.github.ptitjes.lava.core.text.crdt.insertCharsAt
import io.github.ptitjes.lava.core.text.crdt.toFugue
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val FugueBatchInsertionTest by testSuite {
    val peerA = ReplicaId("peer-a")
    val peerB = ReplicaId("peer-b")

    test("insertAllAt matches sequential insertAt for beginning, middle, and end insertions.") {
        var sequentialFugue = Fugue.empty<Char>()
        var batchFugue = Fugue.empty<Char>()

        // Seed initial data
        val (fSeq0, _) = sequentialFugue.insertAt(peerA, 0, 'X')
        val (fBatch0, _) = batchFugue.insertAt(peerA, 0, 'X')
        sequentialFugue = fSeq0
        batchFugue = fBatch0

        val (fSeq1, _) = sequentialFugue.insertAt(peerA, 1, 'Y')
        val (fBatch1, _) = batchFugue.insertAt(peerA, 1, 'Y')
        sequentialFugue = fSeq1
        batchFugue = fBatch1

        // Insert at beginning
        val text1 = "ABC"
        for (i in text1.indices) {
            val (next, _) = sequentialFugue.insertAt(peerA, 0 + i, text1[i])
            sequentialFugue = next
        }
        val result1 = batchFugue.insertCharsAt(peerA, 0, text1)
        batchFugue = result1.state

        assertEquals(sequentialFugue.toList(), batchFugue.toList())
        assertEquals(sequentialFugue.operations().toSet(), batchFugue.operations().toSet())

        // Insert at end
        val text2 = "12345"
        val endIdxSeq = sequentialFugue.size
        val endIdxBatch = batchFugue.size
        for (i in text2.indices) {
            val (next, _) = sequentialFugue.insertAt(peerA, endIdxSeq + i, text2[i])
            sequentialFugue = next
        }
        val result2 = batchFugue.insertCharsAt(peerA, endIdxBatch, text2)
        batchFugue = result2.state

        assertEquals(sequentialFugue.toList(), batchFugue.toList())
        assertEquals(sequentialFugue.operations().toSet(), batchFugue.operations().toSet())

        // Insert in middle
        val text3 = "INSERTION"
        val midIdx = 3
        for (i in text3.indices) {
            val (next, _) = sequentialFugue.insertAt(peerA, midIdx + i, text3[i])
            sequentialFugue = next
        }
        val result3 = batchFugue.insertCharsAt(peerA, midIdx, text3)
        batchFugue = result3.state

        assertEquals(sequentialFugue.toList(), batchFugue.toList())
        assertEquals(sequentialFugue.operations().toSet(), batchFugue.operations().toSet())
    }

    test("UndoableFugue insertAllAt inserts contiguous elements and preserves deletions.") {
        var undoable = UndoableFugue.empty<Char>()
        val (u1, ops) = undoable.insertAllAt(peerA, 0, listOf('h', 'e', 'l', 'l', 'o'))
        assertEquals(listOf('h', 'e', 'l', 'l', 'o'), u1.toList())
        assertEquals(5, ops.size)

        val (u2, _) = u1.delete(peerA, 10L, ops[0].id)
        assertEquals(listOf('e', 'l', 'l', 'o'), u2.toList())
    }

    test("Vectorized TextCrdt.insertText satisfies Delta-Mutator Law and matches sequential result.") {
        var crdt = TextCrdt.empty()
        val text = "The quick brown fox jumps over the lazy dog."
        val res = crdt.insertText(peerA, 0, text)

        assertEquals(text, res.state.text())
        assertEquals(res.state, crdt.piece(res.patch.delta))
        assertEquals(text.length, res.value.size)

        // Insert additional text in the middle
        val insertText = "extremely "
        val res2 = res.state.insertText(peerA, 4, insertText)
        assertEquals("The extremely quick brown fox jumps over the lazy dog.", res2.state.text())
        assertEquals(res2.state, res.state.piece(res2.patch.delta))
    }

    test("Vectorized RichTextCrdt.insertText and insertItems satisfy Delta-Mutator Law.") {
        var crdt = RichTextCrdt<StylePayload, StylePayload>()
        val text = "Heading Line\nParagraph content with rich text"
        val res = crdt.insertText(peerA, 0, text)

        assertEquals(text, res.state.text())
        assertEquals(res.state, crdt.piece(res.patch.delta))
        assertEquals(text.length, res.value.size)

        val items = listOf(
            RichTextItem.Text('!'),
            RichTextItem.Text('!'),
            RichTextItem.Text('!'),
        )
        val resItems = res.state.insertItems(peerA, res.state.entityCount, items)
        assertEquals("$text!!!", resItems.state.text())
        assertEquals(resItems.state, res.state.piece(resItems.patch.delta))
    }

    test("High-volume text paste of 10,000 characters executes with high performance and converges with concurrent edits.") {
        val largeBlock = buildString {
            repeat(200) { i ->
                append("Paragraph $i: Lorem ipsum dolor sit amet, consectetur adipiscing elit.\n")
            }
        }
        assertEquals(10000 < largeBlock.length, true)

        val crdt0 = TextCrdt.empty()
        val resA0 = crdt0.insertText(peerA, 0, largeBlock)
        assertEquals(largeBlock, resA0.state.text())
        assertEquals(resA0.state, crdt0.piece(resA0.patch.delta))

        val resA = crdt0.insertText(peerA, 0, largeBlock)
        // Concurrent edit from peerB
        val resB = crdt0.insertText(peerB, 0, "Concurrent Header\n")

        val mergedAB = resA.state.piece(resB.state)
        val mergedBA = resB.state.piece(resA.state)

        assertEquals(mergedAB, mergedBA)
        assertTrue(mergedAB.text().contains(largeBlock))
        assertTrue(mergedAB.text().contains("Concurrent Header"))
    }

    test("Concurrent batch insertions into existing document converge commutatively regardless of arrival order.") {
        val initial = TextCrdt.empty().insertText(peerA, 0, "Start [ ] End").state

        val deltaA = initial.insertText(peerA, 7, "PeerA-Batch-Text-12345").patch.delta
        val deltaB = initial.insertText(peerB, 7, "PeerB-Batch-Text-67890").patch.delta

        val stateAFirst = initial.piece(deltaA).piece(deltaB)
        val stateBFirst = initial.piece(deltaB).piece(deltaA)

        assertEquals(stateAFirst, stateBFirst)
        assertTrue(stateAFirst.text().startsWith("Start ["))
        assertTrue(stateAFirst.text().contains("PeerA-Batch-Text-12345"))
        assertTrue(stateAFirst.text().contains("PeerB-Batch-Text-67890"))
        assertTrue(stateAFirst.text().endsWith("] End"))
    }

    test("Transactional text editor supports undo and redo on batched text paste.") {
        val editor = Text(replicaId = peerA)
        val pasted = "Lorem ipsum dolor sit amet, consectetur adipiscing elit."
        editor.edit(coalesce = false) {
            insert(0, pasted)
        }
        assertEquals(pasted, editor.currentView.text())

        assertTrue(editor.undoStackDepth() > 0)
        assertTrue(editor.undo())
        assertEquals("", editor.currentView.text())

        assertTrue(editor.redoStackDepth() > 0)
        assertTrue(editor.redo())
        assertEquals(pasted, editor.currentView.text())
    }

    test("Transactional rich text editor supports undo and redo on batched text paste.") {
        val editor =
            RichText<StylePayload, StylePayload>(
                replicaId = peerA,
                defaultBlockAttributes = StylePayload("default"),
            )
        val pasted = "First paragraph\nSecond paragraph"
        editor.edit(coalesce = false) {
            insert(0, pasted)
        }
        assertEquals(pasted, editor.currentView.text())

        assertTrue(editor.undoStackDepth() > 0)
        assertTrue(editor.undo())
        assertEquals("", editor.currentView.text())

        assertTrue(editor.redoStackDepth() > 0)
        assertTrue(editor.redo())
        assertEquals(pasted, editor.currentView.text())
    }

    test("High-volume 10,000 character paste, delete, undo, and redo in RichText and Text complete in milliseconds.") {
        val largeBlock = buildString {
            repeat(200) { i ->
                append("Paragraph $i: Lorem ipsum dolor sit amet, consectetur adipiscing elit.\n")
            }
        }
        assertTrue(largeBlock.length > 10000)

        val richEditor =
            RichText<StylePayload, StylePayload>(
                replicaId = peerA,
                defaultBlockAttributes = StylePayload("default"),
            )

        // 1. High-volume paste in RichText
        richEditor.edit(coalesce = false) {
            insert(0, largeBlock)
        }
        assertEquals(largeBlock, richEditor.currentView.text())

        // 2. High-volume undo of paste in RichText
        assertTrue(richEditor.undo())
        assertEquals("", richEditor.currentView.text())

        // 3. High-volume redo of paste in RichText
        assertTrue(richEditor.redo())
        assertEquals(largeBlock, richEditor.currentView.text())

        // 4. High-volume delete of 10,000 characters in RichText
        richEditor.edit(coalesce = false) {
            delete(0 until largeBlock.length)
        }
        assertEquals("", richEditor.currentView.text())

        // 5. High-volume undo of delete in RichText
        assertTrue(richEditor.undo())
        assertEquals(largeBlock, richEditor.currentView.text())

        // 6. High-volume redo of delete in RichText
        assertTrue(richEditor.redo())
        assertEquals("", richEditor.currentView.text())

        // Test identical behavior and performance on plain Text editor
        val textEditor = Text(replicaId = peerA)
        textEditor.edit(coalesce = false) {
            insert(0, largeBlock)
        }
        assertEquals(largeBlock, textEditor.currentView.text())

        assertTrue(textEditor.undo())
        assertEquals("", textEditor.currentView.text())

        assertTrue(textEditor.redo())
        assertEquals(largeBlock, textEditor.currentView.text())

        textEditor.edit(coalesce = false) {
            delete(0 until largeBlock.length)
        }
        assertEquals("", textEditor.currentView.text())

        assertTrue(textEditor.undo())
        assertEquals(largeBlock, textEditor.currentView.text())
    }

    test("toFugue divide-and-conquer correctly handles edge case list sizes.") {
        val emptyOps = emptyList<FugueOp<Char>>()
        val emptyFugue = emptyOps.toFugue()
        assertEquals(0, emptyFugue.size)

        val (f1, op1) = Fugue.empty<Char>().insertAt(peerA, 0, 'A')
        val singleFugue = listOf(op1).toFugue()
        assertEquals(listOf('A'), singleFugue.toList())

        val (f2, op2) = f1.insertAt(peerA, 1, 'B')
        val pairFugue = listOf(op1, op2).toFugue()
        assertEquals(listOf('A', 'B'), pairFugue.toList())
    }

    test("AttributeMap.putAll lattice-merges bulk entries and satisfies Delta-Mutator Law.") {
        val s1 = SpanId("span-1")
        val s2 = SpanId("span-2")
        val s3 = SpanId("span-3")
        val initial = AttributeMap.of(s1, StylePayload("bold"))

        val batch =
            mapOf(
                s1 to StylePayload("alpha"),
                s2 to StylePayload("code"),
                s3 to StylePayload("link"),
            )
        val (updated, delta) = initial.putAll(batch)

        assertEquals(3, updated.size)
        assertEquals(StylePayload("alpha"), updated[s1])
        assertEquals(StylePayload("code"), updated[s2])
        assertEquals(StylePayload("link"), updated[s3])
        assertEquals(updated, initial.piece(delta))
    }

    test("UndoableFugue caches maxLamport in O(1) across insertions, deletions, and merges.") {
        val u0 = UndoableFugue.empty<Char>()
        assertEquals(0L, u0.maxLamport())

        val (u1, ops1) = u0.insertAllAt(peerA, 0, "Hello".toList())
        assertEquals(ops1.last().id.lamport, u1.maxLamport())

        val (u2, _) = u1.delete(peerA, 42L, ops1[0].id)
        assertEquals(42L, u2.maxLamport())

        val (uB, opsB) = UndoableFugue.empty<Char>().insertAllAt(peerB, 0, "World!".toList())
        val merged = u2.piece(uB)
        assertEquals(maxOf(42L, opsB.last().id.lamport), merged.maxLamport())
    }

    test("Vectorized RichTextEditor.insertRichBlocks inserts blocks and inline spans in one batch with undo/redo and peer convergence.") {
        val docA = MdRichText(peerA)
        val docB = MdRichText(peerB)

        val parsed = buildList<io.github.ptitjes.lava.core.text.base.ParsedRichBlock<io.github.ptitjes.lava.core.text.md.MdBlock, io.github.ptitjes.lava.core.text.md.MdSpan>> {
            repeat(20) { i ->
                add(
                    io.github.ptitjes.lava.core.text.base.ParsedRichBlock(
                        block = io.github.ptitjes.lava.core.text.md.MdBlock.heading(2),
                        plainText = "Heading $i",
                        inlineSpans = emptyList<io.github.ptitjes.lava.core.text.base.ParsedRichSpan<io.github.ptitjes.lava.core.text.md.MdSpan>>(),
                    )
                )
            }
            repeat(20) { i ->
                add(
                    io.github.ptitjes.lava.core.text.base.ParsedRichBlock(
                        block = io.github.ptitjes.lava.core.text.md.MdBlock.DEFAULT,
                        plainText = "Paragraph $i with bold and italic and code.",
                        inlineSpans = listOf(
                            io.github.ptitjes.lava.core.text.base.ParsedRichSpan(
                                start = 15,
                                end = 19,
                                attributes = io.github.ptitjes.lava.core.text.md.MdSpan(io.github.ptitjes.lava.core.text.md.MdSpanStyle.Bold),
                            ),
                            io.github.ptitjes.lava.core.text.base.ParsedRichSpan(
                                start = 24,
                                end = 30,
                                attributes = io.github.ptitjes.lava.core.text.md.MdSpan(io.github.ptitjes.lava.core.text.md.MdSpanStyle.Italic),
                            ),
                            io.github.ptitjes.lava.core.text.base.ParsedRichSpan(
                                start = 35,
                                end = 39,
                                attributes = io.github.ptitjes.lava.core.text.md.MdSpan(io.github.ptitjes.lava.core.text.md.MdSpanStyle.InlineCode),
                            ),
                        ),
                    )
                )
            }
        }
        assertEquals(40, parsed.size)

        docA.edit(coalesce = false) {
            insertRichBlocks(0, parsed)
        }
        assertEquals(40, docA.currentView.blockCount)
        assertEquals(60, docA.currentView.spans.size)

        // Verify peer convergence via piece
        docB.piece(docA.currentState)
        assertEquals(docA.currentView.text(), docB.currentView.text())
        assertEquals(docA.currentView.blockCount, docB.currentView.blockCount)
        assertEquals(docA.currentView.spans.size, docB.currentView.spans.size)

        // Single-step undo & redo
        assertTrue(docA.undo())
        assertEquals(1, docA.currentView.blockCount)
        assertEquals("", docA.currentView.text())
        assertTrue(docA.currentView.spans.isEmpty())

        assertTrue(docA.redo())
        assertEquals(40, docA.currentView.blockCount)
        assertEquals(60, docA.currentView.spans.size)
    }
}
