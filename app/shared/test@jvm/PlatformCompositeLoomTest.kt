package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.net.DynamicCompositeLoom
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.LavaTag
import io.github.ptitjes.lava.ui.di.JvmAppGraphs
import io.github.ptitjes.lava.net.NwPlatformLoom
import io.ktor.client.HttpClient
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import us.tractat.kuilt.core.FabricAvailability
import us.tractat.kuilt.core.InMemoryLoom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.PlyId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Tag
import us.tractat.kuilt.websocket.KtorClientLoom
import us.tractat.kuilt.websocket.WebSocketAdvertisement
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

val PlatformCompositeLoomTest by testSuite {

    test("LavaRendezvous derives deterministic roomKey bearer secrets for pairing and shared roots") {
        val token1 = "rendezvous-ephemeral-token-abc-123"
        val token2 = "rendezvous-ephemeral-token-xyz-789"

        val roomKey1 = LavaRendezvous.derivePairingRoomKey(token1)
        val roomKey1Again = LavaRendezvous.derivePairingRoomKey(token1)
        val roomKey2 = LavaRendezvous.derivePairingRoomKey(token2)

        assertTrue(roomKey1.isNotBlank())
        assertEquals(roomKey1, roomKey1Again, "Pairing roomKey derivation must be deterministic")
        assertNotEquals(roomKey1, roomKey2, "Different tokens must produce different roomKeys")

        val rootKeyA = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16)
        val rootKeyB = byteArrayOf(16, 15, 14, 13, 12, 11, 10, 9, 8, 7, 6, 5, 4, 3, 2, 1)

        val rootRoomKey1 = LavaRendezvous.deriveSharedRootRoomKey("root-1", rootKeyA, 1L)
        val rootRoomKey1Again = LavaRendezvous.deriveSharedRootRoomKey("root-1", rootKeyA, 1L)
        val rootRoomKeyEpoch2 = LavaRendezvous.deriveSharedRootRoomKey("root-1", rootKeyA, 2L)
        val rootRoomKeyOtherRoot = LavaRendezvous.deriveSharedRootRoomKey("root-2", rootKeyA, 1L)
        val rootRoomKeyOtherKey = LavaRendezvous.deriveSharedRootRoomKey("root-1", rootKeyB, 1L)

        assertEquals(rootRoomKey1, rootRoomKey1Again)
        assertNotEquals(rootRoomKey1, rootRoomKeyEpoch2, "Advancing key epoch must rotate roomKey bearer secret")
        assertNotEquals(rootRoomKey1, rootRoomKeyOtherRoot, "Different root must produce distinct roomKey")
        assertNotEquals(rootRoomKey1, rootRoomKeyOtherKey, "Different content key must produce distinct roomKey")

        // Test Pattern and Tag creation helpers
        val pairingPattern = LavaRendezvous.createPairingPattern("PairSession", token1)
        val pairingTag = LavaRendezvous.createPairingTag("PairSession", "peer-joiner", token1)
        assertEquals(pairingPattern.roomKey, pairingTag.roomKey, "Pairing pattern and tag must carry matching roomKey")

        val sharedPattern = LavaRendezvous.createSharedRootPattern("SyncSession", "root-1", rootKeyA, 1L)
        val sharedTag = LavaRendezvous.createSharedRootTag("SyncSession", "peer-joiner", "root-1", rootKeyA, 1L)
        assertEquals(sharedPattern.roomKey, sharedTag.roomKey, "Shared root pattern and tag must carry matching roomKey")
    }

    test("DynamicCompositeLoom dynamically seeds compatible plies for Rendezvous.New and Rendezvous.Existing") {
        val inMemoryHostLoom = InMemoryLoom()
        val wsClientLoom = KtorClientLoom(HttpClient(), selfPeerId = PeerId("client-1"))
        val nwLoom = NwPlatformLoom()

        val plies = listOf(
            PlyId("ws") to wsClientLoom,
            PlyId("nw") to nwLoom,
            PlyId("memory") to inMemoryHostLoom,
        )

        val dynamicLoom = DynamicCompositeLoom(plies)

        // Hosting Rendezvous.New should seed with non-client-only plies without throwing
        val pairingPattern = LavaRendezvous.createPairingPattern("DynamicHost", "token-123")
        val compatibleNew = dynamicLoom.selectCompatiblePlies(Rendezvous.New(pairingPattern))
        assertTrue(compatibleNew.none { it.first.value == "ws" }, "Hosting Rendezvous.New must not select client-only ws ply")
        assertTrue(compatibleNew.any { it.first.value == "memory" }, "Hosting Rendezvous.New must select memory ply")

        // Joining Rendezvous.Existing with WebSocketAdvertisement must select ws ply
        val wsAd = WebSocketAdvertisement(
            url = "ws://127.0.0.1:8080/sync",
            serverPeerId = PeerId("server-1"),
            sessionName = "WsSession",
            roomKey = "test-room",
        )
        val compatibleWs = dynamicLoom.selectCompatiblePlies(Rendezvous.Existing(wsAd))
        assertEquals(1, compatibleWs.size)
        assertEquals("ws", compatibleWs.first().first.value)

        // Joining Rendezvous.Existing with a LavaTag
        val lavaTag = LavaRendezvous.createPairingTag("DynamicSession", "peer-2", "token-123")
        val compatibleTag = dynamicLoom.selectCompatiblePlies(Rendezvous.Existing(lavaTag))
        assertTrue(compatibleTag.isNotEmpty())
    }

    test("Two AppGraph instances exchange live Seam frames over DynamicCompositeLoom with matching roomKey") {
        val sharedMesh = InMemoryLoom()

        val token = "pairing-handshake-secret-456"
        val pattern = LavaRendezvous.createPairingPattern("TestLavaRoom", token)
        val tag = LavaRendezvous.createPairingTag("TestLavaRoom", "peer-joiner", token)

        val hostPlies = listOf(
            PlyId("ws") to KtorClientLoom(HttpClient(), selfPeerId = PeerId("host-peer")),
            PlyId("memory") to sharedMesh,
        )
        val joinerPlies = listOf(
            PlyId("ws") to KtorClientLoom(HttpClient(), selfPeerId = PeerId("joiner-peer")),
            PlyId("memory") to sharedMesh,
        )

        val hostLoom = DynamicCompositeLoom(hostPlies)
        val joinerLoom = DynamicCompositeLoom(joinerPlies)

        val graph1 = JvmAppGraphs.createInMemory(peerId = "host-peer", loom = hostLoom)
        val graph2 = JvmAppGraphs.createInMemory(peerId = "joiner-peer", loom = joinerLoom)

        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                withTimeout(10.seconds) {
                    val hostSeamDeferred = async { hostLoom.weave(Rendezvous.New(pattern)) }
                    val joinerSeamDeferred = async { joinerLoom.weave(Rendezvous.Existing(tag)) }

                    val hostSeam = hostSeamDeferred.await()
                    val joinerSeam = joinerSeamDeferred.await()

                    assertNotNull(hostSeam)
                    assertNotNull(joinerSeam)

                    // Exchange live frames
                    val hostMsg = "HELLO_FROM_HOST"
                    val joinerMsg = "ACK_FROM_JOINER"

                    val joinerReceivedDeferred = async {
                        joinerSeam.incoming.first().decodeToString()
                    }

                    hostSeam.broadcast(hostMsg.encodeToByteArray())
                    val receivedAtJoiner = joinerReceivedDeferred.await()
                    assertEquals(hostMsg, receivedAtJoiner, "Joiner should receive frame broadcast by host")

                    val hostReceivedDeferred = async {
                        hostSeam.incoming.first().decodeToString()
                    }

                    joinerSeam.broadcast(joinerMsg.encodeToByteArray())
                    val receivedAtHost = hostReceivedDeferred.await()
                    assertEquals(joinerMsg, receivedAtHost, "Host should receive frame broadcast by joiner")

                    // Verify plies flow reconciled to full configured set after weave
                    assertEquals(hostPlies.size, hostLoom.pliesFlow.value.size)
                    assertEquals(joinerPlies.size, joinerLoom.pliesFlow.value.size)
                }
            }
        } finally {
            graph1.engine.close()
            graph2.engine.close()
        }
    }

    test("NwPlatformLoom capability correctly reflects native library availability") {
        val nwLoom = NwPlatformLoom()
        val cap = nwLoom.capability()
        assertNotNull(cap)
        assertTrue(cap.roles.isNotEmpty())

        val isMac = System.getProperty("os.name").orEmpty().lowercase().contains("mac")
        if (!isMac) {
            assertTrue(cap.availability is FabricAvailability.Unavailable, "Non-macOS JVM must report Unavailable for NwPlatformLoom")
        }
    }

    test("Two AppGraph instances perform live multi-instance device pairing handshake and certificate delegation via DevicePairingPresenter") {
        val sharedMesh = InMemoryLoom()

        val hostPlies = listOf(
            PlyId("ws") to KtorClientLoom(HttpClient(), selfPeerId = PeerId("host-peer")),
            PlyId("memory") to sharedMesh,
        )
        val joinerPlies = listOf(
            PlyId("ws") to KtorClientLoom(HttpClient(), selfPeerId = PeerId("joiner-peer")),
            PlyId("memory") to sharedMesh,
        )

        val hostLoom = DynamicCompositeLoom(hostPlies)
        val joinerLoom = DynamicCompositeLoom(joinerPlies)

        val storeEnrolling = us.tractat.kuilt.ext.tree.InMemoryDurableStore()
        val storeAuthorizing = us.tractat.kuilt.ext.tree.InMemoryDurableStore()

        val graphEnrolling = JvmAppGraphs.createInMemory(peerId = "enrolling-peer", loom = hostLoom, store = storeEnrolling)
        val graphAuthorizing = JvmAppGraphs.createInMemory(peerId = "authorizing-peer", loom = joinerLoom, store = storeAuthorizing)

        val presenterEnrolling = graphEnrolling.devicePairingPresenterFactory.create(
            io.github.ptitjes.lava.core.circuit.DevicePairingScreen(
                initialMode = io.github.ptitjes.lava.core.circuit.PairingMode.HOST_ENROLL,
            ),
        )
        val presenterAuthorizing = graphAuthorizing.devicePairingPresenterFactory.create(
            io.github.ptitjes.lava.core.circuit.DevicePairingScreen(
                initialMode = io.github.ptitjes.lava.core.circuit.PairingMode.SCANNER_AUTHORIZE,
            ),
        )

        val scopeEnrolling = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        val scopeAuthorizing = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

        suspend fun waitUntil(timeoutMs: Long = 10000, condition: () -> Boolean) {
            val mark = kotlin.time.TimeSource.Monotonic.markNow()
            while (mark.elapsedNow().inWholeMilliseconds < timeoutMs) {
                if (condition()) return
                kotlinx.coroutines.delay(20)
            }
            assertTrue(condition(), "Condition was not met within ${timeoutMs}ms")
        }

        try {
            val stateEnrolling = presenterEnrolling.present(scopeEnrolling)
            val stateAuthorizing = presenterAuthorizing.present(scopeAuthorizing)

            waitUntil { stateEnrolling.value.pairingPayload != null }
            val payload = stateEnrolling.value.pairingPayload!!

            stateAuthorizing.value.eventSink(io.github.ptitjes.lava.core.circuit.DevicePairingUiEvent.ScanQrPayload(payload.pairingUri))

            waitUntil {
                stateAuthorizing.value.scannedPayload != null &&
                    stateAuthorizing.value.sasCode == payload.sasCode &&
                    stateAuthorizing.value.targetDeviceFingerprint == payload.deviceFingerprint &&
                    stateAuthorizing.value.isSasValid
            }
            assertEquals(payload.sasCode, stateAuthorizing.value.sasCode)
            assertEquals(payload.deviceFingerprint, stateAuthorizing.value.targetDeviceFingerprint)

            stateAuthorizing.value.eventSink(io.github.ptitjes.lava.core.circuit.DevicePairingUiEvent.SetDeviceNameInput("Authorizing Enrolled Laptop"))
            stateAuthorizing.value.eventSink(io.github.ptitjes.lava.core.circuit.DevicePairingUiEvent.ConfirmAuthorization("Authorizing Enrolled Laptop"))

            waitUntil { stateEnrolling.value.isPairingSuccessful }
            assertTrue(stateEnrolling.value.isPairingSuccessful)

            waitUntil { stateAuthorizing.value.isPairingSuccessful }
            assertTrue(stateAuthorizing.value.isPairingSuccessful)

            val authDevices = graphAuthorizing.identityRepository.enrolledDevices.value
            assertTrue(authDevices.any { it.deviceName == "Authorizing Enrolled Laptop" })

            val enrollingIdentity = graphEnrolling.identityRepository.identityState.value
            val authorizingIdentity = graphAuthorizing.identityRepository.identityState.value
            assertNotNull(enrollingIdentity)
            assertNotNull(authorizingIdentity)
            assertEquals(authorizingIdentity.userId, enrollingIdentity.userId)
            assertEquals(authorizingIdentity.masterPublicKeyHex, enrollingIdentity.masterPublicKeyHex)
        } finally {
            scopeEnrolling.cancel()
            scopeAuthorizing.cancel()
            graphEnrolling.engine.close()
            graphAuthorizing.engine.close()
        }

        // 8. Verify restart survival: recreate both instances with their durable stores
        val restartedEnrolling = JvmAppGraphs.createInMemory(peerId = "enrolling-peer", loom = hostLoom, store = storeEnrolling)
        val restartedAuthorizing = JvmAppGraphs.createInMemory(peerId = "authorizing-peer", loom = joinerLoom, store = storeAuthorizing)

        try {
            waitUntil { restartedEnrolling.identityRepository.identityState.value != null }
            waitUntil { restartedAuthorizing.identityRepository.identityState.value != null }

            val restartedEnrollingIdentity = restartedEnrolling.identityRepository.identityState.value
            val restartedAuthorizingIdentity = restartedAuthorizing.identityRepository.identityState.value
            assertNotNull(restartedEnrollingIdentity)
            assertNotNull(restartedAuthorizingIdentity)
            assertEquals(restartedAuthorizingIdentity.userId, restartedEnrollingIdentity.userId)
            assertEquals(restartedAuthorizingIdentity.masterPublicKeyHex, restartedEnrollingIdentity.masterPublicKeyHex)

            waitUntil { restartedAuthorizing.identityRepository.enrolledDevices.value.isNotEmpty() }
            val authDevices = restartedAuthorizing.identityRepository.enrolledDevices.value
            assertTrue(authDevices.any { it.deviceName == "Authorizing Enrolled Laptop" && !it.isRevoked })

            waitUntil { restartedEnrolling.identityRepository.enrolledDevices.value.isNotEmpty() }
            val enrollingDevices = restartedEnrolling.identityRepository.enrolledDevices.value
            assertTrue(enrollingDevices.any { it.isCurrentDevice && it.deviceName == "Authorizing Enrolled Laptop" })
        } finally {
            restartedEnrolling.engine.close()
            restartedAuthorizing.engine.close()
        }
    }
}
