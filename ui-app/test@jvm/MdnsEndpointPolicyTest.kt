package io.github.ptitjes.lava.ui

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.net.LoopbackDiscoveryRegistry
import io.github.ptitjes.lava.net.MDNS_CLOSE_SUPERSEDED_INSTANCE
import io.github.ptitjes.lava.net.MDNS_MAX_REFUSED_ATTEMPTS
import io.github.ptitjes.lava.net.MDNS_TXT_INSTANCE
import io.github.ptitjes.lava.net.MDNS_TXT_NODE
import io.github.ptitjes.lava.net.MDNS_TXT_STARTED_AT
import io.github.ptitjes.lava.net.MdnsWebSocketMeshLoom
import io.github.ptitjes.lava.net.MdnsWebSocketMeshSeam
import io.github.ptitjes.lava.net.NodeSupersedeDecision
import io.github.ptitjes.lava.net.evaluateNodeSupersede
import io.github.ptitjes.lava.net.isConnectionRefusedException
import io.github.ptitjes.lava.net.mdnsRefusedBackoffMs
import io.github.ptitjes.lava.net.parseNodeEpoch
import io.kotest.assertions.nondeterministic.until
import io.ktor.http.ContentType
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason as KtorCloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketExtension
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import io.ktor.websocket.readReason
import java.io.IOException
import java.net.ConnectException
import java.net.ServerSocket
import java.net.SocketTimeoutException
import kotlin.coroutines.CoroutineContext
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.Pattern
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.mdns.MDNSAdvertisement
import us.tractat.kuilt.websocket.KtorDeviceProof
import us.tractat.kuilt.websocket.tls.generateDevTlsIdentity
import us.tractat.kuilt.websocket.tls.tapTlsConnector

private class FakeWebSocketSession : WebSocketSession {
    private val job = SupervisorJob()
    override val coroutineContext: CoroutineContext = job + Dispatchers.Default
    override var masking: Boolean = false
    override var maxFrameSize: Long = Long.MAX_VALUE
    private val incomingFrames = Channel<Frame>(Channel.UNLIMITED)
    override val incoming: ReceiveChannel<Frame> = incomingFrames
    private val outgoingFrames = Channel<Frame>(Channel.UNLIMITED)
    override val outgoing: SendChannel<Frame> = outgoingFrames
    override val extensions: List<WebSocketExtension<*>> = emptyList()

    val closeReason = CompletableDeferred<KtorCloseReason?>()

    override suspend fun send(frame: Frame) {
        if (frame is Frame.Close) {
            closeReason.complete(frame.readReason())
            incomingFrames.close()
            outgoingFrames.close()
            job.cancel()
        } else {
            outgoingFrames.send(frame)
        }
    }

    override suspend fun flush() = Unit

    @Deprecated("Use cancel() instead.", level = DeprecationLevel.ERROR)
    override fun terminate() {
        closeFromRemote()
    }

    fun closeFromRemote() {
        incomingFrames.close()
        outgoingFrames.close()
        job.cancel()
    }
}

