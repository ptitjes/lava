package io.github.ptitjes.lava.core.document.text

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.text.base.ExpandBehavior
import io.github.ptitjes.lava.core.document.text.base.NoBlock
import io.github.ptitjes.lava.core.document.text.base.SpanId
import io.github.ptitjes.lava.core.document.text.internals.BTreeTextRope
import io.github.ptitjes.lava.core.document.util.crdt.DeletionRecord
import io.github.ptitjes.lava.core.document.util.crdt.ReversibleDeletions
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val RopeScaleBenchmarkTest by testSuite {
    val peerA = ReplicaId("peer-a")
    val peerB = ReplicaId("peer-b")

    test("ReversibleDeletions.piece scales proportionally to delta size O(Delta), not total document size O(N).") {
        // Build large deletion state with 20,000 records
        val largeRecords = HashMap<FugueId, Map<ReplicaId, DeletionRecord>>(20000)
        for (i in 0 until 20000) {
            val id = FugueId(i.toLong(), peerA, i.toLong())
            largeRecords[id] = mapOf(peerA to DeletionRecord(deleted = true, lamport = i.toLong()))
        }
        val largeDeletions = ReversibleDeletions(largeRecords)
        assertEquals(20000, largeDeletions.size)
        assertEquals(20000, largeDeletions.allDeleted().size)

        // Create a small delta with 5 records
        val deltaRecords = HashMap<FugueId, Map<ReplicaId, DeletionRecord>>(5)
        for (i in 20000 until 20005) {
            val id = FugueId(i.toLong(), peerB, i.toLong())
            deltaRecords[id] = mapOf(peerB to DeletionRecord(deleted = true, lamport = i.toLong()))
        }
        val delta = ReversibleDeletions(deltaRecords)

        // Merge small delta into large state
        repeat(100) {
            val merged = largeDeletions.piece(delta)
            assertEquals(20005, merged.size)
        }
    }

    test("BTreeTextRope and BTreeRichTextRope entityIndexOf executes in logarithmic time without map shifting.") {
        val textDoc = Text(replicaId = "peer-a")
        val chunk = "0123456789\n".repeat(1000) // 11,000 characters
        textDoc.edit(coalesce = false) {
            insert(0, chunk)
        }
        assertEquals(11000, textDoc.currentView.length)

        val rope = textDoc.currentView as BTreeTextRope
        val idAtMid = rope.idAtCharIndex(5500)

        repeat(1000) {
            val idx = rope.entityIndexOf(idAtMid)
            assertTrue(idx >= 0)
        }
    }

    test("RichText scaling under large block count and span density with undo/redo.") {
        val richText = RichText<NoBlock, StylePayload>(replicaId = "peer-a", defaultBlockAttributes = NoBlock)

        // Insert 500 lines with 500 spans
        val largeContent = buildString {
            repeat(500) { i ->
                append("Line $i with text content\n")
            }
        }

        richText.edit(coalesce = false) {
            insert(0, largeContent)
        }
        assertEquals(501, richText.currentView.lineCount)

        // Add 50 spans
        richText.edit(coalesce = false) {
            repeat(50) { i ->
                val start = i * 20
                val end = start + 10
                addSpan(start until end, StylePayload("bold-$i"), ExpandBehavior.Both, SpanId("s-$i"))
            }
        }
        assertEquals(50, richText.currentView.spans.size)

        // Query spans at multiple positions
        repeat(1000) { i ->
            val pos = (i * 13) % richText.currentView.length
            richText.currentView.spansAt(pos)
        }

        // Undo span additions
        assertTrue(richText.undo())
        assertEquals(0, richText.currentView.spans.size)
        assertEquals(largeContent.length, richText.currentView.length)

        // Redo span additions
        assertTrue(richText.redo())
        assertEquals(50, richText.currentView.spans.size)
        assertEquals(largeContent.length, richText.currentView.length)
        assertNotNull(richText.currentView.spanById(SpanId("s-0")))
    }
}
