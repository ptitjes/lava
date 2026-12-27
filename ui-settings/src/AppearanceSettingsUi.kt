package io.github.ptitjes.lava.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.core.foundation.ThemeMode
import io.github.ptitjes.lava.ui.components.SectionCard
import io.github.ptitjes.lava.ui.components.SettingBox
import io.github.ptitjes.lava.ui.kit.LavaSegment
import io.github.ptitjes.lava.ui.kit.LavaSegmentedControl
import io.github.ptitjes.lava.ui.kit.LavaSwitch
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
                LavaSegmentedControl(
                    segments =
                        ThemeMode.entries.map { mode ->
                            val label =
                                when (mode) {
                                    ThemeMode.SYSTEM -> "System"
                                    ThemeMode.DARK -> "Dark"
                                    ThemeMode.LIGHT -> "Light"
                                }
                            LavaSegment(
                                value = mode,
                                label = label,
                            )
                        },
                    selected = state.themeMode,
                    onSelect = { mode ->
                        state.eventSink(
                            AppearanceSettingsScreen.Event.SelectThemeMode(mode),
                        )
                    },
                )
            }
            SettingBox(
                labelKey = "Code ligatures",
                descriptionKey = "Enable programming ligatures in code blocks and inline code",
            ) {
                LavaSwitch(
                    checked = state.codeLigatures,
                    onCheckedChange = { enabled ->
                        state.eventSink(
                            AppearanceSettingsScreen.Event.SetCodeLigatures(enabled),
                        )
                    },
                )
            }
        }
    }
}
