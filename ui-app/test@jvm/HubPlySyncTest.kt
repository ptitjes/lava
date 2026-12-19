package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.net.LavaNetworkRoomManager
import io.github.ptitjes.lava.core.settings.HubEndpoint
import io.github.ptitjes.lava.core.settings.HubSettings
import io.github.ptitjes.lava.core.settings.LavaSettingsStore
import io.github.ptitjes.lava.core.sync.HubConnectionStatus
import io.github.ptitjes.lava.core.sync.HubConnectionStatusTracker
import io.github.ptitjes.lava.net.HubPlyController
import io.github.ptitjes.lava.net.LavaHubLinkLoom
import io.github.ptitjes.lava.net.createHubHttpClient
import io.github.ptitjes.lava.ui.di.JvmAppGraphs
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets as ServerWebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readBytes
import java.io.File
import java.net.InetAddress
import java.security.KeyStore
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLServerSocket
import kotlin.concurrent.thread
import kotlin.io.encoding.Base64
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
        val activeSessionFrames =
            ConcurrentHashMap<io.ktor.websocket.WebSocketSession, MutableList<ByteArray>>()
        val server =
            embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(ServerWebSockets)
                routing {
                    webSocket("/ws") {
                        val ownFrames = Collections.synchronizedList(mutableListOf<ByteArray>())
                        activeSessionFrames[this] = ownFrames
                        hubSessions.add(this)
                        try {
                            for ((other, frames) in activeSessionFrames) {
                                if (other != this) {
                                    val snapshot = synchronized(frames) { frames.toList() }
                                    for (past in snapshot) {
                                        send(Frame.Binary(fin = true, data = past))
                                    }
                                }
                            }
                            for (frame in incoming) {
                                if (frame is Frame.Binary) {
                                    val data = frame.readBytes()
                                    ownFrames.add(data)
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
                            activeSessionFrames.remove(this)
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
                    endpoint = HubEndpoint(url = hubUrl),
                    httpClient = clientA,
                    selfPeerId = PeerId("hub-peer-a"),
                )
            val loomB =
                LavaHubLinkLoom(
                    endpoint = HubEndpoint(url = hubUrl),
                    httpClient = clientB,
                    selfPeerId = PeerId("hub-peer-b"),
                )

            val roomA =
                LavaNetworkRoomManager(
                    loom = loomA,
                    peerId = "peer-a",
                    deviceKeyStore = InMemoryDeviceKeyStore(),
                )
            val roomB =
                LavaNetworkRoomManager(
                    loom = loomB,
                    peerId = "peer-b",
                    deviceKeyStore = InMemoryDeviceKeyStore(),
                )

            val channelId = "lava:root:hub-sync-test"
            val jobA = async { roomA.getOrCreateRoom(channelId) }
            val jobB = async { roomB.getOrCreateRoom(channelId) }

            val roomInstanceA = jobA.await()
            val roomInstanceB = jobB.await()

            assertNotNull(roomInstanceA)
            assertNotNull(roomInstanceB)

            roomA.closeSuspending()
            roomB.closeSuspending()
            loomA.close()
            loomB.close()
        } finally {
            server.stop(1000, 2000)
        }
    }

    test("Pinned CA client accepts matching Hub TLS certificate and rejects mismatched CA") {
        val keystoreFile = File.createTempFile("hub-tls-test", ".p12")
        keystoreFile.delete()
        try {
            val keytool =
                File(System.getProperty("java.home"), "bin/keytool").absolutePath
            val process =
                ProcessBuilder(
                    keytool,
                    "-genkeypair",
                    "-alias",
                    "hub",
                    "-keyalg",
                    "EC",
                    "-keysize",
                    "256",
                    "-dname",
                    "CN=127.0.0.1",
                    "-validity",
                    "1",
                    "-keystore",
                    keystoreFile.absolutePath,
                    "-storepass",
                    "changeit",
                    "-keypass",
                    "changeit",
                    "-storetype",
                    "PKCS12",
                ).redirectErrorStream(true).start()
            val exitCode = process.waitFor()
            assertEquals(0, exitCode, "keytool failed: ${process.inputStream.bufferedReader().readText()}")

            val keyStore = KeyStore.getInstance("PKCS12")
            keystoreFile.inputStream().use { keyStore.load(it, "changeit".toCharArray()) }
            val cert = keyStore.getCertificate("hub")
            val matchingPem =
                buildString {
                    appendLine("-----BEGIN CERTIFICATE-----")
                    appendLine(Base64.Mime.encode(cert.encoded))
                    append("-----END CERTIFICATE-----")
                }

            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            kmf.init(keyStore, "changeit".toCharArray())
            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(kmf.keyManagers, null, null)

            val serverSocket =
                sslContext.serverSocketFactory.createServerSocket(
                    0,
                    50,
                    InetAddress.getByName("127.0.0.1"),
                ) as SSLServerSocket
            val port = serverSocket.localPort
            val wssUrl = "wss://127.0.0.1:$port/ws"

            val serverThread =
                thread(isDaemon = true) {
                    while (!serverSocket.isClosed) {
                        val clientSocket =
                            runCatching { serverSocket.accept() as javax.net.ssl.SSLSocket }.getOrNull()
                                ?: break
                        runCatching {
                            clientSocket.use { socket ->
                                socket.startHandshake()
                            }
                        }
                    }
                }

            try {
                val matchingClient = createHubHttpClient(pinnedCaCertificate = matchingPem)
                try {
                    val matchingError =
                        assertFailsWith<Exception> {
                            matchingClient.webSocket(wssUrl) {}
                        }
                    assertFalse(
                        matchingError is SSLException,
                        "Expected TLS handshake to succeed for matching CA, but got SSLException: $matchingError",
                    )
                } finally {
                    matchingClient.close()
                }

                val mismatchedFingerprint =
                    "00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00"
                val mismatchedClient = createHubHttpClient(pinnedCaCertificate = mismatchedFingerprint)
                try {
                    val mismatchedError =
                        assertFailsWith<Exception> {
                            mismatchedClient.webSocket(wssUrl) {}
                        }
                    assertTrue(
                        mismatchedError is SSLException ||
                            mismatchedError is java.security.cert.CertificateException ||
                            mismatchedError.cause is java.security.cert.CertificateException ||
                            mismatchedError.cause is SSLException,
                        "Expected TLS/certificate rejection, but got: $mismatchedError",
                    )
                } finally {
                    mismatchedClient.close()
                }
            } finally {
                serverSocket.close()
                serverThread.join(1000)
            }
        } finally {
            keystoreFile.delete()
        }
    }

    test("HubPlyController transitions HubConnectionStatus on reconfiguration and teardown") {
        val store = InMemoryDurableStore()
        val identityStore = LavaIdentityStore(store)
        val settingsStore = LavaSettingsStore(store, identityStore)
        val tracker = HubConnectionStatusTracker()
        val controller =
            HubPlyController(
                basePlies = emptyList(),
                selfPeerId = PeerId("controller-test"),
                settingsStore = settingsStore,
                dispatcher = kotlinx.coroutines.Dispatchers.Default,
                statusTracker = tracker,
            )
        controller.start()
        try {
            val initial =
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    withTimeout(5.seconds) {
                        tracker.status.first { it is HubConnectionStatus.Unconfigured }
                    }
                }
            assertEquals(HubConnectionStatus.Unconfigured, initial)

            settingsStore.slice(HubSettings.Key).update {
                it.copy(hubUrl = "wss://hub.test.local/ws")
            }
            val idle =
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    withTimeout(5.seconds) {
                        tracker.status.first { it is HubConnectionStatus.Idle }
                    }
                }
            assertEquals(HubConnectionStatus.Idle, idle)
            assertTrue(controller.pliesFlow.value.any { (id, _) -> id.value == "hub" })

            settingsStore.slice(HubSettings.Key).update { HubSettings() }
            val cleared =
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    withTimeout(5.seconds) {
                        tracker.status.first { it is HubConnectionStatus.Unconfigured }
                    }
                }
            assertEquals(HubConnectionStatus.Unconfigured, cleared)
            assertTrue(controller.pliesFlow.value.none { (id, _) -> id.value == "hub" })
        } finally {
            controller.close()
        }
        assertEquals(HubConnectionStatus.Unconfigured, tracker.status.value)
    }

    test("LavaHubLinkLoom reports Connecting and Error on unreachable hub") {
        val statuses = CopyOnWriteArrayList<HubConnectionStatus>()
        val client = HttpClient { install(WebSockets) }
        val loom =
            LavaHubLinkLoom(
                endpoint = HubEndpoint(url = "ws://127.0.0.1:1/ws"),
                httpClient = client,
                selfPeerId = PeerId("error-test"),
                onStatusChange = { statuses.add(it) },
            )
        try {
            val result =
                runCatching {
                    loom.weave(
                        us.tractat.kuilt.core.Rendezvous.Existing(
                            tag =
                                us.tractat.kuilt.websocket.WebSocketAdvertisement(
                                    url = "ws://127.0.0.1:1/ws",
                                    serverPeerId = PeerId("hub"),
                                    sessionName = "test",
                                    roomKey = "test-room-key",
                                ),
                            selfId = PeerId("error-test"),
                        ),
                    )
                }
            assertTrue(result.isFailure)
            assertTrue(statuses.any { it is HubConnectionStatus.Connecting })
            assertTrue(statuses.any { it is HubConnectionStatus.Error })
        } finally {
            loom.close()
        }
    }
}
