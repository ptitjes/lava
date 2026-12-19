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
import io.github.ptitjes.lava.ui.contracts.SettingsNode
import io.github.ptitjes.lava.ui.contracts.SettingsNodeId
import io.github.ptitjes.lava.ui.contracts.SettingsPanel
import io.github.ptitjes.lava.ui.contracts.SettingsPanelId

@CircuitSerializable(AppScope::class)
public data object HubSettingsScreen : Screen {
    public sealed interface Event : CircuitUiEvent {
        public data class UpdateHubUrl(val hubUrl: String?) : Event

        public data class UpdatePinnedCaCertificate(val certificate: String?) : Event

        public data object ClearHubSettings : Event
    }

    public data class State(
        val hubUrl: String?,
        val pinnedCaCertificate: String?,
        val isConfigured: Boolean,
        val supportsCustomCaPinning: Boolean = true,
        val eventSink: (Event) -> Unit,
    ) : CircuitUiState
}

@ContributesTo(AppScope::class)
@BindingContainer
public object HubSettingsGraphModule {
    @Provides
    @IntoSet
    public fun provideHubSettingsNode(): SettingsNode =
        SettingsNode(
            id = SettingsNodeId("network"),
            parentId = null,
            order = 20,
            titleKey = "Network & Hub",
        )

    @Provides
    @IntoSet
    public fun provideHubSettingsPanel(): SettingsPanel =
        SettingsPanel(
            id = SettingsPanelId("network.hub"),
            nodeId = SettingsNodeId("network"),
            order = 0,
            screen = HubSettingsScreen,
        )
}
