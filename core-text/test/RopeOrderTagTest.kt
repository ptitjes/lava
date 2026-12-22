package io.github.ptitjes.lava.core.text

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.text.base.CaretBias
import io.github.ptitjes.lava.core.text.base.ExpandBehavior
import io.github.ptitjes.lava.core.text.base.SpanId
import io.github.ptitjes.lava.core.text.internals.BTreeBaseTextRope
import io.github.ptitjes.lava.core.text.internals.BTreeRichTextRope
import io.github.ptitjes.lava.core.text.internals.BTreeTextRope
import io.github.ptitjes.lava.core.text.internals.BaseTextEntity
import io.github.ptitjes.lava.core.text.internals.BaseTextMetric
import io.github.ptitjes.lava.core.text.md.MdBlock
import io.github.ptitjes.lava.core.text.mdld.MdLdPayload
import us.tractat.kuilt.crdt.FugueId
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private fun <E : BaseTextEntity<E>, M : BaseTextMetric, B, Self : BTreeBaseTextRope<E, M, B, Self>> BTreeBaseTextRope<E, M, B, Self>.verifyTagInvariants() {
    var prevTag = -1L
    for (i in 0 until tree.size) {
        val entity = tree[i]
        assertTrue(entity.tag >= 0L, "Entity tag must be non-negative: ${entity.tag}")
        assertTrue(
            entity.tag <= Long.MAX_VALUE,
            "Entity tag must not exceed Long.MAX_VALUE: ${entity.tag}",
        )
        if (i > 0) {
            assertTrue(
                entity.tag > prevTag,
                "Tags must be strictly increasing: element $i tag ${entity.tag} <= prevTag $prevTag",
            )
        }
        prevTag = entity.tag
        val foundIndex = entityIndexOf(entity.id)
        assertEquals(i, foundIndex, "entityIndexOf must find entity ${entity.id} at index $i")
    }
}

