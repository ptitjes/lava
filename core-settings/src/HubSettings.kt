package io.github.ptitjes.lava.core.settings

import kotlinx.serialization.Serializable

/** Replicated user WebSocket Hub relay and TLS/CA pinning settings slice. */
@Serializable
public data class HubSettings(
    public val hubUrl: String? = null,
    public val pinnedCaCertificate: String? = null,
) {
    public val isConfigured: Boolean
        get() = !hubUrl.isNullOrBlank()

    public companion object {
        public val Key: SettingsKey<HubSettings> =
            SettingsKey(
                name = "hub",
                serializer = serializer(),
                defaultValue = HubSettings(),
                scopePolicy = SettingsScopePolicy.User,
            )
    }
}
