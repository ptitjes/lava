package io.github.ptitjes.lava.net

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets

public actual fun createHubHttpClient(pinnedCaCertificate: String?): HttpClient {
    return HttpClient {
        install(WebSockets)
    }
}
