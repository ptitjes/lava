package io.github.ptitjes.lava.core.editor
import io.github.ptitjes.lava.core.text.RichText
import io.github.ptitjes.lava.core.text.Text

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.text.MdRichText
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.text.md.MdCalloutKind
import io.github.ptitjes.lava.core.text.md.MdListKind
import io.github.ptitjes.lava.core.text.md.MdSpanStyle
import io.github.ptitjes.lava.core.text.md.WrapperProjection
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.model.ActiveEditorOverlay
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

val MdEditorControllerTest by testSuite {

    testSuite("MdEditorController structural key transitions") {
        test("Enter, Mod+Enter, Shift+Enter, Backspace at column 0, and Tab/Shift+Tab follow Stage 2 structural rules.") {
            val doc = MdRichText("peer-a")
            val ctrl = MdEditorController(document = doc)

            // 1. Heading at end -> Enter splits into Paragraph
            ctrl.typeText("Heading Title")
            ctrl.toggleHeading(1)
            assertEquals(MdBlockKind.Heading(1), ctrl.rope.value.blockByIndex(0).attributes.kind)
            ctrl.insertNewline()
            assertEquals(2, ctrl.rope.value.blockCount)
            assertEquals(MdBlockKind.Heading(1), ctrl.rope.value.blockByIndex(0).attributes.kind)
            assertEquals(MdBlockKind.Paragraph, ctrl.rope.value.blockByIndex(1).attributes.kind)

            // 2. Backspace at column 0 of Paragraph joins into preceding Heading
            ctrl.deleteBackward()
            assertEquals(1, ctrl.rope.value.blockCount)

            // 3. Backspace at column 0 of non-Paragraph resets kind to Paragraph
            ctrl.setCollapsedCaret(0)
            ctrl.deleteBackward()
            assertEquals(MdBlockKind.Paragraph, ctrl.rope.value.blockByIndex(0).attributes.kind)
            assertEquals("Heading Title", ctrl.rope.value.text())

            // 4. ListItem: Mod+Enter creates a continuation Paragraph sharing the same WrapperId!
            ctrl.toggleListItem(MdListKind.Bullet)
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
            val doc = MdRichText("peer-a")
            val ctrl = MdEditorController(document = doc)

            ctrl.setBlockKind(MdBlockKind.CodeBlock("kotlin"))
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
            assertEquals(MdBlockKind.Paragraph, ctrl.rope.value.blockByIndex(1).attributes.kind)

            ctrl.close()
        }
    }

    testSuite("Two-step live Markdown prefix and inline delimiter auto-transforms with single-Backspace undo reversion") {
        test("prefix auto-transform (`## `, `- [ ] `, `> [!TIP] `) converts block and reverts to literal prefix on immediate Backspace.") {
            val doc = MdRichText("peer-a")
            val ctrl = MdEditorController(document = doc)

            // Type "##" then " " -> two-step auto-transform to Heading(2) with empty text
            ctrl.typeText("##")
            assertEquals("##", ctrl.rope.value.text())
            assertEquals(MdBlockKind.Paragraph, ctrl.rope.value.blockByIndex(0).attributes.kind)

            ctrl.typeText(" ")
            assertEquals("", ctrl.rope.value.text())
            assertEquals(MdBlockKind.Heading(2), ctrl.rope.value.blockByIndex(0).attributes.kind)

            // Immediate Backspace reverts ONLY the auto-transform via native document.undo(), restoring "## "!
            ctrl.deleteBackward()
            assertEquals("## ", ctrl.rope.value.text())
            assertEquals(MdBlockKind.Paragraph, ctrl.rope.value.blockByIndex(0).attributes.kind)

            // Clear and test task list prefix "- [x] "
            ctrl.selectAll()
            ctrl.deleteBackward()
            ctrl.typeText("- [x]")
            ctrl.typeText(" ")
            assertEquals("", ctrl.rope.value.text())
            val taskWrapper = ctrl.rope.value.blockByIndex(0).attributes.wrappers.single() as MdBlockWrapper.ListItem
            assertEquals(MdListKind.Task, taskWrapper.kind)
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
            val calloutWrapper = ctrl.rope.value.blockByIndex(0).attributes.wrappers.single() as MdBlockWrapper.Callout
            assertEquals(MdCalloutKind.Tip, calloutWrapper.kind)

            ctrl.close()
        }

        test("inline delimiter auto-transform (`**bold**`, `` `code` ``, `[label](url)`) strips delimiters, creates MdSpan, and reverts on immediate Backspace.") {
            val doc = MdRichText("peer-a")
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
            val doc = MdRichText("peer-a")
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
            assertEquals(MdBlockKind.Heading(2), ctrl.rope.value.blockByIndex(0).attributes.kind)

            ctrl.close()
        }

        test("typing unknown slash command keeps overlay active with empty items and restores items on backspace.") {
            val doc = MdRichText("peer-a")
            val ctrl = MdEditorController(document = doc)

            ctrl.typeText("/")
            val overlay1 = ctrl.activeOverlay.value
            assertTrue(overlay1 is ActiveEditorOverlay.SlashCommandMenu)
            assertEquals("", overlay1.state.query)
            assertTrue(overlay1.state.items.isNotEmpty())

            // Type non-existing action "bla"
            ctrl.typeText("bla")
            val overlay2 = ctrl.activeOverlay.value
            assertTrue(overlay2 is ActiveEditorOverlay.SlashCommandMenu)
            assertEquals("bla", overlay2.state.query)
            assertTrue(overlay2.state.items.isEmpty())
            assertEquals("/bla", ctrl.rope.value.text())

            // Backspace 'a' -> query "bl"
            ctrl.deleteBackward()
            val overlay3 = ctrl.activeOverlay.value
            assertTrue(overlay3 is ActiveEditorOverlay.SlashCommandMenu)
            assertEquals("bl", overlay3.state.query)
            assertTrue(overlay3.state.items.isNotEmpty())
            assertEquals("/bl", ctrl.rope.value.text())

            // Backspace 'l' -> query "b"
            ctrl.deleteBackward()
            val overlay4 = ctrl.activeOverlay.value
            assertTrue(overlay4 is ActiveEditorOverlay.SlashCommandMenu)
            assertEquals("b", overlay4.state.query)
            assertTrue(overlay4.state.items.isNotEmpty())

            // Backspace 'b' -> query ""
            ctrl.deleteBackward()
            val overlay5 = ctrl.activeOverlay.value
            assertTrue(overlay5 is ActiveEditorOverlay.SlashCommandMenu)
            assertEquals("", overlay5.state.query)
            assertEquals("/", ctrl.rope.value.text())

            // Backspace '/' -> overlay dismissed
            ctrl.deleteBackward()
            assertEquals(ActiveEditorOverlay.None, ctrl.activeOverlay.value)
            assertEquals("", ctrl.rope.value.text())

            ctrl.close()
        }

        test("pressing newline with unknown slash command dismisses overlay and inserts newline cleanly.") {
            val doc = MdRichText("peer-a")
            val ctrl = MdEditorController(document = doc)

            ctrl.typeText("/")
            ctrl.typeText("nonexistent")
            val overlay = ctrl.activeOverlay.value
            assertTrue(overlay is ActiveEditorOverlay.SlashCommandMenu)
            assertTrue(overlay.state.items.isEmpty())

            ctrl.insertNewline()
            assertEquals(ActiveEditorOverlay.None, ctrl.activeOverlay.value)
            assertEquals(2, ctrl.rope.value.blockCount)

            ctrl.close()
        }

        test("copy/cut/paste preserves structured Markdown via MarkdownCodec and revealHeading scrolls and pulses target block.") {
            val doc = MdRichText("peer-a")
            val ctrl = MdEditorController(document = doc)

            val job = ctrl.pasteMarkdown("# Section 1\n\nParagraph with **bold** text.")
            job.join()
            assertEquals(2, ctrl.rope.value.blockCount)
            assertEquals(MdBlockKind.Heading(1), ctrl.rope.value.blockByIndex(0).attributes.kind)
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

        test("pasting markdown structures headings, spans, callouts, and code blocks asynchronously.") {
            val doc = MdRichText("peer-a")
            val ctrl = MdEditorController(document = doc)

            val markdownPayload =
                """
                # Title
                
                Intro paragraph with **bold**, *italic*, and `inline code`.
                
                - Bullet item 1
                - Bullet item 2 with [Link](https://example.com)
                
                > [!NOTE]
                > Callout note.
                
                ```kotlin
                fun main() = println("Hello")
                ```
            """
                    .trimIndent()

            val job = ctrl.pasteMarkdown(markdownPayload)
            job.join()

            assertTrue(ctrl.rope.value.blockCount >= 5)
            assertEquals(MdBlockKind.Heading(1), ctrl.rope.value.blockByIndex(0).attributes.kind)
            assertTrue(ctrl.rope.value.spans.any { it.payload.style == MdSpanStyle.Bold })
            assertTrue(ctrl.rope.value.spans.any { it.payload.style == MdSpanStyle.Italic })
            assertTrue(ctrl.rope.value.spans.any { it.payload.style == MdSpanStyle.InlineCode })
            assertTrue(ctrl.rope.value.spans.any { it.payload.style is MdSpanStyle.Link })

            ctrl.close()
        }

        test("pasting over active selection replaces selected range.") {
            val doc = MdRichText("peer-a")
            val ctrl = MdEditorController(document = doc)

            ctrl.typeText("Prefix OldContent Suffix")
            ctrl.setSelection(anchorIndex = 7, focusIndex = 17) // selects "OldContent"

            val job = ctrl.pasteMarkdown("**NewContent**")
            job.join()

            assertEquals("Prefix NewContent Suffix", ctrl.rope.value.text())
            assertEquals(1, ctrl.rope.value.spans.size)
            assertEquals(MdSpanStyle.Bold, ctrl.rope.value.spans[0].payload.style)
            assertEquals(7, ctrl.rope.value.spans[0].start)
            assertEquals(17, ctrl.rope.value.spans[0].end)
            assertEquals(17, ctrl.selection.value.focus.index)

            ctrl.close()
        }

        test("pasting large markdown payload constructs all blocks.") {
            val doc = MdRichText("peer-a")
            val ctrl = MdEditorController(document = doc)

            val sb = StringBuilder()
            for (i in 1..100) {
                sb.append("## Heading $i\n\n")
                sb.append("Paragraph $i with **bold text** and `code`.\n\n")
                sb.append("- [ ] Task $i\n")
                sb.append("- Bullet $i\n\n")
            }

            val job = ctrl.pasteMarkdown(sb.toString())
            job.join()

            assertEquals(400, ctrl.rope.value.blockCount)
            assertEquals(200, ctrl.rope.value.spans.size)

            ctrl.close()
        }

        test("pasting large markdown commits all blocks in a single atomic edit and reverts in a single undo step.") {
            val doc = MdRichText("peer-a")
            val ctrl = MdEditorController(document = doc)

            val sb = StringBuilder()
            sb.append("# Initial Immediate Heading\n\n")
            for (i in 1..100) {
                sb.append("## Heading $i\n\n")
                sb.append("Paragraph $i with **bold text** and `code`.\n\n")
                sb.append("- [ ] Task $i\n")
                sb.append("- Bullet $i\n\n")
            }

            val job = ctrl.pasteMarkdown(sb.toString())
            job.join()

            assertEquals(MdBlockKind.Heading(1), ctrl.rope.value.blockByIndex(0).attributes.kind)
            assertTrue(ctrl.rope.value.text().contains("Initial Immediate Heading"))
            assertEquals(401, ctrl.rope.value.blockCount)
            assertEquals(200, ctrl.rope.value.spans.size)

            // Single-step atomic undo: entire paste (all 401 blocks) is reverted in a single undo
            assertTrue(ctrl.canUndo.value)
            ctrl.undo()
            assertEquals(1, ctrl.rope.value.blockCount)
            assertEquals("", ctrl.rope.value.text())
            assertTrue(ctrl.rope.value.spans.isEmpty())

            // Single-step redo restores the complete document
            assertTrue(ctrl.canRedo.value)
            ctrl.redo()
            assertEquals(401, ctrl.rope.value.blockCount)
            assertEquals(200, ctrl.rope.value.spans.size)

            ctrl.close()
        }

        test("pasting over active selection replaces selection atomically and single undo restores replaced selection.") {
            val doc = MdRichText("peer-a")
            val ctrl = MdEditorController(document = doc)

            ctrl.typeText("OriginalPrefix [ToReplace] OriginalSuffix")
            ctrl.setSelection(anchorIndex = 15, focusIndex = 26) // selects "[ToReplace]"

            val markdownPayload =
                """
                # Replacement Title
                
                Replacement Paragraph 1 with **bold**.
                
                Replacement Paragraph 2 with `code`.
            """
                    .trimIndent()

            val job = ctrl.pasteMarkdown(markdownPayload)
            job.join()

            assertTrue(ctrl.rope.value.text().contains("Replacement Title"))
            assertFalse(ctrl.rope.value.text().contains("[ToReplace]"))
            assertEquals(3, ctrl.rope.value.blockCount)
            assertTrue(ctrl.rope.value.text().contains("OriginalPrefix"))
            assertTrue(ctrl.rope.value.text().contains("OriginalSuffix"))

            // Single undo restores the exact original state with selection target text
            ctrl.undo()
            assertEquals("OriginalPrefix [ToReplace] OriginalSuffix", ctrl.rope.value.text())

            ctrl.close()
        }

        test("pasting inside code block falls back to plain text insertion.") {
            val doc = MdRichText("peer-a")
            val ctrl = MdEditorController(document = doc)

            ctrl.setBlockKind(MdBlockKind.CodeBlock("kotlin"))
            val job = ctrl.pasteMarkdown("# Not A Heading\n**Not bold**")
            job.join()

            assertEquals(1, ctrl.rope.value.blockCount)
            assertEquals(MdBlockKind.CodeBlock("kotlin"), ctrl.rope.value.blockByIndex(0).attributes.kind)
            assertEquals("# Not A Heading\n**Not bold**", ctrl.rope.value.text())
            assertTrue(ctrl.rope.value.spans.isEmpty())

            ctrl.close()
        }
    }

    testSuite("MdEditorController table of contents updates") {
        test("TOC updates correctly on document edits and activeTocEntry tracks cursor movement without recomputing TOC lists.") {
            val doc = MdRichText("peer-a")
            val ctrl = MdEditorController(document = doc)

            ctrl.typeText("Title Section")
            ctrl.toggleHeading(1)
            ctrl.insertNewline()
            ctrl.typeText("Some body text.")
            ctrl.insertNewline()
            ctrl.typeText("Sub Section")
            ctrl.toggleHeading(2)
            ctrl.insertNewline()
            ctrl.typeText("Sub body text.")

            assertEquals(2, ctrl.toc.value.size)
            assertEquals("Title Section", ctrl.toc.value[0].title)
            assertEquals("Sub Section", ctrl.toc.value[1].title)

            val initialTocList = ctrl.toc.value
            val initialTocTree = ctrl.tocTree.value

            // Move cursor to start of document (before first heading body)
            ctrl.setCollapsedCaret(0)
            assertEquals("Title Section", ctrl.activeTocEntry.value?.title)
            // Moving cursor should not recreate the TOC list or tree instances
            assertSame(initialTocList, ctrl.toc.value)
            assertSame(initialTocTree, ctrl.tocTree.value)

            // Move cursor inside second heading section
            val subHeadingOffset = ctrl.rope.value.blockByIndex(2).charRange.first
            ctrl.setCollapsedCaret(subHeadingOffset)
            assertEquals("Sub Section", ctrl.activeTocEntry.value?.title)
            assertSame(initialTocList, ctrl.toc.value)
            assertSame(initialTocTree, ctrl.tocTree.value)

            ctrl.close()
        }
    }

    testSuite("MdEditorController indentBlock and outdentBlock") {
        test("indents and outdents list items and rejects edits in View mode.") {
            val doc = MarkdownCodec.parse("peer-a", "- First\n- Second")
            val ctrl = MdEditorController(document = doc)

            try {
                val b0 = ctrl.rope.value.blockByIndex(0)
                val b1 = ctrl.rope.value.blockByIndex(1)

                // First list item has no preceding list item to indent under
                ctrl.setCollapsedCaret(b0.charRange.first)
                assertFalse(ctrl.indentBlock())

                // Second list item indents under first and outdents back to a sibling list item
                ctrl.setCollapsedCaret(b1.charRange.first)
                assertTrue(ctrl.indentBlock())
                assertEquals(2, ctrl.rope.value.blockByIndex(1).attributes.wrappers.size)
                assertEquals("- First\n    - Second", MarkdownCodec.serialize(ctrl.rope.value))

                // View mode rejects outdent
                ctrl.setMode(EditorMode.View)
                assertFalse(ctrl.outdentBlock())
                assertEquals(2, ctrl.rope.value.blockByIndex(1).attributes.wrappers.size)

                ctrl.setMode(EditorMode.Edit)
                assertTrue(ctrl.outdentBlock())
                assertEquals(1, ctrl.rope.value.blockByIndex(1).attributes.wrappers.size)
                val projectedAfterFirstOutdent =
                    WrapperProjection.project(ctrl.rope.value.blocks.map { it.attributes })
                assertTrue(projectedAfterFirstOutdent[0].opensContainerAt(0))
                assertTrue(projectedAfterFirstOutdent[1].opensContainerAt(0))
                assertEquals("- First\n- Second", MarkdownCodec.serialize(ctrl.rope.value))

                // Second outdent unwraps the top-level list item into a plain paragraph
                assertTrue(ctrl.outdentBlock())
                assertTrue(ctrl.rope.value.blockByIndex(1).attributes.wrappers.isEmpty())
                assertEquals("- First\n\nSecond", MarkdownCodec.serialize(ctrl.rope.value))
            } finally {
                ctrl.close()
            }
        }

        test("preserves nested list kind and task state across multi-level outdent.") {
            val doc = MarkdownCodec.parse("peer-a", "- Parent\n    - [x] Child\n        1. Grandchild")
            val ctrl = MdEditorController(document = doc)

            try {
                val grandchildOffset = ctrl.rope.value.blockByIndex(2).charRange.first
                ctrl.setCollapsedCaret(grandchildOffset)

                // Depth 2 -> Depth 1 (sibling ordered item under Parent)
                assertTrue(ctrl.outdentBlock())
                val atDepth1 = ctrl.rope.value.blockByIndex(2).attributes.wrappers
                assertEquals(2, atDepth1.size)
                assertEquals(MdListKind.Ordered, (atDepth1.last() as MdBlockWrapper.ListItem).kind)
                assertEquals(
                    "- Parent\n    - [x] Child\n    1. Grandchild",
                    MarkdownCodec.serialize(ctrl.rope.value),
                )

                // Outdent task Child (depth 1 -> depth 0), keeping checked=true and reparenting Grandchild under Child
                val childOffset = ctrl.rope.value.blockByIndex(1).charRange.first
                ctrl.setCollapsedCaret(childOffset)
                assertTrue(ctrl.outdentBlock())
                val childWrapper =
                    ctrl.rope.value.blockByIndex(1).attributes.wrappers.single() as MdBlockWrapper.ListItem
                assertEquals(MdListKind.Task, childWrapper.kind)
                assertEquals(true, childWrapper.checked)
                assertEquals(
                    "- Parent\n- [x] Child\n    1. Grandchild",
                    MarkdownCodec.serialize(ctrl.rope.value),
                )
            } finally {
                ctrl.close()
            }
        }

        test("outdenting a nested item moves its continuation and children out and reparents trailing siblings atomically.") {
            val doc = MarkdownCodec.parse("peer-a", "- Parent\n    - Child 1\n        - Grand\n    - Child 2")
            val ctrl = MdEditorController(document = doc)

            try {
                // Insert a continuation paragraph inside Child 1
                val child1End = ctrl.rope.value.blockByIndex(1).charRange.last + 1
                ctrl.setCollapsedCaret(child1End)
                ctrl.insertContinuationBlock()
                ctrl.typeText("Cont of Child 1")

                // Outdent Child 1 (block index 1)
                val child1Start = ctrl.rope.value.blockByIndex(1).charRange.first
                ctrl.setCollapsedCaret(child1Start)
                assertTrue(ctrl.outdentBlock())

                val proj = WrapperProjection.project(ctrl.rope.value.blocks.map { it.attributes })
                assertTrue(proj[0].opensContainerAt(0)) // - Parent
                assertTrue(proj[1].opensContainerAt(0)) // - Child 1
                assertEquals(1, proj[1].steps.size)
                assertTrue(proj[2].continuesContainerAt(0)) // Cont of Child 1
                assertEquals(1, proj[2].steps.size)
                assertTrue(proj[3].continuesContainerAt(0)) // - Grand under Child 1
                assertTrue(proj[3].opensContainerAt(1))
                assertTrue(proj[4].continuesContainerAt(0)) // - Child 2 under Child 1
                assertTrue(proj[4].opensContainerAt(1))

                assertEquals(
                    "- Parent\n- Child 1\n\n    Cont of Child 1\n    - Grand\n    - Child 2",
                    MarkdownCodec.serialize(ctrl.rope.value),
                )

                // Single undo restores the entire previous hierarchy
                assertTrue(ctrl.undo())
                assertEquals(2, ctrl.rope.value.blockByIndex(1).attributes.wrappers.size)
                assertEquals(3, ctrl.rope.value.blockByIndex(3).attributes.wrappers.size)
                assertEquals(
                    ctrl.rope.value.blockByIndex(0).attributes.wrappers[0].id,
                    ctrl.rope.value.blockByIndex(4).attributes.wrappers[0].id,
                )
            } finally {
                ctrl.close()
            }
        }

        test("outdenting a continuation block inside a nested list item moves it to parent continuation.") {
            val doc = MarkdownCodec.parse("peer-a", "- Parent\n    - Child")
            val ctrl = MdEditorController(document = doc)

            try {
                val childEnd = ctrl.rope.value.blockByIndex(1).charRange.last + 1
                ctrl.setCollapsedCaret(childEnd)
                ctrl.insertContinuationBlock()
                ctrl.typeText("Nested cont")

                // Outdent continuation block -> becomes continuation of Parent (depth 0, same WrapperId as Parent)
                assertTrue(ctrl.outdentBlock())
                val proj = WrapperProjection.project(ctrl.rope.value.blocks.map { it.attributes })
                assertEquals(1, proj[2].steps.size)
                assertTrue(proj[2].continuesContainerAt(0))
                assertEquals(
                    ctrl.rope.value.blockByIndex(0).attributes.wrappers[0].id,
                    ctrl.rope.value.blockByIndex(2).attributes.wrappers[0].id,
                )

                // Second outdent unwraps it completely to a plain paragraph
                assertTrue(ctrl.outdentBlock())
                assertTrue(ctrl.rope.value.blockByIndex(2).attributes.wrappers.isEmpty())
            } finally {
                ctrl.close()
            }
        }

        test("outdenting a top-level list item with nested children promotes children without double bullets.") {
            val doc = MarkdownCodec.parse("peer-a", "- Item 1\n- Item 2\n    - Sub 2.1\n        - Sub 2.1.1\n    - Sub 2.2")
            val ctrl = MdEditorController(document = doc)

            try {
                val item2Offset = ctrl.rope.value.blockByIndex(1).charRange.first
                ctrl.setCollapsedCaret(item2Offset)
                assertTrue(ctrl.outdentBlock())

                assertEquals(
                    "- Item 1\n\nItem 2\n\n- Sub 2.1\n    - Sub 2.1.1\n- Sub 2.2",
                    MarkdownCodec.serialize(ctrl.rope.value),
                )
            } finally {
                ctrl.close()
            }
        }

        test("outdenting a nested list item inside a blockquote preserves the outer blockquote.") {
            val doc = MarkdownCodec.parse("peer-a", "> - Parent\n>     - Child")
            val ctrl = MdEditorController(document = doc)

            try {
                val childOffset = ctrl.rope.value.blockByIndex(1).charRange.first
                ctrl.setCollapsedCaret(childOffset)

                // Outdent Child: >     - Child -> > - Child
                assertTrue(ctrl.outdentBlock())
                assertEquals("> - Parent\n>\n> - Child", MarkdownCodec.serialize(ctrl.rope.value))

                // Outdent again: > - Child -> > Child
                assertTrue(ctrl.outdentBlock())
                assertEquals("> - Parent\n>\n> Child", MarkdownCodec.serialize(ctrl.rope.value))

                // Outdent a third time: > Child -> Child
                assertTrue(ctrl.outdentBlock())
                assertTrue(ctrl.rope.value.blockByIndex(1).attributes.wrappers.isEmpty())
            } finally {
                ctrl.close()
            }
        }
    }
}
