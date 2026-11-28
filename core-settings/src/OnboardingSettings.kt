package io.github.ptitjes.lava.core.settings

import kotlinx.serialization.Serializable

/** Replicated user profile settings slice. */
@Serializable
public data class UserProfileSettings(
    public val displayName: String = "",
) {
    public companion object {
        public val Key: SettingsKey<UserProfileSettings> =
            SettingsKey(
                name = "userProfile",
                serializer = serializer(),
                defaultValue = UserProfileSettings(),
                scopePolicy = SettingsScopePolicy.User,
            )
    }
}

/** Replicated device profile settings slice. */
@Serializable
public data class DeviceProfileSettings(
    public val deviceName: String = "",
) {
    public companion object {
        public val Key: SettingsKey<DeviceProfileSettings> =
            SettingsKey(
                name = "deviceProfile",
                serializer = serializer(),
                defaultValue = DeviceProfileSettings(),
                scopePolicy = SettingsScopePolicy.Device,
            )
    }
}

/** Local-only security settings slice (never replicated). */
@Serializable
public data class SecuritySettings(
    public val biometricLockEnabled: Boolean = false,
) {
    public companion object {
        public val Key: SettingsKey<SecuritySettings> =
            SettingsKey(
                name = "security",
                serializer = serializer(),
                defaultValue = SecuritySettings(),
                scopePolicy = SettingsScopePolicy.LocalOnly,
            )
    }
}
