package io.github.ptitjes.lava.ui.workbench.diagnostics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import io.github.ptitjes.lava.ui.components.StatusBadge
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.theme.LavaTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ActivePliesRow(
    activePlies: List<String>,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        itemVerticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        LavaText(
            text = "Active Plies:",
            style = typography.labelSmall,
            color = colors.textMuted,
        )
        activePlies.forEach { ply ->
            val isHub = ply == "hub"
            StatusBadge(
                text = ply,
                textColor = if (isHub) colors.accentPrimary else colors.textSecondary,
                backgroundColor = if (isHub) colors.accentSelected else colors.surfaceElevated,
                style = typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                cornerRadius = spacing.xs,
                horizontalPadding = spacing.sm,
                verticalPadding = spacing.xxs,
            )
        }
    }
}
