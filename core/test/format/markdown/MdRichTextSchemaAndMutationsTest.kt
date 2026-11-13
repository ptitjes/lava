package io.github.ptitjes.lava.core.format.markdown

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.markdown.MdBlock
import io.github.ptitjes.lava.core.crdt.markdown.MdBlockKind
import io.github.ptitjes.lava.core.crdt.markdown.MdBlockWrapper
import io.github.ptitjes.lava.core.crdt.markdown.MdCalloutKind
import io.github.ptitjes.lava.core.crdt.markdown.MdListKind
import io.github.ptitjes.lava.core.crdt.markdown.MdSpan
import io.github.ptitjes.lava.core.crdt.markdown.MdSpanStyle
import io.github.ptitjes.lava.core.crdt.markdown.WrapperId
import io.github.ptitjes.lava.core.crdt.markdown.WrapperProjection
import io.github.ptitjes.lava.core.crdt.markdown.clearFormatting
import io.github.ptitjes.lava.core.crdt.markdown.indentBlock
import io.github.ptitjes.lava.core.crdt.markdown.mdRichText
import io.github.ptitjes.lava.core.crdt.markdown.outdentBlock
import io.github.ptitjes.lava.core.crdt.markdown.removeLink
import io.github.ptitjes.lava.core.crdt.markdown.setBlockKind
import io.github.ptitjes.lava.core.crdt.markdown.setLink
import io.github.ptitjes.lava.core.crdt.markdown.toggleHeading
import io.github.ptitjes.lava.core.crdt.markdown.toggleListItem
import io.github.ptitjes.lava.core.crdt.markdown.toggleQuoteWrapper
import io.github.ptitjes.lava.core.crdt.markdown.toggleStyle
import io.github.ptitjes.lava.core.crdt.markdown.toggleTaskChecked
import io.github.ptitjes.lava.core.crdt.markdown.updateLink
import io.github.ptitjes.lava.core.crdt.markdown.wrapInCallout
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val MdRichTextSchemaAndMutationsTest by testSuite {

    testSuite("MdSpanStyle and MdSpan CRDT schema") {
        test("assigns ExpandBehavior.Both to formatting marks and ExpandBehavior.None to InlineCode and Link.") {
            assertEquals(ExpandBehavior.Both, MdSpanStyle.Bold.defaultExpandBehavior)
            assertEquals(ExpandBehavior.Both, MdSpanStyle.Italic.defaultExpandBehavior)
            assertEquals(ExpandBehavior.Both, MdSpanStyle.Underline.defaultExpandBehavior)
            assertEquals(ExpandBehavior.Both, MdSpanStyle.Strikethrough.defaultExpandBehavior)
            assertEquals(ExpandBehavior.None, MdSpanStyle.InlineCode.defaultExpandBehavior)
            assertEquals(ExpandBehavior.None, MdSpanStyle.Link("https://example.org").defaultExpandBehavior)
        }

        test("MdSpan piece merges LWWRegister deterministically.") {
            val s1 = MdSpan(MdSpanStyle.Link("https://a.org", "A"), lamport = 1L, replicaId = ReplicaId("peer-a"))
            val s2 = MdSpan(MdSpanStyle.Link("https://b.org", "B"), lamport = 2L, replicaId = ReplicaId("peer-b"))
            assertEquals(s2, s1.piece(s2))
            assertEquals(s2, s2.piece(s1))
        }
    }

    testSuite("Coalesced inline span mutations on MdRichTextEditor") {
        test("toggleStyle formats, unformats partial ranges by splitting spans, and merges overlapping/adjacent spans atomically.") {
            val doc = mdRichText("peer-a")
            doc.edit(coalesce = false) {
                insert(0, "Hello brave new world")
            }

            // Format "brave new" (6..<15) as Bold
            doc.edit(coalesce = false) {
                toggleStyle(6..<15, MdSpanStyle.Bold)
            }
            assertEquals(1, doc.currentRope.spans.size)
            assertEquals(6, doc.currentRope.spans[0].start)
            assertEquals(15, doc.currentRope.spans[0].end)
            assertEquals(MdSpanStyle.Bold, doc.currentRope.spans[0].payload.style)

            // Toggle Bold on middle "ve " (9..<12) -> unformats middle, leaving prefix 6..<9 and suffix 12..<15
            doc.edit(coalesce = false) {
                toggleStyle(9..<12, MdSpanStyle.Bold)
            }
            val boldSpansAfterSplit = doc.currentRope.spans.filter { it.payload.style == MdSpanStyle.Bold }.sortedBy { it.start }
            assertEquals(2, boldSpansAfterSplit.size)
            assertEquals(6, boldSpansAfterSplit[0].start)
            assertEquals(9, boldSpansAfterSplit[0].end)
            assertEquals(12, boldSpansAfterSplit[1].start)
            assertEquals(15, boldSpansAfterSplit[1].end)

            // Single undo restores the unified 6..<15 Bold span
            assertTrue(doc.undo())
            assertEquals(1, doc.currentRope.spans.size)
            assertEquals(6, doc.currentRope.spans[0].start)
            assertEquals(15, doc.currentRope.spans[0].end)

            // Redo re-applies the split
            assertTrue(doc.redo())
            assertEquals(2, doc.currentRope.spans.size)

            // Toggle Bold across 6..<15 (which is not completely covered) -> merges both spans into one unified span 6..<15
            doc.edit(coalesce = false) {
                toggleStyle(6..<15, MdSpanStyle.Bold)
            }
            assertEquals(1, doc.currentRope.spans.size)
            assertEquals(6, doc.currentRope.spans[0].start)
            assertEquals(15, doc.currentRope.spans[0].end)
        }

        test("setLink, updateLink, removeLink, and clearFormatting work atomically.") {
            val doc = mdRichText("peer-a")
            doc.edit(coalesce = false) {
                insert(0, "Click here for docs")
                toggleStyle(0..<19, MdSpanStyle.Bold)
            }

            val linkSpanId = doc.edit(coalesce = false) {
                setLink(6..<10, "https://lava.dev", "Lava")
            }
            val linkSpan = doc.currentRope.spanById(linkSpanId)
            assertNotNull(linkSpan)
            assertEquals(6, linkSpan.start)
            assertEquals(10, linkSpan.end)
            assertEquals(MdSpanStyle.Link("https://lava.dev", "Lava"), linkSpan.payload.style)

            // Update link in place
            doc.edit(coalesce = false) {
                updateLink(linkSpanId, "https://lava.dev/v2", "Lava v2")
            }
            assertEquals(MdSpanStyle.Link("https://lava.dev/v2", "Lava v2"), doc.currentRope.spanById(linkSpanId)?.payload?.style)

            // Clear formatting on "here" (6..<10) removes link and splits Bold around 6..<10
            doc.edit(coalesce = false) {
                clearFormatting(6..<10)
            }
            assertTrue(doc.currentRope.spansIn(6..<10).isEmpty())
            assertEquals(2, doc.currentRope.spans.size)

            // Undo restores both the Link and the full Bold span
            assertTrue(doc.undo())
            assertNotNull(doc.currentRope.spanById(linkSpanId))
            assertEquals(1, doc.currentRope.spans.count { it.payload.style == MdSpanStyle.Bold })

            // removeLink by spanId
            doc.edit(coalesce = false) {
                removeLink(linkSpanId)
            }
            assertEquals(null, doc.currentRope.spanById(linkSpanId))
        }
    }

    testSuite("Coalesced block and wrapper mutations with WrapperId rebinding") {
        test("toggleHeading, toggleQuoteWrapper, wrapInCallout, toggleListItem, indentBlock, outdentBlock, and toggleTaskChecked.") {
            val doc = mdRichText("peer-a")
            doc.edit(coalesce = false) {
                insert(0, "Title")
            }
            val headId = doc.currentRope.blocks.first().id
            doc.edit(coalesce = false) {
                toggleHeading(headId, 2)
            }
            assertEquals(MdBlockKind.Heading(2), doc.currentRope.blockById(headId)?.attributes?.kind)

            // Toggle same heading level resets to Paragraph
            doc.edit(coalesce = false) {
                toggleHeading(headId, 2)
            }
            assertEquals(MdBlockKind.Paragraph, doc.currentRope.blockById(headId)?.attributes?.kind)

            // Create 3 paragraphs in a single multi-block ListItem sharing WrapperId w1
            var b1: BlockId = headId
            var b2: BlockId = headId
            doc.edit(coalesce = false) {
                toggleListItem(headId, MdListKind.Task, checked = false)
                val w1Wrappers = blockById(headId)!!.attributes.wrappers
                b1 = splitBlock(length, MdBlock.paragraph(wrappers = w1Wrappers))
                insert(length, "Continuation 1")
                b2 = splitBlock(length, MdBlock.paragraph(wrappers = w1Wrappers))
                insert(length, "Continuation 2")
            }

            val initialProj = WrapperProjection.project(doc.currentRope.blocks.map { it.attributes })
            assertTrue(initialProj[0].opensContainerAt(0))
            assertTrue(initialProj[1].continuesContainerAt(0))
            assertTrue(initialProj[2].continuesContainerAt(0))

            // Toggle task checked on head block updates the entire contiguous WrapperId equivalence class
            doc.edit(coalesce = false) {
                toggleTaskChecked(headId)
            }
            val listItem0 = doc.currentRope.blockById(headId)?.attributes?.wrappers?.firstOrNull() as? MdBlockWrapper.ListItem
            assertEquals(true, listItem0?.checked)

            // Outdent middle block b1 -> b1 unwraps, and trailing b2 is rebound to a fresh WrapperId!
            val originalW1 = listItem0!!.id
            doc.edit(coalesce = false) {
                outdentBlock(b1)
            }
            assertTrue(doc.currentRope.blockById(b1)!!.attributes.wrappers.isEmpty())
            val b2Wrapper = doc.currentRope.blockById(b2)!!.attributes.wrappers.single() as MdBlockWrapper.ListItem
            assertNotEquals(originalW1, b2Wrapper.id)

            // Undo restores b1's wrapper AND b2's original WrapperId in one step
            assertTrue(doc.undo())
            assertEquals(originalW1, doc.currentRope.blockById(b1)!!.attributes.wrappers.single().id)
            assertEquals(originalW1, doc.currentRope.blockById(b2)!!.attributes.wrappers.single().id)
        }

        test("3-peer concurrent formatting and block mutations converge deterministically.") {
            val peerA = mdRichText("peer-a")
            val peerB = mdRichText("peer-b")
            val peerC = mdRichText("peer-c")

            peerA.edit(coalesce = false) {
                insert(0, "Shared collaborative markdown paragraph")
            }
            peerB.piece(peerA.currentState)
            peerC.piece(peerA.currentState)

            val headId = peerA.currentRope.blocks.first().id

            // Peer A bolds "collaborative" (7..<20) and sets Heading 1
            peerA.edit(coalesce = false) {
                toggleStyle(7..<20, MdSpanStyle.Bold)
                setBlockKind(headId, MdBlockKind.Heading(1))
            }
            // Peer B italicizes "markdown" (21..<29) and wraps in Blockquote
            peerB.edit(coalesce = false) {
                toggleStyle(21..<29, MdSpanStyle.Italic)
                toggleQuoteWrapper(headId)
            }
            // Peer C wraps in Callout(Tip) and underlines "Shared" (0..<6)
            peerC.edit(coalesce = false) {
                toggleStyle(0..<6, MdSpanStyle.Underline)
                wrapInCallout(headId, MdCalloutKind.Tip)
            }

            // Full mesh sync in different orders
            peerA.piece(peerB.currentState)
            peerA.piece(peerC.currentState)

            peerB.piece(peerC.currentState)
            peerB.piece(peerA.currentState)

            peerC.piece(peerA.currentState)
            peerC.piece(peerB.currentState)

            assertEquals(peerA.currentRope.text(), peerB.currentRope.text())
            assertEquals(peerB.currentRope.text(), peerC.currentRope.text())
            assertEquals(peerA.currentRope.blocks, peerB.currentRope.blocks)
            assertEquals(peerB.currentRope.blocks, peerC.currentRope.blocks)
            assertEquals(peerA.currentRope.spans, peerB.currentRope.spans)
            assertEquals(peerB.currentRope.spans, peerC.currentRope.spans)
            // BlockKind from Peer A and wrapper from Peer B/C both survive via independent LWWRegisters
            assertEquals(MdBlockKind.Heading(1), peerA.currentRope.blockById(headId)?.attributes?.kind)
            assertTrue(peerA.currentRope.blockById(headId)!!.attributes.wrappers.isNotEmpty())
        }

        test("Markdown block splits and paste operations preserve wrapper continuity across list items, blockquotes, and callouts.") {
            val doc = mdRichText("peer-paste")

            // 1. Markdown content with list items, quotes, callouts
            val markdown = """
                > [!NOTE]
                > - Item 1 line 1
                >
                >   Item 1 line 2
                > - Item 2 line 1
            """.trimIndent()

            val parsed = MarkdownCodec.parse("peer-paste", markdown)
            assertEquals(3, parsed.currentRope.blocks.size)

            val proj = WrapperProjection.project(parsed.currentRope.blocks.map { it.attributes })
            // Block 0: opens callout(0), item1(1)
            assertTrue(proj[0].opensContainerAt(0))
            assertTrue(proj[0].opensContainerAt(1))

            // Block 1: continues callout(0), item1(1)
            assertTrue(proj[1].continuesContainerAt(0))
            assertTrue(proj[1].continuesContainerAt(1))

            // Block 2: continues callout(0), opens item2(1)
            assertTrue(proj[2].continuesContainerAt(0))
            assertTrue(proj[2].opensContainerAt(1))

            // 2. Perform a split on Block 1 to insert a middle paragraph in Item 1
            val b1 = parsed.currentRope.blocks[1]
            val wItemFresh = WrapperId("item-fresh")
            val newWrappers = listOf(
                b1.attributes.wrappers[0],
                MdBlockWrapper.ListItem(wItemFresh, MdListKind.Bullet),
            )
            parsed.edit(coalesce = false) {
                splitBlock(b1.charRange.first + 3, MdBlock.paragraph(wrappers = newWrappers))
            }

            assertEquals(4, parsed.currentRope.blocks.size)
            // Block 0: item1
            // Block 1: item1
            // Block 2: itemFresh
            // Block 3: item2
            val projAfterSplit = WrapperProjection.project(parsed.currentRope.blocks.map { it.attributes })
            assertTrue(projAfterSplit[0].opensContainerAt(1))
            assertTrue(projAfterSplit[1].continuesContainerAt(1))
            assertTrue(projAfterSplit[2].opensContainerAt(1))
            assertTrue(projAfterSplit[3].opensContainerAt(1))
        }
    }
}
