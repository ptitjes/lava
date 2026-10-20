package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.net.DynamicCompositeLoom
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.LavaTag
import io.github.ptitjes.lava.di.JvmAppGraphs
import io.github.ptitjes.lava.net.NwPlatformLoom
import io.ktor.client.HttpClient
import kotlinx.coroutines.async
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
}
