package io.github.ptitjes.lava.net

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import java.io.ByteArrayInputStream
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.X509TrustManager
import kotlin.time.Clock
import us.tractat.kuilt.websocket.tls.CaPin
import us.tractat.kuilt.websocket.tls.caPinningTrustManager
import us.tractat.kuilt.websocket.tls.fingerprintPinningTrustManager

public actual fun createHubHttpClient(pinnedCaCertificate: String?): HttpClient {
    if (pinnedCaCertificate.isNullOrBlank()) {
        return HttpClient(CIO) {
            install(WebSockets)
        }
    }

    val trimmed = pinnedCaCertificate.trim()
    val normalizedHex = trimmed.filterNot { it == ':' || it.isWhitespace() }

    val trustManager: X509TrustManager =
        if (trimmed.contains("-----BEGIN CERTIFICATE-----") || trimmed.contains("-----BEGIN")) {
            val certFactory = CertificateFactory.getInstance("X.509")
            val cert =
                certFactory.generateCertificate(ByteArrayInputStream(trimmed.toByteArray()))
                    as X509Certificate
            val pin = CaPin.of(cert.publicKey)
            caPinningTrustManager(pin, Clock.System)
        } else if (
            normalizedHex.length == 64 && normalizedHex.all { it in "0123456789abcdefABCDEF" }
        ) {
            fingerprintPinningTrustManager(trimmed)
        } else if (trimmed.length == 43) {
            val pin = CaPin.parse(trimmed)
            caPinningTrustManager(pin, Clock.System)
        } else {
            val pin = runCatching { CaPin.parse(trimmed) }.getOrNull()
            if (pin != null) {
                caPinningTrustManager(pin, Clock.System)
            } else {
                val derBytes = runCatching {
                    kotlin.io.encoding.Base64.Default.decode(
                        trimmed.filterNot(Char::isWhitespace),
                    )
                }
                    .getOrNull()
                if (derBytes != null) {
                    val certFactory = CertificateFactory.getInstance("X.509")
                    val cert =
                        certFactory.generateCertificate(ByteArrayInputStream(derBytes))
                            as X509Certificate
                    val derPin = CaPin.of(cert.publicKey)
                    caPinningTrustManager(derPin, Clock.System)
                } else {
                    fingerprintPinningTrustManager(trimmed)
                }
            }
        }

    return HttpClient(CIO) {
        engine {
            https {
                this.trustManager = trustManager
            }
        }
        install(WebSockets)
    }
}
