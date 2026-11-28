package io.github.ptitjes.lava.ui.theme

import androidx.compose.runtime.Composable

@Composable
internal actual fun PlatformTheme(
    isDark: Boolean,
    colors: LavaColors,
    content: @Composable () -> Unit,
) {
    MaterialPlatformTheme(
        isDark = isDark,
        colors = colors,
        content = content,
    )
}
