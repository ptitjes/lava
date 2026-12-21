package io.github.ptitjes.lava.ui.editor

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import io.github.ptitjes.lava.ui.kit.CompactChromeState
import kotlinx.coroutines.flow.distinctUntilChanged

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
) {
    if (!enabled || !isEditorFocused || compactChromeState?.isEditorOverlayActive == true) return

    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current

    LaunchedEffect(density, focusManager, imeInsets, compactChromeState) {
        val tracker = ImeVisibilityDismissTracker()
        snapshotFlow { imeInsets.getBottom(density) > 0 }
            .distinctUntilChanged()
            .collect { isImeVisible ->
                if (tracker.onImeVisibilityChanged(isImeVisible)) {
                    focusManager.clearFocus()
                    compactChromeState?.showToolbars()
                }
            }
    }
}
