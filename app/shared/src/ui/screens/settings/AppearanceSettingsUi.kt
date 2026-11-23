package io.github.ptitjes.lava.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.core.settings.ThemeMode
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.theme.LavaTheme

@CircuitInject(AppearanceSettingsScreen::class, AppScope::class)
@Composable
public fun AppearanceSettingsUi(
    state: AppearanceSettingsScreen.State,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier = modifier.fillMaxSize().padding(spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        LavaText(
            text = "APPEARANCE",
            style = typography.labelSmall,
            color = colors.textMuted,
        )

        ThemeMode.entries.forEach { mode ->
            val isSelected = state.themeMode == mode
            val label =
                when (mode) {
                    ThemeMode.SYSTEM -> "System"
                    ThemeMode.DARK -> "Dark"
                    ThemeMode.LIGHT -> "Light"
                }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier =
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (isSelected) colors.accentMuted else colors.surfaceContainer)
                        .clickable {
                            state.eventSink(AppearanceSettingsScreen.Event.SelectThemeMode(mode))
                        }
                        .padding(horizontal = spacing.sm, vertical = spacing.xs)
                        .semantics { contentDescription = "Theme: $label" },
            ) {
                LavaText(
                    text = label,
                    style =
                        typography.bodySmall.copy(
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        ),
                    color = if (isSelected) colors.accentPrimary else colors.textPrimary,
                )
            }
        }
    }
}
