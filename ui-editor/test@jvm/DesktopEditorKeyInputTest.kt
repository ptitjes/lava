package io.github.ptitjes.lava.ui.editor

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.text.Text
import io.github.ptitjes.lava.core.text.md.MdSpanStyle
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.controller.MdLdEditorController
import io.github.ptitjes.lava.core.editor.controller.TextEditorController
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.ui.testing.composeKeyInputTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val DesktopEditorKeyInputTest by testSuite {

    testSuite("Desktop KEY_TYPED and layout-aware shortcut handling") {
        testFixture {
            MdEditorController(document = MarkdownCodec.parse("peer-a", ""))
        } closeWith {
            close()
        } asParameterForEach {
            composeKeyInputTest(
                "MdEditorView inserts characters from KEY_TYPED (KeyEventType.Unknown) and deduplicates paired KeyDown/KEY_TYPED events.",
                content = { ctrl ->
                    LavaTheme {
                        MdEditorView(controller = ctrl)
                    }
                },
            ) { ctrl ->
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
        }

        testFixture {
            MdEditorController(document = MarkdownCodec.parse("peer-a", ""))
        } closeWith {
            close()
        } asParameterForEach {
            composeKeyInputTest(
                "MdEditorView inserts shifted character without duplicating unshifted KeyDown codePoint.",
                content = { ctrl ->
                    LavaTheme {
                        MdEditorView(controller = ctrl)
                    }
                },
            ) { ctrl ->
                // Shift+T where KeyDown carries unshifted 't' and KEY_TYPED carries 'T'
                dispatchKey(
                    key = Key.ShiftLeft,
                    type = KeyEventType.KeyDown,
                    codePoint = 0,
                    isShiftPressed = true,
                )
                assertTrue(
                    dispatchKey(
                        key = Key.T,
                        type = KeyEventType.KeyDown,
                        codePoint = 't'.code,
                        isShiftPressed = true,
                    ),
                )
                assertTrue(dispatchTypedChar('T'))
                dispatchKey(
                    key = Key.T,
                    type = KeyEventType.KeyUp,
                    codePoint = 't'.code,
                    isShiftPressed = true,
                )
                dispatchKey(
                    key = Key.ShiftLeft,
                    type = KeyEventType.KeyUp,
                    codePoint = 0,
                )
                waitForIdle()
                assertEquals("T", ctrl.rope.value.text())

                // Releasing Shift before KEY_TYPED arrives still inserts only 'T'
                dispatchKey(
                    key = Key.ShiftLeft,
                    type = KeyEventType.KeyDown,
                    codePoint = 0,
                    isShiftPressed = true,
                )
                assertTrue(
                    dispatchKey(
                        key = Key.T,
                        type = KeyEventType.KeyDown,
                        codePoint = 't'.code,
                        isShiftPressed = true,
                    ),
                )
                dispatchKey(
                    key = Key.ShiftLeft,
                    type = KeyEventType.KeyUp,
                    codePoint = 0,
                )
                assertTrue(dispatchTypedChar('T'))
                dispatchKey(
                    key = Key.T,
                    type = KeyEventType.KeyUp,
                    codePoint = 't'.code,
                )
                waitForIdle()
                assertEquals("TT", ctrl.rope.value.text())

                // Shift+1 where KeyDown carries '1' and KEY_TYPED carries '!'
                assertTrue(
                    dispatchKey(
                        key = Key.exclamOrOne(),
                        type = KeyEventType.KeyDown,
                        codePoint = '1'.code,
                        isShiftPressed = true,
                    ),
                )
                assertTrue(dispatchTypedChar('!'))
                dispatchKey(
                    key = Key.exclamOrOne(),
                    type = KeyEventType.KeyUp,
                    codePoint = '1'.code,
                    isShiftPressed = true,
                )
                waitForIdle()
                assertEquals("TT!", ctrl.rope.value.text())

                // KeyDown + KeyUp without KEY_TYPED still commits the KeyDown codePoint
                assertTrue(
                    dispatchKey(
                        key = Key.T,
                        type = KeyEventType.KeyDown,
                        codePoint = 't'.code,
                    ),
                )
                dispatchKey(
                    key = Key.T,
                    type = KeyEventType.KeyUp,
                    codePoint = 't'.code,
                )
                waitForIdle()
                assertEquals("TT!t", ctrl.rope.value.text())
            }
        }

        testFixture {
            MdEditorController(
                document = MarkdownCodec.parse("peer-a", "Bold target"),
                inlineActionBarDebounceMs = 10L,
            )
        } closeWith {
            close()
        } asParameterForEach {
            composeKeyInputTest(
                "MdEditorView applies Ctrl+B and formatting shortcuts using layout-resolved codePoint on non-QWERTY layouts.",
                content = { ctrl ->
                    LavaTheme {
                        MdEditorView(controller = ctrl)
                    }
                },
            ) { ctrl ->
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
        }

        testFixture {
            TextEditorController(document = Text(replicaId = "peer-a"))
        } closeWith {
            close()
        } asParameterForEach {
            composeKeyInputTest(
                "TextEditorView accepts KEY_TYPED character input.",
                content = { ctrl ->
                    LavaTheme {
                        TextEditorView(controller = ctrl)
                    }
                },
            ) { ctrl ->
                assertTrue(dispatchTypedChar('x'))
                waitForIdle()
                assertEquals("x", ctrl.rope.value.text())
            }
        }

        testFixture {
            MdLdEditorController(document = MDLDCodec.parse("peer-a", ""), docId = "doc-1")
        } closeWith {
            close()
        } asParameterForEach {
            composeKeyInputTest(
                "MdLdEditorView accepts KEY_TYPED character input and layout-aware shortcuts.",
                content = { ctrl ->
                    LavaTheme {
                        MdLdEditorView(controller = ctrl)
                    }
                },
            ) { ctrl ->
                assertTrue(dispatchTypedChar('m'))
                waitForIdle()
                assertEquals("m", ctrl.rope.value.text())

                ctrl.setSelection(0, 1, triggerInlineBarSettle = false)
                assertTrue(
                    dispatchKey(
                        key = Key.N,
                        type = KeyEventType.KeyDown,
                        codePoint = 'b'.code,
                        isCtrlPressed = true,
                    ),
                )
                waitForIdle()
                assertTrue(ctrl.rope.value.spans.isNotEmpty())
            }
        }
    }
}

private fun Key.Companion.exclamOrOne(): Key = Key.One
