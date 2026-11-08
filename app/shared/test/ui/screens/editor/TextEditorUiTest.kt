package io.github.ptitjes.lava.editor

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.crdt.Text
import io.github.ptitjes.lava.core.editor.controller.TextEditorController
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.ui.screens.editor.TextEditorView
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val TextEditorUiTest by testSuite {

    testSuite("Stage 1 TextEditorView rendering, layout cache reuse, and Edit/View mode") {
        test("renders virtualized blocks via BlockTextCanvas, reuses IncrementalLayoutCache on single-block typing, and toggles Edit/View mode.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) {
                insert(0, "First block line\nSecond block line\nThird block line")
            }
            val controller = TextEditorController(document = doc, inlineActionBarDebounceMs = 10L)

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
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
                onNodeWithTag("toolbar_mode_view").performClick()
                waitForIdle()
                assertEquals(EditorMode.View, controller.mode.value)

                // In View mode, Undo/Redo are hidden and inline action bar only shows Copy and Select All (no Cut/Paste)
                onNodeWithTag("toolbar_undo").assertDoesNotExist()
                controller.showInlineActionBar()
                waitForIdle()
                onNodeWithTag("inline_copy").assertExists()
                onNodeWithTag("inline_cut").assertDoesNotExist()
                onNodeWithTag("inline_paste").assertDoesNotExist()
            }

            controller.close()
        }

        @OptIn(ExperimentalTestApi::class)
        test("automatically requests focus on initial mount, enabling immediate keyboard input without mouse click.") {
            val doc = Text(replicaId = "peer-a")
            val controller = TextEditorController(document = doc)

            runComposeUiTest {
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
            }

            controller.close()
        }

        @OptIn(ExperimentalTestApi::class)
        test("does not insert character when Shift or modifier keys are pressed.") {
            val doc = Text(replicaId = "peer-a")
            val controller = TextEditorController(document = doc)

            runComposeUiTest {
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
            }

            controller.close()
        }

        @OptIn(ExperimentalTestApi::class)
        test("restores focus to editor viewport after toolbar and inline action bar clicks.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Hello World") }
            val controller = TextEditorController(document = doc, inlineActionBarDebounceMs = 10L)

            runComposeUiTest {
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
            }

            controller.close()
        }
    }
}
