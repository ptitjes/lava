package io.github.ptitjes.lava.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.kit.LavaIconButton
import io.github.ptitjes.lava.ui.kit.LavaText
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
                LavaText(
                    text = icon,
                    style = typography.titleMedium,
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
            LavaText(
                text = "✕",
                style = typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                color = colors.textSecondary,
            )
        }
    }
}
