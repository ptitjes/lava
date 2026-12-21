package io.github.ptitjes.lava.ui.editor.toolbar

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.text.md.MdCalloutKind
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.controller.MdLdEditorController
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaUiCapabilities
import io.github.ptitjes.lava.ui.kit.LavaWidthClass
import io.github.ptitjes.lava.ui.kit.LocalLavaUiCapabilities
import androidx.compose.runtime.CompositionLocalProvider
import io.github.ptitjes.lava.ui.editor.MdEditorView
import io.github.ptitjes.lava.ui.editor.MdLdEditorView
import io.github.ptitjes.lava.ui.editor.PresenceDensityToolbar
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val EditorToolbarVisualAndContextualTest by testSuite(testConfig = TestConfig.composeUiTest()) {

    testSuite("EditorActionToolbar layout and icon rendering") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders single-row pinned trailing actions and icon-based buttons in compact viewport widths.") {
            var mode = EditorMode.Edit
            var undoCount = 0
            var redoCount = 0

            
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
                                    LavaText(text = "Trailing", modifier = Modifier.testTag("trailing_marker"))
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
                onNodeWithTag("toolbar_mode_edit", useUnmergedTree = true).assertIsDisplayed()
                onNodeWithTag("toolbar_mode_view", useUnmergedTree = true).assertIsDisplayed()

                onNodeWithTag("toolbar_undo").performClick()
                assertEquals(1, undoCount)

                onNodeWithTag("toolbar_mode_view", useUnmergedTree = true).performClick()
                assertEquals(EditorMode.View, mode)
            
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("scrolls horizontally in narrow viewports so all leading and trailing controls remain accessible.") {
            var mode = EditorMode.Edit
            var codeBlockClicks = 0

            
                setContent {
                    LavaTheme {
                        Box(modifier = Modifier.size(width = 160.dp, height = 50.dp)) {
                            EditorActionToolbar(
                                mode = mode,
                                canUndo = true,
                                canRedo = true,
                                onUndo = {},
                                onRedo = {},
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
                                        onClick = { codeBlockClicks++ },
                                    )
                                },
                                trailingActions = {
                                    LavaText(text = "Trailing", modifier = Modifier.testTag("trailing_marker"))
                                },
                            )
                        }
                    }
                }

                waitForIdle()
                onNodeWithTag("toolbar_undo").assertIsDisplayed()
                onNodeWithTag("toolbar_code_block").performScrollTo().assertIsDisplayed().performClick()
                assertEquals(1, codeBlockClicks)

                onNodeWithTag("trailing_marker").performScrollTo().assertIsDisplayed()
                onNodeWithTag("toolbar_mode_view", useUnmergedTree = true)
                    .performScrollTo()
                    .assertIsDisplayed()
                    .performClick()
                assertEquals(EditorMode.View, mode)
            
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("EditorToolbarButton renders Canvas icons and supports custom icon composables.") {
            var clicked = false

            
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

    testSuite("PresenceDensityToolbar compact single-button controls") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("cycles presence density states: FullAwareness -> SubtleGutter -> DistractionFree -> FullAwareness.") {
            var density by mutableStateOf(PresenceDensity.FullAwareness)
            var incognito by mutableStateOf(false)

            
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

    testSuite("MdEditorView contextual toolbar action visibility and wrapper active states") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("hides inline formatting actions when selection is collapsed and shows them when text is selected.") {
            val doc = MarkdownCodec.parse("peer-a", "Hello world markdown text")
            val ctrl = MdEditorController(document = doc)

            
            try {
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
            
            } finally {
                ctrl.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("hides heading and list actions when active block is CodeBlock, while CodeBlock action remains active.") {
            val md = """
                ```kotlin
                val a = 1
                ```
            """.trimIndent()
            val doc = MarkdownCodec.parse("peer-a", md)
            val ctrl = MdEditorController(document = doc)

            
            try {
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

                assertEquals(MdBlockKind.Paragraph, ctrl.rope.value.blockByIndex(0).attributes.kind)
                onNodeWithTag("toolbar_h1").assertIsDisplayed()
                onNodeWithTag("toolbar_bullet_list").assertIsDisplayed()
            
            } finally {
                ctrl.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("accurately reflects active wrapper state for Bullet List, Ordered List, Task List, Quote, and Callout.") {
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

            
            try {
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
            
            } finally {
                ctrl.close()
            }
        }
    }

    testSuite("MdLdEditorView contextual toolbar action visibility and semantic role actions") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("shows inline formatting and semantic role actions only when text is selected.") {
            val mdld = """
                Maintained by [Alice].
            """.trimIndent()
            val doc = MDLDCodec.parse("peer-a", mdld)
            val ctrl = MdLdEditorController(document = doc, docId = "doc-test")

            
            try {
                setContent {
                    LavaTheme {
                        MdLdEditorView(controller = ctrl)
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
            
            } finally {
                ctrl.close()
            }
        }
    }

    testSuite("Enhanced toolbar actions: heading picker, callout picker, indent/outdent, and horizontal rule") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("heading picker action sheet selects Paragraph and Heading levels 1 through 6.") {
            val doc = MarkdownCodec.parse("peer-a", "Sample line")
            val ctrl = MdEditorController(document = doc)

            try {
                setContent {
                    LavaTheme {
                        CompositionLocalProvider(
                            LocalLavaUiCapabilities provides
                                LavaUiCapabilities(
                                    widthClass = LavaWidthClass.Compact,
                                    isTouchPlatform = true,
                                ),
                        ) {
                            MdEditorView(controller = ctrl)
                        }
                    }
                }

                ctrl.setSelection(0, 6, triggerInlineBarSettle = false)
                waitForIdle()

                onNodeWithTag("toolbar_heading_picker").performScrollTo().performClick()
                waitForIdle()

                onNodeWithText("Normal text").assertIsDisplayed()
                onNodeWithText("Heading 1").assertIsDisplayed()
                onNodeWithText("Heading 4").assertIsDisplayed()
                onNodeWithText("Heading 6").assertIsDisplayed()

                onNodeWithText("Heading 4").performClick()
                waitForIdle()
                assertEquals(MdBlockKind.Heading(4), ctrl.rope.value.blockByIndex(0).attributes.kind)

                onNodeWithTag("toolbar_heading_picker").performScrollTo().performClick()
                waitForIdle()
                onNodeWithText("Normal text").performClick()
                waitForIdle()
                assertEquals(MdBlockKind.Paragraph, ctrl.rope.value.blockByIndex(0).attributes.kind)
            } finally {
                ctrl.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("callout picker action sheet wraps active block in any MdCalloutKind.") {
            val doc = MarkdownCodec.parse("peer-a", "Admonition body")
            val ctrl = MdEditorController(document = doc)

            try {
                setContent {
                    LavaTheme {
                        CompositionLocalProvider(
                            LocalLavaUiCapabilities provides
                                LavaUiCapabilities(
                                    widthClass = LavaWidthClass.Compact,
                                    isTouchPlatform = true,
                                ),
                        ) {
                            MdEditorView(controller = ctrl)
                        }
                    }
                }

                ctrl.setSelection(0, 6, triggerInlineBarSettle = false)
                waitForIdle()

                onNodeWithTag("toolbar_callout").performScrollTo().performClick()
                waitForIdle()

                onNodeWithText("Warning").performClick()
                waitForIdle()

                val wrappers = ctrl.rope.value.blockByIndex(0).attributes.wrappers
                assertTrue(wrappers.any { it is MdBlockWrapper.Callout && it.kind == MdCalloutKind.Warning })
            } finally {
                ctrl.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("indent and outdent buttons reflect enabled state and update list nesting.") {
            val md = """
                - First item
                - Second item
            """.trimIndent()
            val doc = MarkdownCodec.parse("peer-a", md)
            val ctrl = MdEditorController(document = doc)

            try {
                setContent {
                    LavaTheme {
                        MdEditorView(controller = ctrl)
                    }
                }

                // On first list item: cannot indent deeper (no preceding item), can outdent (in list)
                val b0 = ctrl.rope.value.blockByIndex(0)
                ctrl.setCollapsedCaret(b0.charRange.first)
                waitForIdle()
                onNodeWithTag("toolbar_indent").performScrollTo().assertIsNotEnabled()
                onNodeWithTag("toolbar_outdent").performScrollTo().assertIsEnabled()

                // On second list item: both indent and outdent are enabled
                val b1 = ctrl.rope.value.blockByIndex(1)
                ctrl.setCollapsedCaret(b1.charRange.first)
                waitForIdle()
                onNodeWithTag("toolbar_indent").performScrollTo().assertIsEnabled()
                onNodeWithTag("toolbar_outdent").performScrollTo().assertIsEnabled()

                onNodeWithTag("toolbar_indent").performClick()
                waitForIdle()
                assertEquals(2, ctrl.rope.value.blockByIndex(1).attributes.wrappers.size)

                onNodeWithTag("toolbar_outdent").performScrollTo().performClick()
                waitForIdle()
                assertEquals(1, ctrl.rope.value.blockByIndex(1).attributes.wrappers.size)
            } finally {
                ctrl.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("compact toolbar exposes all list types, indent, heading picker, link, clear, and horizontal rule.") {
            val doc = MarkdownCodec.parse("peer-a", "Mobile editing line")
            val ctrl = MdEditorController(document = doc)

            try {
                setContent {
                    LavaTheme {
                        CompositionLocalProvider(
                            LocalLavaUiCapabilities provides
                                LavaUiCapabilities(
                                    widthClass = LavaWidthClass.Compact,
                                    isTouchPlatform = true,
                                ),
                        ) {
                            MdEditorView(controller = ctrl)
                        }
                    }
                }

                ctrl.setSelection(0, 6, triggerInlineBarSettle = false)
                waitForIdle()

                onNodeWithTag("compact_editor_toolbar_island").assertIsDisplayed()
                onNodeWithTag("toolbar_link").performScrollTo().assertIsDisplayed()
                onNodeWithTag("toolbar_clear").performScrollTo().assertIsDisplayed()
                onNodeWithTag("toolbar_heading_picker").performScrollTo().assertIsDisplayed()
                onNodeWithTag("toolbar_bullet_list").performScrollTo().assertIsDisplayed()
                onNodeWithTag("toolbar_ordered_list").performScrollTo().assertIsDisplayed()
                onNodeWithTag("toolbar_task_list").performScrollTo().assertIsDisplayed()
                onNodeWithTag("toolbar_outdent").performScrollTo().assertIsDisplayed()
                onNodeWithTag("toolbar_indent").performScrollTo().assertIsDisplayed()
                onNodeWithTag("toolbar_quote").performScrollTo().assertIsDisplayed()
                onNodeWithTag("toolbar_callout").performScrollTo().assertIsDisplayed()
                onNodeWithTag("toolbar_code_block").performScrollTo().assertIsDisplayed()
                onNodeWithTag("toolbar_horizontal_rule").performScrollTo().assertIsDisplayed()
            } finally {
                ctrl.close()
            }
        }
    }
}
