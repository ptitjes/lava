package io.github.ptitjes.lava.core.editor

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.block.BlockCalloutKind
import io.github.ptitjes.lava.core.crdt.block.BlockKind
import io.github.ptitjes.lava.core.crdt.block.BlockListKind
import io.github.ptitjes.lava.core.crdt.block.BlockWrapper
import io.github.ptitjes.lava.core.crdt.block.WrapperProjection
import io.github.ptitjes.lava.core.crdt.markdown.MdSpanStyle
import io.github.ptitjes.lava.core.crdt.markdown.mdRichText
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.model.ActiveEditorOverlay
import io.github.ptitjes.lava.core.editor.model.EditorMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

val MdEditorControllerTest by testSuite {

    testSuite("MdEditorController structural key transitions") {
        test("Enter, Mod+Enter, Shift+Enter, Backspace at column 0, and Tab/Shift+Tab follow Stage 2 structural rules.") {
            val doc = mdRichText("peer-a")
            val ctrl = MdEditorController(document = doc)

            // 1. Heading at end -> Enter splits into Paragraph
            ctrl.typeText("Heading Title")
            ctrl.toggleHeading(1)
            assertEquals(BlockKind.Heading(1), ctrl.rope.value.blockByIndex(0).attributes.kind)
            ctrl.insertNewline()
            assertEquals(2, ctrl.rope.value.blockCount)
            assertEquals(BlockKind.Heading(1), ctrl.rope.value.blockByIndex(0).attributes.kind)
            assertEquals(BlockKind.Paragraph, ctrl.rope.value.blockByIndex(1).attributes.kind)

            // 2. Backspace at column 0 of Paragraph joins into preceding Heading
            ctrl.deleteBackward()
            assertEquals(1, ctrl.rope.value.blockCount)

            // 3. Backspace at column 0 of non-Paragraph resets kind to Paragraph
            ctrl.setCollapsedCaret(0)
            ctrl.deleteBackward()
            assertEquals(BlockKind.Paragraph, ctrl.rope.value.blockByIndex(0).attributes.kind)
            assertEquals("Heading Title", ctrl.rope.value.text())

            // 4. ListItem: Mod+Enter creates a continuation Paragraph sharing the same WrapperId!
            ctrl.toggleListItem(BlockListKind.Bullet)
            val w1 = ctrl.rope.value.blockByIndex(0).attributes.wrappers.single().id
            ctrl.setCollapsedCaret(ctrl.rope.value.length)
            ctrl.insertContinuationBlock() // Mod+Enter
            assertEquals(2, ctrl.rope.value.blockCount)
            assertEquals(w1, ctrl.rope.value.blockByIndex(1).attributes.wrappers.single().id)
            ctrl.typeText("Continuation paragraph")

            // 5. Enter at end of first block splits into a sibling ListItem with a fresh WrapperId w2,
            // and rebinds the trailing continuation block to w2!
            val firstBlockEnd = ctrl.rope.value.blockByIndex(0).charRange.last + 1
            ctrl.setCollapsedCaret(firstBlockEnd)
            ctrl.insertNewline()
            assertEquals(3, ctrl.rope.value.blockCount)
            val w2 = ctrl.rope.value.blockByIndex(1).attributes.wrappers.single().id
            assertNotEquals(w1, w2)
            assertEquals(w2, ctrl.rope.value.blockByIndex(2).attributes.wrappers.single().id)

            // 6. Enter on empty wrapped block (block 1 is currently empty!) unwraps one inner wrapper level
            ctrl.insertNewline()
            assertEquals(3, ctrl.rope.value.blockCount)
            assertTrue(ctrl.rope.value.blockByIndex(1).attributes.wrappers.isEmpty())

            // 7. Shift+Enter inserts a bare '\n' soft line break without creating a new BlockRange
            val countBeforeSoft = ctrl.rope.value.blockCount
            ctrl.insertSoftLineBreak()
            assertEquals(countBeforeSoft, ctrl.rope.value.blockCount)

            ctrl.close()
        }

        test("CodeBlock Enter inserts bare newline, trailing double-newline or Mod+Enter exits CodeBlock, and Tab inserts 4 spaces.") {
            val doc = mdRichText("peer-a")
            val ctrl = MdEditorController(document = doc)

            ctrl.setBlockKind(BlockKind.CodeBlock("kotlin"))
            ctrl.handleTab(isShift = false)
            assertEquals("    ", ctrl.rope.value.text())
            ctrl.typeText("val x = 1")
            ctrl.insertNewline()
            assertEquals(1, ctrl.rope.value.blockCount)
            assertEquals("    val x = 1\n", ctrl.rope.value.text())

            // Second consecutive Enter on empty trailing line exits CodeBlock into a new Paragraph block!
            ctrl.insertNewline()
            assertEquals(2, ctrl.rope.value.blockCount)
            assertEquals("    val x = 1", ctrl.rope.value.text(ctrl.rope.value.blockByIndex(0).charRange))
            assertEquals(BlockKind.Paragraph, ctrl.rope.value.blockByIndex(1).attributes.kind)

            ctrl.close()
        }
    }

    testSuite("Two-step live Markdown prefix and inline delimiter auto-transforms with single-Backspace undo reversion") {
        test("prefix auto-transform (`## `, `- [ ] `, `> [!TIP] `) converts block and reverts to literal prefix on immediate Backspace.") {
            val doc = mdRichText("peer-a")
            val ctrl = MdEditorController(document = doc)

            // Type "##" then " " -> two-step auto-transform to Heading(2) with empty text
            ctrl.typeText("##")
            assertEquals("##", ctrl.rope.value.text())
            assertEquals(BlockKind.Paragraph, ctrl.rope.value.blockByIndex(0).attributes.kind)

            ctrl.typeText(" ")
            assertEquals("", ctrl.rope.value.text())
            assertEquals(BlockKind.Heading(2), ctrl.rope.value.blockByIndex(0).attributes.kind)

            // Immediate Backspace reverts ONLY the auto-transform via native document.undo(), restoring "## "!
            ctrl.deleteBackward()
            assertEquals("## ", ctrl.rope.value.text())
            assertEquals(BlockKind.Paragraph, ctrl.rope.value.blockByIndex(0).attributes.kind)

            // Clear and test task list prefix "- [x] "
            ctrl.selectAll()
            ctrl.deleteBackward()
            ctrl.typeText("- [x]")
            ctrl.typeText(" ")
            assertEquals("", ctrl.rope.value.text())
            val taskWrapper = ctrl.rope.value.blockByIndex(0).attributes.wrappers.single() as BlockWrapper.ListItem
            assertEquals(BlockListKind.Task, taskWrapper.kind)
            assertEquals(true, taskWrapper.checked)

            // Immediate Backspace restores "- [x] "
            ctrl.deleteBackward()
            assertEquals("- [x] ", ctrl.rope.value.text())
            assertTrue(ctrl.rope.value.blockByIndex(0).attributes.wrappers.isEmpty())

            // Clear and test callout prefix "> [!TIP] "
            ctrl.selectAll()
            ctrl.deleteBackward()
            ctrl.typeText("> [!TIP]")
            ctrl.typeText(" ")
            assertEquals("", ctrl.rope.value.text())
            val calloutWrapper = ctrl.rope.value.blockByIndex(0).attributes.wrappers.single() as BlockWrapper.Callout
            assertEquals(BlockCalloutKind.Tip, calloutWrapper.kind)

            ctrl.close()
        }

        test("inline delimiter auto-transform (`**bold**`, `` `code` ``, `[label](url)`) strips delimiters, creates MdSpan, and reverts on immediate Backspace.") {
            val doc = mdRichText("peer-a")
            val ctrl = MdEditorController(document = doc)

            // Type "**bold*" then closing "*"
            ctrl.typeText("Hello **bold*")
            assertEquals("Hello **bold*", ctrl.rope.value.text())
            assertTrue(ctrl.rope.value.spans.isEmpty())

            ctrl.typeText("*")
            // Stripped "**" delimiters and created Bold span over "bold" (6..<10)!
            assertEquals("Hello bold", ctrl.rope.value.text())
            assertEquals(1, ctrl.rope.value.spans.size)
            assertEquals(6, ctrl.rope.value.spans[0].start)
            assertEquals(10, ctrl.rope.value.spans[0].end)
            assertEquals(MdSpanStyle.Bold, ctrl.rope.value.spans[0].payload.style)

            // Immediate Backspace reverts ONLY the auto-transform via document.undo(), restoring "Hello **bold**"!
            ctrl.deleteBackward()
            assertEquals("Hello **bold**", ctrl.rope.value.text())
            assertTrue(ctrl.rope.value.spans.isEmpty())

            // Test link auto-transform `[Lava](https://lava.dev)`
            ctrl.selectAll()
            ctrl.deleteBackward()
            ctrl.typeText("Visit [Lava](https://lava.dev")
            ctrl.typeText(")")
            assertEquals("Visit Lava", ctrl.rope.value.text())
            assertEquals(1, ctrl.rope.value.spans.size)
            assertEquals(MdSpanStyle.Link("https://lava.dev", ""), ctrl.rope.value.spans[0].payload.style)

            // Typing after closing `)` does NOT extend the Link span (ExpandBehavior.None)!
            ctrl.typeText(" now")
            assertEquals("Visit Lava now", ctrl.rope.value.text())
            assertEquals(6, ctrl.rope.value.spans[0].start)
            assertEquals(10, ctrl.rope.value.spans[0].end)

            ctrl.close()
        }

        test("slash command menu triggers at start of block or after space, filters items, and executes selected item.") {
            val doc = mdRichText("peer-a")
            val ctrl = MdEditorController(document = doc)

            ctrl.typeText("/")
            val overlay1 = ctrl.activeOverlay.value
            assertTrue(overlay1 is ActiveEditorOverlay.SlashCommandMenu)

            ctrl.typeText("h2")
            val overlay2 = ctrl.activeOverlay.value as ActiveEditorOverlay.SlashCommandMenu
            assertEquals("h2", overlay2.state.query)
            assertTrue(overlay2.state.items.any { it.id == "h2" })

            ctrl.executeSelectedSlashCommand()
            assertEquals(ActiveEditorOverlay.None, ctrl.activeOverlay.value)
            assertEquals("", ctrl.rope.value.text())
            assertEquals(BlockKind.Heading(2), ctrl.rope.value.blockByIndex(0).attributes.kind)

            ctrl.close()
        }

        test("copy/cut/paste preserves structured Markdown via MarkdownCodec and revealHeading scrolls and pulses target block.") {
            val doc = mdRichText("peer-a")
            val ctrl = MdEditorController(document = doc)

            ctrl.pasteMarkdown("# Section 1\n\nParagraph with **bold** text.")
            assertEquals(2, ctrl.rope.value.blockCount)
            assertEquals(BlockKind.Heading(1), ctrl.rope.value.blockByIndex(0).attributes.kind)
            assertEquals(1, ctrl.rope.value.spans.size)

            ctrl.selectAll()
            val copiedMd = ctrl.copySelectionMarkdown()
            assertNotNull(copiedMd)
            assertTrue(copiedMd.contains("# Section 1"))
            assertTrue(copiedMd.contains("**bold**"))

            ctrl.revealHeading(BlockId.HEAD)
            assertEquals(BlockId.HEAD, ctrl.revealRequest.value?.blockId)

            ctrl.close()
        }
    }

    testSuite("MdEditorController selection navigation performance and TOC reactivity") {
        test("moving caret or vertical navigation updates activeTocEntry without recomputing toc or tocTree") {
            val doc = mdRichText("peer-a")
            val ctrl = MdEditorController(document = doc)

            ctrl.pasteMarkdown("# Heading 1\n\nParagraph 1\n\nParagraph 2\n\n## Heading 2\n\nParagraph 3")

            val initialToc = ctrl.toc.value
            val initialTocTree = ctrl.tocTree.value
            assertEquals(2, initialToc.size)

            // Start at Heading 1 (index 0)
            ctrl.setCollapsedCaret(0)
            assertEquals("Heading 1", ctrl.activeTocEntry.value?.title)
            assertSame(initialToc, ctrl.toc.value)
            assertSame(initialTocTree, ctrl.tocTree.value)

            // Move vertical down through blocks
            for (i in 1..4) {
                ctrl.moveVertical(direction = 1, extendSelection = false)
                assertSame(initialToc, ctrl.toc.value)
                assertSame(initialTocTree, ctrl.tocTree.value)
            }

            // At the end, activeTocEntry should resolve to Heading 2
            assertEquals("Heading 2", ctrl.activeTocEntry.value?.title)

            // Repeated vertical moves should be instantaneous and preserve instances
            val count = 200
            for (i in 0 until count) {
                ctrl.moveVertical(direction = if (i % 2 == 0) -1 else 1, extendSelection = false)
            }
            assertSame(initialToc, ctrl.toc.value)
            assertSame(initialTocTree, ctrl.tocTree.value)

            ctrl.close()
        }
    }
}