val RopeOrderTagTest by testSuite {

    testSuite("Single character inserts before trailing tombstones") {
        test("inserting 250+ characters repeatedly before trailing tombstones preserves strict monotonicity and lookups") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) {
                insert(0, "PREFIX")
                insert(6, "TRAILING_TOMBSTONES")
                delete(6 until 25)
            }

            assertEquals("PREFIX", doc.currentView.text())
            val initialRope = doc.currentView as BTreeTextRope
            initialRope.verifyTagInvariants()

            val insertCount = 250
            for (step in 1..insertCount) {
                doc.edit(coalesce = false) {
                    val insertPos = doc.currentView.length
                    insert(insertPos, (('a'.code + (step % 26)).toChar()).toString())
                }
                val rope = doc.currentView as BTreeTextRope
                rope.verifyTagInvariants()
            }

            assertEquals(6 + insertCount, doc.currentView.length)
            val finalRope = doc.currentView as BTreeTextRope
            finalRope.verifyTagInvariants()

            for (idx in 0..doc.currentView.length) {
                val rightAnchor = doc.currentView.caretAnchorAt(idx, CaretBias.Right)
                val leftAnchor = doc.currentView.caretAnchorAt(idx, CaretBias.Left)
                assertEquals(idx, doc.currentView.resolveCaretAnchor(rightAnchor), "Right anchor mismatch at $idx")
                assertEquals(idx, doc.currentView.resolveCaretAnchor(leftAnchor), "Left anchor mismatch at $idx")
            }

            doc.edit(coalesce = false) {
                delete(0 until doc.currentView.length)
            }
            assertEquals("", doc.currentView.text())
            val emptyLiveRope = doc.currentView as BTreeTextRope
            emptyLiveRope.verifyTagInvariants()
        }
    }

    testSuite("Batch inserts before trailing tombstones") {
        test("inserting batches of characters before trailing tombstones preserves monotonicity and lookups") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) {
                insert(0, "HEADER")
                insert(6, "DELETED_SUFFIX")
                delete(6 until 20)
            }

            val batches = 25
            val batchSize = 10
            for (b in 1..batches) {
                doc.edit(coalesce = false) {
                    val insertPos = doc.currentView.length
                    val batchText = "Batch_${b.toString().padStart(3, '0')}_"
                    insert(insertPos, batchText)
                }
                val rope = doc.currentView as BTreeTextRope
                rope.verifyTagInvariants()
            }

            assertEquals(6 + batches * batchSize, doc.currentView.length)
            val finalRope = doc.currentView as BTreeTextRope
            finalRope.verifyTagInvariants()

            for (idx in 0..doc.currentView.length step 5) {
                val rightAnchor = doc.currentView.caretAnchorAt(idx, CaretBias.Right)
                val leftAnchor = doc.currentView.caretAnchorAt(idx, CaretBias.Left)
                assertEquals(idx, doc.currentView.resolveCaretAnchor(rightAnchor), "Right anchor mismatch at $idx")
                assertEquals(idx, doc.currentView.resolveCaretAnchor(leftAnchor), "Left anchor mismatch at $idx")
            }

            doc.edit(coalesce = false) {
                delete(0 until doc.currentView.length)
            }
            assertEquals("", doc.currentView.text())
            val emptyLiveRope = doc.currentView as BTreeTextRope
            emptyLiveRope.verifyTagInvariants()
        }
    }

    testSuite("Deep bisection forcing multiple local window relabels") {
        test("repeated insertion at the same index halves gaps and triggers local window relabeling correctly") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) {
                insert(0, "AZ")
            }

            val iterations = 150
            for (i in 1..iterations) {
                doc.edit(coalesce = false) {
                    insert(1, "x")
                }
                val rope = doc.currentView as BTreeTextRope
                rope.verifyTagInvariants()
            }

            assertEquals(2 + iterations, doc.currentView.length)
            assertEquals("A" + "x".repeat(iterations) + "Z", doc.currentView.text())

            val finalRope = doc.currentView as BTreeTextRope
            finalRope.verifyTagInvariants()

            for (idx in 0..doc.currentView.length) {
                val anchor = doc.currentView.caretAnchorAt(idx, CaretBias.Right)
                assertEquals(idx, doc.currentView.resolveCaretAnchor(anchor))
            }

            for (i in 1..iterations) {
                doc.edit(coalesce = false) {
                    delete(1..1)
                }
                val rope = doc.currentView as BTreeTextRope
                rope.verifyTagInvariants()
            }
            assertEquals("AZ", doc.currentView.text())
        }

        test("repeated prepend at index 0 triggers left-edge window relabeling correctly") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) {
                insert(0, "END")
            }

            val iterations = 120
            for (i in 1..iterations) {
                doc.edit(coalesce = false) {
                    insert(0, (('0'.code + (i % 10)).toChar()).toString())
                }
                val rope = doc.currentView as BTreeTextRope
                rope.verifyTagInvariants()
            }

            assertEquals(3 + iterations, doc.currentView.length)
            val finalRope = doc.currentView as BTreeTextRope
            finalRope.verifyTagInvariants()

            for (idx in 0..doc.currentView.length) {
                val anchor = doc.currentView.caretAnchorAt(idx, CaretBias.Right)
                assertEquals(idx, doc.currentView.resolveCaretAnchor(anchor))
            }
        }
    }

    testSuite("RichText rope order tag exhaustion and recovery") {
        test("rich text with blocks, spans, and tombstones handles 200+ insertions and relabels cleanly") {
            val rich = RichText<MdBlock, MdLdPayload>(
                replicaId = "peer-a",
                defaultBlockAttributes = MdBlock.DEFAULT,
            )
            rich.edit(coalesce = false) {
                insert(0, "Title")
                splitBlock(5, MdBlock.heading(1))
                insert(6, "Paragraph content here")
                addSpan(6..<15, MdLdPayload(iri = "ex:para"), ExpandBehavior.Both, SpanId("sp-1"))
                insert(28, "TOMBSTONE_SECTION")
                delete(28 until 45)
            }

            val initialRope = rich.currentView as BTreeRichTextRope<MdBlock, MdLdPayload>
            initialRope.verifyTagInvariants()

            for (step in 1..220) {
                rich.edit(coalesce = false) {
                    insert(10, "k")
                }
                val rope = rich.currentView as BTreeRichTextRope<MdBlock, MdLdPayload>
                rope.verifyTagInvariants()
            }

            val finalRope = rich.currentView as BTreeRichTextRope<MdBlock, MdLdPayload>
            finalRope.verifyTagInvariants()

            for (idx in 0..rich.currentView.length step 10) {
                val rightAnchor = rich.currentView.caretAnchorAt(idx, CaretBias.Right)
                val leftAnchor = rich.currentView.caretAnchorAt(idx, CaretBias.Left)
                assertEquals(idx, rich.currentView.resolveCaretAnchor(rightAnchor), "Right anchor mismatch at $idx")
                assertEquals(idx, rich.currentView.resolveCaretAnchor(leftAnchor), "Left anchor mismatch at $idx")
            }

            rich.edit(coalesce = false) {
                delete(0 until rich.currentView.length)
            }
            assertEquals("", rich.currentView.text())
            val emptyLiveRope = rich.currentView as BTreeRichTextRope<MdBlock, MdLdPayload>
            emptyLiveRope.verifyTagInvariants()
        }
    }
}
