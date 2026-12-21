package io.github.ptitjes.lava.ui

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.net.LoopbackDiscoveryRegistry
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
import java.io.IOException
import java.net.ConnectException
import java.net.ServerSocket
import java.net.SocketTimeoutException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.mdns.MDNSAdvertisement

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
}
