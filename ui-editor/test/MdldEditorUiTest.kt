package io.github.ptitjes.lava.ui.editor

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.editor.controller.MdLdEditorController
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.editor.navigation.SemanticNavigationTarget
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.text.mdld.MdLdSpan
import io.github.ptitjes.lava.ui.contracts.VisibleBlockLayoutRegistry
import io.github.ptitjes.lava.ui.kit.LavaUiCapabilities
import io.github.ptitjes.lava.ui.kit.LavaWidthClass
import io.github.ptitjes.lava.ui.kit.LocalLavaUiCapabilities
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val MdLdEditorUiTest by testSuite(testConfig = TestConfig.composeUiTest()) {

    testSuite("Stage 3 MdLdEditorView zero-offset semantic pills, popups, QuadInspector, and View mode navigation") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders prefix cards, block LD badges, zero-offset Semantic Pill rects, @ completion, and QuadInspectorPopover.") {
            val mdld = """
                [ex] <http://example.org/>
                [schema] <http://schema.org/>

                # Project Lava {=ex:lava .schema:SoftwareSourceCode}

                Maintained by [Alice] {+ex:alice ?schema:maintainer .schema:Person}.
            """.trimIndent()

            val doc = MDLDCodec.parse("peer-a", mdld)
            val ctrl = MdLdEditorController(document = doc, docId = "doc-lava", inlineActionBarDebounceMs = 10L)
            val registry = VisibleBlockLayoutRegistry()
            var navigatedTarget: SemanticNavigationTarget? = null

            
            try {
                setContent {
                    LavaTheme {
                        MdLdEditorView(
                            controller = ctrl,
                            layoutRegistry = registry,
                            onNavigateToTarget = { navigatedTarget = it },
                        )
                    }
                }

                waitForIdle()
                // Prefix declaration cards and prose text render cleanly without raw MD-LD braces
                onNodeWithTag("prefix_decl_ex").assertExists()
                onNodeWithTag("prefix_decl_schema").assertExists()
                onNodeWithText("Project Lava").assertExists()
                onNodeWithText("Maintained by Alice.").assertExists()

                // Verify zero-offset Semantic Pill geometry in VisibleBlockLayoutRegistry (1:1 character offsets, zero \uFFFC)
                val paragraphBlock = ctrl.rope.value.blockByIndex(3)
                val aliceSpan = ctrl.rope.value.spansIn(paragraphBlock.charRange)
                    .first { it.payload is MdLdSpan.Semantic }
                val blockLayout = registry[paragraphBlock.id]
                assertNotNull(blockLayout)
                assertFalse(blockLayout.textLayoutResult.layoutInput.text.text.contains('\uFFFC'))
                val pillRects = blockLayout.semanticPillRectsInCanvas[aliceSpan.spanId]
                assertNotNull(pillRects)
                assertTrue(pillRects.isNotEmpty())

                // Click block LD badge on Heading -> opens QuadInspectorPopover with live emitted quads
                val headingBlock = ctrl.rope.value.blockByIndex(2)
                onNodeWithTag("block_ld_badge_${headingBlock.id.id}").performClick()
                waitForIdle()
                onNodeWithTag("quad_inspector_popover").assertExists()
                onNodeWithTag("inspector_quads_preview").assertExists()
                onNodeWithTag("inspector_cancel_button").performClick()
                waitForIdle()

                // Trigger @ EntityMention completion popup and select candidate
                ctrl.setCollapsedCaret(ctrl.rope.value.length)
                ctrl.typeText(" @")
                waitForIdle()
                onNodeWithTag("mdld_completion_popup").assertExists()
                onNodeWithTag("mdld_candidate_ex:lava").performClick()
                waitForIdle()
                onNodeWithTag("mdld_completion_popup").assertDoesNotExist()

                // Switch to View mode -> clicking block LD badge opens QuadInspectorPopover in read-only mode
                onNodeWithTag("toolbar_mode_view", useUnmergedTree = true).performClick()
                waitForIdle()
                assertEquals(EditorMode.View, ctrl.mode.value)

                onNodeWithTag("block_ld_badge_${headingBlock.id.id}").performClick()
                waitForIdle()
                onNodeWithTag("quad_inspector_popover").assertExists()
                onNodeWithTag("inspector_apply_button").assertDoesNotExist()
            
            } finally {
                ctrl.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("automatically requests focus on initial mount, enabling immediate keyboard input without mouse click.") {
            val doc = MDLDCodec.parse("peer-a", "Initial")
            val ctrl = MdLdEditorController(document = doc, docId = "doc-1")

            
            try {
                setContent { LavaTheme { MdLdEditorView(controller = ctrl) } }

                waitForIdle()

                // Keyboard input works immediately without clicking the viewport
                onNodeWithTag("mdld_editor_viewport").performKeyInput {
                    keyDown(Key.A)
                    keyUp(Key.A)
                }
                waitForIdle()

                assertTrue(ctrl.rope.value.text().startsWith("a", ignoreCase = true))
            
            } finally {
                ctrl.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("restores focus to editor viewport after toolbar and inline action bar clicks.") {
            val doc = MDLDCodec.parse("peer-a", "Semantic document")
            val ctrl = MdLdEditorController(document = doc, docId = "doc-1", inlineActionBarDebounceMs = 10L)

            
            try {
                setContent { LavaTheme { MdLdEditorView(controller = ctrl) } }

                waitForIdle()
                onNodeWithTag("mdld_editor_viewport").performClick()
                waitForIdle()

                // Click toolbar heading button
                onNodeWithTag("toolbar_h1").performClick()
                waitForIdle()

                // Viewport should retain/restore focus and accept typing directly
                onNodeWithTag("mdld_editor_viewport").performKeyInput {
                    keyDown(Key.H)
                    keyUp(Key.H)
                }
                waitForIdle()
                assertTrue(ctrl.rope.value.text().contains("h", ignoreCase = true))

                // Annotate semantic role via toolbar and type
                ctrl.setSelection(0, 1, triggerInlineBarSettle = false)
                onNodeWithTag("toolbar_semantic_subject").performClick()
                waitForIdle()

                onNodeWithTag("mdld_editor_viewport").performKeyInput {
                    keyDown(Key.A)
                    keyUp(Key.A)
                }
                waitForIdle()
                assertTrue(ctrl.rope.value.text().contains("a", ignoreCase = true))
            
            } finally {
                ctrl.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("aligns caret and semantic pill bounds so cursor renders outside pill highlight at span boundaries and inside when navigating span.") {
            val mdld = "Maintained by [Alice] {+ex:alice ?schema:maintainer .schema:Person}."
            val doc = MDLDCodec.parse("peer-a", mdld)
            val ctrl = MdLdEditorController(document = doc, docId = "doc-1")
            val registry = VisibleBlockLayoutRegistry()

            
            try {
                setContent {
                    LavaTheme {
                        MdLdEditorView(
                            controller = ctrl,
                            layoutRegistry = registry,
                        )
                    }
                }

                waitForIdle()

                val block = ctrl.rope.value.blockByIndex(0)
                val aliceSpan = ctrl.rope.value.spansIn(block.charRange)
                    .first { it.payload is MdLdSpan.Semantic }
                val blockLayout = registry[block.id]
                assertNotNull(blockLayout)

                val pillRects = blockLayout.semanticPillRectsInCanvas[aliceSpan.spanId]
                assertNotNull(pillRects)
                assertTrue(pillRects.isNotEmpty())
                val pillRect = pillRects.first()

                val spanStartInBlock = aliceSpan.start - block.charRange.first
                val spanEndInBlock = aliceSpan.end - block.charRange.first

                // 1. Caret at start boundary: cursor X matches pillRect.left (drawn outside/at the left edge, not inside highlight)
                val cursorStart = blockLayout.textLayoutResult.getCursorRect(spanStartInBlock)
                assertEquals(pillRect.left, cursorStart.left, absoluteTolerance = 0.5f)

                // 2. Caret at end boundary: cursor X matches pillRect.right (drawn outside/at the right edge, not inside highlight)
                val cursorEnd = blockLayout.textLayoutResult.getCursorRect(spanEndInBlock)
                assertEquals(pillRect.right, cursorEnd.left, absoluteTolerance = 0.5f)

                // 3. Caret strictly inside span: cursor X is between left and right bounds
                for (offset in (spanStartInBlock + 1) until spanEndInBlock) {
                    val cursorInside = blockLayout.textLayoutResult.getCursorRect(offset)
                    assertTrue(cursorInside.left > pillRect.left && cursorInside.left < pillRect.right)
                }
            
            } finally {
                ctrl.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("shows clipboard-only inline action bar without duplicate formatting buttons on compact touch viewports.") {
            val doc = MDLDCodec.parse("peer-a", "Compact semantic text")
            val ctrl = MdLdEditorController(document = doc, docId = "doc-compact", inlineActionBarDebounceMs = 10L)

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
                            MdLdEditorView(controller = ctrl)
                        }
                    }
                }

                ctrl.setSelection(0, 7, triggerInlineBarSettle = false)
                ctrl.showInlineActionBar()
                waitForIdle()

                onNodeWithTag("editor_inline_action_bar").assertExists()
                onNodeWithTag("inline_cut").assertExists()
                onNodeWithTag("inline_copy").assertExists()
                onNodeWithTag("inline_paste").assertExists()
                onNodeWithTag("inline_select_all").assertExists()
                onNodeWithTag("inline_bold").assertDoesNotExist()
                onNodeWithTag("inline_semantic_subject").assertDoesNotExist()
            } finally {
                ctrl.close()
            }
        }
    }
}

private fun assertFalse(actual: Boolean) = kotlin.test.assertFalse(actual)