val MdnsEndpointPolicyTest by testSuite {
    testSuite("Node epoch superseding") {
        test("parses valid node and startedAt TXT metadata.") {
            val epoch =
                parseNodeEpoch(
                    serverPeerId = "desktop-1-abcd1234",
                    txtExtensions = mapOf(MDNS_TXT_NODE to "desktop-1", MDNS_TXT_STARTED_AT to "1700000000123"),
                )
            assertNotNull(epoch)
            assertEquals("desktop-1", epoch.node)
            assertEquals(1700000000123L, epoch.startedAt)
            assertEquals("desktop-1-abcd1234", epoch.serverPeerId)
        }

        test("returns null when node or startedAt is missing or invalid.") {
            assertNull(parseNodeEpoch("p1", emptyMap()))
            assertNull(parseNodeEpoch("p1", mapOf(MDNS_TXT_NODE to "  ", MDNS_TXT_STARTED_AT to "100")))
            assertNull(parseNodeEpoch("p1", mapOf(MDNS_TXT_NODE to "n1", MDNS_TXT_STARTED_AT to "not-a-number")))
            assertNull(parseNodeEpoch("p1", mapOf(MDNS_TXT_NODE to "n1", MDNS_TXT_STARTED_AT to "0")))
            assertNull(parseNodeEpoch("p1", mapOf(MDNS_TXT_NODE to "n1", MDNS_TXT_STARTED_AT to "-5")))
        }

        test("supersedes older peer and ignores stale peer for the same node.") {
            val oldEpoch = checkNotNull(parseNodeEpoch("desktop-old", mapOf(MDNS_TXT_NODE to "desktop", MDNS_TXT_STARTED_AT to "1000")))
            val newEpoch = checkNotNull(parseNodeEpoch("desktop-new", mapOf(MDNS_TXT_NODE to "desktop", MDNS_TXT_STARTED_AT to "2000")))
            val tieEpoch = checkNotNull(parseNodeEpoch("desktop-tie", mapOf(MDNS_TXT_NODE to "desktop", MDNS_TXT_STARTED_AT to "1000")))
            val otherNodeEpoch = checkNotNull(parseNodeEpoch("laptop-1", mapOf(MDNS_TXT_NODE to "laptop", MDNS_TXT_STARTED_AT to "9999")))

            assertEquals(NodeSupersedeDecision.SupersedeExisting, evaluateNodeSupersede(oldEpoch, newEpoch))
            assertEquals(NodeSupersedeDecision.IgnoreIncomingStale, evaluateNodeSupersede(newEpoch, oldEpoch))
            assertEquals(NodeSupersedeDecision.KeepBoth, evaluateNodeSupersede(oldEpoch, tieEpoch))
            assertEquals(NodeSupersedeDecision.KeepBoth, evaluateNodeSupersede(oldEpoch, otherNodeEpoch))
            assertEquals(NodeSupersedeDecision.KeepBoth, evaluateNodeSupersede(oldEpoch, oldEpoch))
            assertEquals(NodeSupersedeDecision.KeepBoth, evaluateNodeSupersede(null, newEpoch))
        }
    }

    testSuite("Refused backoff and classification") {
        test("returns 250ms -> 500ms -> 1s -> 2s backoff steps.") {
            assertEquals(250L, mdnsRefusedBackoffMs(1))
            assertEquals(500L, mdnsRefusedBackoffMs(2))
            assertEquals(1_000L, mdnsRefusedBackoffMs(3))
            assertEquals(2_000L, mdnsRefusedBackoffMs(4))
            assertEquals(2_000L, mdnsRefusedBackoffMs(99))
        }

        test("classifies direct and wrapped connection refused errors.") {
            assertTrue(isConnectionRefusedException(ConnectException("Failed to connect")))
            assertTrue(isConnectionRefusedException(IOException("wrapper", ConnectException("refused"))))
            assertTrue(isConnectionRefusedException(IOException("isConnected failed: ECONNREFUSED")))
            assertTrue(isConnectionRefusedException(RuntimeException("Connection refused by peer")))
            assertFalse(isConnectionRefusedException(SocketTimeoutException("Read timed out")))
            assertFalse(isConnectionRefusedException(IOException("Network unreachable")))
        }
    }

    testSuite("MdnsWebSocketMeshLoom TXT and eviction") {
        test("emits node and startedAt only when nodeId is provided.") {
            withContext(Dispatchers.Default) {
                LoopbackDiscoveryRegistry.clear()
                val loomWithNode =
                    MdnsWebSocketMeshLoom(
                        selfPeerId = PeerId("desktop-a-11111111"),
                        nodeId = "desktop-a",
                        startedAtMillis = 42_000L,
                        useLoopbackRegistry = true,
                    )
                val loomWithoutNode =
                    MdnsWebSocketMeshLoom(
                        selfPeerId = PeerId("desktop-b-22222222"),
                        useLoopbackRegistry = true,
                    )
                val pattern = LavaRendezvous.createPairingPattern("lava:test:txt", "token-txt")
                val seamWithNode = loomWithNode.weave(Rendezvous.New(pattern)) as MdnsWebSocketMeshSeam
                val seamWithoutNode = loomWithoutNode.weave(Rendezvous.New(pattern)) as MdnsWebSocketMeshSeam
                try {
                    val txtWith = seamWithNode.advertisementTxtExtensions()
                    assertEquals("desktop-a", txtWith[MDNS_TXT_NODE])
                    assertEquals("42000", txtWith[MDNS_TXT_STARTED_AT])

                    val txtWithout = seamWithoutNode.advertisementTxtExtensions()
                    assertNull(txtWithout[MDNS_TXT_NODE])
                    assertNull(txtWithout[MDNS_TXT_STARTED_AT])
                } finally {
                    seamWithNode.close(CloseReason.Normal)
                    seamWithoutNode.close(CloseReason.Normal)
                    loomWithNode.close()
                    loomWithoutNode.close()
                    LoopbackDiscoveryRegistry.clear()
                }
            }
        }

        test("evicts dead endpoint after 4 refused attempts without retrying indefinitely.") {
            withContext(Dispatchers.Default) {
                LoopbackDiscoveryRegistry.clear()
                val deadPort = ServerSocket(0).use { it.localPort }
                val loom =
                    MdnsWebSocketMeshLoom(
                        selfPeerId = PeerId("client-evict-test"),
                        useLoopbackRegistry = true,
                    )
                val sessionName = "lava:test:evict"
                val roomKey = "token-evict"
                val pattern = LavaRendezvous.createPairingPattern(sessionName, roomKey)
                val seam = loom.weave(Rendezvous.New(pattern))
                val deadAd =
                    MDNSAdvertisement(
                        host = "127.0.0.1",
                        port = deadPort,
                        serverPeerId = PeerId("dead-peer-1"),
                        sessionName = sessionName,
                        roomKey = pattern.roomKey,
                        wsPath = "/ws",
                        txtExtensions =
                            mapOf(
                                "session" to sessionName,
                                MDNS_TXT_INSTANCE to "dead-inst-1",
                                "tlsPin" to loom.tlsIdentity.fingerprintSha256,
                            ),
                    )
                try {
                    LoopbackDiscoveryRegistry.register(deadAd)
                    until(10.seconds) {
                        loom.outgoingDialAttemptCount.get() >= MDNS_MAX_REFUSED_ATTEMPTS.toLong()
                    }
                    delay(500)
                    assertEquals(
                        MDNS_MAX_REFUSED_ATTEMPTS.toLong(),
                        loom.outgoingDialAttemptCount.get(),
                    )
                } finally {
                    LoopbackDiscoveryRegistry.unregister(deadAd)
                    seam.close(CloseReason.Normal)
                    loom.close()
                    LoopbackDiscoveryRegistry.clear()
                }
            }
        }
    }

    testSuite("MdnsWebSocketMeshLoom seam reuse and retired instance handling") {
        test("reuses active seam for matching identity, session, and normalized roomKey.") {
            withContext(Dispatchers.Default) {
                LoopbackDiscoveryRegistry.clear()
                val loom =
                    MdnsWebSocketMeshLoom(
                        selfPeerId = PeerId("desktop-reuse-1"),
                        useLoopbackRegistry = true,
                    )
                val sessionName = "lava:test:reuse"
                val firstSeam =
                    loom.weave(Rendezvous.New(Pattern(sessionName = sessionName, roomKey = null)))
                        as MdnsWebSocketMeshSeam
                try {
                    val secondSeam =
                        loom.weave(Rendezvous.New(Pattern(sessionName = sessionName, roomKey = "")))
                            as MdnsWebSocketMeshSeam
                    val thirdSeam =
                        loom.weave(
                            Rendezvous.New(Pattern(sessionName = sessionName, roomKey = null)),
                        ) as MdnsWebSocketMeshSeam
                    assertSame(firstSeam, secondSeam)
                    assertSame(firstSeam, thirdSeam)
                    assertEquals(firstSeam.instanceId, secondSeam.instanceId)
                    assertEquals(firstSeam.instanceId, thirdSeam.instanceId)
                    assertEquals(1, loom.activeSeamsList.size)

                    firstSeam.close(CloseReason.Normal)
                    assertEquals(0, loom.activeSeamsList.size)

                    val rewoven =
                        loom.weave(Rendezvous.New(Pattern(sessionName = sessionName, roomKey = "")))
                            as MdnsWebSocketMeshSeam
                    try {
                        assertNotSame(firstSeam, rewoven)
                        assertNotEquals(firstSeam.instanceId, rewoven.instanceId)
                        assertEquals(1, loom.activeSeamsList.size)
                    } finally {
                        rewoven.close(CloseReason.Normal)
                    }
                } finally {
                    firstSeam.close(CloseReason.Normal)
                    loom.close()
                    LoopbackDiscoveryRegistry.clear()
                }
            }
        }

        test("stops outgoing dials when seam is closed before matching advertisement arrives.") {
            withContext(Dispatchers.Default) {
                LoopbackDiscoveryRegistry.clear()
                val deadPort = ServerSocket(0).use { it.localPort }
                val loom =
                    MdnsWebSocketMeshLoom(
                        selfPeerId = PeerId("client-closed-no-dial"),
                        useLoopbackRegistry = true,
                    )
                val sessionName = "lava:test:closed-no-dial"
                val pattern = LavaRendezvous.createPairingPattern(sessionName, "token-closed-no-dial")
                val seam = loom.weave(Rendezvous.New(pattern))
                val lateAd =
                    MDNSAdvertisement(
                        host = "127.0.0.1",
                        port = deadPort,
                        serverPeerId = PeerId("a-late-peer-1"),
                        sessionName = sessionName,
                        roomKey = pattern.roomKey,
                        wsPath = "/ws",
                        txtExtensions =
                            mapOf(
                                "session" to sessionName,
                                MDNS_TXT_INSTANCE to "late-inst-1",
                                "tlsPin" to loom.tlsIdentity.fingerprintSha256,
                            ),
                    )
                try {
                    seam.close(CloseReason.Normal)
                    val attemptsBefore = loom.outgoingDialAttemptCount.get()
                    LoopbackDiscoveryRegistry.register(lateAd)
                    delay(300)
                    assertEquals(attemptsBefore, loom.outgoingDialAttemptCount.get())
                } finally {
                    LoopbackDiscoveryRegistry.unregister(lateAd)
                    seam.close(CloseReason.Normal)
                    loom.close()
                    LoopbackDiscoveryRegistry.clear()
                }
            }
        }

        test("retires superseded instances without ping-pong and accepts genuinely newer instances.") {
            withContext(Dispatchers.Default) {
                LoopbackDiscoveryRegistry.clear()
                val loom =
                    MdnsWebSocketMeshLoom(
                        selfPeerId = PeerId("server-retire-test"),
                        useLoopbackRegistry = true,
                    )
                val sessionName = "lava:test:retire"
                val pattern = LavaRendezvous.createPairingPattern(sessionName, "token-retire")
                val seam = loom.weave(Rendezvous.New(pattern)) as MdnsWebSocketMeshSeam
                val peerA = PeerId("peer-a")
                val ws1 = FakeWebSocketSession()
                val ws2 = FakeWebSocketSession()
                val wsStale = FakeWebSocketSession()
                val ws3 = FakeWebSocketSession()
                try {
                    val pump1 = async { seam.handleIncomingConnection(peerA, ws1, "inst-1") }
                    until(5.seconds) { peerA in seam.peers.value && seam.linksCount == 1 }

                    val pump2 = async { seam.handleIncomingConnection(peerA, ws2, "inst-2") }
                    val ws1Reason = withTimeout(5.seconds) { ws1.closeReason.await() }
                    assertEquals(KtorCloseReason.Codes.NORMAL.code, ws1Reason?.code)
                    assertEquals(MDNS_CLOSE_SUPERSEDED_INSTANCE, ws1Reason?.message)
                    withTimeout(5.seconds) { pump1.await() }
                    until(5.seconds) { peerA in seam.peers.value && seam.linksCount == 1 }
                    assertTrue(ws2.isActive)
                    assertFalse(ws2.closeReason.isCompleted)

                    // Reconnecting retired inst-1 must be rejected without closing or replacing inst-2.
                    withTimeout(5.seconds) {
                        seam.handleIncomingConnection(peerA, wsStale, "inst-1")
                    }
                    val staleReason = withTimeout(5.seconds) { wsStale.closeReason.await() }
                    assertEquals(KtorCloseReason.Codes.NORMAL.code, staleReason?.code)
                    assertEquals(MDNS_CLOSE_SUPERSEDED_INSTANCE, staleReason?.message)
                    assertTrue(ws2.isActive)
                    assertFalse(ws2.closeReason.isCompleted)
                    assertTrue(peerA in seam.peers.value)
                    assertEquals(1, seam.linksCount)

                    // A genuinely newer inst-3 must still be accepted and replace inst-2 (ADR-0035).
                    val pump3 = async { seam.handleIncomingConnection(peerA, ws3, "inst-3") }
                    val ws2Reason = withTimeout(5.seconds) { ws2.closeReason.await() }
                    assertEquals(KtorCloseReason.Codes.NORMAL.code, ws2Reason?.code)
                    assertEquals(MDNS_CLOSE_SUPERSEDED_INSTANCE, ws2Reason?.message)
                    withTimeout(5.seconds) { pump2.await() }
                    until(5.seconds) { peerA in seam.peers.value && seam.linksCount == 1 }
                    assertTrue(ws3.isActive)
                    assertFalse(ws3.closeReason.isCompleted)

                    ws3.closeFromRemote()
                    withTimeout(5.seconds) { pump3.await() }
                } finally {
                    ws1.closeFromRemote()
                    ws2.closeFromRemote()
                    wsStale.closeFromRemote()
                    ws3.closeFromRemote()
                    seam.close(CloseReason.Normal)
                    loom.close()
                    LoopbackDiscoveryRegistry.clear()
                }
            }
        }

        @OptIn(ExperimentalEncodingApi::class)
        test("stops outgoing redial after server closes with Superseded by new instance session.") {
            withContext(Dispatchers.Default) {
                LoopbackDiscoveryRegistry.clear()
                val serverTls = generateDevTlsIdentity(subjectCommonName = "lava-supersede-test")
                val serverAccepted = CompletableDeferred<Unit>()
                val server =
                    embeddedServer(
                        factory = Netty,
                        configure = { tapTlsConnector(identity = serverTls, port = 0, host = "127.0.0.1") },
                        module = {
                            install(WebSockets)
                            routing {
                                get(KtorDeviceProof.NONCE_PATH) {
                                    call.respondText(
                                        Base64.UrlSafe.encode(ByteArray(32) { it.toByte() }),
                                        ContentType.Text.Plain,
                                    )
                                }
                                webSocket("/ws") {
                                    serverAccepted.complete(Unit)
                                    close(
                                        KtorCloseReason(
                                            KtorCloseReason.Codes.NORMAL,
                                            MDNS_CLOSE_SUPERSEDED_INSTANCE,
                                        ),
                                    )
                                }
                            }
                        },
                    )
                        .start(wait = false)
                val serverPort = server.engine.resolvedConnectors().first().port
                val loom =
                    MdnsWebSocketMeshLoom(
                        selfPeerId = PeerId("z-client-superseded"),
                        useLoopbackRegistry = true,
                    )
                val sessionName = "lava:test:superseded-stop"
                val pattern = LavaRendezvous.createPairingPattern(sessionName, "token-superseded-stop")
                val seam = loom.weave(Rendezvous.New(pattern))
                val peerAd =
                    MDNSAdvertisement(
                        host = "127.0.0.1",
                        port = serverPort,
                        serverPeerId = PeerId("a-server-superseded"),
                        sessionName = sessionName,
                        roomKey = pattern.roomKey,
                        wsPath = "/ws",
                        txtExtensions =
                            mapOf(
                                "session" to sessionName,
                                MDNS_TXT_INSTANCE to "srv-inst-1",
                                "tlsPin" to serverTls.fingerprintSha256,
                            ),
                    )
                try {
                    LoopbackDiscoveryRegistry.register(peerAd)
                    withTimeout(5.seconds) { serverAccepted.await() }
                    delay(500)
                    assertEquals(1L, loom.outgoingDialAttemptCount.get())
                } finally {
                    LoopbackDiscoveryRegistry.unregister(peerAd)
                    seam.close(CloseReason.Normal)
                    loom.close()
                    server.stop(gracePeriodMillis = 10, timeoutMillis = 100)
                    LoopbackDiscoveryRegistry.clear()
                }
            }
        }
    }
}
