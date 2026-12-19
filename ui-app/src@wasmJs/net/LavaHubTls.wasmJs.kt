package io.github.ptitjes.lava.net

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets

public actual fun createHubHttpClient(pinnedCaCertificate: String?): HttpClient {
    require(pinnedCaCertificate.isNullOrBlank()) {
        "Custom CA certificate pinning is not supported on WasmJS browser WebSockets; refusing unpinned Hub connection."
    }
    return HttpClient {
        install(WebSockets)
    }
}
