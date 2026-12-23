package io.github.ptitjes.lava.ui.editor

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.controller.TextEditorController
import io.github.ptitjes.lava.core.editor.model.ActiveEditorOverlay
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.text.Text
import io.github.ptitjes.lava.ui.kit.LavaUiCapabilities
import io.github.ptitjes.lava.ui.kit.LavaWidthClass
import io.github.ptitjes.lava.ui.kit.LocalLavaUiCapabilities
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val EditorSelectionHandlesUiTest by testSuite(testConfig = TestConfig.composeUiTest()) {

    testSuite("Touch editor caret and selection handles") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("shows caret handle on touch platform when focused in Edit mode and hides it in View mode") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Hello touch world") }
            val controller = TextEditorController(document = doc)

            try {
                setContent {
                    CompositionLocalProvider(
                        LocalLavaUiCapabilities provides LavaUiCapabilities(isTouchPlatform = true),
                    ) {
                        LavaTheme {
                            TextEditorView(controller = controller)
                        }
                    }
                }

                waitForIdle()
                // Focus the editor by tapping the text
                onNodeWithText("Hello touch world").performClick()
                waitForIdle()

                onNodeWithContentDescription("Caret handle").assertExists()
                onNodeWithContentDescription("Selection start handle").assertDoesNotExist()
                onNodeWithContentDescription("Selection end handle").assertDoesNotExist()

                // Dragging the caret handle moves the caret right
                controller.setCollapsedCaret(0)
                waitForIdle()
                val initialIndex = controller.selection.value.focus.index
                onNodeWithContentDescription("Caret handle").performTouchInput {
                    swipeRight(startX = centerX, endX = centerX + 120f, durationMillis = 200)
                }
                waitForIdle()
                assertTrue(controller.selection.value.isCollapsed)
                assertTrue(controller.selection.value.focus.index > initialIndex)

                // Non-collapsed selection swaps to start/end handles
                controller.setSelection(anchorIndex = 0, focusIndex = 5, triggerInlineBarSettle = false)
                waitForIdle()
                onNodeWithContentDescription("Caret handle").assertDoesNotExist()
                onNodeWithContentDescription("Selection start handle").assertExists()
                onNodeWithContentDescription("Selection end handle").assertExists()

                // Collapsed caret in View mode hides the caret handle
                controller.setCollapsedCaret(0)
                controller.setMode(EditorMode.View)
                waitForIdle()
                onNodeWithContentDescription("Caret handle").assertDoesNotExist()
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("hides caret handle on non-touch platforms") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Desktop editor text") }
            val controller = TextEditorController(document = doc)

            try {
                setContent {
                    CompositionLocalProvider(
                        LocalLavaUiCapabilities provides LavaUiCapabilities(isTouchPlatform = false),
                    ) {
                        LavaTheme {
                            TextEditorView(controller = controller)
                        }
                    }
                }

                waitForIdle()
                controller.setCollapsedCaret(3)
                waitForIdle()

                onNodeWithContentDescription("Caret handle").assertDoesNotExist()
                onNodeWithContentDescription("Selection start handle").assertDoesNotExist()
                onNodeWithContentDescription("Selection end handle").assertDoesNotExist()
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("re-settles inline action bar bounds after dragging selection end handle") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Hello touch selection world") }
            val controller = TextEditorController(document = doc, inlineActionBarDebounceMs = 10L)

            try {
                setContent {
                    CompositionLocalProvider(
                        LocalLavaUiCapabilities provides
                            LavaUiCapabilities(
                                widthClass = LavaWidthClass.Compact,
                                isTouchPlatform = true,
                            ),
                    ) {
                        LavaTheme {
                            TextEditorView(controller = controller)
                        }
                    }
                }

                waitForIdle()
                controller.setSelection(anchorIndex = 0, focusIndex = 5, triggerInlineBarSettle = false)
                controller.showInlineActionBar()
                waitForIdle()

                val initialOverlay = controller.activeOverlay.value as ActiveEditorOverlay.InlineActionBar
                assertEquals(0 until 5, initialOverlay.selectionRange)

                onNodeWithContentDescription("Selection end handle").performTouchInput {
                    swipeRight(startX = centerX, endX = centerX + 120f, durationMillis = 200)
                }
                waitForIdle()

                val updatedOverlay = controller.activeOverlay.value as ActiveEditorOverlay.InlineActionBar
                assertTrue(updatedOverlay.selectionRange.last > initialOverlay.selectionRange.last)
                assertEquals(controller.selection.value.range, updatedOverlay.selectionRange)
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("moves caret to empty second list item when tapping under caret handle.") {
            val md =
                """
                ## Beyond Meat

                - Steak: CT 1x2
                - 

                ## Accro
                """
                    .trimIndent()
            val doc = MarkdownCodec.parse("peer-a", md)
            val controller = MdEditorController(document = doc)

            try {
                setContent {
                    CompositionLocalProvider(
                        LocalLavaUiCapabilities provides
                            LavaUiCapabilities(
                                widthClass = LavaWidthClass.Compact,
                                isTouchPlatform = true,
                            ),
                    ) {
                        LavaTheme {
                            MdEditorView(controller = controller)
                        }
                    }
                }

                waitForIdle()
                val rope = controller.rope.value
                val firstItem = rope.blockByIndex(1)
                val emptySecondItem = rope.blockByIndex(2)
                assertEquals("Steak: CT 1x2", rope.text(firstItem.charRange))
                assertTrue(emptySecondItem.charRange.isEmpty())

                // Focus the editor and place the caret at the end of the first list item.
                onNodeWithText("Steak: CT 1x2").performClick()
                waitForIdle()
                val endOfFirstItem = firstItem.charRange.last + 1
                controller.setCollapsedCaret(endOfFirstItem)
                waitForIdle()
                onNodeWithContentDescription("Caret handle").assertExists()

                // Tap inside the caret handle's bounds directly over the empty second list item.
                onNodeWithContentDescription("Caret handle").performTouchInput {
                    click(Offset(x = centerX, y = 10f))
                }
                waitForIdle()

                assertTrue(controller.selection.value.isCollapsed)
                assertEquals(emptySecondItem.charRange.first, controller.selection.value.focus.index)
            } finally {
                controller.close()
            }
        }
    }
}
