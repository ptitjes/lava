package io.github.ptitjes.lava.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.assertNotNull

@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
public class KeyInputTestScope(
    public val uiTest: ComposeUiTest,
    public val focusManager: FocusManager,
) {
    public fun dispatchKeyEvent(event: KeyEvent): Boolean {
        var handled = false
        uiTest.runOnIdle {
            handled = focusManager.dispatchKeyEvent(event)
        }
        return handled
    }

    public fun dispatchTypedChar(char: Char): Boolean =
        dispatchKeyEvent(
            KeyEvent(
                key = Key.Unknown,
                type = KeyEventType.Unknown,
                codePoint = char.code,
            ),
        )

    public fun dispatchKey(
        key: Key,
        type: KeyEventType = KeyEventType.KeyDown,
        codePoint: Int = 0,
        isCtrlPressed: Boolean = false,
        isAltPressed: Boolean = false,
        isShiftPressed: Boolean = false,
        isMetaPressed: Boolean = false,
    ): Boolean =
        dispatchKeyEvent(
            KeyEvent(
                key = key,
                type = type,
                codePoint = codePoint,
                isCtrlPressed = isCtrlPressed,
                isAltPressed = isAltPressed,
                isShiftPressed = isShiftPressed,
                isMetaPressed = isMetaPressed,
            ),
        )

    public fun waitForIdle() {
        uiTest.waitForIdle()
    }
}

public fun FocusManager.dispatchKeyEvent(event: KeyEvent): Boolean {
    val method =
        javaClass.methods.first {
            it.name.startsWith("dispatchKeyEvent-") && it.parameterCount == 2
        }
    method.isAccessible = true
    return method.invoke(this, event.nativeKeyEvent, { false }) as Boolean
}

@OptIn(ExperimentalTestApi::class)
public fun runKeyInputTest(
    content: @Composable () -> Unit,
    block: KeyInputTestScope.() -> Unit,
) {
    runComposeUiTest {
        var focusManager: FocusManager? = null
        setContent {
            focusManager = LocalFocusManager.current
            content()
        }
        waitForIdle()
        val scope = KeyInputTestScope(this, assertNotNull(focusManager))
        scope.block()
    }
}
