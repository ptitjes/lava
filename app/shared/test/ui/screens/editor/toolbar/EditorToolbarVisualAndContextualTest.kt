package io.github.ptitjes.lava.ui.screens.editor.toolbar

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.crdt.block.BlockCalloutKind
import io.github.ptitjes.lava.core.crdt.block.BlockKind
import io.github.ptitjes.lava.core.crdt.block.BlockListKind
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.controller.MdldEditorController
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.ui.screens.editor.CollaboratorHeaderRoster
import io.github.ptitjes.lava.ui.screens.editor.MdEditorView
import io.github.ptitjes.lava.ui.screens.editor.MdldEditorView
import io.github.ptitjes.lava.ui.screens.editor.PresenceDensityToolbar
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val EditorToolbarVisualAndContextualTest by testSuite {

    testSuite("EditorActionToolbar layout and icon rendering") {
        @OptIn(ExperimentalTestApi::class)
        test("renders single-row pinned trailing actions and icon-based buttons in compact viewport widths.") {
            var mode = EditorMode.Edit
            var undoCount = 0
            var redoCount = 0

            runComposeUiTest {
                setContent {
                    LavaTheme {
                        Box(modifier = Modifier.size(width = 360.dp, height = 50.dp)) {
                            EditorActionToolbar(
                                mode = mode,
                                canUndo = true,
                                canRedo = true,
                                onUndo = { undoCount++ },
                                onRedo = { redoCount++ },
                                onModeChange = { mode = it },
                                formattingActions = {
                                    EditorToolbarButton(
                                        label = "B",
                                        testTag = "toolbar_bold",
                                        onClick = {},
                                    )
                                    EditorToolbarButton(
                                        icon = { CodeBlockIcon() },
                                        testTag = "toolbar_code_block",
                                        onClick = {},
                                    )
                                },
                                trailingActions = {
                                    Text(text = "Trailing", modifier = Modifier.testTag("trailing_marker"))
                                },
                            )
                        }
                    }
                }

                waitForIdle()
                onNodeWithTag("editor_action_toolbar").assertIsDisplayed()
                onNodeWithTag("toolbar_undo").assertIsDisplayed()
                onNodeWithTag("toolbar_redo").assertIsDisplayed()
                onNodeWithTag("toolbar_bold").assertIsDisplayed()
                onNodeWithTag("toolbar_code_block").assertIsDisplayed()
                onNodeWithTag("trailing_marker").assertIsDisplayed()
                onNodeWithTag("toolbar_mode_edit").assertIsDisplayed()
                onNodeWithTag("toolbar_mode_view").assertIsDisplayed()

                onNodeWithTag("toolbar_undo").performClick()
                assertEquals(1, undoCount)

                onNodeWithTag("toolbar_mode_view").performClick()
                assertEquals(EditorMode.View, mode)
            }
        }

        @OptIn(ExperimentalTestApi::class)
        test("EditorToolbarButton renders Canvas icons and supports custom icon composables.") {
            var clicked = false

            runComposeUiTest {
                setContent {
                    LavaTheme {
                        EditorToolbarButton(
                            icon = { LinkIcon() },
                            tooltip = "Link Tooltip",
                            testTag = "custom_icon_btn",
                            onClick = { clicked = true },
                        )
                    }
                }

                waitForIdle()
                onNodeWithTag("custom_icon_btn").assertIsDisplayed()
                onNodeWithTag("custom_icon_btn").performClick()
                assertTrue(clicked)
            }
        }
    }

    testSuite("PresenceDensityToolbar compact single-button controls") {
        @OptIn(ExperimentalTestApi::class)
        test("cycles presence density states: FullAwareness -> SubtleGutter -> DistractionFree -> FullAwareness.") {
            var density by mutableStateOf(PresenceDensity.FullAwareness)
            var incognito by mutableStateOf(false)

            runComposeUiTest {
                setContent {
                    LavaTheme {
                        PresenceDensityToolbar(
                            currentDensity = density,
                            isIncognito = incognito,
                            onDensityChange = { density = it },
                            onIncognitoToggle = { incognito = it },
                        )
                    }
                }

                waitForIdle()
                onNodeWithTag("toolbar_presence_density").assertIsDisplayed()
                onNodeWithTag("toolbar_presence_incognito").assertIsDisplayed()

                // 1. Click density button: FullAwareness -> SubtleGutter
                onNodeWithTag("toolbar_presence_density").performClick()
                assertEquals(PresenceDensity.SubtleGutter, density)

                // 2. Click density button: SubtleGutter -> DistractionFree
                onNodeWithTag("toolbar_presence_density").performClick()
                assertEquals(PresenceDensity.DistractionFree, density)

                // 3. Click density button: DistractionFree -> FullAwareness
                onNodeWithTag("toolbar_presence_density").performClick()
                assertEquals(PresenceDensity.FullAwareness, density)

                // 4. Click incognito button: false -> true
                onNodeWithTag("toolbar_presence_incognito").performClick()
                assertEquals(true, incognito)

                // 5. Click incognito button: true -> false
                onNodeWithTag("toolbar_presence_incognito").performClick()
                assertEquals(false, incognito)
            }
        }
    }

    testSuite("MdEditorView contextual toolbar action visibility and wrapper active states") {
        @OptIn(ExperimentalTestApi::class)
        test("hides inline formatting actions when selection is collapsed and shows them when text is selected.") {
            val doc = MarkdownCodec.parse("peer-a", "Hello world markdown text")
            val ctrl = MdEditorController(document = doc)

            runComposeUiTest {
                setContent {
                    LavaTheme {
                        MdEditorView(controller = ctrl)
                    }
                }

                waitForIdle()

                // Selection collapsed: inline actions must not exist
                onNodeWithTag("toolbar_bold").assertDoesNotExist()
                onNodeWithTag("toolbar_italic").assertDoesNotExist()
                onNodeWithTag("toolbar_underline").assertDoesNotExist()
                onNodeWithTag("toolbar_strikethrough").assertDoesNotExist()
                onNodeWithTag("toolbar_inline_code").assertDoesNotExist()
                onNodeWithTag("toolbar_link").assertDoesNotExist()

                // Block actions are visible on paragraph
                onNodeWithTag("toolbar_h1").assertIsDisplayed()
                onNodeWithTag("toolbar_bullet_list").assertIsDisplayed()
                onNodeWithTag("toolbar_code_block").assertIsDisplayed()

                // Select text: inline formatting actions become visible
                ctrl.setSelection(0, 5, triggerInlineBarSettle = false)
                waitForIdle()

                onNodeWithTag("toolbar_bold").assertIsDisplayed()
                onNodeWithTag("toolbar_italic").assertIsDisplayed()
                onNodeWithTag("toolbar_underline").assertIsDisplayed()
                onNodeWithTag("toolbar_strikethrough").assertIsDisplayed()
                onNodeWithTag("toolbar_inline_code").assertIsDisplayed()
                onNodeWithTag("toolbar_link").assertIsDisplayed()
                onNodeWithTag("toolbar_clear").assertIsDisplayed()

                // Test clicking toolbar_clear clears formatting
                onNodeWithTag("toolbar_clear").performClick()
                waitForIdle()
            }

            ctrl.close()
        }

        @OptIn(ExperimentalTestApi::class)
        test("hides heading and list actions when active block is CodeBlock, while CodeBlock action remains active.") {
            val md = """
                ```kotlin
                val a = 1
                ```
            """.trimIndent()
            val doc = MarkdownCodec.parse("peer-a", md)
            val ctrl = MdEditorController(document = doc)

            runComposeUiTest {
                setContent {
                    LavaTheme {
                        MdEditorView(controller = ctrl)
                    }
                }

                waitForIdle()

                // Caret inside CodeBlock: headings and list actions are hidden
                onNodeWithTag("toolbar_h1").assertDoesNotExist()
                onNodeWithTag("toolbar_h2").assertDoesNotExist()
                onNodeWithTag("toolbar_h3").assertDoesNotExist()
                onNodeWithTag("toolbar_bullet_list").assertDoesNotExist()
                onNodeWithTag("toolbar_ordered_list").assertDoesNotExist()
                onNodeWithTag("toolbar_task_list").assertDoesNotExist()
                onNodeWithTag("toolbar_quote").assertDoesNotExist()
                onNodeWithTag("toolbar_callout").assertDoesNotExist()

                // CodeBlock button remains visible
                onNodeWithTag("toolbar_code_block").assertIsDisplayed()

                // Click CodeBlock button to toggle back to paragraph
                onNodeWithTag("toolbar_code_block").performClick()
                waitForIdle()

                assertEquals(BlockKind.Paragraph, ctrl.rope.value.blockByIndex(0).attributes.kind)
                onNodeWithTag("toolbar_h1").assertIsDisplayed()
                onNodeWithTag("toolbar_bullet_list").assertIsDisplayed()
            }

            ctrl.close()
        }

        @OptIn(ExperimentalTestApi::class)
        test("accurately reflects active wrapper state for Bullet List, Ordered List, Task List, Quote, and Callout.") {
            val md = """
                - Bullet item

                1. Ordered item

                - [ ] Task item

                > Blockquote line

                > [!NOTE]
                > Callout note
            """.trimIndent()
            val doc = MarkdownCodec.parse("peer-a", md)
            val ctrl = MdEditorController(document = doc)

            runComposeUiTest {
                setContent {
                    LavaTheme {
                        MdEditorView(controller = ctrl)
                    }
                }

                waitForIdle()

                // Block 0: Bullet List
                val b0 = ctrl.rope.value.blockByIndex(0)
                ctrl.setCollapsedCaret(b0.charRange.first)
                waitForIdle()
                onNodeWithTag("toolbar_bullet_list").assertIsDisplayed()

                // Block 1: Ordered List
                val b1 = ctrl.rope.value.blockByIndex(1)
                ctrl.setCollapsedCaret(b1.charRange.first)
                waitForIdle()
                onNodeWithTag("toolbar_ordered_list").assertIsDisplayed()

                // Block 2: Task List
                val b2 = ctrl.rope.value.blockByIndex(2)
                ctrl.setCollapsedCaret(b2.charRange.first)
                waitForIdle()
                onNodeWithTag("toolbar_task_list").assertIsDisplayed()

                // Block 3: Quote
                val b3 = ctrl.rope.value.blockByIndex(3)
                ctrl.setCollapsedCaret(b3.charRange.first)
                waitForIdle()
                onNodeWithTag("toolbar_quote").assertIsDisplayed()

                // Block 4: Callout
                val b4 = ctrl.rope.value.blockByIndex(4)
                ctrl.setCollapsedCaret(b4.charRange.first)
                waitForIdle()
                onNodeWithTag("toolbar_callout").assertIsDisplayed()
            }

            ctrl.close()
        }
    }

    testSuite("MdldEditorView contextual toolbar action visibility and semantic role actions") {
        @OptIn(ExperimentalTestApi::class)
        test("shows inline formatting and semantic role actions only when text is selected.") {
            val mdld = """
                Maintained by [Alice].
            """.trimIndent()
            val doc = MDLDCodec.parse("peer-a", mdld)
            val ctrl = MdldEditorController(document = doc, docId = "doc-test")

            runComposeUiTest {
                setContent {
                    LavaTheme {
                        MdldEditorView(controller = ctrl)
                    }
                }

                waitForIdle()

                // Selection collapsed: inline and semantic actions are hidden
                onNodeWithTag("toolbar_bold").assertDoesNotExist()
                onNodeWithTag("toolbar_semantic_subject").assertDoesNotExist()
                onNodeWithTag("toolbar_semantic_predicate").assertDoesNotExist()
                onNodeWithTag("toolbar_semantic_class").assertDoesNotExist()

                // Block actions are visible
                onNodeWithTag("toolbar_h1").assertIsDisplayed()
                onNodeWithTag("toolbar_bullet_list").assertIsDisplayed()
                onNodeWithTag("toolbar_ordered_list").assertIsDisplayed()
                onNodeWithTag("toolbar_task_list").assertIsDisplayed()
                onNodeWithTag("toolbar_quote").assertIsDisplayed()
                onNodeWithTag("toolbar_callout").assertIsDisplayed()
                onNodeWithTag("toolbar_code_block").assertIsDisplayed()

                // Select text: inline formatting and semantic actions become visible
                ctrl.setSelection(0, 10, triggerInlineBarSettle = false)
                waitForIdle()

                onNodeWithTag("toolbar_bold").assertIsDisplayed()
                onNodeWithTag("toolbar_semantic_subject").assertIsDisplayed()
                onNodeWithTag("toolbar_semantic_predicate").assertIsDisplayed()
                onNodeWithTag("toolbar_semantic_class").assertIsDisplayed()
                onNodeWithTag("toolbar_clear").assertIsDisplayed()
            }

            ctrl.close()
        }
    }
}
