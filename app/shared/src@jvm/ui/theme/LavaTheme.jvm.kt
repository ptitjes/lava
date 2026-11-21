package io.github.ptitjes.lava.ui.theme

import androidx.compose.runtime.Composable
import org.jetbrains.jewel.intui.standalone.theme.IntUiTheme

@Composable
internal actual fun PlatformTheme(
    isDark: Boolean,
    colors: LavaColors,
    content: @Composable () -> Unit,
) {
    IntUiTheme(isDark = isDark) {
        content()
    }
}
