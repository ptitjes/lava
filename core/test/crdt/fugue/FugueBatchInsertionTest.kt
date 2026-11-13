package io.github.ptitjes.lava.core.crdt.fugue

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.crdt.AttributeMap
import io.github.ptitjes.lava.core.crdt.ParsedRichBlock
import io.github.ptitjes.lava.core.crdt.ParsedRichSpan
import io.github.ptitjes.lava.core.crdt.RichText
import io.github.ptitjes.lava.core.crdt.RichTextCrdt
import io.github.ptitjes.lava.core.crdt.StylePayload
import io.github.ptitjes.lava.core.crdt.Text
import io.github.ptitjes.lava.core.crdt.TextCrdt
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.crdt.span.RichTextItem
import io.github.ptitjes.lava.core.crdt.span.SpanId
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.format.markdown.insertMarkdown
import io.github.ptitjes.lava.core.crdt.markdown.mdRichText
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.measureTime
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.ReplicaId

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
        val duration = measureTime {
            val resA = crdt0.insertText(peerA, 0, largeBlock)
            assertEquals(largeBlock, resA.state.text())
            assertEquals(resA.state, crdt0.piece(resA.patch.delta))
        }
        assertTrue(duration.inWholeMilliseconds < 500, "10k paste took ${duration.inWholeMilliseconds}ms")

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
        assertEquals(pasted, editor.currentRope.text())

        assertTrue(editor.undoStackDepth() > 0)
        assertTrue(editor.undo())
        assertEquals("", editor.currentRope.text())

        assertTrue(editor.redoStackDepth() > 0)
        assertTrue(editor.redo())
        assertEquals(pasted, editor.currentRope.text())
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
        assertEquals(pasted, editor.currentRope.text())

        assertTrue(editor.undoStackDepth() > 0)
        assertTrue(editor.undo())
        assertEquals("", editor.currentRope.text())

        assertTrue(editor.redoStackDepth() > 0)
        assertTrue(editor.redo())
        assertEquals(pasted, editor.currentRope.text())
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
        val pasteDuration = measureTime {
            richEditor.edit(coalesce = false) {
                insert(0, largeBlock)
            }
        }
        assertEquals(largeBlock, richEditor.currentRope.text())
        assertTrue(pasteDuration.inWholeMilliseconds < 2000, "RichText 10k paste took ${pasteDuration.inWholeMilliseconds}ms")

        // 2. High-volume undo of paste in RichText
        val undoPasteDuration = measureTime {
            assertTrue(richEditor.undo())
        }
        assertEquals("", richEditor.currentRope.text())
        assertTrue(undoPasteDuration.inWholeMilliseconds < 2000, "RichText 10k undo took ${undoPasteDuration.inWholeMilliseconds}ms")

        // 3. High-volume redo of paste in RichText
        val redoPasteDuration = measureTime {
            assertTrue(richEditor.redo())
        }
        assertEquals(largeBlock, richEditor.currentRope.text())
        assertTrue(redoPasteDuration.inWholeMilliseconds < 2000, "RichText 10k redo took ${redoPasteDuration.inWholeMilliseconds}ms")

        // 4. High-volume delete of 10,000 characters in RichText
        val deleteDuration = measureTime {
            richEditor.edit(coalesce = false) {
                delete(0 until largeBlock.length)
            }
        }
        assertEquals("", richEditor.currentRope.text())
        assertTrue(deleteDuration.inWholeMilliseconds < 2000, "RichText 10k delete took ${deleteDuration.inWholeMilliseconds}ms")

        // 5. High-volume undo of delete in RichText
        val undoDeleteDuration = measureTime {
            assertTrue(richEditor.undo())
        }
        assertEquals(largeBlock, richEditor.currentRope.text())
        assertTrue(undoDeleteDuration.inWholeMilliseconds < 2000, "RichText 10k undo delete took ${undoDeleteDuration.inWholeMilliseconds}ms")

        // 6. High-volume redo of delete in RichText
        val redoDeleteDuration = measureTime {
            assertTrue(richEditor.redo())
        }
        assertEquals("", richEditor.currentRope.text())
        assertTrue(redoDeleteDuration.inWholeMilliseconds < 2000, "RichText 10k redo delete took ${redoDeleteDuration.inWholeMilliseconds}ms")

        // Test identical behavior and performance on plain Text editor
        val textEditor = Text(replicaId = peerA)
        textEditor.edit(coalesce = false) {
            insert(0, largeBlock)
        }
        assertEquals(largeBlock, textEditor.currentRope.text())

        val textUndoDuration = measureTime {
            assertTrue(textEditor.undo())
        }
        assertEquals("", textEditor.currentRope.text())
        assertTrue(textUndoDuration.inWholeMilliseconds < 2000, "Text 10k undo took ${textUndoDuration.inWholeMilliseconds}ms")

        val textRedoDuration = measureTime {
            assertTrue(textEditor.redo())
        }
        assertEquals(largeBlock, textEditor.currentRope.text())
        assertTrue(textRedoDuration.inWholeMilliseconds < 2000, "Text 10k redo took ${textRedoDuration.inWholeMilliseconds}ms")

        val textDeleteDuration = measureTime {
            textEditor.edit(coalesce = false) {
                delete(0 until largeBlock.length)
            }
        }
        assertEquals("", textEditor.currentRope.text())
        assertTrue(textDeleteDuration.inWholeMilliseconds < 2000, "Text 10k delete took ${textDeleteDuration.inWholeMilliseconds}ms")

        val textUndoDelDuration = measureTime {
            assertTrue(textEditor.undo())
        }
        assertEquals(largeBlock, textEditor.currentRope.text())
        assertTrue(textUndoDelDuration.inWholeMilliseconds < 2000, "Text 10k undo delete took ${textUndoDelDuration.inWholeMilliseconds}ms")
    }

    test("toFugue divide-and-conquer correctly handles edge case list sizes.") {
        val emptyOps = emptyList<us.tractat.kuilt.crdt.FugueOp<Char>>()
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
        val docA = mdRichText(peerA)
        val docB = mdRichText(peerB)

        val largeMarkdown = buildString {
            repeat(100) { i ->
                append("## Heading $i\n\n")
                append("Paragraph $i with **bold** and *italic* and `code`.\n\n")
            }
        }
        val parsed = MarkdownCodec.parseBlocks(largeMarkdown)
        assertEquals(200, parsed.size)

        val insertDuration = measureTime {
            docA.edit(coalesce = false) {
                insertMarkdown(0, parsed)
            }
        }
        assertEquals(200, docA.currentRope.blockCount)
        assertEquals(300, docA.currentRope.spans.size)
        assertTrue(
            insertDuration.inWholeMilliseconds < 1500,
            "Vectorized 200-block + 300-span insert took ${insertDuration.inWholeMilliseconds}ms",
        )

        // Verify peer convergence via piece
        docB.piece(docA.currentState)
        assertEquals(docA.currentRope.text(), docB.currentRope.text())
        assertEquals(docA.currentRope.blockCount, docB.currentRope.blockCount)
        assertEquals(docA.currentRope.spans.size, docB.currentRope.spans.size)

        // Single-step undo & redo
        assertTrue(docA.undo())
        assertEquals(1, docA.currentRope.blockCount)
        assertEquals("", docA.currentRope.text())
        assertTrue(docA.currentRope.spans.isEmpty())

        assertTrue(docA.redo())
        assertEquals(200, docA.currentRope.blockCount)
        assertEquals(300, docA.currentRope.spans.size)
    }
}
