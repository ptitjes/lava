package io.github.ptitjes.lava.ui.screens.editor

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.text.Text
import io.github.ptitjes.lava.core.document.text.md.MdSpanStyle
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.controller.MdLdEditorController
import io.github.ptitjes.lava.core.editor.controller.TextEditorController
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.ui.runKeyInputTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val DesktopEditorKeyInputTest by testSuite {

    testSuite("Desktop KEY_TYPED and layout-aware shortcut handling") {
        test("MdEditorView inserts characters from KEY_TYPED (KeyEventType.Unknown) and deduplicates paired KeyDown/KEY_TYPED events.") {
            val doc = MarkdownCodec.parse("peer-a", "")
            val ctrl = MdEditorController(document = doc)

            runKeyInputTest(
                content = {
                    LavaTheme {
                        MdEditorView(controller = ctrl)
                    }
                },
            ) {
                // Linux Nucleus Tao path: GTK IM filters KEY_DOWN and emits only KEY_TYPED (KeyEventType.Unknown)
                assertTrue(dispatchTypedChar('h'))
                assertTrue(dispatchTypedChar('i'))
                waitForIdle()
                assertEquals("hi", ctrl.rope.value.text())

                // Paired KeyDown + KEY_TYPED path: does not insert duplicate character
                assertTrue(
                    dispatchKey(
                        key = Key.exclamOrOne(),
                        type = KeyEventType.KeyDown,
                        codePoint = '!'.code,
                    ),
                )
                assertTrue(dispatchTypedChar('!'))
                dispatchKey(
                    key = Key.exclamOrOne(),
                    type = KeyEventType.KeyUp,
                    codePoint = '!'.code,
                )
                waitForIdle()
                assertEquals("hi!", ctrl.rope.value.text())
            }

            ctrl.close()
        }

        test("MdEditorView applies Ctrl+B and formatting shortcuts using layout-resolved codePoint on non-QWERTY layouts.") {
            val doc = MarkdownCodec.parse("peer-a", "Bold target")
            val ctrl = MdEditorController(document = doc, inlineActionBarDebounceMs = 10L)

            runKeyInputTest(
                content = {
                    LavaTheme {
                        MdEditorView(controller = ctrl)
                    }
                },
            ) {
                ctrl.setSelection(0, 4, triggerInlineBarSettle = false)
                waitForIdle()

                // Simulate Ctrl+B on Dvorak (us(dvp)) where physical key is Key.N (vkCode 78) and codePoint is 'b' (98)
                assertTrue(
                    dispatchKey(
                        key = Key.N,
                        type = KeyEventType.KeyDown,
                        codePoint = 'b'.code,
                        isCtrlPressed = true,
                    ),
                )
                dispatchKey(
                    key = Key.N,
                    type = KeyEventType.KeyUp,
                    codePoint = 'b'.code,
                    isCtrlPressed = true,
                )
                waitForIdle()
                assertTrue(ctrl.rope.value.spans.any { it.payload.style == MdSpanStyle.Bold })

                // Also works when codePoint is 0 and key is Key.I (standard QWERTY/fallback)
                assertTrue(
                    dispatchKey(
                        key = Key.I,
                        type = KeyEventType.KeyDown,
                        codePoint = 0,
                        isCtrlPressed = true,
                    ),
                )
                dispatchKey(
                    key = Key.I,
                    type = KeyEventType.KeyUp,
                    codePoint = 0,
                    isCtrlPressed = true,
                )
                waitForIdle()
                assertTrue(ctrl.rope.value.spans.any { it.payload.style == MdSpanStyle.Italic })
            }

            ctrl.close()
        }

        test("TextEditorView and MdLdEditorView accept KEY_TYPED character input and layout-aware shortcuts.") {
            val textDoc = Text(replicaId = "peer-a")
            val textCtrl = TextEditorController(document = textDoc)
            val mdldDoc = MDLDCodec.parse("peer-a", "")
            val mdldCtrl = MdLdEditorController(document = mdldDoc, docId = "doc-1")

            runKeyInputTest(
                content = {
                    LavaTheme {
                        TextEditorView(controller = textCtrl)
                    }
                },
            ) {
                assertTrue(dispatchTypedChar('x'))
                waitForIdle()
                assertEquals("x", textCtrl.rope.value.text())
            }

            runKeyInputTest(
                content = {
                    LavaTheme {
                        MdLdEditorView(controller = mdldCtrl)
                    }
                },
            ) {
                assertTrue(dispatchTypedChar('m'))
                waitForIdle()
                assertEquals("m", mdldCtrl.rope.value.text())

                mdldCtrl.setSelection(0, 1, triggerInlineBarSettle = false)
                assertTrue(
                    dispatchKey(
                        key = Key.N,
                        type = KeyEventType.KeyDown,
                        codePoint = 'b'.code,
                        isCtrlPressed = true,
                    ),
                )
                waitForIdle()
                assertTrue(mdldCtrl.rope.value.spans.isNotEmpty())
            }

            textCtrl.close()
            mdldCtrl.close()
        }
    }
}

private fun Key.Companion.exclamOrOne(): Key = Key.One
