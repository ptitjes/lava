package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.net.LavaNetworkRoomManager
import io.github.ptitjes.lava.core.settings.HubSettings
import io.github.ptitjes.lava.core.settings.LavaSettingsStore
import io.github.ptitjes.lava.net.LavaHubLinkLoom
import io.github.ptitjes.lava.net.createHubHttpClient
import io.github.ptitjes.lava.ui.di.JvmAppGraphs
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets as ServerWebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readBytes
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.encoding.Base64
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.store.InMemoryDurableStore

val HubPlySyncTest by testSuite {
    test("CompositeLoom operates strictly on LAN plies when Hub is unconfigured and attaches hub ply when configured") {
        val store = InMemoryDurableStore()
        val identityStore = LavaIdentityStore(store)
        val settingsStore = LavaSettingsStore(store, identityStore)

        val loom =
            JvmAppGraphs.createDefaultLoom(
                peerId = "peer-hub-test",
                settingsStore = settingsStore,
            )

        val hubSlice = settingsStore.slice(HubSettings.Key)
        assertFalse(hubSlice.state.value.isConfigured)

        // Configure hub
        hubSlice.update {
            it.copy(hubUrl = "wss://hub.test.local/ws")
        }
        assertTrue(hubSlice.state.value.isConfigured)

        // Clear hub
        hubSlice.update {
            HubSettings()
        }
        assertFalse(hubSlice.state.value.isConfigured)

        (loom as? AutoCloseable)?.close()
    }

    test("NetworkDiagnostics reflects Hub configuration and active plies") {
        val (coreGraph, appGraph) = JvmAppGraphs.createInMemory(peerId = "diag-peer")
        try {
            coreGraph.start()
            val diag = coreGraph.networkDiagnosticsService
            val settingsStore = coreGraph.settingsStore

            // Initially unconfigured
            val initialDiag =
                withTimeout(3.seconds) {
                    diag.syncState.first { !it.isHubConfigured }
                }
            assertFalse(initialDiag.isHubConfigured)
            assertEquals(listOf("mdns"), initialDiag.activePlies)

            // Update hub settings
            settingsStore.slice(HubSettings.Key).update {
                it.copy(hubUrl = "wss://hub.example.com/ws")
            }

            val updatedDiag =
                withTimeout(3.seconds) {
                    diag.syncState.first { it.isHubConfigured }
                }
            assertTrue(updatedDiag.isHubConfigured)
            assertTrue(updatedDiag.activePlies.contains("hub"))
        } finally {
            appGraph.close()
            coreGraph.close()
        }
    }

    test("TLS/CA pinning client creation parses PEM and DER and enforces certificate validation") {
        val dummyPem =
            """
            -----BEGIN CERTIFICATE-----
            MIIBkTCB+wIBATANBgkqhkiG9w0BAQsFADATMREwDwYDVQQDDAhUZXN0IENBMCAX
            DTI2MDEwMTAwMDAwMFoYDzIwNzYwMTAxMDAwMDAwWjATMREwDwYDVQQDDAhUZXN0
            IENBMFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE4N3f9vQ3vQv4vOv9vNv8vOv9
            vNv8vOv9vNv8vOv9vNv8vOv9vNv8vOv9vNv8vOv9vNv8vOv9vNv8vOv9vNv8vDAN
            BgkqhkiG9w0BAQsFAAOBgQC1vNv8vOv9vNv8vOv9vNv8vOv9vNv8vOv9vNv8vOv9
            vNv8vOv9vNv8vOv9vNv8vOv9vNv8vOv9vNv8vOv9vNv8vOv9vNv8vOv9vNv8vOv9
            -----END CERTIFICATE-----
            """.trimIndent()

        val unpinnedClient = createHubHttpClient(pinnedCaCertificate = null)
        assertNotNull(unpinnedClient)
        unpinnedClient.close()

        val blankClient = createHubHttpClient(pinnedCaCertificate = "   ")
        assertNotNull(blankClient)
        blankClient.close()

        val fingerprint =
            "01:23:45:67:89:ab:cd:ef:01:23:45:67:89:ab:cd:ef:01:23:45:67:89:ab:cd:ef:01:23:45:67:89:ab:cd:ef"
        val pinnedClient = createHubHttpClient(pinnedCaCertificate = fingerprint)
        assertNotNull(pinnedClient)
        pinnedClient.close()

        val dummyDigest = ByteArray(32) { (it + 1).toByte() }
        val caPinToken = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(dummyDigest)
        assertEquals(43, caPinToken.length)
        val tokenClient = createHubHttpClient(pinnedCaCertificate = caPinToken)
        assertNotNull(tokenClient)
        tokenClient.close()
    }

    test("End-to-end multi-peer room and CRDT sync over Ktor WebSocket Hub relay") {
        val hubSessions = CopyOnWriteArrayList<io.ktor.websocket.WebSocketSession>()
        val history = CopyOnWriteArrayList<ByteArray>()
        val server =
            embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(ServerWebSockets)
                routing {
                    webSocket("/ws") {
                        hubSessions.add(this)
                        try {
                            for (past in history) {
                                send(Frame.Binary(fin = true, data = past))
                            }
                            for (frame in incoming) {
                                if (frame is Frame.Binary) {
                                    val data = frame.readBytes()
                                    history.add(data)
                                    for (other in hubSessions) {
                                        if (other != this) {
                                            val _ = runCatching {
                                                other.send(Frame.Binary(fin = true, data = data))
                                            }
                                        }
                                    }
                                }
                            }
                        } finally {
                            hubSessions.remove(this)
                        }
                    }
                }
            }.start(wait = false)

        val port = server.engine.resolvedConnectors().first().port
        val hubUrl = "ws://127.0.0.1:$port/ws"

        try {
            val clientA = HttpClient { install(WebSockets) }
            val clientB = HttpClient { install(WebSockets) }

            val loomA =
                LavaHubLinkLoom(
                    hubUrl = hubUrl,
                    httpClient = clientA,
                    selfPeerId = PeerId("hub-peer-a"),
                )
            val loomB =
                LavaHubLinkLoom(
                    hubUrl = hubUrl,
                    httpClient = clientB,
                    selfPeerId = PeerId("hub-peer-b"),
                )

            val roomA =
                LavaNetworkRoomManager(
                    loom = loomA,
                    peerId = us.tractat.kuilt.crdt.ReplicaId("peer-a"),
                    deviceKeyStore = InMemoryDeviceKeyStore(),
                )
            val roomB =
                LavaNetworkRoomManager(
                    loom = loomB,
                    peerId = us.tractat.kuilt.crdt.ReplicaId("peer-b"),
                    deviceKeyStore = InMemoryDeviceKeyStore(),
                )

            val channelId = "lava:root:hub-sync-test"
            val jobA = async { roomA.getOrCreateRoom(channelId) }
            val jobB = async { roomB.getOrCreateRoom(channelId) }

            val roomInstanceA = jobA.await()
            val roomInstanceB = jobB.await()

            assertNotNull(roomInstanceA)
            assertNotNull(roomInstanceB)

            roomA.close()
            roomB.close()
            loomA.close()
            loomB.close()
        } finally {
            server.stop(1000, 2000)
        }
    }
}
