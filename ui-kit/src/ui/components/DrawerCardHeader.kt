package io.github.ptitjes.lava.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.kit.LavaIcon
import io.github.ptitjes.lava.ui.kit.LavaIconButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.workbench.LavaIcons
import io.github.ptitjes.lava.ui.theme.LavaTheme

/**
 * A header bar for drawer cards displaying an optional icon, title, optional badge, and a close
 * button.
 */
@Composable
public fun DrawerCardHeader(
    title: String,
    onCloseClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    badge: (@Composable () -> Unit)? = null,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            if (icon != null) {
                LavaIcon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colors.textPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
            LavaText(
                text = title,
                style = typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )
            badge?.invoke()
        }

        LavaIconButton(
            onClick = onCloseClick,
            modifier = Modifier.size(32.dp),
        ) {
            LavaIcon(
                imageVector = LavaIcons.close,
                contentDescription = "Close",
                tint = colors.textSecondary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
