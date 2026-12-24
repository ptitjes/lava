package io.github.ptitjes.lava.ui.editor

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.theme.LavaSpacing

private val CompactEditorTopIslandOffset: Dp = 72.dp

/**
 * Computes content padding for block-based editor [androidx.compose.foundation.lazy.LazyColumn]
 * viewports.
 *
 * On compact (phone) viewports where the floating island toolbars toggle on scroll, the bottom
 * margin is half of the safe screen zone height so the trailing blocks can scroll comfortably past
 * the bottom edge.
 */
@Composable
internal fun editorContentPadding(
    isCompact: Boolean,
    viewportHeight: Dp,
    spacing: LavaSpacing,
): PaddingValues =
    if (isCompact) {
        val statusBarTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val safeDrawingPadding = WindowInsets.safeDrawing.asPaddingValues()
        val compactHorizontalPadding = spacing.compactIslandHorizontalPadding + spacing.md
        val safeHeight =
            (viewportHeight -
                    safeDrawingPadding.calculateTopPadding() -
                    safeDrawingPadding.calculateBottomPadding())
                .coerceAtLeast(0.dp)
        PaddingValues(
            start = compactHorizontalPadding,
            end = compactHorizontalPadding,
            top = statusBarTopPadding + CompactEditorTopIslandOffset,
            bottom = safeHeight / 2f,
        )
    } else {
        PaddingValues(horizontal = spacing.xl, vertical = spacing.lg)
    }
