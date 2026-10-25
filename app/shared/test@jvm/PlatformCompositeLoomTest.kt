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

    suspend fun waitUntil(timeoutMs: Long = 5000, message: String = "Condition was not met", condition: suspend () -> Boolean) {
        val mark = TimeSource.Monotonic.markNow()
        while (mark.elapsedNow().inWholeMilliseconds < timeoutMs) {
            if (condition()) return
            delay(10)
        }
        assertTrue(condition(), "$message within ${timeoutMs}ms")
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

    test("Embedded PeerHostServerLoom in JvmAppGraphs.createDefaultLoom admits SeamRooms across concurrent Shared Roots, multiple joiners, and Device Pairing over localhost WebSockets") {
        val dirHost = java.nio.file.Files.createTempDirectory("lava-ws-host").toFile().absolutePath
        val dirJoiner1 = java.nio.file.Files.createTempDirectory("lava-ws-joiner1").toFile().absolutePath
        val dirJoiner2 = java.nio.file.Files.createTempDirectory("lava-ws-joiner2").toFile().absolutePath

        val graphHost = JvmAppGraphs.create(dataDir = dirHost)
        val graphJoiner1 = JvmAppGraphs.create(dataDir = dirJoiner1)
        val graphJoiner2 = JvmAppGraphs.create(dataDir = dirJoiner2)

        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default + kotlinx.coroutines.SupervisorJob())

        try {
            val hostEndpoint = graphHost.localRendezvousEndpoint
            assertNotNull(hostEndpoint, "JvmAppGraphs.create must expose non-null localRendezvousEndpoint")
            assertTrue(hostEndpoint.startsWith("ws://127.0.0.1:") && hostEndpoint.endsWith("/ws"))

            val hostRoomFactory = us.tractat.kuilt.session.SeamRoomFactory.systemClock(
                loom = graphHost.loom,
                scope = scope,
            )
            val joiner1RoomFactory = us.tractat.kuilt.session.SeamRoomFactory.systemClock(
                loom = graphJoiner1.loom,
                scope = scope,
            )
            val joiner2RoomFactory = us.tractat.kuilt.session.SeamRoomFactory.systemClock(
                loom = graphJoiner2.loom,
                scope = scope,
            )

            // Host two concurrent Shared Roots on the same embedded Peer Host Endpoint
            val keyAlpha = ByteArray(32) { (it + 1).toByte() }
            val keyBeta = ByteArray(32) { (it + 101).toByte() }
            val patternAlpha = LavaRendezvous.createSharedRootPattern("lava:root:root-alpha", "root-alpha", keyAlpha, 1L)
            val patternBeta = LavaRendezvous.createSharedRootPattern("lava:root:root-beta", "root-beta", keyBeta, 1L)

            val hostRoomAlpha = hostRoomFactory.host(patternAlpha)
            val hostRoomBeta = hostRoomFactory.host(patternBeta)

            // Format and parse RootInviteState with hostPeerId for both roots
            val inviteUriAlpha = LavaRendezvous.formatRootInviteUri(
                rootId = "root-alpha",
                rootName = "Alpha Root",
                wsEndpoint = hostEndpoint,
                roomKey = requireNotNull(patternAlpha.roomKey),
                hostPeerId = graphHost.engine.peerId,
            )
            val inviteUriBeta = LavaRendezvous.formatRootInviteUri(
                rootId = "root-beta",
                rootName = "Beta Root",
                wsEndpoint = hostEndpoint,
                roomKey = requireNotNull(patternBeta.roomKey),
                hostPeerId = graphHost.engine.peerId,
            )

            val parsedAlpha = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUriAlpha))
            val parsedBeta = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUriBeta))
            assertEquals(graphHost.engine.peerId, parsedAlpha.hostPeerId)
            assertEquals(graphHost.engine.peerId, parsedBeta.hostPeerId)

            val existingAlpha = LavaRendezvous.createExistingRendezvous(parsedAlpha)
            val existingBeta = LavaRendezvous.createExistingRendezvous(parsedBeta)

            // Joiner 1 and Joiner 2 both join root-alpha concurrently; Joiner 2 also joins root-beta
            val joiner1RoomAlpha = joiner1RoomFactory.join(existingAlpha.tag)
            val joiner2RoomAlpha = joiner2RoomFactory.join(existingAlpha.tag)
            val joiner2RoomBeta = joiner2RoomFactory.join(existingBeta.tag)

            // Verify all peers are admitted to their respective rooms without stealing connections
            waitUntil {
                val alphaPeerIds = hostRoomAlpha.roster.value.map { it.id.value }.toSet()
                alphaPeerIds.contains(graphJoiner1.engine.peerId) && alphaPeerIds.contains(graphJoiner2.engine.peerId)
            }
            waitUntil {
                val betaPeerIds = hostRoomBeta.roster.value.map { it.id.value }.toSet()
                betaPeerIds.contains(graphJoiner2.engine.peerId) && !betaPeerIds.contains(graphJoiner1.engine.peerId)
            }
            waitUntil {
                val j1Roster = joiner1RoomAlpha.roster.value.map { it.id.value }.toSet()
                j1Roster.contains(graphHost.engine.peerId) && j1Roster.contains(graphJoiner2.engine.peerId)
            }

            // Verify Joiner 1 can leave and reconnect to root-alpha cleanly
            joiner1RoomAlpha.leave(us.tractat.kuilt.session.LeaveReason.Normal)
            waitUntil {
                hostRoomAlpha.roster.value.none { it.id.value == graphJoiner1.engine.peerId }
            }

            val joiner1RoomAlphaRejoined = joiner1RoomFactory.join(existingAlpha.tag)
            waitUntil {
                hostRoomAlpha.roster.value.any { it.id.value == graphJoiner1.engine.peerId }
            }

            joiner1RoomAlphaRejoined.leave(us.tractat.kuilt.session.LeaveReason.Normal)
            joiner2RoomAlpha.leave(us.tractat.kuilt.session.LeaveReason.Normal)
            joiner2RoomBeta.leave(us.tractat.kuilt.session.LeaveReason.Normal)
            hostRoomAlpha.leave(us.tractat.kuilt.session.LeaveReason.Normal)
            hostRoomBeta.leave(us.tractat.kuilt.session.LeaveReason.Normal)
        } finally {
            graphHost.engine.close()
            graphJoiner1.engine.close()
            graphJoiner2.engine.close()
        }
    }

    test("End-to-end two-instance shared editing over localhost WebSockets: Share Root -> Join Shared Root -> Open Document -> Concurrent Fugue Editing, FTS5/Backlinks Projection, & Live Presence Carets") {
        val dirHost = java.nio.file.Files.createTempDirectory("lava-e2e-host").toFile().absolutePath
        val dirJoiner = java.nio.file.Files.createTempDirectory("lava-e2e-joiner").toFile().absolutePath

        val graphHost = JvmAppGraphs.create(dataDir = dirHost)
        val graphJoiner = JvmAppGraphs.create(dataDir = dirJoiner)

        try {
            // 1. Host creates a Root and an initial Document
            val hostRoot = graphHost.treeRepository.createRoot("Shared Team Vault", rootId = "root-team-e2e")
            graphHost.treeRepository.createDocRef(
                rootId = hostRoot.rootId,
                docId = "doc-collab-1",
                name = "DesignDoc.md",
            )
            graphHost.documentRepository.insertText(
                rootId = hostRoot.rootId,
                docId = "doc-collab-1",
                offset = 0,
                text = "Hello",
            )

            // 2. Host shares the Root via SyncRepository.hostSharedRoot (as triggered by RootAccessPolicyPresenter)
            val inviteUri = graphHost.syncRepository.hostSharedRoot(hostRoot.rootId)
            val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))
            assertEquals("root-team-e2e", parsedInvite.rootId)
            assertEquals(graphHost.engine.peerId, parsedInvite.hostPeerId)
            assertTrue(parsedInvite.wsEndpoint.startsWith("ws://127.0.0.1:"))

            // 3. Joiner joins the Shared Root via SyncRepository.joinSharedRoot (as triggered by TreeNavigatorPresenter)
            val joinedRoot = graphJoiner.syncRepository.joinSharedRoot(parsedInvite)
            assertEquals("root-team-e2e", joinedRoot.rootId)
            assertTrue(joinedRoot.isShared)

            // 4. Verify DesignDoc.md replicates to Joiner's TreeRepository and its initial content converges
            val joinerTreeFlow = graphJoiner.treeRepository.observeTree(hostRoot.rootId)
            waitUntil(message = "Step 4 DesignDoc in tree") { joinerTreeFlow.value.any { it.name == "DesignDoc.md" } }

            // 5. Both Host and Joiner open DesignDoc.md in DocumentSession / DocumentEditorPresenter
            val handleHost = graphHost.documentRepository.acquireSession(hostRoot.rootId, "doc-collab-1")
            val handleJoiner = graphJoiner.documentRepository.acquireSession(hostRoot.rootId, "doc-collab-1")

            val hostDocFlow = graphHost.documentRepository.observeDocument(hostRoot.rootId, "doc-collab-1")
            val joinerDocFlow = graphJoiner.documentRepository.observeDocument(hostRoot.rootId, "doc-collab-1")
            val hostPresenceFlow = graphHost.documentRepository.observePresence("doc-collab-1")
            val joinerPresenceFlow = graphJoiner.documentRepository.observePresence("doc-collab-1")

            waitUntil(message = "Step 5 Joiner text == Hello") {
                joinerDocFlow.value.text == "Hello"
            }

            // 6. Joiner appends " World" and moves cursor to offset 11; Host observes live text and caret convergence
            graphJoiner.documentRepository.insertText(
                rootId = hostRoot.rootId,
                docId = "doc-collab-1",
                offset = 5,
                text = " World {?schema:mentions}TargetNote{/}",
            )
            graphJoiner.documentRepository.updateLocalCaret(
                docId = "doc-collab-1",
                offset = 11,
                selectionStart = 6,
                selectionEnd = 11,
            )

            waitUntil(message = "Step 6 Host text updated") {
                hostDocFlow.value.text == "Hello World {?schema:mentions}TargetNote{/}"
            }
            assertEquals("Hello World {?schema:mentions}TargetNote{/}", hostDocFlow.value.text)

            // Verify Host's FTS5 search index and Quad Store backlinks were updated by remote DocumentReplicator merge
            waitUntil(message = "Step 6 FTS5 search") {
                graphHost.searchRepository.search("World").any { it.docId == "doc-collab-1" }
            }
            waitUntil(message = "Step 6 Backlinks") {
                graphHost.searchRepository.getBacklinks("TargetNote").any { it.sourceDocId == "doc-collab-1" }
            }

            // Verify Host observes Joiner's live remote caret over PresenceChannel
            waitUntil(message = "Step 6 Host observes Joiner caret") {
                hostPresenceFlow.value.remoteCarets.any {
                    it.peerId == graphJoiner.engine.peerId && it.offset == 11 && it.selectionStart == 6 && it.selectionEnd == 11
                }
            }

            // 7. Host updates its local caret; Joiner observes Host's remote caret
            graphHost.documentRepository.updateLocalCaret(
                docId = "doc-collab-1",
                offset = 5,
            )
            waitUntil(message = "Step 7 Joiner observes Host caret") {
                joinerPresenceFlow.value.remoteCarets.any {
                    it.peerId == graphHost.engine.peerId && it.offset == 5
                }
            }

            // 8. Host creates a second document AFTER the room is connected, types into it, and Joiner opens it in EditorGridPresenter
            graphHost.treeRepository.createDocRef(
                rootId = hostRoot.rootId,
                docId = "doc-collab-2",
                name = "LateCreated.md",
            )
            graphHost.documentRepository.insertText(
                rootId = hostRoot.rootId,
                docId = "doc-collab-2",
                offset = 0,
                text = "Late document content",
            )

            waitUntil(message = "Step 8 LateCreated in tree") { joinerTreeFlow.value.any { it.name == "LateCreated.md" } }
            val joinerLateDocFlow = graphJoiner.documentRepository.observeDocument(hostRoot.rootId, "doc-collab-2")
            waitUntil(message = "Step 8 Joiner late doc text") {
                joinerLateDocFlow.value.text == "Late document content"
            }
            assertEquals("Late document content", joinerLateDocFlow.value.text)

            handleHost.close()
            handleJoiner.close()
        } finally {
            graphJoiner.engine.close()
            graphHost.engine.close()
        }
    }
}
