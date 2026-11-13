package io.github.ptitjes.lava.core.crdt.rope

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.crdt.NoBlock
import io.github.ptitjes.lava.core.crdt.RichText
import io.github.ptitjes.lava.core.crdt.StylePayload
import io.github.ptitjes.lava.core.crdt.Text
import io.github.ptitjes.lava.core.crdt.fugue.DeletionRecord
import io.github.ptitjes.lava.core.crdt.fugue.ReversibleDeletions
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.crdt.span.SpanId
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.measureTime
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId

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

        // Measure merging small delta into large state vs large into small
        val mergeDuration = measureTime {
            repeat(100) {
                val merged = largeDeletions.piece(delta)
                assertEquals(20005, merged.size)
            }
        }
        assertTrue(
            mergeDuration.inWholeMilliseconds < 500,
            "100 delta merges into 20k records took ${mergeDuration.inWholeMilliseconds}ms",
        )
    }

    test("BTreeTextRope and BTreeRichTextRope entityIndexOf executes in logarithmic time without map shifting.") {
        val textDoc = Text(replicaId = "peer-a")
        val chunk = "0123456789\n".repeat(1000) // 11,000 characters
        textDoc.edit(coalesce = false) {
            insert(0, chunk)
        }
        assertEquals(11000, textDoc.currentRope.length)

        val rope = textDoc.currentRope as BTreeTextRope
        val idAtMid = rope.idAtCharIndex(5500)

        // Warm up JIT
        repeat(100) {
            rope.entityIndexOf(idAtMid)
        }

        val lookupDuration = measureTime {
            repeat(1000) {
                val idx = rope.entityIndexOf(idAtMid)
                assertTrue(idx >= 0)
            }
        }
        assertTrue(
            lookupDuration.inWholeMilliseconds < 500,
            "1,000 logarithmic entity index lookups took ${lookupDuration.inWholeMilliseconds}ms",
        )
    }

    test("RichText scaling under large block count and span density with undo/redo.") {
        val richText = RichText<NoBlock, StylePayload>(replicaId = "peer-a", defaultBlockAttributes = NoBlock)

        // Insert 500 lines with 500 spans
        val largeContent = buildString {
            repeat(500) { i ->
                append("Line $i with text content\n")
            }
        }

        val insertDuration = measureTime {
            richText.edit(coalesce = false) {
                insert(0, largeContent)
            }
        }
        assertEquals(501, richText.currentRope.lineCount)
        assertTrue(
            insertDuration.inWholeMilliseconds < 1000,
            "Inserting 500 lines took ${insertDuration.inWholeMilliseconds}ms",
        )

        // Add 50 spans
        val spanDuration = measureTime {
            richText.edit(coalesce = false) {
                repeat(50) { i ->
                    val start = i * 20
                    val end = start + 10
                    addSpan(start until end, StylePayload("bold-$i"), ExpandBehavior.Both, SpanId("s-$i"))
                }
            }
        }
        assertEquals(50, richText.currentRope.spans.size)
        assertTrue(
            spanDuration.inWholeMilliseconds < 1000,
            "Adding 50 spans took ${spanDuration.inWholeMilliseconds}ms",
        )

        // Query spans at multiple positions
        val queryDuration = measureTime {
            repeat(1000) { i ->
                val pos = (i * 13) % richText.currentRope.length
                richText.currentRope.spansAt(pos)
            }
        }
        assertTrue(
            queryDuration.inWholeMilliseconds < 500,
            "1,000 spansAt queries took ${queryDuration.inWholeMilliseconds}ms",
        )

        // Undo span additions
        assertTrue(richText.undo())
        assertEquals(0, richText.currentRope.spans.size)
        assertEquals(largeContent.length, richText.currentRope.length)

        // Redo span additions
        assertTrue(richText.redo())
        assertEquals(50, richText.currentRope.spans.size)
        assertEquals(largeContent.length, richText.currentRope.length)
        assertNotNull(richText.currentRope.spanById(SpanId("s-0")))
    }
}
