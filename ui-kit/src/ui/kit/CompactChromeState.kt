package io.github.ptitjes.lava.ui.kit

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.time.TimeSource

/**
 * Shared UI chrome state for compact (phone) viewports, coordinating:
 * - Editor focus / selection / open editor overlay state (swapping the bottom navigator for the
 *   editing toolbar)
 * - Velocity-gated, scroll-linked visibility (keeping overlay toolbars pinned during small or slow
 *   adjustments, then translating them progressively with content speed on deliberate scrolls)
 */
@Stable
public class CompactChromeState(
    private val nowMillis: () -> Long = defaultMonotonicMillis(),
) {
    public var isEditorFocused: Boolean by mutableStateOf(false)
    public var hasSelection: Boolean by mutableStateOf(false)

    /** Continuous visibility fraction in `[0f, 1f]` (`1f` = fully shown, `0f` = fully hidden). */
    public var toolbarVisibility: Float by mutableFloatStateOf(1f)
        private set

    /**
     * True while the overlay toolbars are at least partially visible (`toolbarVisibility > 0f`).
     */
    public val areToolbarsVisible: Boolean by derivedStateOf { toolbarVisibility > 0f }

    /**
     * Target visibility for post-drag settle animation, or `null` when idle or actively dragging.
     */
    public var settleTarget: Float? by mutableStateOf(null)
        private set

    private var activeEditorOverlayCount: Int by mutableIntStateOf(0)

    public val isEditorOverlayActive: Boolean
        get() = activeEditorOverlayCount > 0

    public val isEditingActive: Boolean
        get() = isEditorFocused || hasSelection || isEditorOverlayActive

    public fun beginEditorOverlay() {
        activeEditorOverlayCount++
    }

    public fun endEditorOverlay() {
        if (activeEditorOverlayCount > 0) {
            activeEditorOverlayCount--
        }
    }

    private var accumulatedDeltaDp: Float = 0f
    private var smoothedVelocityDpPerSec: Float = 0f
    private var activeFlingVelocityDpPerSec: Float? = null
    private var lastScrollTimeMs: Long? = null

    /**
     * Feeds a consumed vertical scroll delta (in px) into the toolbar scroll tracker. Negative
     * [deltaY] scrolls down through the document (hiding toolbars); positive [deltaY] scrolls up
     * (showing toolbars).
     */
    public fun onScrollDelta(
        deltaY: Float,
        density: Float = 1f,
        timestampMs: Long = nowMillis(),
    ) {
        if (deltaY == 0f) return
        activeFlingVelocityDpPerSec = null
        val safeDensity = if (density > 0f) density else 1f
        val deltaDp = deltaY / safeDensity

        // Cancel any pending settle animation so the user catches the bars live.
        settleTarget = null

        val lastTime = lastScrollTimeMs
        val dtMs = if (lastTime != null) timestampMs - lastTime else -1L
        if (lastTime == null || dtMs < 0L || dtMs >= GESTURE_RESET_GAP_MS) {
            accumulatedDeltaDp = 0f
            smoothedVelocityDpPerSec = 0f
        } else if (dtMs > 0L) {
            val instantVelocityDpPerSec = deltaDp / (dtMs / 1000f)
            val alpha = (1.0 - exp(-dtMs.toDouble() / VELOCITY_TAU_MS)).toFloat()
            smoothedVelocityDpPerSec += alpha * (instantVelocityDpPerSec - smoothedVelocityDpPerSec)
        }
        lastScrollTimeMs = timestampMs

        applyScrollStep(deltaDp = deltaDp, speedDpPerSec = abs(smoothedVelocityDpPerSec))
    }

    /** Records the release velocity (in px/s) at the start of a fling sequence. */
    public fun onFlingStart(
        velocityY: Float,
        density: Float = 1f,
    ) {
        val safeDensity = if (density > 0f) density else 1f
        activeFlingVelocityDpPerSec = velocityY / safeDensity
    }

    /**
     * Feeds a fling-driven scroll delta (in px) using the velocity captured by [onFlingStart].
     * Returns `false` if no fling velocity is active so callers can fall back to [onScrollDelta].
     */
    public fun onFlingScrollDelta(
        deltaY: Float,
        density: Float = 1f,
    ): Boolean {
        val flingVelocityDpPerSec = activeFlingVelocityDpPerSec ?: return false
        if (deltaY == 0f) return true
        val safeDensity = if (density > 0f) density else 1f
        val deltaDp = deltaY / safeDensity

        settleTarget = null
        applyScrollStep(deltaDp = deltaDp, speedDpPerSec = abs(flingVelocityDpPerSec))
        return true
    }

    private fun applyScrollStep(
        deltaDp: Float,
        speedDpPerSec: Float,
    ) {
        if (
            (deltaDp < 0f && accumulatedDeltaDp > 0f) || (deltaDp > 0f && accumulatedDeltaDp < 0f)
        ) {
            accumulatedDeltaDp = 0f
            smoothedVelocityDpPerSec = 0f
        }
        accumulatedDeltaDp += deltaDp

        val isPartiallyDisplaced = toolbarVisibility > 0f && toolbarVisibility < 1f
        if (
            isPartiallyDisplaced ||
                shouldEngageToolbarScroll(
                    visibility = toolbarVisibility,
                    accumulatedDeltaDp = accumulatedDeltaDp,
                    deltaDp = deltaDp,
                    speedDpPerSec = speedDpPerSec,
                )
        ) {
            toolbarVisibility =
                (toolbarVisibility + deltaDp / TOOLBAR_TRAVEL_DISTANCE_DP).coerceIn(0f, 1f)
        }
    }

    /**
     * Completes a drag/fling sequence, scheduling a smooth settle to `0f` or `1f` when the toolbars
     * stopped partway between hidden and visible.
     */
    public fun onScrollFlingEnd(
        velocityY: Float,
        density: Float = 1f,
    ) {
        val safeDensity = if (density > 0f) density else 1f
        val velocityDpPerSec = velocityY / safeDensity
        if (toolbarVisibility > 0f && toolbarVisibility < 1f) {
            settleTarget =
                when {
                    velocityDpPerSec <= -SETTLE_FLING_SPEED_DP_PER_SEC -> 0f
                    velocityDpPerSec >= SETTLE_FLING_SPEED_DP_PER_SEC -> 1f
                    toolbarVisibility >= 0.5f -> 1f
                    else -> 0f
                }
        }
        resetGestureTracking()
    }

    /** Applies one frame of the active settle animation while [settleTarget] is still active. */
    public fun applySettleFrame(visibility: Float) {
        if (settleTarget != null) {
            toolbarVisibility = visibility.coerceIn(0f, 1f)
        }
    }

    /** Marks the settle animation for [target] as finished if it has not been superseded. */
    public fun completeSettle(target: Float) {
        if (settleTarget == target) {
            toolbarVisibility = target.coerceIn(0f, 1f)
            settleTarget = null
        }
    }

    /**
     * Reveals the overlay toolbars and resets gesture tracking. When [animated] is `true` and the
     * toolbars are not already fully visible, schedules a settle animation to `1f` instead of
     * snapping immediately.
     */
    public fun showToolbars(animated: Boolean = false) {
        if (animated && toolbarVisibility < 1f) {
            settleTarget = 1f
        } else {
            toolbarVisibility = 1f
            settleTarget = null
        }
        resetGestureTracking()
    }

    private fun resetGestureTracking() {
        accumulatedDeltaDp = 0f
        smoothedVelocityDpPerSec = 0f
        activeFlingVelocityDpPerSec = null
        lastScrollTimeMs = null
    }

    internal companion object {
        internal const val HIDE_MIN_DISTANCE_DP = 24f
        internal const val SHOW_MIN_DISTANCE_DP = 16f
        internal const val HIDE_SPEED_THRESHOLD_DP_PER_SEC = 300f
        internal const val SHOW_SPEED_THRESHOLD_DP_PER_SEC = 200f
        private const val TOOLBAR_TRAVEL_DISTANCE_DP = 64f
        private const val SETTLE_FLING_SPEED_DP_PER_SEC = 500f
        private const val VELOCITY_TAU_MS = 45.0
        private const val GESTURE_RESET_GAP_MS = 150L

        private fun defaultMonotonicMillis(): () -> Long {
            val origin = TimeSource.Monotonic.markNow()
            return { origin.elapsedNow().inWholeMilliseconds }
        }
    }
}

