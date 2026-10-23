package io.github.ptitjes.lava

import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.net.DynamicCompositeLoom
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.LavaTag
import io.github.ptitjes.lava.net.NwPlatformLoom
import io.github.ptitjes.lava.ui.di.JvmAppGraphs
import io.github.ptitjes.lava.ui.screens.pairing.DevicePairingPresenter
import io.github.ptitjes.lava.ui.screens.pairing.DevicePairingScreen
import io.ktor.client.HttpClient
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import us.tractat.kuilt.core.FabricAvailability
import us.tractat.kuilt.core.InMemoryLoom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.PlyId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.websocket.KtorClientLoom
import us.tractat.kuilt.websocket.WebSocketAdvertisement
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

val PlatformCompositeLoomTest by testSuite {

    suspend fun waitUntil(timeoutMs: Long = 5000, condition: () -> Boolean) {
        val mark = TimeSource.Monotonic.markNow()
        while (mark.elapsedNow().inWholeMilliseconds < timeoutMs) {
            if (condition()) return
            delay(10)
        }
        assertTrue(condition(), "Condition was not met within ${timeoutMs}ms")
    }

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

        val graphHost = JvmAppGraphs.createInMemory(peerId = "host-peer", loom = hostLoom)
        val graphJoiner = JvmAppGraphs.createInMemory(peerId = "joiner-peer", loom = joinerLoom)

        try {
            val hostSeam = hostLoom.host(pattern)
            val joinerSeam = joinerLoom.join(tag)

            val hostReceivedDeferred = async {
                withTimeout(5.seconds) {
                    hostSeam.incoming.first()
                }
            }

            joinerSeam.broadcast("Hello from joiner over DynamicCompositeLoom".encodeToByteArray())
            val receivedBytes = hostReceivedDeferred.await()
            val receivedMsg = receivedBytes.decodeToString()

            assertEquals("Hello from joiner over DynamicCompositeLoom", receivedMsg)

            // Test non-matching roomKey isolation
            val mismatchTag = LavaTag(
                sessionName = "TestLavaRoom",
                peerKey = "peer-attacker",
                roomKey = "wrong-room-key",
            )
            assertFails {
                val badSeam = sharedMesh.join(mismatchTag)
            }
        } finally {
            graphHost.engine.close()
            graphJoiner.engine.close()
        }
    }

    test("DynamicCompositeLoom reports correct transport capabilities across all sub-plies") {
        val wsClientLoom = KtorClientLoom(HttpClient(), selfPeerId = PeerId("client-1"))
        val nwLoom = NwPlatformLoom()
        val memLoom = InMemoryLoom()

        val composite = DynamicCompositeLoom(
            listOf(
                PlyId("ws") to wsClientLoom,
                PlyId("nw") to nwLoom,
                PlyId("mem") to memLoom,
            )
        )

        val capability = composite.capability()
        assertNotNull(capability)
        assertTrue(capability.roles.isNotEmpty())

        // Verify NwPlatformLoom platform isolation behavior
        val isMac = System.getProperty("os.name").orEmpty().lowercase().contains("mac")
        val cap = nwLoom.capability()
        assertNotNull(cap)
        assertTrue(cap.roles.isNotEmpty())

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

        graphEnrolling.identityRepository.getOrCreateIdentity()
        graphAuthorizing.identityRepository.getOrCreateIdentity()

        val presenterEnrolling = DevicePairingPresenter(
            identityRepository = graphEnrolling.identityRepository,
            loom = hostLoom,
            screen = DevicePairingScreen(
                initialMode = DevicePairingScreen.Mode.HOST_ENROLL,
            ),
        )
        val presenterAuthorizing = DevicePairingPresenter(
            identityRepository = graphAuthorizing.identityRepository,
            loom = joinerLoom,
            screen = DevicePairingScreen(
                initialMode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE,
            ),
        )

        try {
            presenterEnrolling.test {
                var stateEnrolling = awaitItem()
                while (stateEnrolling.pairingPayload == null) {
                    stateEnrolling = awaitItem()
                }
                val payload = requireNotNull(stateEnrolling.pairingPayload)

                presenterAuthorizing.test {
                    var stateAuthorizing = awaitItem()
                    while (stateAuthorizing.mode != DevicePairingScreen.Mode.SCANNER_AUTHORIZE) {
                        stateAuthorizing = awaitItem()
                    }

                    stateAuthorizing.eventSink(DevicePairingScreen.Event.ScanQrPayload(payload.pairingUri))

                    var authScanned = awaitItem()
                    while (authScanned.scannedPayload == null || !authScanned.isSasValid) {
                        authScanned = awaitItem()
                    }
                    assertEquals(payload.deviceFingerprint, authScanned.targetDeviceFingerprint)

                    authScanned.eventSink(DevicePairingScreen.Event.SetDeviceNameInput("Authorizing Enrolled Laptop"))
                    var nameState = awaitItem()
                    while (nameState.deviceNameInput != "Authorizing Enrolled Laptop") {
                        nameState = awaitItem()
                    }

                    nameState.eventSink(DevicePairingScreen.Event.ConfirmAuthorization("Authorizing Enrolled Laptop"))

                    var authComplete = awaitItem()
                    while (!authComplete.isPairingSuccessful) {
                        authComplete = awaitItem()
                    }
                    assertTrue(authComplete.isPairingSuccessful)

                    val authDevices = graphAuthorizing.identityRepository.enrolledDevices.value
                    assertTrue(authDevices.any { it.deviceName == "Authorizing Enrolled Laptop" })
                }

                while (!stateEnrolling.isPairingSuccessful) {
                    stateEnrolling = awaitItem()
                }
                assertTrue(stateEnrolling.isPairingSuccessful)

                val enrollingIdentity = graphEnrolling.identityRepository.identityState.value
                val authorizingIdentity = graphAuthorizing.identityRepository.identityState.value
                assertNotNull(enrollingIdentity)
                assertNotNull(authorizingIdentity)
                assertEquals(authorizingIdentity.userId, enrollingIdentity.userId)
                assertEquals(authorizingIdentity.masterPublicKeyHex, enrollingIdentity.masterPublicKeyHex)
            }
        } finally {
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
            waitUntil { restartedEnrolling.identityRepository.enrolledDevices.value.isNotEmpty() }

            val authDevices = restartedAuthorizing.identityRepository.enrolledDevices.value
            assertTrue(authDevices.any { it.deviceName == "Authorizing Enrolled Laptop" && !it.isRevoked })

            val enrollingDevices = restartedEnrolling.identityRepository.enrolledDevices.value
            assertTrue(enrollingDevices.any { it.isCurrentDevice && it.deviceName == "Authorizing Enrolled Laptop" })
        } finally {
            restartedEnrolling.engine.close()
            restartedAuthorizing.engine.close()
        }
    }
}
