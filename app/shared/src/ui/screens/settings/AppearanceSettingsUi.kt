package io.github.ptitjes.lava.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import io.github.ptitjes.lava.ui.components.SectionCard
import io.github.ptitjes.lava.ui.components.SettingBox
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.theme.LavaTheme

@CircuitInject(AppearanceSettingsScreen::class, AppScope::class)
@Composable
public fun AppearanceSettingsUi(
    state: AppearanceSettingsScreen.State,
    modifier: Modifier = Modifier,
) {
    val spacing = LavaTheme.spacing

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        SectionCard(
            title = "Appearance",
            subtitle = "Customize the interface theme and styling",
        ) {
            SettingBox(
                labelKey = "Theme",
                descriptionKey = "Select Light, Dark, or sync with System preference",
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemeMode.entries.forEach { mode ->
                        ThemeOptionItem(
                            mode = mode,
                            isSelected = state.themeMode == mode,
                            onClick = {
                                state.eventSink(
                                    AppearanceSettingsScreen.Event.SelectThemeMode(mode),
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemeOptionItem(
    mode: ThemeMode,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val label =
        when (mode) {
            ThemeMode.SYSTEM -> "System"
            ThemeMode.DARK -> "Dark"
            ThemeMode.LIGHT -> "Light"
        }

    val shape = RoundedCornerShape(6.dp)
    val background = if (isSelected) colors.accentMuted else colors.surfaceElevated
    val borderColor = if (isSelected) colors.accentPrimary else colors.borderSubtle

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier =
            modifier
                .clip(shape)
                .background(background)
                .border(1.dp, borderColor, shape)
                .clickable(onClick = onClick)
                .padding(horizontal = spacing.md, vertical = spacing.xs)
                .semantics { contentDescription = "Theme: $label" },
    ) {
        LavaText(
            text = label,
            style =
                typography.bodySmall.copy(
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                ),
            color = if (isSelected) colors.accentPrimary else colors.textPrimary,
        )
    }
}
