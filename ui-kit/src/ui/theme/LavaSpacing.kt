package io.github.ptitjes.lava.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Immutable
public data class LavaSpacing(
    val none: Dp = 0.dp,
    val xxs: Dp = 2.dp,
    val xs: Dp = 4.dp,
    val sm: Dp = 6.dp,
    val md: Dp = 8.dp,
    val lg: Dp = 12.dp,
    val xl: Dp = 16.dp,
    val xxl: Dp = 24.dp,
    val xxxl: Dp = 32.dp,

    // Layout dimension tokens
    val titleBarHeightDesktop: Dp = 46.dp,
    val titleBarHeightTouch: Dp = 44.dp,
    val editorTabBarHeightDesktop: Dp = 36.dp,
    val editorTabBarHeightTouch: Dp = 40.dp,
    val activityBarWidthDesktop: Dp = 42.dp,
    val activityBarWidthTouch: Dp = 56.dp,
    val statusBarHeightDesktop: Dp = 24.dp,
    val statusBarHeightTouch: Dp = 32.dp,
    val minSidebarWidth: Dp = 160.dp,
    val maxSidebarWidth: Dp = 600.dp,
    val defaultSidebarWidth: Dp = 260.dp,
    val minInspectorWidth: Dp = 180.dp,
    val maxInspectorWidth: Dp = 600.dp,
    val defaultInspectorWidth: Dp = 280.dp,
    val splitterHandleHitWidth: Dp = 8.dp,
    val splitterHandleVisualWidth: Dp = 1.dp,
    val minTouchTarget: Dp = 44.dp,
    val islandCornerRadius: Dp = 10.dp,
    val smallCornerRadius: Dp = 6.dp,
    val islandGap: Dp = 6.dp,
    val islandBodyTopPadding: Dp = 2.dp,
    val islandBodyBottomPadding: Dp = 5.dp,
    val railButtonSize: Dp = 32.dp,
    val compactIslandHorizontalPadding: Dp = lg,
)

internal val LocalLavaSpacing = staticCompositionLocalOf { LavaSpacing() }
