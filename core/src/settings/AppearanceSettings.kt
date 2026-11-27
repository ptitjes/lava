package io.github.ptitjes.lava.core.settings

import kotlinx.serialization.Serializable

/** Color theme preference for the application. */
@Serializable
public enum class ThemeMode {
    SYSTEM,
    DARK,
    LIGHT,
}

/** Replicated user appearance settings slice. */
@Serializable
public data class AppearanceSettings(
    public val themeMode: ThemeMode = ThemeMode.SYSTEM,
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
