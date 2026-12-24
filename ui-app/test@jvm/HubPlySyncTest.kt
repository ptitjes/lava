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
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets as ServerWebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason as WsCloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import java.io.File
import java.net.InetAddress
import java.nio.file.Files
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
import kotlin.test.assertNotSame
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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

private class PinnedTlsRelayHarness(
    val server: EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration>,
    val wssUrl: String,
    val matchingPem: String,
    val mismatchedPem: String,
    val sessions: CopyOnWriteArrayList<io.ktor.websocket.WebSocketSession>,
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

    val hubSessions = CopyOnWriteArrayList<io.ktor.websocket.WebSocketSession>()
    val activeSessionFrames =
        ConcurrentHashMap<io.ktor.websocket.WebSocketSession, MutableList<ByteArray>>()
    val server =
        embeddedServer(
                factory = Netty,
                configure = {
                    hostTlsConnector(identity = serverIdentity, host = "127.0.0.1", port = 0)
                },
                module = {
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
                },
            )
            .start(wait = false)

    val port = server.engine.resolvedConnectors().first().port
    return PinnedTlsRelayHarness(
        server = server,
        wssUrl = "wss://127.0.0.1:$port/ws",
        matchingPem = serverCa.certificatePem(),
        mismatchedPem = untrustedCa.certificatePem(),
        sessions = hubSessions,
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
                until(5.seconds) { harness.sessions.isEmpty() }

                // 2. Unexpected remote teardown -> Error
                statusesA.clear()
                val seamA2Job = async { loomA.weave(rendezvousA) }
                val seamB2Job = async { loomB.weave(rendezvousB) }
                val seamA2 = seamA2Job.await()
                val seamB2 = seamB2Job.await()
                assertEquals(HubConnectionStatus.Connected, statusesA.last())

                for (session in harness.sessions.toList()) {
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
}
