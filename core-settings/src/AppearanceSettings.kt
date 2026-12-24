package io.github.ptitjes.lava.core.settings

import io.github.ptitjes.lava.core.foundation.ThemeMode
import kotlinx.serialization.Serializable

public typealias ThemeMode = io.github.ptitjes.lava.core.foundation.ThemeMode

/** Replicated user appearance settings slice. */
@Serializable
public data class AppearanceSettings(
    public val themeMode: ThemeMode = ThemeMode.SYSTEM,
    public val codeLigatures: Boolean = true,
) {
    public companion object {
        public val Key: SettingsKey<AppearanceSettings> =
            SettingsKey(
                name = "appearance",
                serializer = serializer(),
                defaultValue = AppearanceSettings(),
                scopePolicy = SettingsScopePolicy.User,
            )
    }
}
