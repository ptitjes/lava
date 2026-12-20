package io.github.ptitjes.lava.ui.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.kit.LavaSelectableIconButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTooltip
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
internal fun SideRail(
    modifier: Modifier = Modifier,
    width: Dp = LavaTheme.spacing.activityBarWidthDesktop,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing

    Column(
        modifier =
            modifier
                .fillMaxHeight()
                .width(width)
                .background(colors.surfaceActivityBar)
                .padding(vertical = spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.lg),
            content = content,
        )
    }
}

@Composable
internal fun SideRailItem(
    selected: Boolean,
    onClick: () -> Unit,
    tooltip: String,
    modifier: Modifier = Modifier,
    icon: @Composable (tint: Color) -> Unit,
) {
    val colors = LavaTheme.colors

    LavaTooltip(tooltip = { LavaText(tooltip) }) {
        LavaSelectableIconButton(
            selected = selected,
            onClick = onClick,
            modifier =
                modifier.size(28.dp).semantics {
                    contentDescription = tooltip
                },
        ) {
            icon(if (selected) colors.textPrimary else colors.textSecondary)
        }
    }
}
