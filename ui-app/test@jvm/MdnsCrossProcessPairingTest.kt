package io.github.ptitjes.lava.ui

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.identity.DevicePairingState
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.net.MdnsWebSocketMeshLoom
import io.github.ptitjes.lava.ui.di.JvmAppGraphs
import io.kotest.assertions.nondeterministic.until
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.store.InMemoryDurableStore

val MdnsCrossProcessPairingTest by testSuite {
    test("discovers peers with long session and peer IDs over JmDNS without loopback registry.") {
        withContext(Dispatchers.Default) {
            val peerA = PeerId("kp-ViYW9RJv2LzgjpLRXsMB3A")
            val peerB = PeerId("kp-S2wTGotP7MsvkHNqREYFso")
            val loomA = MdnsWebSocketMeshLoom(selfPeerId = peerA, useLoopbackRegistry = false)
            val loomB = MdnsWebSocketMeshLoom(selfPeerId = peerB, useLoopbackRegistry = false)
            val token = "0123456789abcdef0123456789abcdef"
            val pattern = LavaRendezvous.createPairingPattern("lava:pairing:$token", token)
            val seamA = loomA.weave(Rendezvous.New(pattern))
            val seamB = loomB.weave(Rendezvous.New(pattern))
            try {
                until(10.seconds) { seamA.peers.value.size > 1 && seamB.peers.value.size > 1 }
                assertEquals(setOf(peerA, peerB), seamA.peers.value)
            } finally {
                seamA.close(CloseReason.Normal)
                seamB.close(CloseReason.Normal)
                loomA.close()
                loomB.close()
            }
        }
    }

    test("pairs two AppGraph instances over real JmDNS without loopback registry.") {
        withContext(Dispatchers.Default) {
            val loomEnrolling =
                MdnsWebSocketMeshLoom(
                    selfPeerId = PeerId("desktop-enrolling-12345678"),
                    useLoopbackRegistry = false,
                )
            val loomAuthorizing =
                MdnsWebSocketMeshLoom(
                    selfPeerId = PeerId("desktop-authorizing-87654321"),
                    useLoopbackRegistry = false,
                )
            val (graphEnrolling, appEnrolling) =
                JvmAppGraphs.createInMemory(
                    peerId = "desktop-enrolling-12345678",
                    loom = loomEnrolling,
                    store = InMemoryDurableStore(),
                )
            val (graphAuthorizing, appAuthorizing) =
                JvmAppGraphs.createInMemory(
                    peerId = "desktop-authorizing-87654321",
                    loom = loomAuthorizing,
                    store = InMemoryDurableStore(),
                )
            graphEnrolling.lifecycle.registerCloseable { appEnrolling.close() }
            graphAuthorizing.lifecycle.registerCloseable { appAuthorizing.close() }
            graphEnrolling.start()
            graphAuthorizing.start()
            try {
                graphAuthorizing.identityStore.getOrCreateIdentity()
                val payload = graphEnrolling.devicePairingCoordinator.generatePairingPayload(180)
                val hostSession =
                    graphEnrolling.devicePairingCoordinator.startPairingHostSession(
                        payload,
                        "Enrolling Desktop",
                    )
                // Allow the enrolling host to finish electing itself before the joiner dials.
                delay(5.seconds)
                val joinSession =
                    graphAuthorizing.devicePairingCoordinator.createPairingJoinerSession(payload)
                val waiting =
                    withTimeoutOrNull(10.seconds) {
                        joinSession.state.first {
                            it is DevicePairingState.WaitingForConfirmation ||
                                it is DevicePairingState.Failed ||
                                it is DevicePairingState.Cancelled
                        }
                    }
                assertTrue(
                    waiting is DevicePairingState.WaitingForConfirmation,
                    "Expected WaitingForConfirmation but got $waiting " +
                        "(current=${joinSession.state.value}, host=${hostSession.state.value})",
                )
                joinSession.confirmDelegation("Enrolling Desktop", waiting.sasCode)
                val result = joinSession.awaitCompletion(15.seconds)
                assertTrue(result.isSuccess, "Join failed: $result")
                assertNotNull(hostSession.awaitCompletion(15.seconds).getOrNull())
            } finally {
                graphEnrolling.close()
                graphAuthorizing.close()
            }
        }
    }
}
