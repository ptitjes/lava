package io.github.ptitjes.lava.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
    icon: String? = null,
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
                Text(
                    text = icon,
                    style = typography.titleMedium,
                )
            }
            Text(
                text = title,
                style = typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
            )
            badge?.invoke()
        }

        FilledIconButton(
            onClick = onCloseClick,
            modifier = Modifier.size(32.dp),
            colors =
                IconButtonDefaults.filledIconButtonColors(
                    containerColor = colors.surfaceContainer,
                    contentColor = colors.textSecondary,
                ),
        ) {
            Text(
                text = "✕",
                style = typography.bodyMedium,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
