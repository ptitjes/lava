package io.github.ptitjes.lava.ui.theme

import androidx.compose.foundation.shape.CornerSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import org.jetbrains.jewel.foundation.BorderColors
import org.jetbrains.jewel.foundation.GlobalColors
import org.jetbrains.jewel.foundation.OutlineColors
import org.jetbrains.jewel.foundation.TextColors
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.foundation.theme.ThemeDefinition
import org.jetbrains.jewel.intui.standalone.styling.dark
import org.jetbrains.jewel.intui.standalone.styling.defaults
import org.jetbrains.jewel.intui.standalone.styling.light
import org.jetbrains.jewel.intui.standalone.theme.IntUiTheme
import org.jetbrains.jewel.intui.standalone.theme.dark
import org.jetbrains.jewel.intui.standalone.theme.darkThemeDefinition
import org.jetbrains.jewel.intui.standalone.theme.light
import org.jetbrains.jewel.intui.standalone.theme.lightThemeDefinition
import org.jetbrains.jewel.ui.ComponentStyling
import org.jetbrains.jewel.ui.component.styling.IconButtonMetrics
import org.jetbrains.jewel.ui.component.styling.IconButtonStyle
import org.jetbrains.jewel.ui.component.styling.ScrollbarMetrics
import org.jetbrains.jewel.ui.component.styling.ScrollbarStyle

@Composable
internal actual fun PlatformTheme(
    isDark: Boolean,
    colors: LavaColors,
    content: @Composable () -> Unit,
) {
    val typography = LavaTheme.typography
    val defaultTextStyle = typography.bodyMedium
    val consoleTextStyle = typography.codeMono

    val themeDefinition: ThemeDefinition =
        remember(isDark, colors, defaultTextStyle, consoleTextStyle) {
            buildLavaThemeDefinition(
                isDark = isDark,
                colors = colors,
                defaultTextStyle = defaultTextStyle,
                consoleTextStyle = consoleTextStyle,
            )
        }

    val styling =
        remember(isDark) {
            val scrollbarStyle = buildLavaScrollbarStyle(isDark = isDark)
            if (isDark) {
                ComponentStyling.dark(
                    iconButtonStyle =
                        IconButtonStyle.dark(
                            metrics =
                                IconButtonMetrics.defaults(
                                    cornerSize = CornerSize(6.dp),
                                ),
                        ),
                    scrollbarStyle = scrollbarStyle,
                )
            } else {
                ComponentStyling.light(
                    iconButtonStyle =
                        IconButtonStyle.light(
                            metrics =
                                IconButtonMetrics.defaults(
                                    cornerSize = CornerSize(6.dp),
                                ),
                        ),
                    scrollbarStyle = scrollbarStyle,
                )
            }
        }

    IntUiTheme(
        theme = themeDefinition,
        styling = styling,
        content = content,
    )
}

private fun buildLavaThemeDefinition(
    isDark: Boolean,
    colors: LavaColors,
    defaultTextStyle: TextStyle,
    consoleTextStyle: TextStyle,
): ThemeDefinition {
    val base =
        if (isDark) {
            JewelTheme.darkThemeDefinition(
                defaultTextStyle = defaultTextStyle,
                editorTextStyle = consoleTextStyle,
                consoleTextStyle = consoleTextStyle,
            )
        } else {
            JewelTheme.lightThemeDefinition(
                defaultTextStyle = defaultTextStyle,
                editorTextStyle = consoleTextStyle,
                consoleTextStyle = consoleTextStyle,
            )
        }
    return ThemeDefinition(
        name = if (isDark) "Lava Islands Dark" else "Lava Islands Light",
        isDark = isDark,
        globalColors =
            GlobalColors(
                borders =
                    BorderColors(
                        normal = colors.borderDefault,
                        focused = colors.borderFocus,
                        disabled = colors.borderSubtle,
                    ),
                outlines =
                    OutlineColors(
                        focused = colors.borderFocus,
                        focusedError = colors.error,
                        error = colors.error,
                        focusedWarning = colors.warning,
                        warning = colors.warning,
                    ),
                text =
                    TextColors(
                        normal = colors.textPrimary,
                        selected = colors.textPrimary,
                        disabled = colors.textMuted,
                        disabledSelected = colors.textMuted,
                        info = colors.textSecondary,
                        error = colors.error,
                        warning = colors.warning,
                    ),
                panelBackground = colors.surface,
                toolwindowBackground = colors.surfaceSidebar,
            ),
        globalMetrics = base.globalMetrics,
        defaultTextStyle = defaultTextStyle,
        editorTextStyle = consoleTextStyle,
        consoleTextStyle = consoleTextStyle,
        contentColor = colors.textPrimary,
        colorPalette = base.colorPalette,
        iconData = base.iconData,
        disabledAppearanceValues = base.disabledAppearanceValues,
        isIslands = true,
    )
}

private fun buildLavaScrollbarStyle(isDark: Boolean): ScrollbarStyle {
    val base = if (isDark) ScrollbarStyle.dark() else ScrollbarStyle.light()
    return ScrollbarStyle(
        colors = base.colors,
        metrics =
            ScrollbarMetrics(
                thumbCornerSize = CornerSize(100),
                minThumbLength = base.metrics.minThumbLength,
            ),
        trackClickBehavior = base.trackClickBehavior,
        scrollbarVisibility = base.scrollbarVisibility,
    )
}
