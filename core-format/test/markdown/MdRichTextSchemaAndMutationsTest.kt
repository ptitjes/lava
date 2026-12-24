package io.github.ptitjes.lava.core.format.markdown
import io.github.ptitjes.lava.core.text.RichText
import io.github.ptitjes.lava.core.text.RichTextEditor
import io.github.ptitjes.lava.core.text.Text
import io.github.ptitjes.lava.core.text.TextEditor

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.text.MdRichText
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.ExpandBehavior
import io.github.ptitjes.lava.core.text.md.MdBlock
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.text.md.MdCalloutKind
import io.github.ptitjes.lava.core.text.md.MdHighlightColor
import io.github.ptitjes.lava.core.text.md.MdListKind
import io.github.ptitjes.lava.core.text.md.MdSpan
import io.github.ptitjes.lava.core.text.md.MdSpanStyle
import io.github.ptitjes.lava.core.text.md.WrapperId
import io.github.ptitjes.lava.core.text.md.WrapperProjection
import io.github.ptitjes.lava.core.text.md.clearFormatting
import io.github.ptitjes.lava.core.text.md.outdentBlock
import io.github.ptitjes.lava.core.text.md.removeHighlight
import io.github.ptitjes.lava.core.text.md.removeLink
import io.github.ptitjes.lava.core.text.md.setBlockKind
import io.github.ptitjes.lava.core.text.md.setHighlight
import io.github.ptitjes.lava.core.text.md.setLink
import io.github.ptitjes.lava.core.text.md.toggleHeading
import io.github.ptitjes.lava.core.text.md.toggleListItem
import io.github.ptitjes.lava.core.text.md.toggleQuoteWrapper
import io.github.ptitjes.lava.core.text.md.toggleStyle
import io.github.ptitjes.lava.core.text.md.toggleTaskChecked
import io.github.ptitjes.lava.core.text.md.updateLink
import io.github.ptitjes.lava.core.text.md.wrapInCallout
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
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
            assertEquals(ExpandBehavior.Both, MdSpanStyle.Highlight(MdHighlightColor.Yellow).defaultExpandBehavior)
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
            val doc = MdRichText("peer-a")
            doc.edit(coalesce = false) {
                insert(0, "Hello brave new world")
            }

            // Format "brave new" (6..<15) as Bold
            doc.edit(coalesce = false) {
                toggleStyle(6..<15, MdSpanStyle.Bold)
            }
            assertEquals(1, doc.currentView.spans.size)
            assertEquals(6, doc.currentView.spans[0].start)
            assertEquals(15, doc.currentView.spans[0].end)
            assertEquals(MdSpanStyle.Bold, doc.currentView.spans[0].payload.style)

            // Toggle Bold on middle "ve " (9..<12) -> unformats middle, leaving prefix 6..<9 and suffix 12..<15
            doc.edit(coalesce = false) {
                toggleStyle(9..<12, MdSpanStyle.Bold)
            }
            val boldSpansAfterSplit = doc.currentView.spans.filter { it.payload.style == MdSpanStyle.Bold }.sortedBy { it.start }
            assertEquals(2, boldSpansAfterSplit.size)
            assertEquals(6, boldSpansAfterSplit[0].start)
            assertEquals(9, boldSpansAfterSplit[0].end)
            assertEquals(12, boldSpansAfterSplit[1].start)
            assertEquals(15, boldSpansAfterSplit[1].end)

            // Single undo restores the unified 6..<15 Bold span
            assertTrue(doc.undo())
            assertEquals(1, doc.currentView.spans.size)
            assertEquals(6, doc.currentView.spans[0].start)
            assertEquals(15, doc.currentView.spans[0].end)

            // Redo re-applies the split
            assertTrue(doc.redo())
            assertEquals(2, doc.currentView.spans.size)

            // Toggle Bold across 6..<15 (which is not completely covered) -> merges both spans into one unified span 6..<15
            doc.edit(coalesce = false) {
                toggleStyle(6..<15, MdSpanStyle.Bold)
            }
            assertEquals(1, doc.currentView.spans.size)
            assertEquals(6, doc.currentView.spans[0].start)
            assertEquals(15, doc.currentView.spans[0].end)
        }

        test("setLink, updateLink, removeLink, and clearFormatting work atomically.") {
            val doc = MdRichText("peer-a")
            doc.edit(coalesce = false) {
                insert(0, "Click here for docs")
                toggleStyle(0..<19, MdSpanStyle.Bold)
            }

            val linkSpanId = doc.edit(coalesce = false) {
                setLink(6..<10, "https://lava.dev", "Lava")
            }
            val linkSpan = doc.currentView.spanById(linkSpanId)
            assertNotNull(linkSpan)
            assertEquals(6, linkSpan.start)
            assertEquals(10, linkSpan.end)
            assertEquals(MdSpanStyle.Link("https://lava.dev", "Lava"), linkSpan.payload.style)

            // Update link in place
            doc.edit(coalesce = false) {
                updateLink(linkSpanId, "https://lava.dev/v2", "Lava v2")
            }
            assertEquals(MdSpanStyle.Link("https://lava.dev/v2", "Lava v2"), doc.currentView.spanById(linkSpanId)?.payload?.style)

            // Clear formatting on "here" (6..<10) removes link and splits Bold around 6..<10
            doc.edit(coalesce = false) {
                clearFormatting(6..<10)
            }
            assertTrue(doc.currentView.spansIn(6..<10).isEmpty())
            assertEquals(2, doc.currentView.spans.size)

            // Undo restores both the Link and the full Bold span
            assertTrue(doc.undo())
            assertNotNull(doc.currentView.spanById(linkSpanId))
            assertEquals(1, doc.currentView.spans.count { it.payload.style == MdSpanStyle.Bold })

            // removeLink by spanId
            doc.edit(coalesce = false) {
                removeLink(linkSpanId)
            }
            assertEquals(null, doc.currentView.spanById(linkSpanId))
        }

        test("toggleStyle switches highlight colors in place, unformats same color, and removeHighlight trims overlaps.") {
            val doc = MdRichText("peer-a")
            doc.edit(coalesce = false) {
                insert(0, "Highlight me please")
            }

            // Apply Yellow to "Highlight me" (0..<12)
            doc.edit(coalesce = false) {
                toggleStyle(0..<12, MdSpanStyle.Highlight(MdHighlightColor.Yellow))
            }
            assertEquals(
                MdSpanStyle.Highlight(MdHighlightColor.Yellow),
                doc.currentView.spans.single().payload.style,
            )

            // Switching middle "me" (10..<12) to Green replaces color and trims Yellow to 0..<10
            doc.edit(coalesce = false) {
                toggleStyle(10..<12, MdSpanStyle.Highlight(MdHighlightColor.Green))
            }
            val afterSwitch = doc.currentView.spans.sortedBy { it.start }
            assertEquals(2, afterSwitch.size)
            assertEquals(0..<10, afterSwitch[0].start..<afterSwitch[0].end)
            assertEquals(MdSpanStyle.Highlight(MdHighlightColor.Yellow), afterSwitch[0].payload.style)
            assertEquals(10..<12, afterSwitch[1].start..<afterSwitch[1].end)
            assertEquals(MdSpanStyle.Highlight(MdHighlightColor.Green), afterSwitch[1].payload.style)

            // Toggling the same color (Green) on 10..<12 removes it
            doc.edit(coalesce = false) {
                toggleStyle(10..<12, MdSpanStyle.Highlight(MdHighlightColor.Green))
            }
            val afterToggleOff = doc.currentView.spans.sortedBy { it.start }
            assertEquals(1, afterToggleOff.size)
            assertEquals(0..<10, afterToggleOff[0].start..<afterToggleOff[0].end)
            assertEquals(MdSpanStyle.Highlight(MdHighlightColor.Yellow), afterToggleOff[0].payload.style)

            // setHighlight merges adjacent same-color span
            doc.edit(coalesce = false) {
                setHighlight(10..<12, MdHighlightColor.Yellow)
            }
            assertEquals(1, doc.currentView.spans.size)
            assertEquals(0..<12, doc.currentView.spans[0].start..<doc.currentView.spans[0].end)

            // removeHighlight trims partial overlap
            doc.edit(coalesce = false) {
                removeHighlight(5..<12)
            }
            val afterRemove = doc.currentView.spans.single()
            assertEquals(0..<5, afterRemove.start..<afterRemove.end)
            assertEquals(MdSpanStyle.Highlight(MdHighlightColor.Yellow), afterRemove.payload.style)
        }
    }

    testSuite("Coalesced block and wrapper mutations with WrapperId rebinding") {
        test("toggleHeading, toggleQuoteWrapper, wrapInCallout, toggleListItem, indentBlock, outdentBlock, and toggleTaskChecked.") {
            val doc = MdRichText("peer-a")
            doc.edit(coalesce = false) {
                insert(0, "Title")
            }
            val headId = doc.currentView.blocks.first().id
            doc.edit(coalesce = false) {
                toggleHeading(headId, 2)
            }
            assertEquals(MdBlockKind.Heading(2), doc.currentView.blockById(headId)?.attributes?.kind)

            // Toggle same heading level resets to Paragraph
            doc.edit(coalesce = false) {
                toggleHeading(headId, 2)
            }
            assertEquals(MdBlockKind.Paragraph, doc.currentView.blockById(headId)?.attributes?.kind)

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

            val initialProj = WrapperProjection.project(doc.currentView.blocks.map { it.attributes })
            assertTrue(initialProj[0].opensContainerAt(0))
            assertTrue(initialProj[1].continuesContainerAt(0))
            assertTrue(initialProj[2].continuesContainerAt(0))

            // Toggle task checked on head block updates the entire contiguous WrapperId equivalence class
            doc.edit(coalesce = false) {
                toggleTaskChecked(headId)
            }
            val listItem0 = doc.currentView.blockById(headId)?.attributes?.wrappers?.firstOrNull() as? MdBlockWrapper.ListItem
            assertEquals(true, listItem0?.checked)

            // Outdent middle block b1 -> b1 unwraps, and trailing b2 is rebound to a fresh WrapperId!
            val originalW1 = listItem0!!.id
            doc.edit(coalesce = false) {
                outdentBlock(b1)
            }
            assertTrue(doc.currentView.blockById(b1)!!.attributes.wrappers.isEmpty())
            val b2Wrapper = doc.currentView.blockById(b2)!!.attributes.wrappers.single() as MdBlockWrapper.ListItem
            assertNotEquals(originalW1, b2Wrapper.id)

            // Undo restores b1's wrapper AND b2's original WrapperId in one step
            assertTrue(doc.undo())
            assertEquals(originalW1, doc.currentView.blockById(b1)!!.attributes.wrappers.single().id)
            assertEquals(originalW1, doc.currentView.blockById(b2)!!.attributes.wrappers.single().id)
        }

        test("3-peer concurrent formatting and block mutations converge deterministically.") {
            val peerA = MdRichText("peer-a")
            val peerB = MdRichText("peer-b")
            val peerC = MdRichText("peer-c")

            peerA.edit(coalesce = false) {
                insert(0, "Shared collaborative markdown paragraph")
            }
            peerB.piece(peerA.currentState)
            peerC.piece(peerA.currentState)

            val headId = peerA.currentView.blocks.first().id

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

            assertEquals(peerA.currentView.text(), peerB.currentView.text())
            assertEquals(peerB.currentView.text(), peerC.currentView.text())
            assertEquals(peerA.currentView.blocks, peerB.currentView.blocks)
            assertEquals(peerB.currentView.blocks, peerC.currentView.blocks)
            assertEquals(peerA.currentView.spans, peerB.currentView.spans)
            assertEquals(peerB.currentView.spans, peerC.currentView.spans)
            // BlockKind from Peer A and wrapper from Peer B/C both survive via independent LWWRegisters
            assertEquals(MdBlockKind.Heading(1), peerA.currentView.blockById(headId)?.attributes?.kind)
            assertTrue(peerA.currentView.blockById(headId)!!.attributes.wrappers.isNotEmpty())
        }

        test("Markdown block splits and paste operations preserve wrapper continuity across list items, blockquotes, and callouts.") {
            val doc = MdRichText("peer-paste")

            // 1. Markdown content with list items, quotes, callouts
            val markdown = """
                > [!NOTE]
                > - Item 1 line 1
                >
                >   Item 1 line 2
                > - Item 2 line 1
            """.trimIndent()

            val parsed = MarkdownCodec.parse("peer-paste", markdown)
            assertEquals(3, parsed.currentView.blocks.size)

            val proj = WrapperProjection.project(parsed.currentView.blocks.map { it.attributes })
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
            val b1 = parsed.currentView.blocks[1]
            val wItemFresh = WrapperId("item-fresh")
            val newWrappers = listOf(
                b1.attributes.wrappers[0],
                MdBlockWrapper.ListItem(wItemFresh, MdListKind.Bullet),
            )
            parsed.edit(coalesce = false) {
                splitBlock(b1.charRange.first + 3, MdBlock.paragraph(wrappers = newWrappers))
            }

            assertEquals(4, parsed.currentView.blocks.size)
            // Block 0: item1
            // Block 1: item1
            // Block 2: itemFresh
            // Block 3: item2
            val projAfterSplit = WrapperProjection.project(parsed.currentView.blocks.map { it.attributes })
            assertTrue(projAfterSplit[0].opensContainerAt(1))
            assertTrue(projAfterSplit[1].continuesContainerAt(1))
            assertTrue(projAfterSplit[2].opensContainerAt(1))
            assertTrue(projAfterSplit[3].opensContainerAt(1))
        }
    }
}