private fun shouldEngageToolbarScroll(
    visibility: Float,
    accumulatedDeltaDp: Float,
    deltaDp: Float,
    speedDpPerSec: Float,
): Boolean {
    val canHide =
        visibility >= 1f &&
            deltaDp < 0f &&
            accumulatedDeltaDp <= -CompactChromeState.HIDE_MIN_DISTANCE_DP &&
            speedDpPerSec >= CompactChromeState.HIDE_SPEED_THRESHOLD_DP_PER_SEC
    val canShow =
        visibility <= 0f &&
            deltaDp > 0f &&
            accumulatedDeltaDp >= CompactChromeState.SHOW_MIN_DISTANCE_DP &&
            speedDpPerSec >= CompactChromeState.SHOW_SPEED_THRESHOLD_DP_PER_SEC
    return canHide || canShow
}

/**
 * Translates and fades a compact overlay toolbar bar in sync with
 * [CompactChromeState.toolbarVisibility] without triggering recomposition on scroll frames.
 *
 * @param direction `-1f` to slide upward off the top edge, `+1f` to slide downward off the bottom
 *   edge.
 */
public fun Modifier.compactChromeScrollTransform(
    chromeState: CompactChromeState?,
    direction: Float,
    barHeightPx: () -> Int,
    edgeInsetPx: () -> Float = { 0f },
): Modifier {
    if (chromeState == null) return this
    return this.graphicsLayer {
        val visibility = chromeState.toolbarVisibility
        val travelPx = barHeightPx().toFloat() + edgeInsetPx()
        translationY = direction * (1f - visibility) * travelPx
        alpha = visibility
    }
}

public val LocalCompactChromeState: ProvidableCompositionLocal<CompactChromeState?> =
    staticCompositionLocalOf {
        null
    }
