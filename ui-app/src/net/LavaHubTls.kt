package io.github.ptitjes.lava.net

import io.ktor.client.HttpClient

public expect fun createHubHttpClient(pinnedCaCertificate: String?): HttpClient
