package io.github.ptitjes.lava.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.controller.MdLdEditorController
import io.github.ptitjes.lava.core.editor.controller.TextEditorController
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.text.Text
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.ui.contracts.VisibleBlockLayoutRegistry
import io.github.ptitjes.lava.ui.kit.LavaUiCapabilities
import io.github.ptitjes.lava.ui.kit.LavaWidthClass
import io.github.ptitjes.lava.ui.kit.LocalLavaUiCapabilities
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val CaretFollowViewportTest by testSuite(testConfig = TestConfig.composeUiTest()) {

    testSuite("TextEditorView caret-following viewport scrolling") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("pressing DirectionDown past visible viewport scrolls LazyColumn downward to keep caret visible.") {
            val doc = Text(replicaId = "peer-a")
            val lines = (1..40).joinToString("\n") { "Block line $it with some text to fill width" }
            doc.edit(coalesce = false) {
                insert(0, lines)
            }
            val controller = TextEditorController(document = doc)

            
            try {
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
            
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("moving down with down arrow key at bottom of viewport scrolls incrementally without jumping caret to top.") {
            val doc = Text(replicaId = "peer-a")
            val lines = (1..40).joinToString("\n") { "Block line $it" }
            doc.edit(coalesce = false) {
                insert(0, lines)
            }
            val controller = TextEditorController(document = doc)
            val listState = LazyListState()

            
            try {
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
            
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("pressing DirectionUp past top of viewport scrolls LazyColumn upward to keep caret visible.") {
            val doc = Text(replicaId = "peer-a")
            val lines = (1..40).joinToString("\n") { "Block line $it with some text to fill width" }
            doc.edit(coalesce = false) {
                insert(0, lines)
            }
            val controller = TextEditorController(document = doc)

            
            try {
                setContent {
                    LavaTheme {
                        Box(modifier = Modifier.size(400.dp, 200.dp)) {
                            TextEditorView(controller = controller)
                        }
                    }
                }

                waitForIdle()

                // Move caret to block 30 first
                val block30 = doc.currentView.blockByIndex(30)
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
            
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("pasting multi-line content scrolls viewport to keep caret at end of pasted text visible.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) {
                insert(0, "Initial line")
            }
            val controller = TextEditorController(document = doc)

            
            try {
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
            
            } finally {
                controller.close()
            }
        }
    }

    testSuite("MdEditorView caret-following viewport scrolling") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("pressing DirectionDown past visible viewport scrolls MdEditorView downward.") {
            val lines = (1..40).joinToString("\n") { "Markdown block line $it" }
            val doc = MarkdownCodec.parse("peer-a", lines)
            val controller = MdEditorController(document = doc)

            
            try {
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
            
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("navigating with DirectionDown across a horizontal rule does not jump ruler to the top of viewport.") {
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

            
            try {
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
            
            } finally {
                controller.close()
            }
        }
    }

    testSuite("MdLdEditorView caret-following viewport scrolling") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("pressing DirectionDown past visible viewport scrolls MdLdEditorView downward.") {
            val lines = (1..40).joinToString("\n") { "MD-LD block line $it" }
            val doc = MDLDCodec.parse("peer-a", lines)
            val controller = MdLdEditorController(document = doc, docId = "doc-1")

            
            try {
                setContent {
                    LavaTheme {
                        Box(modifier = Modifier.size(400.dp, 200.dp)) {
                            MdLdEditorView(controller = controller)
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
            
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("navigating with DirectionDown across a horizontal rule does not jump ruler to the top of viewport.") {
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
            val controller = MdLdEditorController(document = doc, docId = "doc-1")
            val listState = LazyListState()

            
            try {
                setContent {
                    LavaTheme {
                        Box(modifier = Modifier.size(400.dp, 400.dp)) {
                            MdLdEditorView(controller = controller, listState = listState)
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
            
            } finally {
                controller.close()
            }
        }
    }

    testSuite("Viewport shrink and compact toolbar inset caret following") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("computeCaretScrollDelta accounts for bottomInsetPx covering the caret.") {
            val doc = Text(replicaId = "peer-a")
            val lines = (1..20).joinToString("\n") { "Block line $it" }
            doc.edit(coalesce = false) {
                insert(0, lines)
            }
            val controller = TextEditorController(document = doc)
            val layoutRegistry = VisibleBlockLayoutRegistry()

            try {
                setContent {
                    LavaTheme {
                        Box(modifier = Modifier.size(400.dp, 300.dp)) {
                            TextEditorView(
                                controller = controller,
                                layoutRegistry = layoutRegistry,
                                showTopToolbar = false,
                            )
                        }
                    }
                }

                waitForIdle()
                val rope = controller.rope.value
                val block = rope.blockByIndex(8)
                val caretIndex = block.charRange.first
                controller.setCollapsedCaret(caretIndex)
                waitForIdle()

                val caretRect = layoutRegistry.cursorRectInViewport(rope, caretIndex)
                assertNotNull(caretRect)
                val vpHeight = layoutRegistry.viewportBoundsInWindow?.height
                assertNotNull(vpHeight)

                // Without bottom inset, caret is inside the viewport
                assertEquals(0f, layoutRegistry.computeCaretScrollDelta(rope, caretIndex))

                // With a bottom inset that overlaps the caret by 20px, delta should be +20px
                val bottomInsetPx = (vpHeight - caretRect.bottom) + 20f
                val delta =
                    layoutRegistry.computeCaretScrollDelta(
                        rope = rope,
                        index = caretIndex,
                        bottomInsetPx = bottomInsetPx,
                    )
                assertNotNull(delta)
                assertTrue(delta in 19f..21f, "Expected ~20px scroll delta, got $delta")
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("shrinking viewport height in compact mode scrolls focused caret up above the compact toolbar.") {
            val doc = Text(replicaId = "peer-a")
            val lines = (1..40).joinToString("\n") { "Block line $it" }
            doc.edit(coalesce = false) {
                insert(0, lines)
            }
            val controller = TextEditorController(document = doc)
            val listState = LazyListState()
            val layoutRegistry = VisibleBlockLayoutRegistry()
            var viewportHeight by mutableStateOf(600.dp)

            try {
                setContent {
                    LavaTheme {
                        CompositionLocalProvider(
                            LocalLavaUiCapabilities provides
                                LavaUiCapabilities(
                                    widthClass = LavaWidthClass.Compact,
                                    isTouchPlatform = false,
                                ),
                        ) {
                            Box(modifier = Modifier.width(400.dp).height(viewportHeight)) {
                                TextEditorView(
                                    controller = controller,
                                    listState = listState,
                                    layoutRegistry = layoutRegistry,
                                )
                            }
                        }
                    }
                }

                waitForIdle()
                // Place caret on a line in the lower half of the 600.dp viewport
                val targetIndex = controller.rope.value.blockByIndex(16).charRange.first
                controller.setCollapsedCaret(targetIndex)
                waitForIdle()

                val initialFirstVisible = listState.firstVisibleItemIndex

                // Simulate keyboard sliding up step-by-step from 600.dp down to 300.dp
                for (stepHeight in listOf(520.dp, 440.dp, 360.dp, 300.dp)) {
                    viewportHeight = stepHeight
                    waitForIdle()

                    val caretRect =
                        layoutRegistry.cursorRectInViewport(controller.rope.value, targetIndex)
                    val vpHeight = layoutRegistry.viewportBoundsInWindow?.height
                    assertNotNull(caretRect, "Caret must stay visible at viewportHeight=$stepHeight")
                    assertNotNull(vpHeight)
                    assertTrue(
                        caretRect.bottom < vpHeight,
                        "Expected caret bottom (${caretRect.bottom}) above viewport bottom ($vpHeight) at $stepHeight",
                    )
                }

                assertTrue(
                    listState.firstVisibleItemIndex > initialFirstVisible,
                    "Expected LazyColumn to scroll down as viewport shrunk (initial=$initialFirstVisible, final=${listState.firstVisibleItemIndex})",
                )
            } finally {
                controller.close()
            }
        }
    }
}
