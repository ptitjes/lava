package io.github.ptitjes.lava.ui.editor

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import io.github.ptitjes.lava.ui.kit.CompactChromeState
import kotlinx.coroutines.flow.distinctUntilChanged

private const val COMPACT_EDITOR_TOOLBAR_ENTER_DURATION_MS = 180
private const val COMPACT_EDITOR_TOOLBAR_ENTER_SLIDE_DURATION_MS = 200
private const val COMPACT_EDITOR_TOOLBAR_EXIT_DURATION_MS = 120
private const val COMPACT_EDITOR_TOOLBAR_EXIT_SLIDE_DURATION_MS = 140
private const val IME_FADE_END_NAV_FRACTION = 0.5f

internal val CompactEditorToolbarEnterTransition: EnterTransition =
    fadeIn(
        animationSpec =
            tween(
                durationMillis = COMPACT_EDITOR_TOOLBAR_ENTER_DURATION_MS,
                easing = FastOutSlowInEasing,
            ),
    ) +
        slideInVertically(
            animationSpec =
                tween(
                    durationMillis = COMPACT_EDITOR_TOOLBAR_ENTER_SLIDE_DURATION_MS,
                    easing = FastOutSlowInEasing,
                ),
        ) {
            it / 2
        }

internal val CompactEditorToolbarExitTransition: ExitTransition =
    fadeOut(
        animationSpec =
            tween(
                durationMillis = COMPACT_EDITOR_TOOLBAR_EXIT_DURATION_MS,
                easing = FastOutSlowInEasing,
            ),
    ) +
        slideOutVertically(
            animationSpec =
                tween(
                    durationMillis = COMPACT_EDITOR_TOOLBAR_EXIT_SLIDE_DURATION_MS,
                    easing = FastOutSlowInEasing,
                ),
        ) {
            it / 2
        }

internal data class CompactEditorToolbarImeTransform(
    val translationY: Float,
    val alpha: Float,
)

/**
 * Tracks the peak soft keyboard bottom inset for the current editor focus session so the bottom
 * editing toolbar can follow a closing keyboard past the navigation bar inset and fade away cleanly
 * before focus clears.
 */
@Stable
internal class EditorImeToolbarState {
    var peakImeBottomPx: Int by mutableIntStateOf(0)
        private set

    fun onImeBottomChanged(imeBottomPx: Int) {
        if (imeBottomPx > peakImeBottomPx) {
            peakImeBottomPx = imeBottomPx
        }
    }

    fun reset() {
        peakImeBottomPx = 0
    }
}

/**
 * Computes the vertical translation (in px) and alpha multiplier for the compact editing toolbar so
 * it follows the closing soft keyboard past the navigation bar inset and fades completely off
 * screen instead of lingering above the navigation bar.
 */
internal fun computeCompactEditorToolbarImeTransform(
    imeBottomPx: Int,
    navBarBottomPx: Int,
    barHeightPx: Int,
    peakImeBottomPx: Int,
): CompactEditorToolbarImeTransform {
    if (peakImeBottomPx <= 0) {
        return CompactEditorToolbarImeTransform(translationY = 0f, alpha = 1f)
    }
    val imePx = imeBottomPx.coerceAtLeast(0).toFloat()
    val navPx = navBarBottomPx.coerceAtLeast(0).toFloat()
    val barPx = barHeightPx.coerceAtLeast(0).toFloat()

    // Cancel the navigation bar clamping whenever the keyboard drops below the nav bar inset so the
    // toolbar rides flush with the top edge of the keyboard all the way to the bottom edge.
    val navClampOffsetPx = (navPx - imePx).coerceAtLeast(0f)

    // While the keyboard is still opening/growing, avoid hiding via the closing fade so it doesn't
    // snap back to alpha 0 after AnimatedVisibility has already started fading in.
    if (imeBottomPx >= peakImeBottomPx) {
        return CompactEditorToolbarImeTransform(translationY = navClampOffsetPx, alpha = 1f)
    }

    val fadeStartPx = navPx + barPx
    val fadeEndPx = navPx * IME_FADE_END_NAV_FRACTION
    val alpha =
        if (fadeStartPx <= fadeEndPx) {
            if (imePx > 0f) 1f else 0f
        } else {
            ((imePx - fadeEndPx) / (fadeStartPx - fadeEndPx)).coerceIn(0f, 1f)
        }

    return CompactEditorToolbarImeTransform(
        translationY = navClampOffsetPx,
        alpha = alpha,
    )
}

/**
 * Applies draw-phase translation and fade to the compact editing toolbar in sync with the soft
 * keyboard inset without triggering per-frame recomposition.
 */
internal fun Modifier.compactEditorToolbarImeTransform(
    imeState: EditorImeToolbarState,
    imeInsets: WindowInsets,
    navBarInsets: WindowInsets,
    enabled: Boolean,
    barHeightPx: () -> Int,
): Modifier {
    if (!enabled) return this
    return this.graphicsLayer {
        val transform =
            computeCompactEditorToolbarImeTransform(
                imeBottomPx = imeInsets.getBottom(this),
                navBarBottomPx = navBarInsets.getBottom(this),
                barHeightPx = barHeightPx(),
                peakImeBottomPx = imeState.peakImeBottomPx,
            )
        translationY = transform.translationY
        alpha = transform.alpha
    }
}

/**
 * Clears editor focus when the user hides the soft keyboard on compact touch devices so the bottom
 * island swaps back from the editing toolbar to the navigator bar until the user taps the text
 * again.
 */
@Composable
internal fun EditorImeDismissFocusEffect(
    enabled: Boolean,
    isEditorFocused: Boolean,
    compactChromeState: CompactChromeState?,
    imeInsets: WindowInsets = WindowInsets.ime,
    imeToolbarState: EditorImeToolbarState? = null,
) {
    if (!enabled || !isEditorFocused || compactChromeState?.isEditorOverlayActive == true) return

    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current

    LaunchedEffect(density, focusManager, imeInsets, compactChromeState, imeToolbarState) {
        // Reset at the start of a focus session (not on exit) so peakImeBottomPx remains valid
        // while the toolbar's exit transition completes after focus clears.
        imeToolbarState?.reset()
        val tracker = ImeVisibilityDismissTracker()
        snapshotFlow { imeInsets.getBottom(density) }
            .distinctUntilChanged()
            .collect { imeBottomPx ->
                imeToolbarState?.onImeBottomChanged(imeBottomPx)
                if (tracker.onImeVisibilityChanged(imeBottomPx > 0)) {
                    focusManager.clearFocus()
                    compactChromeState?.showToolbars()
                }
            }
    }
}
