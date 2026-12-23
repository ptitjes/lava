package io.github.ptitjes.lava.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.kit.LavaIcon
import io.github.ptitjes.lava.ui.kit.LavaProgressIndicator
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.workbench.LavaIcons
import io.github.ptitjes.lava.ui.theme.LavaTheme

/**
 * An action status or feedback banner displaying status text with an optional loading indicator or
 * icon.
 */
@Composable
public fun StatusBanner(
    status: String,
    modifier: Modifier = Modifier,
    isBusy: Boolean = false,
    icon: ImageVector = LavaIcons.shieldCheck,
    cornerRadius: Dp = 8.dp,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(cornerRadius))
                .background(colors.accentPrimary.copy(alpha = 0.12f))
                .border(
                    1.dp,
                    colors.accentPrimary.copy(alpha = 0.3f),
                    RoundedCornerShape(cornerRadius),
                )
                .padding(spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        if (isBusy) {
            LavaProgressIndicator(
                modifier = Modifier.size(16.dp),
            )
        } else {
            LavaIcon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.accentPrimary,
                modifier = Modifier.size(16.dp),
            )
        }
        LavaText(
            text = status,
            style = typography.bodySmall,
            color = colors.textPrimary,
        )
    }
}
