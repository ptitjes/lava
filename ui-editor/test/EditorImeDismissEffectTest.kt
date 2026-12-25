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
import kotlin.test.assertEquals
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

    testSuite("EditorImeToolbarState and transform") {
        test("returns identity when IME has not been visible") {
            val transform =
                computeCompactEditorToolbarImeTransform(
                    imeBottomPx = 0,
                    navBarBottomPx = 140,
                    barHeightPx = 120,
                    peakImeBottomPx = 0,
                )
            assertEquals(0f, transform.translationY)
            assertEquals(1f, transform.alpha)
        }

        test("tracks opening keyboard past nav bar without applying closing fade") {
            val transform =
                computeCompactEditorToolbarImeTransform(
                    imeBottomPx = 60,
                    navBarBottomPx = 140,
                    barHeightPx = 120,
                    peakImeBottomPx = 60,
                )
            assertEquals(80f, transform.translationY)
            assertEquals(1f, transform.alpha)
        }

        test("stays fully opaque on small IME height reductions above navBar + barHeight") {
            val transform =
                computeCompactEditorToolbarImeTransform(
                    imeBottomPx = 700,
                    navBarBottomPx = 140,
                    barHeightPx = 120,
                    peakImeBottomPx = 850,
                )
            assertEquals(0f, transform.translationY)
            assertEquals(1f, transform.alpha)
        }

        test("cancels nav bar clamp and fades out smoothly as keyboard closes") {
            val midFade =
                computeCompactEditorToolbarImeTransform(
                    imeBottomPx = 140,
                    navBarBottomPx = 140,
                    barHeightPx = 120,
                    peakImeBottomPx = 850,
                )
            assertEquals(0f, midFade.translationY)
            assertTrue(midFade.alpha > 0f && midFade.alpha < 1f)

            val belowNav =
                computeCompactEditorToolbarImeTransform(
                    imeBottomPx = 100,
                    navBarBottomPx = 140,
                    barHeightPx = 120,
                    peakImeBottomPx = 850,
                )
            assertEquals(40f, belowNav.translationY)
            assertTrue(belowNav.alpha > 0f && belowNav.alpha < midFade.alpha)

            val atFadeEnd =
                computeCompactEditorToolbarImeTransform(
                    imeBottomPx = 70,
                    navBarBottomPx = 140,
                    barHeightPx = 120,
                    peakImeBottomPx = 850,
                )
            assertEquals(70f, atFadeEnd.translationY)
            assertEquals(0f, atFadeEnd.alpha)

            val closed =
                computeCompactEditorToolbarImeTransform(
                    imeBottomPx = 0,
                    navBarBottomPx = 140,
                    barHeightPx = 120,
                    peakImeBottomPx = 850,
                )
            assertEquals(140f, closed.translationY)
            assertEquals(0f, closed.alpha)
        }

        test("fades cleanly across toolbar height when nav bar inset is zero") {
            val half =
                computeCompactEditorToolbarImeTransform(
                    imeBottomPx = 60,
                    navBarBottomPx = 0,
                    barHeightPx = 120,
                    peakImeBottomPx = 600,
                )
            assertEquals(0f, half.translationY)
            assertEquals(0.5f, half.alpha)

            val closed =
                computeCompactEditorToolbarImeTransform(
                    imeBottomPx = 0,
                    navBarBottomPx = 0,
                    barHeightPx = 120,
                    peakImeBottomPx = 600,
                )
            assertEquals(0f, closed.translationY)
            assertEquals(0f, closed.alpha)
        }

        test("tracks peak IME height and resets on demand") {
            val state = EditorImeToolbarState()
            assertEquals(0, state.peakImeBottomPx)

            state.onImeBottomChanged(300)
            state.onImeBottomChanged(600)
            state.onImeBottomChanged(200)
            assertEquals(600, state.peakImeBottomPx)

            state.reset()
            assertEquals(0, state.peakImeBottomPx)
        }
    }

    testSuite("EditorImeDismissFocusEffect") {
        composeUiTest("clears editor focus and shows toolbars when IME hides after being shown") {
            val compactChromeState = CompactChromeState()
            val imeToolbarState = EditorImeToolbarState()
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
                    imeToolbarState = imeToolbarState,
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
            assertEquals(0, imeToolbarState.peakImeBottomPx)

            // Keyboard opens.
            imeBottomPx = 300
            waitForIdle()
            assertTrue(isFocused)
            assertTrue(compactChromeState.isEditingActive)
            assertEquals(300, imeToolbarState.peakImeBottomPx)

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
            // peakImeBottomPx stays preserved across focus loss so the exit transition remains hidden.
            assertEquals(300, imeToolbarState.peakImeBottomPx)

            // User taps the text again while keyboard is still animating open (bottom == 0).
            focusRequester.requestFocus()
            waitForIdle()
            assertTrue(isFocused)
            assertTrue(compactChromeState.isEditingActive)
            // New focus session resets peakImeBottomPx for the next IME cycle.
            assertEquals(0, imeToolbarState.peakImeBottomPx)
        }
    }
}
