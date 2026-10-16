package io.github.ptitjes.lava.ui.kit

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.runKeyInputTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.theme.ThemeMode
import io.github.ptitjes.lava.ui.util.createClipEntry
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalComposeUiApi::class)
val LavaTextFieldClipboardTest by testSuite {
    test("LavaTextField supports Ctrl+A, Ctrl+C, Ctrl+V on QWERTY and non-QWERTY layouts.") {
        var targetValue = ""
        var clipboardRef: Clipboard? = null

        runKeyInputTest(
            content = {
                clipboardRef = LocalClipboard.current
                LavaTheme(themeMode = ThemeMode.DARK) {
                    Column {
                        LavaTextField(
                            state =
                                rememberSyncedTextFieldState(
                                    value = "lava:pair?k=test123",
                                    onValueChange = {},
                                ),
                            readOnly = true,
                            singleLine = true,
                            modifier = Modifier.testTag("source_field"),
                        )
                        var target by remember { mutableStateOf("") }
                        LavaTextField(
                            state =
                                rememberSyncedTextFieldState(
                                    value = target,
                                    onValueChange = {
                                        target = it
                                        targetValue = it
                                    },
                                ),
                            singleLine = true,
                            modifier = Modifier.testTag("target_field"),
                        )
                    }
                }
            },
        ) {
            val cb = checkNotNull(clipboardRef)

            // 1. createClipEntry produces a valid Transferable that Ctrl+V can paste
            runBlocking { cb.setClipEntry(createClipEntry("from-button")) }
            uiTest.onNodeWithTag("target_field").performClick()
            waitForIdle()
            assertTrue(dispatchKey(key = Key.V, type = KeyEventType.KeyDown, isCtrlPressed = true))
            dispatchKey(key = Key.V, type = KeyEventType.KeyUp, isCtrlPressed = true)
            uiTest.mainClock.advanceTimeBy(100)
            waitForIdle()
            assertEquals("from-button", targetValue)

            // 2. Clear target via non-QWERTY Ctrl+A + Ctrl+X
            assertTrue(
                dispatchKey(
                    key = Key.A,
                    type = KeyEventType.KeyDown,
                    codePoint = 'a'.code,
                    isCtrlPressed = true,
                ),
            )
            dispatchKey(
                key = Key.A,
                type = KeyEventType.KeyUp,
                codePoint = 'a'.code,
                isCtrlPressed = true,
            )
            waitForIdle()
            assertTrue(
                dispatchKey(
                    key = Key.Q,
                    type = KeyEventType.KeyDown,
                    codePoint = 'x'.code,
                    isCtrlPressed = true,
                ),
            )
            dispatchKey(
                key = Key.Q,
                type = KeyEventType.KeyUp,
                codePoint = 'x'.code,
                isCtrlPressed = true,
            )
            uiTest.mainClock.advanceTimeBy(100)
            waitForIdle()
            assertEquals("", targetValue)

            // 3. Non-QWERTY (Dvorak) Ctrl+A + Ctrl+C from readOnly source_field
            uiTest.onNodeWithTag("source_field").performClick()
            waitForIdle()
            assertTrue(
                dispatchKey(
                    key = Key.A,
                    type = KeyEventType.KeyDown,
                    codePoint = 'a'.code,
                    isCtrlPressed = true,
                ),
            )
            dispatchKey(
                key = Key.A,
                type = KeyEventType.KeyUp,
                codePoint = 'a'.code,
                isCtrlPressed = true,
            )
            waitForIdle()
            assertTrue(
                dispatchKey(
                    key = Key.I,
                    type = KeyEventType.KeyDown,
                    codePoint = 'c'.code,
                    isCtrlPressed = true,
                ),
            )
            dispatchKey(
                key = Key.I,
                type = KeyEventType.KeyUp,
                codePoint = 'c'.code,
                isCtrlPressed = true,
            )
            waitForIdle()

            val copiedText = runBlocking {
                (cb.getClipEntry()?.nativeClipEntry as? Transferable)
                    ?.getTransferData(DataFlavor.stringFlavor)
            }
            assertEquals("lava:pair?k=test123", copiedText)

            // 4. Non-QWERTY (Dvorak) Ctrl+V into editable target_field
            uiTest.onNodeWithTag("target_field").performClick()
            waitForIdle()
            assertTrue(
                dispatchKey(
                    key = Key.Period,
                    type = KeyEventType.KeyDown,
                    codePoint = 'v'.code,
                    isCtrlPressed = true,
                ),
            )
            dispatchKey(
                key = Key.Period,
                type = KeyEventType.KeyUp,
                codePoint = 'v'.code,
                isCtrlPressed = true,
            )
            uiTest.mainClock.advanceTimeBy(100)
            waitForIdle()
            assertEquals("lava:pair?k=test123", targetValue)
        }
    }
}
