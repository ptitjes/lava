package io.github.ptitjes.lava.ui.settings

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import io.github.ptitjes.lava.core.foundation.ThemeMode
import io.github.ptitjes.lava.ui.contracts.SettingsNode
import io.github.ptitjes.lava.ui.contracts.SettingsNodeId
import io.github.ptitjes.lava.ui.contracts.SettingsPanel
import io.github.ptitjes.lava.ui.contracts.SettingsPanelId

@CircuitSerializable(AppScope::class)
public data object AppearanceSettingsScreen : Screen {
    public sealed interface Event : CircuitUiEvent {
        public data class SelectThemeMode(val themeMode: ThemeMode) : Event

        public data class SetCodeLigatures(val enabled: Boolean) : Event
    }

    public data class State(
        val themeMode: ThemeMode,
        val codeLigatures: Boolean = true,
        val eventSink: (Event) -> Unit,
    ) : CircuitUiState
}

@ContributesTo(AppScope::class)
@BindingContainer
public object AppearanceSettingsGraphModule {
    @Provides
    @IntoSet
    public fun provideAppearanceSettingsNode(): SettingsNode =
        SettingsNode(
            id = SettingsNodeId("appearance"),
            parentId = null,
            order = 10,
            titleKey = "Appearance",
        )

    @Provides
    @IntoSet
    public fun provideAppearanceSettingsPanel(): SettingsPanel =
        SettingsPanel(
            id = SettingsPanelId("appearance.theme"),
            nodeId = SettingsNodeId("appearance"),
            order = 0,
            screen = AppearanceSettingsScreen,
        )
}
