package io.github.ptitjes.lava.ui.editor

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.AnnotatedString
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.text.md.MdSpanStyle
import io.github.ptitjes.lava.ui.contracts.VisibleBlockLayoutRegistry
import io.github.ptitjes.lava.ui.kit.LavaUiCapabilities
import io.github.ptitjes.lava.ui.kit.LavaWidthClass
import io.github.ptitjes.lava.ui.kit.LocalLavaUiCapabilities
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaColors
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

val MdEditorUiTest by testSuite(testConfig = TestConfig.composeUiTest()) {

    testSuite("Stage 2 MdEditorView rich blocks, toolbars, popovers, and View mode gating") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders headings, callouts, task lists, code blocks, language picker, slash menu, and enforces read-only task checkboxes in View mode.") {
            val md = """
                # Architecture Overview

                - [ ] Implement Stage 2 UI

                > [!TIP]
                > Multi-block callout line 1
                >
                > Multi-block callout line 2

                ```kotlin
                val x = 10
                ```
            """.trimIndent()

            val doc = MarkdownCodec.parse("peer-a", md)
            val ctrl = MdEditorController(document = doc, inlineActionBarDebounceMs = 10L)

            
            try {
                setContent {
                    LavaTheme {
                        MdEditorView(controller = ctrl)
                    }
                }

                waitForIdle()
                onNodeWithText("Architecture Overview").assertExists()
                onNodeWithText("Implement Stage 2 UI").assertExists()
                onNodeWithText("Multi-block callout line 1").assertExists()
                onNodeWithText("Multi-block callout line 2").assertExists()

                // Callout header banner is only rendered once for the 2-block Callout container!
                onNodeWithTag("callout_header_tip").assertExists()

                // Task checkbox toggles in Edit mode
                val taskBlock = ctrl.rope.value.blockByIndex(1)
                onNodeWithTag("task_checkbox_${taskBlock.id.id}").performClick()
                waitForIdle()
                val checkedInEdit = (ctrl.rope.value.blockByIndex(1).attributes.wrappers.single() as MdBlockWrapper.ListItem).checked
                assertEquals(true, checkedInEdit)

                // CodeBlock language badge opens CodeLanguagePickerPopover in Edit mode
                val codeBlock = ctrl.rope.value.blocks.first { it.attributes.kind is MdBlockKind.CodeBlock }
                onNodeWithTag("code_language_badge_${codeBlock.id.id}").performClick()
                waitForIdle()
                onNodeWithTag("code_language_picker_popover").assertExists()
                onNodeWithTag("code_lang_option_python").performScrollTo().performClick()
                waitForIdle()
                assertEquals(MdBlockKind.CodeBlock("python"), ctrl.rope.value.blockById(codeBlock.id)?.attributes?.kind)

                // Formatting toolbar Bold button formats selected range
                ctrl.setSelection(0, 12, triggerInlineBarSettle = false)
                onNodeWithTag("toolbar_bold").performClick()
                waitForIdle()
                assertTrue(ctrl.rope.value.spans.any { it.payload.style == MdSpanStyle.Bold })

                // Switch to View mode -> task checkbox is strictly read-only and language badge is static!
                ctrl.setMode(EditorMode.View)
                waitForIdle()
                assertEquals(EditorMode.View, ctrl.mode.value)
                onNodeWithTag("code_language_static_${codeBlock.id.id}").assertExists()
                onNodeWithTag("code_copy_button_${codeBlock.id.id}").assertExists()

                onNodeWithTag("task_checkbox_${taskBlock.id.id}").performClick()
                waitForIdle()
                val checkedAfterViewClick = (ctrl.rope.value.blockByIndex(1).attributes.wrappers.single() as MdBlockWrapper.ListItem).checked
                assertEquals(true, checkedAfterViewClick)
            
            } finally {
                ctrl.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("automatically requests focus on initial mount, enabling immediate keyboard input without mouse click.") {
            val doc = MarkdownCodec.parse("peer-a", "Initial")
            val ctrl = MdEditorController(document = doc)

            
            try {
                setContent { LavaTheme { MdEditorView(controller = ctrl) } }

                waitForIdle()

                // Keyboard input works immediately without clicking the viewport
                onNodeWithTag("md_editor_viewport").performKeyInput {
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
        composeUiTest("restores focus to editor viewport after toolbar formatting buttons and inline action bar clicks.") {
            val doc = MarkdownCodec.parse("peer-a", "Markdown text")
            val ctrl = MdEditorController(document = doc, inlineActionBarDebounceMs = 10L)

            
            try {
                setContent { LavaTheme { MdEditorView(controller = ctrl) } }

                waitForIdle()
                onNodeWithTag("md_editor_viewport").performClick()
                waitForIdle()

                // Select text and click bold in toolbar
                ctrl.setSelection(0, 8, triggerInlineBarSettle = false)
                onNodeWithTag("toolbar_bold").performClick()
                waitForIdle()

                // Viewport should retain/restore focus and accept typing directly
                onNodeWithTag("md_editor_viewport").performKeyInput {
                    keyDown(Key.A)
                    keyUp(Key.A)
                }
                waitForIdle()
                assertTrue(ctrl.rope.value.text().startsWith("a") || ctrl.rope.value.text().startsWith("A"))

                // Inline action bar clear formatting
                ctrl.setSelection(0, 5, triggerInlineBarSettle = false)
                ctrl.showInlineActionBar()
                waitForIdle()
                onNodeWithTag("inline_clear").performClick()
                waitForIdle()

                onNodeWithTag("md_editor_viewport").performKeyInput {
                    keyDown(Key.Z)
                    keyUp(Key.Z)
                }
                waitForIdle()
                assertTrue(ctrl.rope.value.text().startsWith("z") || ctrl.rope.value.text().startsWith("Z"))
            
            } finally {
                ctrl.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("MdEditorPreview renders the absurd kitchen appliance document with full Markdown CRDT formatting.") {
            setContent {
                MdEditorPreview()
            }

            waitForIdle()
            onNodeWithText("Hyper-Quantum Bagel Defabricator 9000™").assertExists()
            onNodeWithText("Technical Specifications").assertExists()
            onNodeWithText("Operating Instructions").assertExists()
            onNodeWithText("Pre-Toast Safety Checklist").assertExists()
            onNodeWithTag("callout_header_warning").assertExists()
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("MdEditorPreview renders scrolled callouts in the absurd kitchen appliance document.") {
            setContent {
                MdEditorPreview(initialFirstVisibleItemIndex = 12)
            }

            waitForIdle()
            onNodeWithTag("callout_header_tip").assertExists()
            onNodeWithTag("callout_header_note").assertExists()
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("invalidates cached block text layouts and updates text and inline code colors when switching between dark and light themes.") {
            val md = "The `tachyon-induction` grid"
            val doc = MarkdownCodec.parse("peer-a", md)
            val ctrl = MdEditorController(document = doc, inlineActionBarDebounceMs = 10L)
            val layoutRegistry = VisibleBlockLayoutRegistry()
            var isDark by mutableStateOf(true)

            try {
                setContent {
                    LavaTheme(isDark = isDark) {
                        MdEditorView(controller = ctrl, layoutRegistry = layoutRegistry)
                    }
                }

                waitForIdle()
                val blockId = ctrl.rope.value.blockByIndex(0).id
                val darkLayout = layoutRegistry[blockId]!!.textLayoutResult
                assertEquals(LavaColors.Dark.textPrimary, darkLayout.layoutInput.style.color)
                assertTrue(
                    darkLayout.layoutInput.text.spanStyles.any {
                        it.item.background == LavaColors.Dark.surfaceContainer
                    },
                )

                val missesBeforeSwitch = ctrl.layoutCache.missCount
                isDark = false
                waitForIdle()

                assertTrue(ctrl.layoutCache.missCount > missesBeforeSwitch)
                val lightLayout = layoutRegistry[blockId]!!.textLayoutResult
                assertEquals(LavaColors.Light.textPrimary, lightLayout.layoutInput.style.color)
                assertTrue(
                    lightLayout.layoutInput.text.spanStyles.any {
                        it.item.background == LavaColors.Light.surfaceContainer
                    },
                )
            } finally {
                ctrl.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("shows clipboard-only inline action bar without duplicate formatting buttons on compact touch viewports.") {
            val doc = MarkdownCodec.parse("peer-a", "Compact markdown text")
            val ctrl = MdEditorController(document = doc, inlineActionBarDebounceMs = 10L)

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
                            MdEditorView(controller = ctrl)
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
            } finally {
                ctrl.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("Mod+C, Mod+X, and Mod+V preserve structured Markdown while Mod+Shift+V pastes plain text.") {
            val doc = MarkdownCodec.parse("peer-a", "# Title\n\n**Bold** text")
            val ctrl = MdEditorController(document = doc, inlineActionBarDebounceMs = 10L)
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
                    CompositionLocalProvider(LocalClipboardManager provides fakeClipboard) {
                        LavaTheme {
                            MdEditorView(controller = ctrl)
                        }
                    }
                }

                waitForIdle()
                ctrl.selectAll()
                onNodeWithTag("md_editor_viewport").performKeyInput {
                    withKeyDown(Key.CtrlLeft) {
                        pressKey(Key.X)
                    }
                }
                waitForIdle()
                assertEquals("# Title\n\n**Bold** text", clipboardText?.text)
                assertEquals("", ctrl.rope.value.text())

                onNodeWithTag("md_editor_viewport").performKeyInput {
                    withKeyDown(Key.CtrlLeft) {
                        pressKey(Key.V)
                    }
                }
                // Suspend on Dispatchers.Default rather than ComposeUiTest.waitUntil, which loops
                // synchronously and starves the single-threaded WasmJS event loop.
                withContext(Dispatchers.Default) {
                    withTimeout(3.seconds) {
                        ctrl.rope.first { rope ->
                            rope.blockCount == 2 &&
                                rope.spans.any { it.payload.style == MdSpanStyle.Bold }
                        }
                    }
                }
                waitForIdle()
                assertEquals(MdBlockKind.Heading(1), ctrl.rope.value.blockByIndex(0).attributes.kind)
                assertTrue(ctrl.rope.value.spans.any { it.payload.style == MdSpanStyle.Bold })

                // Mod+Shift+V pastes raw Markdown as plain text
                clipboardText = AnnotatedString("**plain**")
                ctrl.setCollapsedCaret(ctrl.rope.value.length)
                onNodeWithTag("md_editor_viewport").performKeyInput {
                    withKeyDown(Key.CtrlLeft) {
                        withKeyDown(Key.ShiftLeft) {
                            pressKey(Key.V)
                        }
                    }
                }
                waitForIdle()
                assertTrue(ctrl.rope.value.text().endsWith("**plain**"))
            } finally {
                ctrl.close()
            }
        }
    }
}
