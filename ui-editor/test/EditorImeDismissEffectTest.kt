package io.github.ptitjes.lava.ui.editor

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.kit.CompactChromeState
import io.github.ptitjes.lava.ui.testing.composeUiTest
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val EditorImeDismissEffectTest by testSuite(testConfig = TestConfig.composeUiTest()) {
    testSuite("ImeVisibilityDismissTracker") {
        test("does not report dismiss while IME has never been visible") {
            val tracker = ImeVisibilityDismissTracker()
            assertFalse(tracker.onImeVisibilityChanged(false))
            assertFalse(tracker.onImeVisibilityChanged(false))
        }

        test("reports dismiss only when IME transitions from visible to hidden") {
            val tracker = ImeVisibilityDismissTracker()
            assertFalse(tracker.onImeVisibilityChanged(false))
            assertFalse(tracker.onImeVisibilityChanged(true))
            assertFalse(tracker.onImeVisibilityChanged(true))
            assertTrue(tracker.onImeVisibilityChanged(false))
            assertFalse(tracker.onImeVisibilityChanged(false))
        }

        test("reports dismiss again on a subsequent open and hide cycle") {
            val tracker = ImeVisibilityDismissTracker()
            assertFalse(tracker.onImeVisibilityChanged(true))
            assertTrue(tracker.onImeVisibilityChanged(false))
            assertFalse(tracker.onImeVisibilityChanged(true))
            assertTrue(tracker.onImeVisibilityChanged(false))
        }
    }

    testSuite("EditorImeDismissFocusEffect") {
        composeUiTest("clears editor focus and shows toolbars when IME hides after being shown") {
            val compactChromeState = CompactChromeState()
            var imeBottomPx by mutableIntStateOf(0)
            val fakeImeInsets =
                object : WindowInsets {
                    override fun getLeft(density: Density, layoutDirection: LayoutDirection): Int = 0

                    override fun getTop(density: Density): Int = 0

                    override fun getRight(density: Density, layoutDirection: LayoutDirection): Int =
                        0

                    override fun getBottom(density: Density): Int = imeBottomPx
                }
            val focusRequester = FocusRequester()
            var isFocused by mutableStateOf(false)

            setContent {
                val activeFocus = remember { focusRequester }
                EditorImeDismissFocusEffect(
                    enabled = true,
                    isEditorFocused = isFocused,
                    compactChromeState = compactChromeState,
                    imeInsets = fakeImeInsets,
                )
                Box(
                    modifier =
                        Modifier.size(100.dp)
                            .focusRequester(activeFocus)
                            .onFocusChanged {
                                isFocused = it.isFocused
                                compactChromeState.isEditorFocused = it.isFocused
                            }
                            .focusable(),
                )
            }

            waitForIdle()
            focusRequester.requestFocus()
            waitForIdle()

            // Before the keyboard finishes opening, IME bottom is 0 and focus must remain active.
            assertTrue(isFocused)
            assertTrue(compactChromeState.isEditingActive)

            // Keyboard opens.
            imeBottomPx = 300
            waitForIdle()
            assertTrue(isFocused)
            assertTrue(compactChromeState.isEditingActive)

            // Brisk scroll hides toolbars while editing.
            repeat(16) { frame ->
                compactChromeState.onScrollDelta(deltaY = -12f, density = 1f, timestampMs = frame * 16L)
            }
            assertFalse(compactChromeState.areToolbarsVisible)

            // User hides the keyboard.
            imeBottomPx = 0
            waitForIdle()
            assertFalse(isFocused)
            assertFalse(compactChromeState.isEditorFocused)
            assertFalse(compactChromeState.isEditingActive)
            assertTrue(compactChromeState.areToolbarsVisible)

            // User taps the text again while keyboard is still animating open (bottom == 0).
            focusRequester.requestFocus()
            waitForIdle()
            assertTrue(isFocused)
            assertTrue(compactChromeState.isEditingActive)
        }
    }
}
