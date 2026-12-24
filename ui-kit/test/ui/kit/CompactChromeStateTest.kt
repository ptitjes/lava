package io.github.ptitjes.lava.ui.kit

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

val CompactChromeStateTest by testSuite {
    fun CompactChromeState.feedScroll(
        stepDeltaPx: Float,
        stepCount: Int,
        stepDurationMs: Long = 16L,
        density: Float = 1f,
        startTimeMs: Long = 0L,
    ): Long {
        var timeMs = startTimeMs
        repeat(stepCount) {
            onScrollDelta(deltaY = stepDeltaPx, density = density, timestampMs = timeMs)
            timeMs += stepDurationMs
        }
        return timeMs
    }

    testSuite("Scroll gating") {
        test("keeps toolbars fully visible on small fast drags.") {
            val state = CompactChromeState()

            // 20dp total at 1000 dp/s (fast, but below the 24dp engagement distance).
            state.feedScroll(stepDeltaPx = -10f, stepCount = 2, stepDurationMs = 10L)

            assertEquals(1f, state.toolbarVisibility)
            assertTrue(state.areToolbarsVisible)
        }

        test("keeps toolbars fully visible during long slow viewport adjustments.") {
            val state = CompactChromeState()

            // 160dp total at 125 dp/s (well past distance, below 300 dp/s speed threshold).
            state.feedScroll(stepDeltaPx = -2f, stepCount = 80, stepDurationMs = 16L)

            assertEquals(1f, state.toolbarVisibility)
            assertTrue(state.areToolbarsVisible)
        }

        test("keeps toolbars visible on a single un-timed scroll delta.") {
            val state = CompactChromeState()

            state.onScrollDelta(deltaY = -40f, density = 1f, timestampMs = 0L)

            assertEquals(1f, state.toolbarVisibility)
            assertTrue(state.areToolbarsVisible)
        }

        test("normalizes drag distance and speed using density.") {
            val state = CompactChromeState()

            // 120px / 3.0 density = 40dp total at 125 dp/s (slow) -> must stay visible.
            state.feedScroll(stepDeltaPx = -6f, stepCount = 20, stepDurationMs = 16L, density = 3f)
            assertEquals(1f, state.toolbarVisibility)

            // 160dp total at 500 dp/s with 3x density -> must hide.
            state.feedScroll(
                stepDeltaPx = -24f,
                stepCount = 20,
                stepDurationMs = 16L,
                density = 3f,
                startTimeMs = 1_000L,
            )
            assertEquals(0f, state.toolbarVisibility)
            assertFalse(state.areToolbarsVisible)
        }

        test("resets gesture velocity after an idle gap.") {
            val state = CompactChromeState()

            // Build up high speed just before crossing engagement distance.
            state.feedScroll(stepDeltaPx = -10f, stepCount = 2, stepDurationMs = 16L, startTimeMs = 0L)
            assertEquals(1f, state.toolbarVisibility)

            // Wait past the reset gap and resume with a slow drag.
            state.feedScroll(stepDeltaPx = -2f, stepCount = 20, stepDurationMs = 16L, startTimeMs = 500L)
            assertEquals(1f, state.toolbarVisibility)
        }
    }

    testSuite("Content-following translation") {
        test("progressively slides toolbars away as content scrolls past thresholds.") {
            val state = CompactChromeState()

            // 500 dp/s brisk scroll: engages after ~48ms and translates continuously between 1f and 0f.
            val tAfterEngage =
                state.feedScroll(stepDeltaPx = -8f, stepCount = 6, stepDurationMs = 16L, startTimeMs = 0L)
            val midVisibility = state.toolbarVisibility
            assertTrue(midVisibility > 0f && midVisibility < 1f, "Expected partial visibility, got $midVisibility")

            // Continuing the scroll completes hiding smoothly to 0f.
            state.feedScroll(stepDeltaPx = -8f, stepCount = 8, stepDurationMs = 16L, startTimeMs = tAfterEngage)
            assertEquals(0f, state.toolbarVisibility)
            assertFalse(state.areToolbarsVisible)
        }

        test("engages when a slow drag accelerates past the speed threshold.") {
            val state = CompactChromeState()

            // Start slow (125 dp/s for 640ms, 80dp) -> still pinned.
            val t = state.feedScroll(stepDeltaPx = -2f, stepCount = 40, stepDurationMs = 16L, startTimeMs = 0L)
            assertEquals(1f, state.toolbarVisibility)

            // Accelerate to 625 dp/s -> engages and moves progressively.
            state.feedScroll(stepDeltaPx = -10f, stepCount = 4, stepDurationMs = 16L, startTimeMs = t)
            assertTrue(state.toolbarVisibility < 1f)
        }

        test("reverses immediately 1:1 when dragging back while partially displaced.") {
            val state = CompactChromeState()

            val t = state.feedScroll(stepDeltaPx = -8f, stepCount = 6, stepDurationMs = 16L, startTimeMs = 0L)
            val mid = state.toolbarVisibility
            assertTrue(mid > 0f && mid < 1f)

            // Slow upward delta immediately restores visibility without hitting a speed threshold.
            state.onScrollDelta(deltaY = 4f, density = 1f, timestampMs = t)
            assertTrue(state.toolbarVisibility > mid)
        }

        test("keeps toolbars hidden on slow upward adjustments and reveals on brisk scroll up.") {
            val state = CompactChromeState()

            // Hide first.
            val t1 = state.feedScroll(stepDeltaPx = -12f, stepCount = 14, stepDurationMs = 16L, startTimeMs = 0L)
            assertEquals(0f, state.toolbarVisibility)

            // Slow upward drag (100 dp/s) keeps bars hidden.
            val t2 = state.feedScroll(stepDeltaPx = 1.6f, stepCount = 40, stepDurationMs = 16L, startTimeMs = t1 + 300L)
            assertEquals(0f, state.toolbarVisibility)

            // Brisk upward drag reveals smoothly.
            val t3 = state.feedScroll(stepDeltaPx = 8f, stepCount = 5, stepDurationMs = 16L, startTimeMs = t2 + 300L)
            assertTrue(state.toolbarVisibility > 0f && state.toolbarVisibility < 1f)

            state.feedScroll(stepDeltaPx = 8f, stepCount = 10, stepDurationMs = 16L, startTimeMs = t3)
            assertEquals(1f, state.toolbarVisibility)
        }
    }

    testSuite("Settle and reset") {
        test("settles partially displaced toolbars to the nearest edge on low-velocity release.") {
            val state = CompactChromeState()

            state.feedScroll(stepDeltaPx = -8f, stepCount = 6, stepDurationMs = 16L, startTimeMs = 0L)
            assertTrue(state.toolbarVisibility > 0.5f && state.toolbarVisibility < 1f)

            state.onScrollFlingEnd(velocityY = 0f, density = 1f)
            assertEquals(1f, state.settleTarget)

            state.applySettleFrame(0.85f)
            assertEquals(0.85f, state.toolbarVisibility)

            state.completeSettle(1f)
            assertEquals(1f, state.toolbarVisibility)
            assertNull(state.settleTarget)
        }

        test("settles in the fling direction when release velocity is high.") {
            val state = CompactChromeState()

            state.feedScroll(stepDeltaPx = -8f, stepCount = 6, stepDurationMs = 16L, startTimeMs = 0L)
            assertTrue(state.toolbarVisibility > 0.5f && state.toolbarVisibility < 1f)

            state.onScrollFlingEnd(velocityY = -900f, density = 1f)
            assertEquals(0f, state.settleTarget)
        }

        test("cancels pending settle when a new scroll arrives.") {
            val state = CompactChromeState()

            state.feedScroll(stepDeltaPx = -8f, stepCount = 6, stepDurationMs = 16L, startTimeMs = 0L)
            state.onScrollFlingEnd(velocityY = 0f, density = 1f)
            assertEquals(1f, state.settleTarget)

            val beforeInterrupt = state.toolbarVisibility
            state.onScrollDelta(deltaY = -4f, density = 1f, timestampMs = 500L)
            assertNull(state.settleTarget)
            assertTrue(state.toolbarVisibility < beforeInterrupt)

            // Stale settle frame / completion callbacks must be ignored after cancellation.
            state.applySettleFrame(0.95f)
            state.completeSettle(1f)
            assertTrue(state.toolbarVisibility < beforeInterrupt)
        }

        test("restores toolbars immediately and clears settle state on showToolbars.") {
            val state = CompactChromeState()

            state.feedScroll(stepDeltaPx = -12f, stepCount = 14, stepDurationMs = 16L, startTimeMs = 0L)
            assertFalse(state.areToolbarsVisible)

            state.showToolbars()
            assertEquals(1f, state.toolbarVisibility)
            assertTrue(state.areToolbarsVisible)
            assertNull(state.settleTarget)
        }

        test("schedules settle animation to 1f when showToolbars is called with animated = true.") {
            val state = CompactChromeState()

            state.feedScroll(stepDeltaPx = -12f, stepCount = 14, stepDurationMs = 16L, startTimeMs = 0L)
            assertFalse(state.areToolbarsVisible)

            state.showToolbars(animated = true)
            assertEquals(0f, state.toolbarVisibility)
            assertFalse(state.areToolbarsVisible)
            assertEquals(1f, state.settleTarget)

            state.applySettleFrame(0.5f)
            assertEquals(0.5f, state.toolbarVisibility)
            assertTrue(state.areToolbarsVisible)

            state.completeSettle(1f)
            assertEquals(1f, state.toolbarVisibility)
            assertNull(state.settleTarget)
        }

        test("overrides a closing settle target when showToolbars is called with animated = true.") {
            val state = CompactChromeState()

            state.feedScroll(stepDeltaPx = -8f, stepCount = 6, stepDurationMs = 16L, startTimeMs = 0L)
            state.onScrollFlingEnd(velocityY = -900f, density = 1f)
            val midVisibility = state.toolbarVisibility
            assertTrue(midVisibility > 0f && midVisibility < 1f)
            assertEquals(0f, state.settleTarget)

            state.showToolbars(animated = true)
            assertEquals(midVisibility, state.toolbarVisibility)
            assertEquals(1f, state.settleTarget)
        }

        test("does not schedule settle animation when already visible on animated showToolbars.") {
            val state = CompactChromeState()

            state.showToolbars(animated = true)
            assertEquals(1f, state.toolbarVisibility)
            assertNull(state.settleTarget)
        }

        test("uses captured fling velocity for inertial scroll deltas.") {
            val state = CompactChromeState()

            assertFalse(state.onFlingScrollDelta(deltaY = -20f, density = 1f))

            // Slow fling stays pinned.
            state.onFlingStart(velocityY = -120f, density = 1f)
            assertTrue(state.onFlingScrollDelta(deltaY = -40f, density = 1f))
            assertEquals(1f, state.toolbarVisibility)

            // Fast fling engages once distance passes threshold and moves progressively.
            state.onFlingStart(velocityY = -900f, density = 1f)
            assertTrue(state.onFlingScrollDelta(deltaY = -16f, density = 1f))
            assertTrue(state.toolbarVisibility > 0f && state.toolbarVisibility < 1f)
            assertTrue(state.onFlingScrollDelta(deltaY = -80f, density = 1f))
            assertEquals(0f, state.toolbarVisibility)
        }
    }
}
