package io.github.ptitjes.lava.ui.kit

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider

@Composable
internal actual fun DisableDialogNavigationBarContrast() {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                if (window.isNavigationBarContrastEnforced) {
                    window.isNavigationBarContrastEnforced = false
                }
            }
        }
    }
}
