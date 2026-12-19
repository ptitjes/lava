package io.github.ptitjes.lava.core.settings

import kotlinx.serialization.Serializable

/**
 * Non-null representation of a configured WebSocket Hub endpoint and optional pinned CA
 * certificate.
 */
@Serializable
public data class HubEndpoint(
    public val url: String,
    public val pinnedCaCertificate: String? = null,
) {
    init {
        require(url.isNotBlank()) { "Hub URL must not be blank" }
    }
}

/** Replicated user WebSocket Hub relay and TLS/CA pinning settings slice. */
@Serializable
public data class HubSettings(
    public val hubUrl: String? = null,
    public val pinnedCaCertificate: String? = null,
) {
    public val isConfigured: Boolean
        get() = !hubUrl.isNullOrBlank()

    public fun toEndpoint(): HubEndpoint? =
        hubUrl
            ?.takeIf { it.isNotBlank() }
            ?.let { url ->
                HubEndpoint(url = url, pinnedCaCertificate = pinnedCaCertificate)
            }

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
