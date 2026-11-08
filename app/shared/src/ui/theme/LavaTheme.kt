package io.github.ptitjes.lava.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable

public object LavaTheme {
    public val colors: LavaColors
        @Composable @ReadOnlyComposable get() = LocalLavaColors.current

    public val typography: LavaTypography
        @Composable @ReadOnlyComposable get() = LocalLavaTypography.current

    public val spacing: LavaSpacing
        @Composable @ReadOnlyComposable get() = LocalLavaSpacing.current
}

@Composable
public fun LavaTheme(
    isDark: Boolean = isSystemInDarkTheme(),
    spacing: LavaSpacing = LavaSpacing(),
    typography: LavaTypography = defaultLavaTypography(),
    content: @Composable () -> Unit,
) {
    val colors = if (isDark) LavaColors.Dark else LavaColors.Light

    val materialColors: ColorScheme =
        if (isDark) {
            darkColorScheme(
                primary = colors.accentPrimary,
                onPrimary = colors.textOnAccent,
                surface = colors.surface,
                onSurface = colors.textPrimary,
                surfaceContainer = colors.surfaceContainer,
                outline = colors.borderDefault,
                error = colors.error,
            )
        } else {
            lightColorScheme(
                primary = colors.accentPrimary,
                onPrimary = colors.textOnAccent,
                surface = colors.surface,
                onSurface = colors.textPrimary,
                surfaceContainer = colors.surfaceContainer,
                outline = colors.borderDefault,
                error = colors.error,
            )
        }

    CompositionLocalProvider(
        LocalLavaColors provides colors,
        LocalLavaTypography provides typography,
        LocalLavaSpacing provides spacing,
    ) {
        MaterialTheme(
            colorScheme = materialColors,
            content = content,
        )
    }
}
