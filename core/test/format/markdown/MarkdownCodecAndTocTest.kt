package io.github.ptitjes.lava.core.format.markdown

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.Position
import io.github.ptitjes.lava.core.crdt.markdown.MdBlockKind
import io.github.ptitjes.lava.core.crdt.markdown.MdBlockWrapper
import io.github.ptitjes.lava.core.crdt.markdown.MdCalloutKind
import io.github.ptitjes.lava.core.crdt.markdown.MdListKind
import io.github.ptitjes.lava.core.crdt.markdown.MdSpanStyle
import io.github.ptitjes.lava.core.crdt.markdown.WrapperProjection
import io.github.ptitjes.lava.core.crdt.markdown.mdRichText
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val MarkdownCodecAndTocTest by testSuite {

    testSuite("MarkdownCodec round-trip parsing and serialization") {
        test("round-trips headings, paragraphs, soft breaks, code blocks, horizontal rules, quotes, callouts, and inline spans.") {
            val md = """
                # Main Heading

                Paragraph with **bold**, *italic*, ~~strike~~, <u>underline</u>, `code`, and [Lava](https://lava.dev "Title").
                Second soft-wrapped line in same paragraph.

                ```kotlin
                fun greet(): String {
                    return "Hello"
                }
                ```

                ---

                > Quoted line 1
                >
                > Quoted paragraph 2

                > [!WARNING]
                > Careful with concurrent mutations
            """.trimIndent()

            val doc = MarkdownCodec.parse("peer-a", md)
            val rope = doc.currentRope

            // Check block kinds and count
            // 0: Heading(1) "Main Heading"
            // 1: Paragraph "Paragraph with ...\nSecond soft-wrapped line in same paragraph."
            // 2: CodeBlock("kotlin") "fun greet(): String {\n    return \"Hello\"\n}"
            // 3: HorizontalRule ""
            // 4: Paragraph (Blockquote) "Quoted line 1"
            // 5: Paragraph (Blockquote, same WrapperId) "Quoted paragraph 2"
            // 6: Paragraph (Callout(Warning)) "Careful with concurrent mutations"
            assertEquals(7, rope.blockCount)
            assertEquals(MdBlockKind.Heading(1), rope.blockByIndex(0).attributes.kind)
            assertEquals("Main Heading", rope.text(rope.blockByIndex(0).charRange))

            val p1 = rope.blockByIndex(1)
            assertEquals(MdBlockKind.Paragraph, p1.attributes.kind)
            assertTrue(rope.text(p1.charRange).contains("\nSecond soft-wrapped line"))

            val stylesInP1 = rope.spansIn(p1.charRange).map { it.payload.style }
            assertTrue(MdSpanStyle.Bold in stylesInP1)
            assertTrue(MdSpanStyle.Italic in stylesInP1)
            assertTrue(MdSpanStyle.Strikethrough in stylesInP1)
            assertTrue(MdSpanStyle.Underline in stylesInP1)
            assertTrue(MdSpanStyle.InlineCode in stylesInP1)
            assertTrue(stylesInP1.any { it is MdSpanStyle.Link && it.url == "https://lava.dev" && it.title == "Title" })

            val codeBlock = rope.blockByIndex(2)
            assertEquals(MdBlockKind.CodeBlock("kotlin"), codeBlock.attributes.kind)
            assertEquals("fun greet(): String {\n    return \"Hello\"\n}", rope.text(codeBlock.charRange))

            assertEquals(MdBlockKind.HorizontalRule, rope.blockByIndex(3).attributes.kind)

            val q1 = rope.blockByIndex(4)
            val q2 = rope.blockByIndex(5)
            assertTrue(q1.attributes.wrappers.single() is MdBlockWrapper.Blockquote)
            assertEquals(q1.attributes.wrappers.single().id, q2.attributes.wrappers.single().id)

            val calloutBlock = rope.blockByIndex(6)
            val calloutWrapper = calloutBlock.attributes.wrappers.single() as MdBlockWrapper.Callout
            assertEquals(MdCalloutKind.Warning, calloutWrapper.kind)

            // Serialize back and re-parse -> structural equivalence
            val serialized = MarkdownCodec.serialize(rope)
            val reparsed = MarkdownCodec.parse("peer-b", serialized)
            assertEquals(rope.text(), reparsed.currentRope.text())
            assertEquals(rope.blocks.map { it.attributes.kind }, reparsed.currentRope.blocks.map { it.attributes.kind })
            assertEquals(rope.spans.map { it.start to (it.end to it.payload.style) }, reparsed.currentRope.spans.map { it.start to (it.end to it.payload.style) })
        }

        test("round-trips multi-paragraph and multi-block list items sharing WrapperId equivalence classes.") {
            val md = """
                - First bullet paragraph 1

                  First bullet paragraph 2

                  ```bash
                  echo "inside first bullet"
                  ```
                - Second bullet item
                1. Ordered item one
                2. Ordered item two
                - [ ] Unchecked task
                - [x] Completed task
            """.trimIndent()

            val doc = MarkdownCodec.parse("peer-a", md)
            val rope = doc.currentRope
            val projections = WrapperProjection.project(rope.blocks.map { it.attributes })

            // Blocks 0, 1, 2 belong to the first bullet item and share the same WrapperId at depth 0
            assertEquals(8, rope.blockCount)
            assertTrue(projections[0].opensContainerAt(0))
            assertTrue(projections[1].continuesContainerAt(0))
            assertTrue(projections[2].continuesContainerAt(0))
            assertEquals(MdBlockKind.CodeBlock("bash"), rope.blockByIndex(2).attributes.kind)

            // Block 3 is the second bullet item with a distinct WrapperId
            assertTrue(projections[3].opensContainerAt(0))

            // Blocks 4, 5 are ordered items
            val ord1 = rope.blockByIndex(4).attributes.wrappers.single() as MdBlockWrapper.ListItem
            val ord2 = rope.blockByIndex(5).attributes.wrappers.single() as MdBlockWrapper.ListItem
            assertEquals(MdListKind.Ordered, ord1.kind)
            assertEquals(MdListKind.Ordered, ord2.kind)
            assertTrue(projections[4].opensContainerAt(0))
            assertTrue(projections[5].opensContainerAt(0))

            // Blocks 6, 7 are task items
            val task1 = rope.blockByIndex(6).attributes.wrappers.single() as MdBlockWrapper.ListItem
            val task2 = rope.blockByIndex(7).attributes.wrappers.single() as MdBlockWrapper.ListItem
            assertEquals(false, task1.checked)
            assertEquals(true, task2.checked)

            // Round-trip serialization preserves multi-block list item WrapperId grouping
            val serialized = MarkdownCodec.serialize(rope)
            val reparsed = MarkdownCodec.parse("peer-b", serialized)
            val reparsedProj = WrapperProjection.project(reparsed.currentRope.blocks.map { it.attributes })
            assertEquals(rope.blockCount, reparsed.currentRope.blockCount)
            assertTrue(reparsedProj[0].opensContainerAt(0))
            assertTrue(reparsedProj[1].continuesContainerAt(0))
            assertTrue(reparsedProj[2].continuesContainerAt(0))
            assertTrue(reparsedProj[3].opensContainerAt(0))
        }

        test("insertMarkdown inserts parsed blocks and spans at arbitrary caret offset.") {
            val doc = mdRichText("peer-a")
            doc.edit(coalesce = false) {
                insert(0, "BeforeAfter")
            }
            doc.edit(coalesce = false) {
                insertMarkdown(6, "**Bold** middle\n\n## Subheading")
            }
            assertEquals(2, doc.currentRope.blockCount)
            assertEquals("BeforeBold middle", doc.currentRope.text(doc.currentRope.blockByIndex(0).charRange))
            assertEquals("SubheadingAfter", doc.currentRope.text(doc.currentRope.blockByIndex(1).charRange))
            assertEquals(MdBlockKind.Heading(2), doc.currentRope.blockByIndex(1).attributes.kind)
            assertEquals(1, doc.currentRope.spans.size)
            assertEquals(6, doc.currentRope.spans[0].start)
            assertEquals(10, doc.currentRope.spans[0].end)
            assertEquals(MdSpanStyle.Bold, doc.currentRope.spans[0].payload.style)
        }
    }

    testSuite("MarkdownToc hierarchical TOC and activeTocEntryAt resolution") {
        test("extracts flat toc, hierarchical tocTree, disambiguates duplicate slugs, and resolves activeTocEntryAt.") {
            val md = """
                Preface before any heading

                # Overview

                Overview body text

                ## Architecture

                Details of architecture

                ### Rope Layer

                ## Overview

                Duplicate heading title body
            """.trimIndent()

            val doc = MarkdownCodec.parse("peer-a", md)
            val rope = doc.currentRope

            val toc = rope.toc()
            assertEquals(4, toc.size)
            assertEquals("Overview", toc[0].title)
            assertEquals("overview", toc[0].slug)
            assertEquals(1, toc[0].level)

            assertEquals("Architecture", toc[1].title)
            assertEquals("architecture", toc[1].slug)
            assertEquals(2, toc[1].level)

            assertEquals("Rope Layer", toc[2].title)
            assertEquals("rope-layer", toc[2].slug)
            assertEquals(3, toc[2].level)

            // Duplicate "Overview" gets slug "overview-1"
            assertEquals("Overview", toc[3].title)
            assertEquals("overview-1", toc[3].slug)
            assertEquals(2, toc[3].level)

            // Hierarchical tree: H1 "Overview" has 2 children: H2 "Architecture" (which has child H3 "Rope Layer") and H2 "Overview"
            val tree = rope.tocTree()
            assertEquals(1, tree.size)
            assertEquals("overview", tree[0].entry.slug)
            assertEquals(2, tree[0].children.size)
            assertEquals("architecture", tree[0].children[0].entry.slug)
            assertEquals(1, tree[0].children[0].children.size)
            assertEquals("rope-layer", tree[0].children[0].children[0].entry.slug)
            assertEquals("overview-1", tree[0].children[1].entry.slug)

            // activeTocEntryAt before first heading is null
            assertNull(rope.activeTocEntryAt(0))
            assertNull(rope.activeTocEntryAt(Position(0, 5)))

            // Inside "Overview" body (block 2) -> resolves to toc[0]
            val overviewBodyBlock = rope.blockByIndex(2)
            assertEquals(toc[0], rope.activeTocEntryAt(overviewBodyBlock.charRange.first))

            // Inside "Architecture" body (block 4) -> resolves to toc[1]
            val archBodyBlock = rope.blockByIndex(4)
            assertEquals(toc[1], rope.activeTocEntryAt(archBodyBlock.charRange.first))

            // At end of document -> resolves to toc[3] ("overview-1")
            assertEquals(toc[3], rope.activeTocEntryAt(rope.length))

            // Lookup by slug and BlockId
            assertEquals(toc[2], rope.tocEntryBySlug("rope-layer"))
            assertEquals(toc[1], rope.tocEntryByBlockId(toc[1].blockId))
        }
    }
}
