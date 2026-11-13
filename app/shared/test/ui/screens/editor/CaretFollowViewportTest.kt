package io.github.ptitjes.lava.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.crdt.Text
import io.github.ptitjes.lava.core.crdt.markdown.MdBlockKind
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.controller.MdldEditorController
import io.github.ptitjes.lava.core.editor.controller.TextEditorController
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.ui.screens.editor.MdEditorView
import io.github.ptitjes.lava.ui.screens.editor.MdldEditorView
import io.github.ptitjes.lava.ui.screens.editor.TextEditorView
import io.github.ptitjes.lava.ui.screens.editor.layout.VisibleBlockLayoutRegistry
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val CaretFollowViewportTest by testSuite {

    testSuite("BaseEditorController local caret follow trigger vs passive remote CRDT updates") {
        test("increments caretFollowTrigger on local caret moves and edits, but not on remote CRDT updates.") {
            val docA = Text(replicaId = "peer-a")
            val docB = Text(replicaId = "peer-b")
            docA.edit(coalesce = false) {
                insert(0, "Line 1\nLine 2\nLine 3")
            }
            docB.piece(docA.currentState)

            val controller = TextEditorController(document = docA)
            val initialTrigger = controller.caretFollowTrigger.value

            // 1. Local caret move increments trigger
            controller.setCollapsedCaret(3)
            val triggerAfterCaret = controller.caretFollowTrigger.value
            assertTrue(triggerAfterCaret > initialTrigger)

            // 2. Local typing increments trigger
            controller.typeText("X")
            val triggerAfterType = controller.caretFollowTrigger.value
            assertTrue(triggerAfterType > triggerAfterCaret)

            // 3. Local newline increments trigger
            controller.insertNewline()
            val triggerAfterNewline = controller.caretFollowTrigger.value
            assertTrue(triggerAfterNewline > triggerAfterType)

            // 4. Local undo increments trigger
            controller.undo()
            val triggerAfterUndo = controller.caretFollowTrigger.value
            assertTrue(triggerAfterUndo > triggerAfterNewline)

            // 5. Local redo increments trigger
            controller.redo()
            val triggerAfterRedo = controller.caretFollowTrigger.value
            assertTrue(triggerAfterRedo > triggerAfterUndo)

            // 6. Remote CRDT edit does NOT increment trigger
            docB.edit(coalesce = false) {
                insert(0, "Remote prefix: ")
            }
            val triggerBeforeMerge = controller.caretFollowTrigger.value
            docA.piece(docB.currentState)
            // Wait/sync
            controller.syncWithDocument()
            val triggerAfterMerge = controller.caretFollowTrigger.value
            // Remote sync does not change caretFollowTrigger
            assertEquals(triggerBeforeMerge, triggerAfterMerge)

            controller.close()
        }
    }

    testSuite("TextEditorView caret-following viewport scrolling") {
        @OptIn(ExperimentalTestApi::class)
        test("pressing DirectionDown past visible viewport scrolls LazyColumn downward to keep caret visible.") {
            val doc = Text(replicaId = "peer-a")
            val lines = (1..40).joinToString("\n") { "Block line $it with some text to fill width" }
            doc.edit(coalesce = false) {
                insert(0, lines)
            }
            val controller = TextEditorController(document = doc)

            runComposeUiTest {
                setContent {
                    LavaTheme {
                        Box(modifier = Modifier.size(400.dp, 200.dp)) {
                            TextEditorView(controller = controller)
                        }
                    }
                }

                waitForIdle()

                // Start at line 1
                controller.setCollapsedCaret(0)
                waitForIdle()

                // Navigate down past the bottom of the 200.dp viewport
                for (i in 1..25) {
                    onNodeWithTag("text_editor_viewport").performKeyInput {
                        keyDown(Key.DirectionDown)
                        keyUp(Key.DirectionDown)
                    }
                }
                waitForIdle()

                // Caret is at block 25. The viewport must have scrolled down (block 25 must be rendered and visible)
                val sel = controller.selection.value
                val caretBlock = controller.rope.value.blockAt(sel.focus.index)
                assertTrue(caretBlock.blockIndex >= 20)

                // Layout registry has the target block layout and delta within viewport is 0f
                val delta = controller.visualNavigationDelegate?.let {
                    (it as? VisibleBlockLayoutRegistry)?.computeCaretScrollDelta(controller.rope.value, sel.focus.index)
                }
                assertNotNull(delta)
                assertEquals(0f, delta)
            }

            controller.close()
        }

        @OptIn(ExperimentalTestApi::class)
        test("moving down with down arrow key at bottom of viewport scrolls incrementally without jumping caret to top.") {
            val doc = Text(replicaId = "peer-a")
            val lines = (1..40).joinToString("\n") { "Block line $it" }
            doc.edit(coalesce = false) {
                insert(0, lines)
            }
            val controller = TextEditorController(document = doc)
            val listState = LazyListState()

            runComposeUiTest {
                setContent {
                    LavaTheme {
                        Box(modifier = Modifier.size(400.dp, 200.dp)) {
                            TextEditorView(controller = controller, listState = listState)
                        }
                    }
                }

                waitForIdle()
                controller.setCollapsedCaret(0)
                waitForIdle()

                assertEquals(0, listState.firstVisibleItemIndex)

                // Move down line-by-line until crossing the bottom of the visible viewport
                val initialVisibleCount = listState.layoutInfo.visibleItemsInfo.size
                assertTrue(initialVisibleCount in 3..15)

                for (i in 1..initialVisibleCount + 2) {
                    onNodeWithTag("text_editor_viewport").performKeyInput {
                        keyDown(Key.DirectionDown)
                        keyUp(Key.DirectionDown)
                    }
                }
                waitForIdle()

                val sel = controller.selection.value
                val caretBlock = controller.rope.value.blockAt(sel.focus.index)
                val expectedTargetIndex = initialVisibleCount + 2

                assertEquals(expectedTargetIndex, caretBlock.blockIndex)
                // The first visible item should only have advanced incrementally by ~2-3 items, NOT jumped to expectedTargetIndex
                assertTrue(listState.firstVisibleItemIndex < expectedTargetIndex)
                assertTrue(listState.firstVisibleItemIndex in 1..5)

                val delta = controller.visualNavigationDelegate?.let {
                    (it as? VisibleBlockLayoutRegistry)?.computeCaretScrollDelta(controller.rope.value, sel.focus.index)
                }
                assertNotNull(delta)
                assertEquals(0f, delta)
            }

            controller.close()
        }

        @OptIn(ExperimentalTestApi::class)
        test("pressing DirectionUp past top of viewport scrolls LazyColumn upward to keep caret visible.") {
            val doc = Text(replicaId = "peer-a")
            val lines = (1..40).joinToString("\n") { "Block line $it with some text to fill width" }
            doc.edit(coalesce = false) {
                insert(0, lines)
            }
            val controller = TextEditorController(document = doc)

            runComposeUiTest {
                setContent {
                    LavaTheme {
                        Box(modifier = Modifier.size(400.dp, 200.dp)) {
                            TextEditorView(controller = controller)
                        }
                    }
                }

                waitForIdle()

                // Move caret to block 30 first
                val block30 = doc.currentRope.blockByIndex(30)
                controller.setCollapsedCaret(block30.charRange.first)
                waitForIdle()

                // Navigate up 20 times
                for (i in 1..20) {
                    onNodeWithTag("text_editor_viewport").performKeyInput {
                        keyDown(Key.DirectionUp)
                        keyUp(Key.DirectionUp)
                    }
                }
                waitForIdle()

                val sel = controller.selection.value
                val delta = controller.visualNavigationDelegate?.let {
                    (it as? VisibleBlockLayoutRegistry)?.computeCaretScrollDelta(controller.rope.value, sel.focus.index)
                }
                assertNotNull(delta)
                assertEquals(0f, delta)
            }

            controller.close()
        }

        @OptIn(ExperimentalTestApi::class)
        test("pasting multi-line content scrolls viewport to keep caret at end of pasted text visible.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) {
                insert(0, "Initial line")
            }
            val controller = TextEditorController(document = doc)

            runComposeUiTest {
                setContent {
                    LavaTheme {
                        Box(modifier = Modifier.size(400.dp, 200.dp)) {
                            TextEditorView(controller = controller)
                        }
                    }
                }

                waitForIdle()

                // Paste 30 lines
                val bigPaste = (1..30).joinToString("\n") { "Pasted line $it" }
                controller.pastePlainText(bigPaste)
                waitForIdle()

                val sel = controller.selection.value
                val delta = controller.visualNavigationDelegate?.let {
                    (it as? VisibleBlockLayoutRegistry)?.computeCaretScrollDelta(controller.rope.value, sel.focus.index)
                }
                assertNotNull(delta)
                assertEquals(0f, delta)
            }

            controller.close()
        }
    }

    testSuite("MdEditorView caret-following viewport scrolling") {
        @OptIn(ExperimentalTestApi::class)
        test("pressing DirectionDown past visible viewport scrolls MdEditorView downward.") {
            val lines = (1..40).joinToString("\n") { "Markdown block line $it" }
            val doc = MarkdownCodec.parse("peer-a", lines)
            val controller = MdEditorController(document = doc)

            runComposeUiTest {
                setContent {
                    LavaTheme {
                        Box(modifier = Modifier.size(400.dp, 200.dp)) {
                            MdEditorView(controller = controller)
                        }
                    }
                }

                waitForIdle()

                controller.setCollapsedCaret(0)
                waitForIdle()

                for (i in 1..25) {
                    onNodeWithTag("md_editor_viewport").performKeyInput {
                        keyDown(Key.DirectionDown)
                        keyUp(Key.DirectionDown)
                    }
                }
                waitForIdle()

                val sel = controller.selection.value
                val delta = controller.visualNavigationDelegate?.let {
                    (it as? VisibleBlockLayoutRegistry)?.computeCaretScrollDelta(controller.rope.value, sel.focus.index)
                }
                assertNotNull(delta)
                assertEquals(0f, delta)
            }

            controller.close()
        }

        @OptIn(ExperimentalTestApi::class)
        test("navigating with DirectionDown across a horizontal rule does not jump ruler to the top of viewport.") {
            val md = buildString {
                for (i in 1..4) {
                    appendLine("Paragraph before ruler $i")
                    appendLine()
                }
                appendLine("---")
                appendLine()
                for (i in 1..20) {
                    appendLine("Paragraph after ruler $i")
                    appendLine()
                }
            }
            val doc = MarkdownCodec.parse("peer-a", md)
            val controller = MdEditorController(document = doc)
            val listState = LazyListState()

            runComposeUiTest {
                setContent {
                    LavaTheme {
                        Box(modifier = Modifier.size(400.dp, 400.dp)) {
                            MdEditorView(controller = controller, listState = listState)
                        }
                    }
                }

                waitForIdle()
                controller.setCollapsedCaret(0)
                waitForIdle()

                assertEquals(0, listState.firstVisibleItemIndex)

                for (i in 1..4) {
                    onNodeWithTag("md_editor_viewport").performKeyInput {
                        keyDown(Key.DirectionDown)
                        keyUp(Key.DirectionDown)
                    }
                }
                waitForIdle()

                val sel = controller.selection.value
                val caretBlock = controller.rope.value.blockAt(sel.focus.index)
                assertEquals(4, caretBlock.blockIndex)
                assertEquals(MdBlockKind.HorizontalRule, caretBlock.attributes.kind)

                assertEquals(0, listState.firstVisibleItemIndex)
            }

            controller.close()
        }
    }

    testSuite("MdldEditorView caret-following viewport scrolling") {
        @OptIn(ExperimentalTestApi::class)
        test("pressing DirectionDown past visible viewport scrolls MdldEditorView downward.") {
            val lines = (1..40).joinToString("\n") { "MD-LD block line $it" }
            val doc = MDLDCodec.parse("peer-a", lines)
            val controller = MdldEditorController(document = doc, docId = "doc-1")

            runComposeUiTest {
                setContent {
                    LavaTheme {
                        Box(modifier = Modifier.size(400.dp, 200.dp)) {
                            MdldEditorView(controller = controller)
                        }
                    }
                }

                waitForIdle()

                controller.setCollapsedCaret(0)
                waitForIdle()

                for (i in 1..25) {
                    onNodeWithTag("mdld_editor_viewport").performKeyInput {
                        keyDown(Key.DirectionDown)
                        keyUp(Key.DirectionDown)
                    }
                }
                waitForIdle()

                val sel = controller.selection.value
                val delta = controller.visualNavigationDelegate?.let {
                    (it as? VisibleBlockLayoutRegistry)?.computeCaretScrollDelta(controller.rope.value, sel.focus.index)
                }
                assertNotNull(delta)
                assertEquals(0f, delta)
            }

            controller.close()
        }

        @OptIn(ExperimentalTestApi::class)
        test("navigating with DirectionDown across a horizontal rule does not jump ruler to the top of viewport.") {
            val md = buildString {
                for (i in 1..4) {
                    appendLine("MD-LD block line $i")
                    appendLine()
                }
                appendLine("---")
                appendLine()
                for (i in 1..20) {
                    appendLine("MD-LD block line $i")
                    appendLine()
                }
            }
            val doc = MDLDCodec.parse("peer-a", md)
            val controller = MdldEditorController(document = doc, docId = "doc-1")
            val listState = LazyListState()

            runComposeUiTest {
                setContent {
                    LavaTheme {
                        Box(modifier = Modifier.size(400.dp, 400.dp)) {
                            MdldEditorView(controller = controller, listState = listState)
                        }
                    }
                }

                waitForIdle()
                controller.setCollapsedCaret(0)
                waitForIdle()

                assertEquals(0, listState.firstVisibleItemIndex)

                for (i in 1..4) {
                    onNodeWithTag("mdld_editor_viewport").performKeyInput {
                        keyDown(Key.DirectionDown)
                        keyUp(Key.DirectionDown)
                    }
                }
                waitForIdle()

                val sel = controller.selection.value
                val caretBlock = controller.rope.value.blockAt(sel.focus.index)
                assertEquals(4, caretBlock.blockIndex)
                assertEquals(MdBlockKind.HorizontalRule, caretBlock.attributes.kind)

                assertEquals(0, listState.firstVisibleItemIndex)
            }

            controller.close()
        }
    }
}
