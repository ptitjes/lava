package io.github.ptitjes.lava.ui.editor

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.ime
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
 * margin is half of the safe visible viewport height so the trailing blocks can scroll comfortably
 * past the bottom edge. [imeInsets] is excluded from [safeDrawingInsets] because the enclosing
 * editor viewport already applies `imePadding()`, shrinking [viewportHeight] by the keyboard
 * height.
 */
@Composable
internal fun editorContentPadding(
    isCompact: Boolean,
    viewportHeight: Dp,
    spacing: LavaSpacing,
    statusBarInsets: WindowInsets = WindowInsets.statusBars,
    safeDrawingInsets: WindowInsets = WindowInsets.safeDrawing,
    imeInsets: WindowInsets = WindowInsets.ime,
): PaddingValues =
    if (isCompact) {
        val statusBarTopPadding = statusBarInsets.asPaddingValues().calculateTopPadding()
        val safeDrawingPadding = safeDrawingInsets.exclude(imeInsets).asPaddingValues()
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
