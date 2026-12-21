package io.github.ptitjes.lava.ui.kit

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Shared UI chrome state for compact (phone) viewports, coordinating:
 * - Editor focus / selection / open editor overlay state (swapping the bottom navigator for the
 *   editing toolbar)
 * - Scroll-direction visibility (hiding all overlay toolbars on scroll down, showing on scroll up)
 */
@Stable
public class CompactChromeState {
    public var isEditorFocused: Boolean by mutableStateOf(false)
    public var hasSelection: Boolean by mutableStateOf(false)
    public var areToolbarsVisible: Boolean by mutableStateOf(true)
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

    private var accumulatedDelta: Float = 0f

    public fun onScrollDelta(deltaY: Float) {
        if (deltaY == 0f) return
        // Reset accumulator on direction change
        if ((deltaY < 0f && accumulatedDelta > 0f) || (deltaY > 0f && accumulatedDelta < 0f)) {
            accumulatedDelta = 0f
        }
        accumulatedDelta += deltaY
        if (accumulatedDelta <= -SCROLL_HIDE_THRESHOLD_PX) {
            areToolbarsVisible = false
            accumulatedDelta = 0f
        } else if (accumulatedDelta >= SCROLL_SHOW_THRESHOLD_PX) {
            areToolbarsVisible = true
            accumulatedDelta = 0f
        }
    }

    public fun showToolbars() {
        areToolbarsVisible = true
        accumulatedDelta = 0f
    }

    private companion object {
        private const val SCROLL_HIDE_THRESHOLD_PX = 16f
        private const val SCROLL_SHOW_THRESHOLD_PX = 16f
    }
}

public val LocalCompactChromeState: ProvidableCompositionLocal<CompactChromeState?> =
    staticCompositionLocalOf {
        null
    }
