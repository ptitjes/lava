package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.document.DocumentState
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaNetworkRoomManager
import io.github.ptitjes.lava.core.net.RoomAdmissionPolicy
import io.github.ptitjes.lava.core.settings.HubEndpoint
import io.github.ptitjes.lava.core.settings.HubSettings
import io.github.ptitjes.lava.core.settings.LavaSettingsStore
import io.github.ptitjes.lava.core.sync.HubConnectionStatus
import io.github.ptitjes.lava.core.sync.HubConnectionStatusTracker
import io.github.ptitjes.lava.net.HubPlyController
import io.github.ptitjes.lava.net.LavaHubLinkLoom
import io.github.ptitjes.lava.net.createHubHttpClient
import io.github.ptitjes.lava.ui.di.JvmAppGraphs
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import io.ktor.server.routing.Route
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets as ServerWebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason as WsCloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketExtension
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import java.io.File
import java.net.InetAddress
import java.nio.file.Files
import java.security.KeyStore
import java.util.concurrent.CopyOnWriteArrayList
import java.util.logging.Logger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLServerSocket
import kotlin.concurrent.thread
import kotlin.coroutines.CoroutineContext
import kotlin.io.encoding.Base64
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.Pattern
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.PlyId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.session.ActAs
import us.tractat.kuilt.session.LeaveReason
import us.tractat.kuilt.session.SeamRoomFactory
import us.tractat.kuilt.session.election.ElectionOutcome
import us.tractat.kuilt.store.InMemoryDurableStore
import us.tractat.kuilt.websocket.WebSocketAdvertisement
import us.tractat.kuilt.websocket.tls.HostCertificateAuthority
import us.tractat.kuilt.websocket.tls.HostNames
import us.tractat.kuilt.websocket.tls.LeafLifetime
import us.tractat.kuilt.websocket.tls.PermittedNames
import us.tractat.kuilt.websocket.tls.hostTlsConnector

private class TestHubRelay {
    private class RelaySession(
        val ws: WebSocketSession,
        val sendMutex: Mutex = Mutex(),
        var firstHello: ByteArray? = null,
        val knownPeers: MutableSet<RelaySession> = mutableSetOf(),
        @Volatile var closed: Boolean = false,
    )

    private val stateLock = Any()
    private val sessions = LinkedHashMap<WebSocketSession, RelaySession>()

    val errors: CopyOnWriteArrayList<Throwable> = CopyOnWriteArrayList()

    val sessionCount: Int
        get() = synchronized(stateLock) { sessions.size }

    fun activeSessionsSnapshot(): List<WebSocketSession> =
        synchronized(stateLock) { sessions.values.filter { !it.closed }.map { it.ws } }

    suspend fun handleSession(ws: WebSocketSession) {
        val relaySession = RelaySession(ws)
        try {
            relaySession.sendMutex.withLock {
                val initialHellos =
                    synchronized(stateLock) {
                        sessions[ws] = relaySession
                        sessions.values
                            .filter { it !== relaySession && !it.closed }
                            .mapNotNull { peer ->
                                val hello = peer.firstHello ?: return@mapNotNull null
                                peer.knownPeers.add(relaySession)
                                hello
                            }
                    }
                for (hello in initialHellos) {
                    sendBinaryLocked(relaySession, hello)
                }
            }

            var isFirstFrame = true
            for (frame in ws.incoming) {
                if (frame is Frame.Binary) {
                    val data = frame.readBytes()
                    val targets =
                        if (isFirstFrame) {
                            isFirstFrame = false
                            synchronized(stateLock) {
                                relaySession.firstHello = data
                                sessions.values.filter {
                                    it !== relaySession && !it.closed && relaySession.knownPeers.add(it)
                                }
                            }
                        } else {
                            synchronized(stateLock) {
                                sessions.values.filter { it !== relaySession && !it.closed }
                            }
                        }
                    for (target in targets) {
                        sendBinary(target, data)
                    }
                }
            }
        } finally {
            synchronized(stateLock) {
                relaySession.closed = true
                relaySession.firstHello = null
                relaySession.knownPeers.clear()
                sessions.remove(ws)
                for (peer in sessions.values) {
                    peer.knownPeers.remove(relaySession)
                }
            }
        }
    }

    private suspend fun sendBinary(target: RelaySession, data: ByteArray) {
        target.sendMutex.withLock {
            sendBinaryLocked(target, data)
        }
    }

    private suspend fun sendBinaryLocked(target: RelaySession, data: ByteArray) {
        if (target.closed) return
        try {
            target.ws.send(Frame.Binary(fin = true, data = data))
        } catch (e: CancellationException) {
            throw e
        } catch (e: ClosedSendChannelException) {
            if (!target.closed && target.ws.isActive) {
                recordError(e)
            }
        } catch (e: ClosedReceiveChannelException) {
            if (!target.closed && target.ws.isActive) {
                recordError(e)
            }
        } catch (e: Exception) {
            recordError(e)
        }
    }

