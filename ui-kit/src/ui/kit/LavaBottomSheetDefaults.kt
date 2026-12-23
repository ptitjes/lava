package io.github.ptitjes.lava.ui.kit

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.theme.LavaTheme

/** Shared visual tokens for modal bottom sheets modeled after the document context menu. */
public object LavaBottomSheetDefaults {
    public val MaxWidth: Dp = 520.dp
    public val CardCornerRadius: Dp = 16.dp
    public val RowMinHeight: Dp = 50.dp
    public val IconSize: Dp = 20.dp
    public val DragHandleWidth: Dp = 36.dp
    public val DragHandleHeight: Dp = 4.dp
    public val DividerThickness: Dp = 0.5.dp

    public val containerColor: Color
        @Composable
        get() =
            if (LavaTheme.colors.isDark) LavaTheme.colors.surface
            else LavaTheme.colors.surfaceContainer

    public val cardColor: Color
        @Composable
        get() =
            if (LavaTheme.colors.isDark) LavaTheme.colors.surfaceElevated
            else LavaTheme.colors.surface

    public val dividerColor: Color
        @Composable
        get() =
            if (LavaTheme.colors.isDark) LavaTheme.colors.borderDefault.copy(alpha = 0.45f)
            else LavaTheme.colors.borderSubtle
}
