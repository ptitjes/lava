package io.github.ptitjes.lava.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import io.github.ptitjes.lava.core.foundation.ThemeMode
import io.github.ptitjes.lava.ui.kit.LavaUiCapabilities
import io.github.ptitjes.lava.ui.kit.LocalLavaUiCapabilities

public typealias ThemeMode = io.github.ptitjes.lava.core.foundation.ThemeMode

public object LavaTheme {
    public val colors: LavaColors
        @Composable @ReadOnlyComposable get() = LocalLavaColors.current

    public val typography: LavaTypography
        @Composable @ReadOnlyComposable get() = LocalLavaTypography.current

    public val spacing: LavaSpacing
        @Composable @ReadOnlyComposable get() = LocalLavaSpacing.current

    public val capabilities: LavaUiCapabilities
        @Composable @ReadOnlyComposable get() = LocalLavaUiCapabilities.current
}

@Composable
public fun LavaTheme(
    themeMode: ThemeMode,
    spacing: LavaSpacing = LavaSpacing(),
    codeLigatures: Boolean = true,
    typography: LavaTypography = defaultLavaTypography(codeLigatures = codeLigatures),
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val isDark =
        when (themeMode) {
            ThemeMode.SYSTEM -> systemDark
            ThemeMode.DARK -> true
            ThemeMode.LIGHT -> false
        }
    LavaTheme(
        isDark = isDark,
        spacing = spacing,
        codeLigatures = codeLigatures,
        typography = typography,
        content = content,
    )
}

@Composable
public fun LavaTheme(
    isDark: Boolean = isSystemInDarkTheme(),
    spacing: LavaSpacing = LavaSpacing(),
    codeLigatures: Boolean = true,
    typography: LavaTypography = defaultLavaTypography(codeLigatures = codeLigatures),
    content: @Composable () -> Unit,
) {
    val colors = if (isDark) LavaColors.Dark else LavaColors.Light

    CompositionLocalProvider(
        LocalLavaColors provides colors,
        LocalLavaTypography provides typography,
        LocalLavaSpacing provides spacing,
    ) {
        PlatformTheme(
            isDark = isDark,
            colors = colors,
            content = content,
        )
    }
}

@Composable
internal expect fun PlatformTheme(
    isDark: Boolean,
    colors: LavaColors,
    content: @Composable () -> Unit,
)

@Composable
internal fun MaterialPlatformTheme(
    isDark: Boolean,
    colors: LavaColors,
    content: @Composable () -> Unit,
) {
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

    MaterialTheme(
        colorScheme = materialColors,
        content = content,
    )
}