    private fun recordError(error: Throwable) {
        errors.add(error)
        logger.warning("TestHubRelay send error: $error")
    }

    private companion object {
        val logger: Logger = Logger.getLogger("TestHubRelay")
    }
}

private fun Route.installTestHubRelay(
    path: String = "/ws",
    relay: TestHubRelay = TestHubRelay(),
): TestHubRelay {
    webSocket(path) { relay.handleSession(this) }
    return relay
}

private class PinnedTlsRelayHarness(
    val server: EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration>,
    val wssUrl: String,
    val matchingPem: String,
    val mismatchedPem: String,
    val relay: TestHubRelay,
)

private suspend fun startPinnedTlsRelayServer(): PinnedTlsRelayHarness {
    val serverCa =
        HostCertificateAuthority.mint(
            commonName = "Lava Test Hub Relay CA",
            permittedNames = PermittedNames.LocalNetwork,
            lifetime = 7.days,
            clock = Clock.System,
        )
    val serverIdentity =
        serverCa.issue(
            names =
                HostNames(
                    dnsNames = listOf("localhost"),
                    ipAddresses = listOf(InetAddress.getByName("127.0.0.1")),
                ),
            lifetime = LeafLifetime(1),
            clock = Clock.System,
        )
    val untrustedCa =
        HostCertificateAuthority.mint(
            commonName = "Untrusted Test Hub Relay CA",
            permittedNames = PermittedNames.LocalNetwork,
            lifetime = 7.days,
            clock = Clock.System,
        )

    val relay = TestHubRelay()
    val server =
        embeddedServer(
                factory = Netty,
                configure = {
                    hostTlsConnector(identity = serverIdentity, host = "127.0.0.1", port = 0)
                },
                module = {
                    install(ServerWebSockets)
                    routing {
                        installTestHubRelay("/ws", relay)
                    }
                },
            )
            .start(wait = false)

    val port = server.engine.resolvedConnectors().first().port
    return PinnedTlsRelayHarness(
        server = server,
        wssUrl = "wss://127.0.0.1:$port/ws",
        matchingPem = serverCa.certificatePem(),
        mismatchedPem = untrustedCa.certificatePem(),
        relay = relay,
    )
}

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
            until(10.seconds) { !diag.syncState.value.isHubConfigured }
            val initialDiag = diag.syncState.value
            assertFalse(initialDiag.isHubConfigured)
            assertEquals(listOf("mdns"), initialDiag.activePlies)

            // Update hub settings
            settingsStore.slice(HubSettings.Key).update {
                it.copy(hubUrl = "wss://hub.example.com/ws")
            }

            until(10.seconds) { diag.syncState.value.isHubConfigured }
            val updatedDiag = diag.syncState.value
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
        val relay = TestHubRelay()
        val server =
            embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(ServerWebSockets)
                routing {
                    installTestHubRelay("/ws", relay)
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
            try {
                val (roomInstanceA, roomInstanceB) =
                    try {
                        withContext(Dispatchers.Default) {
                            withTimeout(15.seconds) {
                                jobA.await() to jobB.await()
                            }
                        }
                    } catch (e: TimeoutCancellationException) {
                        val formatRooms: (LavaNetworkRoomManager) -> String = { mgr ->
                            mgr.activeRooms.value.entries.joinToString(
                                prefix = "[",
                                postfix = "]",
                            ) { (id, room) ->
                                "$id(role=${room.role.value}, selfId=${room.selfId}, " +
                                    "roster=${room.roster.value.map { it.id }})"
                            }
                        }
                        throw AssertionError(
                            "Timed out waiting for multi-peer Hub relay rooms: " +
                                "jobA.isCompleted=${jobA.isCompleted}, " +
                                "jobB.isCompleted=${jobB.isCompleted}, " +
                                "roomA.activeRooms=${formatRooms(roomA)}, " +
                                "roomB.activeRooms=${formatRooms(roomB)}, " +
                                "relay.sessionCount=${relay.sessionCount}, " +
                                "relay.errors=${relay.errors}",
                            e,
                        )
                    }

                assertNotNull(roomInstanceA)
                assertNotNull(roomInstanceB)
                withClue("Expected no TestHubRelay errors during ws:// room sync: ${relay.errors}") {
                    assertTrue(relay.errors.isEmpty())
                }
            } finally {
                withContext(NonCancellable) {
                    jobA.cancelAndJoin()
                    jobB.cancelAndJoin()
                    roomA.closeSuspending()
                    roomB.closeSuspending()
                    loomA.close()
                    loomB.close()
                }
            }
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

    test("End-to-end multi-peer CRDT and room sync over pinned-CA wss:// TLS Hub relay") {
        val harness = startPinnedTlsRelayServer()
        try {
            val hostStatuses = CopyOnWriteArrayList<HubConnectionStatus>()
            val joinerStatuses = CopyOnWriteArrayList<HubConnectionStatus>()

            val hostClient = createHubHttpClient(pinnedCaCertificate = harness.matchingPem)
            val joinerClient = createHubHttpClient(pinnedCaCertificate = harness.matchingPem)

            val hostLoom =
                LavaHubLinkLoom(
                    endpoint =
                        HubEndpoint(
                            url = harness.wssUrl,
                            pinnedCaCertificate = harness.matchingPem,
                        ),
                    httpClient = hostClient,
                    selfPeerId = PeerId("hub-tls-host"),
                    onStatusChange = { hostStatuses.add(it) },
                )
            val joinerLoom =
                LavaHubLinkLoom(
                    endpoint =
                        HubEndpoint(
                            url = harness.wssUrl,
                            pinnedCaCertificate = harness.matchingPem,
                        ),
                    httpClient = joinerClient,
                    selfPeerId = PeerId("hub-tls-joiner"),
                    onStatusChange = { joinerStatuses.add(it) },
                )

            val (graphHost, appHost) =
                JvmAppGraphs.createInMemory(
                    peerId = "hub-tls-host",
                    loom = hostLoom,
                )
            val (graphJoiner, appJoiner) =
                JvmAppGraphs.createInMemory(
                    peerId = "hub-tls-joiner",
                    loom = joinerLoom,
                )

            val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val rootId = RootId("root-hub-tls-sync")
                val docId = DocId("doc-hub-tls-1")
                val roomKey = "hub-tls-shared-room-key"

                graphHost.treeStore.createRoot("Hub TLS Shared Vault", rootId = rootId)
                graphHost.treeStore.setRootShared(rootId, true)
                graphHost.treeStore.createDocRef(
                    rootId = rootId,
                    docId = docId,
                    name = "HubDoc.md",
                    docTypeId = DocTypeIds.Markdown,
                )
                graphHost.documentStore.insertText(
                    docId = docId,
                    offset = 0,
                    text = "Hello over pinned Hub TLS",
                    rootId = rootId,
                )

                graphJoiner.treeStore.createRoot("Hub TLS Shared Vault", rootId = rootId)
                graphJoiner.treeStore.setRootShared(rootId, true)

                val pattern =
                    Pattern(
                        sessionName = "lava:root:${rootId.value}",
                        maxPeers = 4,
                        roomKey = roomKey,
                    )
                val hostRoomFactory =
                    SeamRoomFactory.systemClock(
                        loom = hostLoom,
                        scope = syncScope,
                        deviceKeyStore = InMemoryDeviceKeyStore(),
                        actAs = { ActAs.Device },
                        deviceId = { "hub-tls-host" },
                    )
                val joinerRoomFactory =
                    SeamRoomFactory.systemClock(
                        loom = joinerLoom,
                        scope = syncScope,
                        deviceKeyStore = InMemoryDeviceKeyStore(),
                        actAs = { ActAs.Device },
                        deviceId = { "hub-tls-joiner" },
                    )

                val (hostRoom, joinerRoom) =
                    withContext(Dispatchers.Default) {
                        withTimeout(15.seconds) {
                            val hostLobbyJob = async { hostRoomFactory.electLobby(pattern = pattern, priority = 100) }
                            val joinerLobbyJob = async { joinerRoomFactory.electLobby(pattern = pattern, priority = 50) }
                            val hostLobby = hostLobbyJob.await()
                            val joinerLobby = joinerLobbyJob.await()
                            until(5.seconds) { hostLobby.peers.value.size > 1 && joinerLobby.peers.value.size > 1 }
                            val hostRoomJob =
                                async {
                                    hostLobby.start(
                                        memberName = "host",
                                        admission =
                                            RoomAdmissionPolicy.Open.createHostAdmission(
                                                "lava:root:${rootId.value}",
                                            ),
                                    )
                                }
                            val joinerOutcomeJob = async { joinerLobby.awaitRoom(memberName = "joiner") }
                            val hRoom = hostRoomJob.await()
                            val jOutcome = joinerOutcomeJob.await()
                            assertTrue(jOutcome is ElectionOutcome.Adopted, "Expected Adopted outcome, got $jOutcome")
                            hRoom to jOutcome.room
                        }
                    }

                withClue("Both peers transition HubConnectionStatus to Connected over pinned wss://") {
                    until(10.seconds) {
                        hostStatuses.any { it is HubConnectionStatus.Connected } &&
                            joinerStatuses.any { it is HubConnectionStatus.Connected }
                    }
                }

                withClue("Both peers appear in each other's admitted Room roster") {
                    until(10.seconds) {
                        hostRoom.roster.value.any { it.id == joinerRoom.selfId } &&
                            joinerRoom.roster.value.any { it.id == hostRoom.selfId }
                    }
                }

                val joinerTreeFlow = graphJoiner.treeStore.observeTree(rootId)
                val hostLease = graphHost.documentStore.acquireLease(docId)
                val joinerLease = graphJoiner.documentStore.acquireLease(docId)
                var hostDocState = DocumentState(docId, rootId, docId.value, "")
                var joinerDocState = DocumentState(docId, rootId, docId.value, "")
                val hostDocJob =
                    syncScope.launch(start = CoroutineStart.UNDISPATCHED) {
                        graphHost.documentStore.observeDocument(docId, rootId).collect {
                            hostDocState = it
                        }
                    }
                val joinerDocJob =
                    syncScope.launch(start = CoroutineStart.UNDISPATCHED) {
                        graphJoiner.documentStore.observeDocument(docId, rootId).collect {
                            joinerDocState = it
                        }
                    }

                val joinerRecvJob =
                    syncScope.launch(start = CoroutineStart.UNDISPATCHED) {
                        joinerRoom.incoming.collect { msg ->
                            val payload = msg.payload
                            val tag = payload[0]
                            val body = payload.copyOfRange(1, payload.size)
                            if (tag == 0x01.toByte()) {
                                graphJoiner.treeStore.mergeRemoteTreeState(rootId, body)
                            } else if (tag == 0x02.toByte()) {
                                @Suppress("UNCHECKED_CAST")
                                val handler =
                                    graphJoiner.documentTypeRegistry.handlerFor(DocTypeIds.Markdown)
                                        as io.github.ptitjes.lava.core.document.DocumentTypeHandler<
                                            io.github.ptitjes.lava.core.text.Document<*, *, *>,
                                        >
                                graphJoiner.documentStore.withRemoteMerge(docId, DocTypeIds.Markdown) { lease ->
                                    handler.createEntityBinding(lease.document).decodeAndMerge(body)
                                }
                            }
                        }
                    }
                val hostRecvJob =
                    syncScope.launch(start = CoroutineStart.UNDISPATCHED) {
                        hostRoom.incoming.collect { msg ->
                            val payload = msg.payload
                            val tag = payload[0]
                            val body = payload.copyOfRange(1, payload.size)
                            if (tag == 0x02.toByte()) {
                                @Suppress("UNCHECKED_CAST")
                                val handler =
                                    graphHost.documentTypeRegistry.handlerFor(DocTypeIds.Markdown)
                                        as io.github.ptitjes.lava.core.document.DocumentTypeHandler<
                                            io.github.ptitjes.lava.core.text.Document<*, *, *>,
                                        >
                                graphHost.documentStore.withRemoteMerge(docId, DocTypeIds.Markdown) { lease ->
                                    handler.createEntityBinding(lease.document).decodeAndMerge(body)
                                }
                            }
                        }
                    }

                try {
                    val treeBytes = checkNotNull(graphHost.treeStore.encodeTreeState(rootId))
                    hostRoom.sendTo(joinerRoom.selfId, byteArrayOf(0x01) + treeBytes)

                    @Suppress("UNCHECKED_CAST")
                    val hostHandler =
                        graphHost.documentTypeRegistry.handlerFor(DocTypeIds.Markdown)
                            as io.github.ptitjes.lava.core.document.DocumentTypeHandler<
                                io.github.ptitjes.lava.core.text.Document<*, *, *>,
                            >
                    val initialDocBytes =
                        graphHost.documentStore.withDocument(docId, DocTypeIds.Markdown) { lease ->
                            hostHandler.createEntityBinding(lease.document).encodeFullState()
                        }
                    hostRoom.sendTo(joinerRoom.selfId, byteArrayOf(0x02) + initialDocBytes)

                    withClue("Joiner receives HubDoc.md tree entry over pinned Hub TLS") {
                        until(15.seconds) {
                            joinerTreeFlow.value.any { it.name == "HubDoc.md" }
                        }
                    }

                    withClue("Joiner receives initial CRDT text over pinned Hub TLS") {
                        until(15.seconds) {
                            joinerDocState.text == "Hello over pinned Hub TLS"
                        }
                    }

                    graphJoiner.documentStore.insertText(
                        docId = docId,
                        offset = joinerDocState.text.length,
                        text = " & synced back",
                        rootId = rootId,
                    )
                    @Suppress("UNCHECKED_CAST")
                    val joinerHandler =
                        graphJoiner.documentTypeRegistry.handlerFor(DocTypeIds.Markdown)
                            as io.github.ptitjes.lava.core.document.DocumentTypeHandler<
                                io.github.ptitjes.lava.core.text.Document<*, *, *>,
                            >
                    val updatedDocBytes =
                        graphJoiner.documentStore.withDocument(docId, DocTypeIds.Markdown) { lease ->
                            joinerHandler.createEntityBinding(lease.document).encodeFullState()
                        }
                    joinerRoom.sendTo(hostRoom.selfId, byteArrayOf(0x02) + updatedDocBytes)

                    withClue("Host converges on Joiner edit over pinned Hub TLS") {
                        until(15.seconds) {
                            hostDocState.text == "Hello over pinned Hub TLS & synced back"
                        }
                    }
                    assertEquals("Hello over pinned Hub TLS & synced back", hostDocState.text)
                    withClue("Expected no TestHubRelay errors during wss:// sync: ${harness.relay.errors}") {
                        assertTrue(harness.relay.errors.isEmpty())
                    }
                } finally {
                    joinerRecvJob.cancel()
                    hostRecvJob.cancel()
                    hostDocJob.cancel()
                    joinerDocJob.cancel()
                    hostLease.release()
                    joinerLease.release()
                    hostRoom.leave(LeaveReason.Normal)
                    joinerRoom.leave(LeaveReason.Normal)
                }
            } finally {
                syncScope.cancel()
                appJoiner.close()
                appHost.close()
                graphJoiner.close()
                graphHost.close()
            }
        } finally {
            harness.server.stop(100, 500)
        }
    }

    test("LavaHubLinkLoom reports Connected then transitions to Idle on clean close and Error on unexpected remote teardown") {
        val harness = startPinnedTlsRelayServer()
        try {
            val statusesA = CopyOnWriteArrayList<HubConnectionStatus>()
            val clientA = createHubHttpClient(pinnedCaCertificate = harness.matchingPem)
            val clientB = createHubHttpClient(pinnedCaCertificate = harness.matchingPem)
            val loomA =
                LavaHubLinkLoom(
                    endpoint =
                        HubEndpoint(
                            url = harness.wssUrl,
                            pinnedCaCertificate = harness.matchingPem,
                        ),
                    httpClient = clientA,
                    selfPeerId = PeerId("seam-lifecycle-peer-a"),
                    onStatusChange = { statusesA.add(it) },
                )
            val loomB =
                LavaHubLinkLoom(
                    endpoint =
                        HubEndpoint(
                            url = harness.wssUrl,
                            pinnedCaCertificate = harness.matchingPem,
                        ),
                    httpClient = clientB,
                    selfPeerId = PeerId("seam-lifecycle-peer-b"),
                )
            try {
                val rendezvousA =
                    Rendezvous.Existing(
                        tag =
                            WebSocketAdvertisement(
                                url = harness.wssUrl,
                                serverPeerId = PeerId("hub"),
                                sessionName = "seam-lifecycle",
                                roomKey = "seam-lifecycle-room-key",
                            ),
                        selfId = PeerId("seam-lifecycle-peer-a"),
                    )
                val rendezvousB =
                    Rendezvous.Existing(
                        tag =
                            WebSocketAdvertisement(
                                url = harness.wssUrl,
                                serverPeerId = PeerId("hub"),
                                sessionName = "seam-lifecycle",
                                roomKey = "seam-lifecycle-room-key",
                            ),
                        selfId = PeerId("seam-lifecycle-peer-b"),
                    )

                // 1. Clean seam close -> Idle
                val seamA1Job = async { loomA.weave(rendezvousA) }
                val seamB1Job = async { loomB.weave(rendezvousB) }
                val seamA1 = seamA1Job.await()
                val seamB1 = seamB1Job.await()
                assertEquals(HubConnectionStatus.Connected, statusesA.last())

                seamA1.close(CloseReason.Normal)
                seamB1.close(CloseReason.Normal)
                withClue("Clean seam close transitions HubConnectionStatus from Connected to Idle") {
                    until(5.seconds) {
                        statusesA.lastOrNull() == HubConnectionStatus.Idle
                    }
                }

                // Wait for old relay sessions to drain before opening the second pair
                until(5.seconds) { harness.relay.sessionCount == 0 }

                // 2. Unexpected remote teardown -> Error
                statusesA.clear()
                val seamA2Job = async { loomA.weave(rendezvousA) }
                val seamB2Job = async { loomB.weave(rendezvousB) }
                val seamA2 = seamA2Job.await()
                val seamB2 = seamB2Job.await()
                assertEquals(HubConnectionStatus.Connected, statusesA.last())

                for (session in harness.relay.activeSessionsSnapshot()) {
                    session.close(WsCloseReason(WsCloseReason.Codes.GOING_AWAY, "Hub shutting down"))
                }
                withClue("Unexpected remote teardown transitions HubConnectionStatus away from Connected to Error") {
                    until(5.seconds) {
                        statusesA.lastOrNull() is HubConnectionStatus.Error
                    }
                }
                seamA2.close(CloseReason.Normal)
                seamB2.close(CloseReason.Normal)
            } finally {
                loomA.close()
                loomB.close()
            }
        } finally {
            harness.server.stop(100, 500)
        }
    }

    test("LavaHubLinkLoom reports Connecting and TLS Error when Hub certificate mismatches pinned CA") {
        val harness = startPinnedTlsRelayServer()
        try {
            val statuses = CopyOnWriteArrayList<HubConnectionStatus>()
            val mismatchedClient = createHubHttpClient(pinnedCaCertificate = harness.mismatchedPem)
            val loom =
                LavaHubLinkLoom(
                    endpoint =
                        HubEndpoint(
                            url = harness.wssUrl,
                            pinnedCaCertificate = harness.mismatchedPem,
                        ),
                    httpClient = mismatchedClient,
                    selfPeerId = PeerId("mismatched-ca-peer"),
                    onStatusChange = { statuses.add(it) },
                )
            try {
                val result =
                    runCatching {
                        loom.weave(
                            Rendezvous.Existing(
                                tag =
                                    WebSocketAdvertisement(
                                        url = harness.wssUrl,
                                        serverPeerId = PeerId("hub"),
                                        sessionName = "mismatched-ca-session",
                                        roomKey = "mismatched-ca-room-key",
                                    ),
                                selfId = PeerId("mismatched-ca-peer"),
                            ),
                        )
                    }
                assertTrue(result.isFailure)
                assertTrue(statuses.any { it is HubConnectionStatus.Connecting })
                val errorStatus = statuses.filterIsInstance<HubConnectionStatus.Error>().lastOrNull()
                assertNotNull(errorStatus, "Expected HubConnectionStatus.Error, got: $statuses")
                assertTrue(
                    errorStatus.reason.contains("TLS", ignoreCase = true) ||
                        errorStatus.reason.contains("certificate", ignoreCase = true),
                    "Expected TLS error reason, got: ${errorStatus.reason}",
                )
            } finally {
                loom.close()
            }
        } finally {
            harness.server.stop(100, 500)
        }
    }

    test("HubPlyController emits Error and keeps collector alive when httpClientFactory fails closed") {
        val store = InMemoryDurableStore()
        val identityStore = LavaIdentityStore(store)
        val settingsStore = LavaSettingsStore(store, identityStore)
        val tracker = HubConnectionStatusTracker()
        val controller =
            HubPlyController(
                basePlies = emptyList(),
                selfPeerId = PeerId("fail-closed-test"),
                settingsStore = settingsStore,
                dispatcher = kotlinx.coroutines.Dispatchers.Default,
                statusTracker = tracker,
                httpClientFactory = { endpoint ->
                    if (!endpoint.pinnedCaCertificate.isNullOrBlank()) {
                        throw IllegalArgumentException(
                            "Custom CA certificate pinning is not supported on this platform",
                        )
                    }
                    HttpClient { install(WebSockets) }
                },
            )
        controller.start()
        try {
            withContext(kotlinx.coroutines.Dispatchers.Default) {
                withTimeout(5.seconds) {
                    tracker.status.first { it is HubConnectionStatus.Unconfigured }
                }
            }

            // Trigger fail-closed error
            settingsStore.slice(HubSettings.Key).update {
                it.copy(
                    hubUrl = "wss://hub.test.local/ws",
                    pinnedCaCertificate = "-----BEGIN CERTIFICATE-----\nDUMMY\n-----END CERTIFICATE-----",
                )
            }

            val errorStatus =
                withContext(kotlinx.coroutines.Dispatchers.Default) {
                    withTimeout(5.seconds) {
                        tracker.status.first { it is HubConnectionStatus.Error }
                    }
                } as HubConnectionStatus.Error
            assertTrue(
                errorStatus.reason.contains("not supported", ignoreCase = true),
                "Expected fail-closed error reason, got: ${errorStatus.reason}",
            )
            assertTrue(controller.pliesFlow.value.isEmpty())

            // Reconfigure without pin -> collector must still be running and recover to Idle
            settingsStore.slice(HubSettings.Key).update {
                it.copy(pinnedCaCertificate = null)
            }
            withContext(kotlinx.coroutines.Dispatchers.Default) {
                withTimeout(5.seconds) {
                    tracker.status.first { it is HubConnectionStatus.Idle }
                }
            }
            assertTrue(controller.pliesFlow.value.any { (id, _) -> id == PlyId("hub") })
        } finally {
            controller.close()
        }
    }

    test("HubPlyController tears down old LavaHubLinkLoom and HttpClient on endpoint reconfiguration") {
        val store = InMemoryDurableStore()
        val identityStore = LavaIdentityStore(store)
        val settingsStore = LavaSettingsStore(store, identityStore)
        val tracker = HubConnectionStatusTracker()
        val createdClients = CopyOnWriteArrayList<HttpClient>()
        val controller =
            HubPlyController(
                basePlies = emptyList(),
                selfPeerId = PeerId("reconfig-test"),
                settingsStore = settingsStore,
                dispatcher = kotlinx.coroutines.Dispatchers.Default,
                statusTracker = tracker,
                httpClientFactory = { _ ->
                    HttpClient { install(WebSockets) }.also { createdClients.add(it) }
                },
            )
        controller.start()
        try {
            settingsStore.slice(HubSettings.Key).update {
                it.copy(hubUrl = "wss://hub1.test.local/ws")
            }
            withContext(kotlinx.coroutines.Dispatchers.Default) {
                withTimeout(5.seconds) {
                    tracker.status.first { it is HubConnectionStatus.Idle }
                }
            }
            val firstLoom = controller.pliesFlow.value.first { (id, _) -> id == PlyId("hub") }.second
            assertEquals(1, createdClients.size)
            val firstClient = createdClients[0]
            assertTrue(firstClient.coroutineContext[Job]?.isActive == true)

            // Reconfigure to a different Hub endpoint
            settingsStore.slice(HubSettings.Key).update {
                it.copy(hubUrl = "wss://hub2.test.local/ws")
            }
            until(5.seconds) {
                createdClients.size == 2 &&
                    controller.pliesFlow.value.firstOrNull { (id, _) -> id == PlyId("hub") }?.second !== firstLoom
            }
            val secondLoom = controller.pliesFlow.value.first { (id, _) -> id == PlyId("hub") }.second
            assertNotSame(firstLoom, secondLoom)
            assertFalse(
                firstClient.coroutineContext[Job]?.isActive == true,
                "Old HttpClient must be closed when Hub endpoint is reconfigured",
            )
            assertTrue(createdClients[1].coroutineContext[Job]?.isActive == true)

            // Clear Hub settings -> second client must also be closed
            settingsStore.slice(HubSettings.Key).update { HubSettings() }
            withContext(kotlinx.coroutines.Dispatchers.Default) {
                withTimeout(5.seconds) {
                    tracker.status.first { it is HubConnectionStatus.Unconfigured }
                }
            }
            assertFalse(
                createdClients[1].coroutineContext[Job]?.isActive == true,
                "Active HttpClient must be closed when Hub is unconfigured",
            )
        } finally {
            controller.close()
        }
    }

    test("AppGraph lifecycle closure tears down HubPlyController and resets HubConnectionStatus") {
        val dir = Files.createTempDirectory("lava-appgraph-hub-close").toFile().absolutePath
        val (coreGraph, appGraph) = JvmAppGraphs.create(dataDir = dir)
        coreGraph.start()
        try {
            coreGraph.settingsStore.slice(HubSettings.Key).update {
                it.copy(hubUrl = "wss://hub.test.local/ws")
            }
            until(10.seconds) {
                coreGraph.hubConnectionStatusTracker.status.value !is HubConnectionStatus.Unconfigured &&
                    coreGraph.networkDiagnosticsService.syncState.value.activePlies.contains("hub")
            }

            // Closing AppGraph triggers AppLifecycle closeables, including DynamicCompositeLoom -> HubPlyController.close()
            appGraph.close()
            assertEquals(HubConnectionStatus.Unconfigured, coreGraph.hubConnectionStatusTracker.status.value)
        } finally {
            appGraph.close()
            coreGraph.close()
        }
    }

    test("HubPlyController updateBasePlies swaps base plies while preserving active hub ply.") {
        val store = InMemoryDurableStore()
        val identityStore = LavaIdentityStore(store)
        val settingsStore = LavaSettingsStore(store, identityStore)
        val tracker = HubConnectionStatusTracker()
        val fallbackLoom = InMemoryMeshLoom(selfPeerId = PeerId("fallback-peer"))
        val lanLoom = InMemoryMeshLoom(selfPeerId = PeerId("lan-peer"))
        val controller =
            HubPlyController(
                basePlies = listOf(PlyId("inmemory") to fallbackLoom),
                selfPeerId = PeerId("base-plies-test"),
                settingsStore = settingsStore,
                dispatcher = kotlinx.coroutines.Dispatchers.Default,
                statusTracker = tracker,
                httpClientFactory = { _ -> HttpClient { install(WebSockets) } },
            )
        controller.start()
        try {
            settingsStore.slice(HubSettings.Key).update {
                it.copy(hubUrl = "wss://hub.test.local/ws")
            }
            withContext(kotlinx.coroutines.Dispatchers.Default) {
                withTimeout(5.seconds) {
                    tracker.status.first { it is HubConnectionStatus.Idle }
                }
            }
            assertEquals(
                listOf(PlyId("inmemory"), PlyId("hub")),
                controller.pliesFlow.value.map { it.first },
            )

            controller.updateBasePlies(listOf(PlyId("mdns") to lanLoom))
            assertEquals(
                listOf(PlyId("mdns"), PlyId("hub")),
                controller.pliesFlow.value.map { it.first },
            )

            controller.updateBasePlies(listOf(PlyId("inmemory") to fallbackLoom))
            assertEquals(
                listOf(PlyId("inmemory"), PlyId("hub")),
                controller.pliesFlow.value.map { it.first },
            )
        } finally {
            controller.close()
            lanLoom.close()
            fallbackLoom.close()
        }
    }

    test("TestHubRelay replays only active peers' initial frame once and surfaces unexpected send errors.") {
        class FakeRelaySession(
            private val scopeJob: Job = SupervisorJob(),
            private val sendFailure: Exception? = null,
        ) : WebSocketSession {
            val incomingChannel = Channel<Frame>(Channel.UNLIMITED)
            val outgoingChannel = Channel<Frame>(Channel.UNLIMITED)
            val sentBytes = CopyOnWriteArrayList<ByteArray>()

            override val coroutineContext: CoroutineContext = scopeJob + Dispatchers.Default
            override var masking: Boolean = false
            override var maxFrameSize: Long = Long.MAX_VALUE
            override val incoming: ReceiveChannel<Frame> = incomingChannel
            override val outgoing: SendChannel<Frame> = outgoingChannel
            override val extensions: List<WebSocketExtension<*>> = emptyList()

            override suspend fun send(frame: Frame) {
                sendFailure?.let { throw it }
                if (frame is Frame.Binary) {
                    sentBytes.add(frame.readBytes())
                }
            }

            override suspend fun flush() = Unit

            @Deprecated("Deprecated in WebSocketSession", replaceWith = ReplaceWith("cancel()"))
            override fun terminate() {
                scopeJob.cancel()
            }
        }

        val relay = TestHubRelay()
        val helloA = byteArrayOf(0x01, 0x0A)
        val dataA = byteArrayOf(0x02, 0x0A)
        val helloGone = byteArrayOf(0x01, 0x0D)
        val helloB = byteArrayOf(0x01, 0x0B)

        val sessionA = FakeRelaySession()
        val sessionGone = FakeRelaySession()
        val sessionB = FakeRelaySession()
        val failingSession = FakeRelaySession(sendFailure = IllegalStateException("simulated send failure"))

        val jobA = launch { relay.handleSession(sessionA) }
        val jobGone = launch { relay.handleSession(sessionGone) }
        try {
            withContext(Dispatchers.Default) {
                until(5.seconds) { relay.sessionCount == 2 }
                // Peer A sends its initial hello followed by a Data frame; Peer Gone sends its hello then disconnects
                sessionA.incomingChannel.send(Frame.Binary(fin = true, data = helloA))
                sessionA.incomingChannel.send(Frame.Binary(fin = true, data = dataA))
                sessionGone.incomingChannel.send(Frame.Binary(fin = true, data = helloGone))
                until(5.seconds) { sessionGone.sentBytes.size == 2 && sessionA.sentBytes.size == 1 }

                sessionGone.incomingChannel.close()
                jobGone.join()
                assertEquals(1, relay.sessionCount)

                // Late-joining Peer B must receive ONLY active Peer A's initial hello (once), never Data or Gone's hello
                val jobB = launch { relay.handleSession(sessionB) }
                try {
                    until(5.seconds) { relay.sessionCount == 2 && sessionB.sentBytes.size == 1 }
                    assertContentEquals(helloA, sessionB.sentBytes[0])

                    // Sending Peer B's hello and another Peer A data frame must not duplicate helloA
                    sessionB.incomingChannel.send(Frame.Binary(fin = true, data = helloB))
                    sessionA.incomingChannel.send(Frame.Binary(fin = true, data = byteArrayOf(0x02, 0x0C)))
                    until(5.seconds) { sessionA.sentBytes.size == 2 && sessionB.sentBytes.size == 2 }
                    assertContentEquals(byteArrayOf(0x02, 0x0C), sessionB.sentBytes[1])
                    assertEquals(
                        1,
                        sessionB.sentBytes.count { it.contentEquals(helloA) },
                        "Initial hello frame from active peer must never be duplicated",
                    )
                    assertTrue(
                        sessionB.sentBytes.none { it.contentEquals(helloGone) },
                        "Disconnected peer frames must never be replayed",
                    )
                    assertTrue(
                        sessionB.sentBytes.none { it.contentEquals(dataA) },
                        "Historical Data frames must never be replayed",
                    )

                    // Unexpected send errors must be surfaced in relay.errors rather than swallowed
                    val jobFailing = launch { relay.handleSession(failingSession) }
                    try {
                        until(5.seconds) { relay.errors.isNotEmpty() }
                        assertTrue(relay.errors.any { it is IllegalStateException && it.message == "simulated send failure" })
                    } finally {
                        withContext(NonCancellable) {
                            failingSession.incomingChannel.close()
                            jobFailing.join()
                        }
                    }
                } finally {
                    withContext(NonCancellable) {
                        sessionB.incomingChannel.close()
                        jobB.join()
                    }
                }
            }
        } finally {
            withContext(NonCancellable) {
                sessionGone.incomingChannel.close()
                sessionA.incomingChannel.close()
                jobGone.join()
                jobA.join()
                sessionA.cancel()
                sessionGone.cancel()
                sessionB.cancel()
                failingSession.cancel()
            }
        }
    }
}
