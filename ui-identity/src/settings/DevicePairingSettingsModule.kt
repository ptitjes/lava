package io.github.ptitjes.lava.ui.identity.settings

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import io.github.ptitjes.lava.ui.contracts.DevicePairingScreen
import io.github.ptitjes.lava.ui.contracts.SettingsNode
import io.github.ptitjes.lava.ui.contracts.SettingsNodeId
import io.github.ptitjes.lava.ui.contracts.SettingsPanel
import io.github.ptitjes.lava.ui.contracts.SettingsPanelId

@ContributesTo(AppScope::class)
@BindingContainer
public object DevicePairingSettingsModule {

    @Provides
    @IntoSet
    public fun provideDevicePairingSettingsNode(): SettingsNode =
        SettingsNode(
            id = SettingsNodeId("devices"),
            parentId = null,
            order = 30,
            titleKey = "Devices",
        )

    @Provides
    @IntoSet
    public fun provideDevicePairingSettingsPanel(): SettingsPanel =
        SettingsPanel(
            id = SettingsPanelId("devices.pairing"),
            nodeId = SettingsNodeId("devices"),
            order = 10,
            screen =
                DevicePairingScreen(
                    initialMode = DevicePairingScreen.Mode.DEVICE_MANAGEMENT,
                    scrollable = false,
                ),
        )

    @Provides
    @IntoSet
    public fun providePersonaBackupSettingsPanel(): SettingsPanel =
        SettingsPanel(
            id = SettingsPanelId("devices.backup"),
            nodeId = SettingsNodeId("devices"),
            order = 20,
            screen = PersonaBackupSettingsScreen,
        )
}
