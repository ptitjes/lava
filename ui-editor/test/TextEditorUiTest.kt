package io.github.ptitjes.lava.ui.editor

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.AnnotatedString
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.editor.controller.TextEditorController
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.text.Text
import io.github.ptitjes.lava.ui.kit.LavaUiCapabilities
import io.github.ptitjes.lava.ui.kit.LavaWidthClass
import io.github.ptitjes.lava.ui.kit.LocalLavaUiCapabilities
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val TextEditorUiTest by testSuite(testConfig = TestConfig.composeUiTest()) {

    testSuite("Stage 1 TextEditorView rendering, layout cache reuse, and Edit/View mode") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders virtualized blocks via BlockTextCanvas, reuses IncrementalLayoutCache on single-block typing, and toggles Edit/View mode.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) {
                insert(0, "First block line\nSecond block line\nThird block line")
            }
            val controller = TextEditorController(document = doc, inlineActionBarDebounceMs = 10L)

            
            try {
                setContent {
                    LavaTheme {
                        TextEditorView(controller = controller)
                    }
                }

                waitForIdle()
                onNodeWithText("First block line").assertExists()
                onNodeWithText("Second block line").assertExists()
                onNodeWithText("Third block line").assertExists()

                // All 3 visible blocks were measured and cached in controller.layoutCache
                assertEquals(3, controller.layoutCache.size)
                val hitsBefore = controller.layoutCache.hitCount
                val missesBefore = controller.layoutCache.missCount

                // Type in the first block -> only block 0 misses and re-measures; blocks 1 and 2 hit cache!
                controller.setCollapsedCaret(5)
                controller.typeText("!")
                waitForIdle()

                onNodeWithText("First! block line").assertExists()
                assertEquals(missesBefore + 1, controller.layoutCache.missCount)
                assertTrue(controller.layoutCache.hitCount >= hitsBefore)

                // Undo via top toolbar button
                onNodeWithTag("toolbar_undo").performClick()
                waitForIdle()
                onNodeWithText("First block line").assertExists()

                // Redo via top toolbar button
                onNodeWithTag("toolbar_redo").performClick()
                waitForIdle()
                onNodeWithText("First! block line").assertExists()

                // Show inline action bar on selection in Edit mode -> Cut, Copy, Paste, Select All exist
                controller.setSelection(0, 6, triggerInlineBarSettle = false)
                controller.showInlineActionBar()
                waitForIdle()
                onNodeWithTag("inline_cut").assertExists()
                onNodeWithTag("inline_copy").assertExists()
                onNodeWithTag("inline_paste").assertExists()

                // Switch to View mode via toolbar button
                onNodeWithTag("toolbar_mode_view", useUnmergedTree = true).performClick()
                waitForIdle()
                assertEquals(EditorMode.View, controller.mode.value)

                // In View mode, Undo/Redo are hidden and inline action bar only shows Copy and Select All (no Cut/Paste)
                onNodeWithTag("toolbar_undo").assertDoesNotExist()
                controller.showInlineActionBar()
                waitForIdle()
                onNodeWithTag("inline_copy").assertExists()
                onNodeWithTag("inline_cut").assertDoesNotExist()
                onNodeWithTag("inline_paste").assertDoesNotExist()
            
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("automatically requests focus on initial mount, enabling immediate keyboard input without mouse click.") {
            val doc = Text(replicaId = "peer-a")
            val controller = TextEditorController(document = doc)

            
            try {
                setContent {
                    LavaTheme {
                        TextEditorView(controller = controller)
                    }
                }

                waitForIdle()

                // Keyboard input works immediately without clicking the viewport
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.A)
                    keyUp(Key.A)
                }
                waitForIdle()

                assertEquals("a", controller.rope.value.text().lowercase())
            
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("does not insert character when Shift or modifier keys are pressed.") {
            val doc = Text(replicaId = "peer-a")
            val controller = TextEditorController(document = doc)

            
            try {
                setContent {
                    LavaTheme {
                        TextEditorView(controller = controller)
                    }
                }

                waitForIdle()
                onNodeWithTag("text_editor_viewport").performClick()
                waitForIdle()

                onNodeWithTag("text_editor_viewport").performKeyInput { keyDown(Key.ShiftLeft) }
                waitForIdle()

                assertEquals("", controller.rope.value.text())
            
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("restores focus to editor viewport after toolbar and inline action bar clicks.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Hello World") }
            val controller = TextEditorController(document = doc, inlineActionBarDebounceMs = 10L)

            
            try {
                setContent { LavaTheme { TextEditorView(controller = controller) } }

                waitForIdle()
                onNodeWithTag("text_editor_viewport").performClick()
                waitForIdle()

                onNodeWithTag("toolbar_undo").performClick()
                waitForIdle()

                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.X)
                    keyUp(Key.X)
                }
                waitForIdle()
                assertTrue(controller.rope.value.text().contains("x") || controller.rope.value.text().contains("X"))

                controller.showInlineActionBar()
                waitForIdle()
                onNodeWithTag("inline_select_all").performClick()
                waitForIdle()

                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.Y)
                    keyUp(Key.Y)
                }
                waitForIdle()
                assertEquals("y", controller.rope.value.text().lowercase())
            
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("navigates word-by-word with Ctrl/Alt and line start/end with Home/End/Meta, including Shift selection extension.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "First word second word\nThird line here") }
            val controller = TextEditorController(document = doc)

            
            try {
                setContent { LavaTheme { TextEditorView(controller = controller) } }

                waitForIdle()
                onNodeWithTag("text_editor_viewport").performClick()
                waitForIdle()

                // Caret at index 0 initially
                controller.setCollapsedCaret(0)
                waitForIdle()

                // Ctrl + Right moves forward by word
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.CtrlLeft)
                    keyDown(Key.DirectionRight)
                    keyUp(Key.DirectionRight)
                    keyUp(Key.CtrlLeft)
                }
                waitForIdle()
                assertEquals(5, controller.selection.value.focus.index)
                assertTrue(controller.selection.value.isCollapsed)

                // Ctrl + Right again moves to next word
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.CtrlLeft)
                    keyDown(Key.DirectionRight)
                    keyUp(Key.DirectionRight)
                    keyUp(Key.CtrlLeft)
                }
                waitForIdle()
                assertEquals(10, controller.selection.value.focus.index)
                assertTrue(controller.selection.value.isCollapsed)

                // Ctrl + Left moves backward by word
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.CtrlLeft)
                    keyDown(Key.DirectionLeft)
                    keyUp(Key.DirectionLeft)
                    keyUp(Key.CtrlLeft)
                }
                waitForIdle()
                assertEquals(6, controller.selection.value.focus.index)
                assertTrue(controller.selection.value.isCollapsed)

                // Ctrl + Shift + Right extends selection forward by word
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.CtrlLeft)
                    keyDown(Key.ShiftLeft)
                    keyDown(Key.DirectionRight)
                    keyUp(Key.DirectionRight)
                    keyUp(Key.ShiftLeft)
                    keyUp(Key.CtrlLeft)
                }
                waitForIdle()
                assertEquals(6, controller.selection.value.anchor.index)
                assertEquals(10, controller.selection.value.focus.index)

                // Move to line start with MoveHome (or Home)
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.MoveHome)
                    keyUp(Key.MoveHome)
                }
                waitForIdle()
                assertEquals(0, controller.selection.value.focus.index)
                assertTrue(controller.selection.value.isCollapsed)

                // Move to line end with MoveEnd (or End)
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.MoveEnd)
                    keyUp(Key.MoveEnd)
                }
                waitForIdle()
                assertEquals(22, controller.selection.value.focus.index)
                assertTrue(controller.selection.value.isCollapsed)

                // Shift + MoveHome extends selection to line start
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.ShiftLeft)
                    keyDown(Key.MoveHome)
                    keyUp(Key.MoveHome)
                    keyUp(Key.ShiftLeft)
                }
                waitForIdle()
                assertEquals(22, controller.selection.value.anchor.index)
                assertEquals(0, controller.selection.value.focus.index)

                // Collapse caret at middle of line
                controller.setCollapsedCaret(10)
                waitForIdle()

                // Meta + Left moves to line start
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.MetaLeft)
                    keyDown(Key.DirectionLeft)
                    keyUp(Key.DirectionLeft)
                    keyUp(Key.MetaLeft)
                }
                waitForIdle()
                assertEquals(0, controller.selection.value.focus.index)
                assertTrue(controller.selection.value.isCollapsed)

                // Meta + Right moves to line end
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.MetaLeft)
                    keyDown(Key.DirectionRight)
                    keyUp(Key.DirectionRight)
                    keyUp(Key.MetaLeft)
                }
                waitForIdle()
                assertEquals(22, controller.selection.value.focus.index)
                assertTrue(controller.selection.value.isCollapsed)

                // Meta + Shift + Left extends selection to line start
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.MetaLeft)
                    keyDown(Key.ShiftLeft)
                    keyDown(Key.DirectionLeft)
                    keyUp(Key.DirectionLeft)
                    keyUp(Key.ShiftLeft)
                    keyUp(Key.MetaLeft)
                }
                waitForIdle()
                assertEquals(22, controller.selection.value.anchor.index)
                assertEquals(0, controller.selection.value.focus.index)

                // Alt + Right moves forward by word
                controller.setCollapsedCaret(0)
                waitForIdle()
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.AltLeft)
                    keyDown(Key.DirectionRight)
                    keyUp(Key.DirectionRight)
                    keyUp(Key.AltLeft)
                }
                waitForIdle()
                assertEquals(5, controller.selection.value.focus.index)
                assertTrue(controller.selection.value.isCollapsed)

                // Alt + Shift + Right extends selection forward by word
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.AltLeft)
                    keyDown(Key.ShiftLeft)
                    keyDown(Key.DirectionRight)
                    keyUp(Key.DirectionRight)
                    keyUp(Key.ShiftLeft)
                    keyUp(Key.AltLeft)
                }
                waitForIdle()
                assertEquals(5, controller.selection.value.anchor.index)
                assertEquals(10, controller.selection.value.focus.index)
            
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("navigates cursor across block boundaries with zero layout cache misses and immediate selection dispatch.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) {
                insert(0, "Alpha\nBeta\nGamma\nDelta")
            }
            val controller = TextEditorController(document = doc)

            
            try {
                setContent {
                    LavaTheme {
                        TextEditorView(controller = controller)
                    }
                }

                waitForIdle()
                onNodeWithText("Alpha").assertExists()
                onNodeWithText("Beta").assertExists()
                onNodeWithText("Gamma").assertExists()
                onNodeWithText("Delta").assertExists()

                // Initial layout pass measures 4 blocks
                assertEquals(4, controller.layoutCache.size)
                val initialMisses = controller.layoutCache.missCount
                val initialHits = controller.layoutCache.hitCount

                // Move caret across lines via keyboard navigation
                onNodeWithTag("text_editor_viewport").performClick()
                waitForIdle()

                controller.setCollapsedCaret(0)
                waitForIdle()

                // Down arrow to Beta
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.DirectionDown)
                    keyUp(Key.DirectionDown)
                }
                waitForIdle()
                assertEquals(6, controller.selection.value.focus.index)
                assertTrue(controller.selection.value.isCollapsed)

                // Down arrow to Gamma
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.DirectionDown)
                    keyUp(Key.DirectionDown)
                }
                waitForIdle()
                assertEquals(11, controller.selection.value.focus.index)
                assertTrue(controller.selection.value.isCollapsed)

                // Down arrow to Delta
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.DirectionDown)
                    keyUp(Key.DirectionDown)
                }
                waitForIdle()
                assertEquals(17, controller.selection.value.focus.index)
                assertTrue(controller.selection.value.isCollapsed)

                // Up arrow back to Gamma
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.DirectionUp)
                    keyUp(Key.DirectionUp)
                }
                waitForIdle()
                assertEquals(11, controller.selection.value.focus.index)

                // Extending selection across blocks with Shift + Down
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.ShiftLeft)
                    keyDown(Key.DirectionDown)
                    keyUp(Key.DirectionDown)
                    keyUp(Key.ShiftLeft)
                }
                waitForIdle()
                assertEquals(11, controller.selection.value.anchor.index)
                assertEquals(17, controller.selection.value.focus.index)

                // Moving the cursor and extending selection did NOT cause any cache misses
                assertEquals(initialMisses, controller.layoutCache.missCount)
                assertTrue(controller.layoutCache.hitCount >= initialHits)
            
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("long-pressing a word on touch selects the word and opens the inline action bar with Paste.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) {
                insert(0, "Hello world")
            }
            val controller = TextEditorController(document = doc, inlineActionBarDebounceMs = 10L)

            try {
                setContent {
                    LavaTheme {
                        TextEditorView(controller = controller)
                    }
                }

                waitForIdle()
                onNodeWithText("Hello world").assertExists()

                // Long-press on the first word ("Hello")
                onNodeWithText("Hello world").performTouchInput {
                    longClick(Offset(x = 20f, y = centerY))
                }
                waitForIdle()

                assertEquals(0, controller.selection.value.minIndex)
                assertEquals(5, controller.selection.value.maxIndex)
                onNodeWithTag("editor_inline_action_bar").assertExists()
                onNodeWithTag("inline_cut").assertExists()
                onNodeWithTag("inline_copy").assertExists()
                onNodeWithTag("inline_paste").assertExists()
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("long-pressing an empty document on touch opens the inline action bar with Paste.") {
            val doc = Text(replicaId = "peer-a")
            val controller = TextEditorController(document = doc, inlineActionBarDebounceMs = 10L)

            try {
                setContent {
                    LavaTheme {
                        TextEditorView(controller = controller)
                    }
                }

                waitForIdle()

                onNodeWithTag("text_editor_viewport").performTouchInput {
                    longClick(Offset(x = 40f, y = 40f))
                }
                waitForIdle()

                assertTrue(controller.selection.value.isCollapsed)
                onNodeWithTag("editor_inline_action_bar").assertExists()
                onNodeWithTag("inline_paste").assertExists()
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("compact touch viewport exposes cut, copy, paste, and select all in Edit mode and only copy and select all in View mode.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) {
                insert(0, "Hello world")
            }
            val controller = TextEditorController(document = doc, inlineActionBarDebounceMs = 10L)
            var clipboardText: AnnotatedString? = null
            @Suppress("DEPRECATION")
            val fakeClipboard =
                object : ClipboardManager {
                    override fun setText(annotatedString: AnnotatedString) {
                        clipboardText = annotatedString
                    }

                    override fun getText(): AnnotatedString? = clipboardText

                    override fun hasText(): Boolean = clipboardText != null
                }

            try {
                setContent {
                    @Suppress("DEPRECATION")
                    CompositionLocalProvider(
                        LocalLavaUiCapabilities provides
                            LavaUiCapabilities(
                                widthClass = LavaWidthClass.Compact,
                                isTouchPlatform = true,
                            ),
                        LocalClipboardManager provides fakeClipboard,
                    ) {
                        LavaTheme {
                            TextEditorView(controller = controller)
                        }
                    }
                }

                waitForIdle()
                onNodeWithText("Hello world").performTouchInput {
                    longClick(Offset(x = 20f, y = centerY))
                }
                waitForIdle()

                assertEquals(0, controller.selection.value.minIndex)
                assertEquals(5, controller.selection.value.maxIndex)
                onNodeWithTag("editor_inline_action_bar").assertExists()
                onNodeWithTag("inline_cut").assertExists()
                onNodeWithTag("inline_copy").assertExists()
                onNodeWithTag("inline_paste").assertExists()
                onNodeWithTag("inline_select_all").assertExists()

                // Cut removes selected word and stores it on clipboard
                onNodeWithTag("inline_cut").performClick()
                waitForIdle()
                assertEquals("Hello", clipboardText?.text)
                assertEquals(" world", controller.rope.value.text())

                // Paste restores clipboard content at caret
                controller.showInlineActionBar()
                waitForIdle()
                onNodeWithTag("inline_paste").performClick()
                waitForIdle()
                assertEquals("Hello world", controller.rope.value.text())

                // In View mode on compact touch, only Copy and Select All are exposed
                controller.setMode(EditorMode.View)
                controller.setSelection(0, 5, triggerInlineBarSettle = false)
                controller.showInlineActionBar()
                waitForIdle()
                onNodeWithTag("inline_copy").assertExists()
                onNodeWithTag("inline_select_all").assertExists()
                onNodeWithTag("inline_cut").assertDoesNotExist()
                onNodeWithTag("inline_paste").assertDoesNotExist()

                clipboardText = null
                onNodeWithTag("inline_copy").performClick()
                waitForIdle()
                assertEquals("Hello", clipboardText?.text)
            } finally {
                controller.close()
            }
        }
    }
}
