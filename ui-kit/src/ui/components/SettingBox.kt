package io.github.ptitjes.lava.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.theme.LavaTheme

/**
 * A responsive container for an individual setting row within a settings panel or section.
 *
 * Uses [FlowRow] so narrow controls sit inline to the right of the label/description, and wide/tall
 * controls wrap cleanly below.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
public fun SettingBox(
    labelKey: String,
    descriptionKey: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(spacing.xs, Alignment.CenterVertically),
    ) {
        Column(
            modifier = Modifier.weight(1f, fill = false).padding(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            LavaText(
                text = labelKey,
                style = typography.bodyMedium,
                color = colors.textPrimary,
            )
            if (descriptionKey != null) {
                LavaText(
                    text = descriptionKey,
                    style = typography.labelSmall,
                    color = colors.textSecondary,
                )
            }
        }

        content()
    }
}
