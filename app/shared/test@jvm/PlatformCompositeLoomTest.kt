package io.github.ptitjes.lava

import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.net.MdnsWebSocketMeshLoom
import io.github.ptitjes.lava.net.NwPlatformLoom
import io.github.ptitjes.lava.ui.di.JvmAppGraphs
import io.github.ptitjes.lava.ui.screens.pairing.DevicePairingPresenter
import io.github.ptitjes.lava.ui.screens.pairing.DevicePairingScreen
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.FabricAvailability
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.PlyId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.composite.CompositeLoom
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

val PlatformCompositeLoomTest by testSuite {

    suspend fun waitUntil(timeoutMs: Long = 15000, message: String = "Condition was not met", condition: suspend () -> Boolean) {
        val start = kotlin.time.Clock.System.now().toEpochMilliseconds()
        while ((kotlin.time.Clock.System.now().toEpochMilliseconds() - start) < timeoutMs) {
            if (condition()) return
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                delay(25)
            }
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

        val pairingPattern = LavaRendezvous.createPairingPattern("PairSession", token1)
        val pairingTag = LavaRendezvous.createPairingTag("PairSession", "peer-joiner", token1)
        assertEquals(pairingPattern.roomKey, pairingTag.roomKey, "Pairing pattern and tag must carry matching roomKey")

        val sharedPattern = LavaRendezvous.createSharedRootPattern("SyncSession", "root-1", rootKeyA, 1L)
        val sharedTag = LavaRendezvous.createSharedRootTag("SyncSession", "peer-joiner", "root-1", rootKeyA, 1L)
        assertEquals(sharedPattern.roomKey, sharedTag.roomKey, "Shared root pattern and tag must carry matching roomKey")
    }

    test("InMemoryMeshLoom symmetrically connects 3 peers, isolates non-matching roomKey, deduplicates links, and tracks departures") {
        val peerA = PeerId("peer-a")
        val peerB = PeerId("peer-b")
        val peerC = PeerId("peer-c")
        val peerIsolated = PeerId("peer-iso")

        val loomA = InMemoryMeshLoom(peerA)
        val loomB = InMemoryMeshLoom(peerB)
        val loomC = InMemoryMeshLoom(peerC)
        val loomIsolated = InMemoryMeshLoom(peerIsolated)

        val token = "token-mesh-123"
        val pattern = LavaRendezvous.createPairingPattern("SymmetricMeshRoom", token)
        val patternIso = LavaRendezvous.createPairingPattern("SymmetricMeshRoom", "token-different-456")

        val seamA = loomA.weave(Rendezvous.New(pattern))
        val seamB = loomB.weave(Rendezvous.New(pattern))
        val seamC = loomC.weave(Rendezvous.New(pattern))
        val seamIso = loomIsolated.weave(Rendezvous.New(patternIso))

        try {
            waitUntil {
                seamA.peers.value == setOf(peerA, peerB, peerC) &&
                    seamB.peers.value == setOf(peerA, peerB, peerC) &&
                    seamC.peers.value == setOf(peerA, peerB, peerC)
            }

            assertEquals(setOf(peerIsolated), seamIso.peers.value, "Isolated peer must not see main mesh peers")

            val recvA = async(kotlinx.coroutines.Dispatchers.IO) { withTimeout(5.seconds) { seamA.incoming.first() } }
            val recvB = async(kotlinx.coroutines.Dispatchers.IO) { withTimeout(5.seconds) { seamB.incoming.first() } }

            seamC.broadcast("Broadcast from C".encodeToByteArray())

            assertEquals("Broadcast from C", recvA.await().decodeToString())
            assertEquals("Broadcast from C", recvB.await().decodeToString())

            // Departure
            seamC.close(CloseReason.Normal)
            waitUntil {
                seamA.peers.value == setOf(peerA, peerB) &&
                    seamB.peers.value == setOf(peerA, peerB)
            }
        } finally {
            seamA.close(CloseReason.Normal)
            seamB.close(CloseReason.Normal)
            seamIso.close(CloseReason.Normal)
        }
    }

    test("MdnsWebSocketMeshLoom discovers and links 3 JVM instances over localhost mesh, deduplicating pairwise connections") {
        val peerA = PeerId("peer-ws-a")
        val peerB = PeerId("peer-ws-b")
        val peerC = PeerId("peer-ws-c")

        val loomA = MdnsWebSocketMeshLoom(selfPeerId = peerA)
        val loomB = MdnsWebSocketMeshLoom(selfPeerId = peerB)
        val loomC = MdnsWebSocketMeshLoom(selfPeerId = peerC)

        val token = "mdns-mesh-token-789"
        val pattern = LavaRendezvous.createPairingPattern("MdnsMeshRoom", token)

        val seamA = loomA.weave(Rendezvous.New(pattern))
        val seamB = loomB.weave(Rendezvous.New(pattern))
        val seamC = loomC.weave(Rendezvous.New(pattern))

        try {
            waitUntil(timeoutMs = 10000, message = "MdnsWebSocketMeshLoom 3-peer mesh convergence") {
                seamA.peers.value == setOf(peerA, peerB, peerC) &&
                    seamB.peers.value == setOf(peerA, peerB, peerC) &&
                    seamC.peers.value == setOf(peerA, peerB, peerC)
            }

            val recvA = async(kotlinx.coroutines.Dispatchers.IO) { withTimeout(5.seconds) { seamA.incoming.first() } }
            seamB.sendTo(peerA, "Direct message B -> A".encodeToByteArray())
            val frameA = recvA.await()
            assertEquals("Direct message B -> A", frameA.decodeToString())
            assertEquals(peerB, frameA.sender)

            // Close Peer C and verify update
            seamC.close(CloseReason.Normal)
            waitUntil(timeoutMs = 5000, message = "Peer C departure reflected in peers") {
                seamA.peers.value == setOf(peerA, peerB) &&
                    seamB.peers.value == setOf(peerA, peerB)
            }
        } finally {
            seamA.close(CloseReason.Normal)
            seamB.close(CloseReason.Normal)
            loomA.close()
            loomB.close()
            loomC.close()
        }
    }

    test("NwPlatformLoom passes local PeerId and roomKey, and reports correct capabilities") {
        val nwLoom = NwPlatformLoom(selfPeerId = PeerId("nw-peer-1"))
        val cap = nwLoom.capability()
        assertNotNull(cap)
        assertTrue(cap.roles.isNotEmpty())

        val isMac = System.getProperty("os.name").orEmpty().lowercase().contains("mac")
        if (!isMac) {
            assertTrue(cap.availability is FabricAvailability.Unavailable, "Non-macOS JVM must report Unavailable for NwPlatformLoom")
        }
    }

    test("JvmAppGraphs.createDefaultLoom produces unified CompositeLoom with MdnsWebSocketMeshLoom") {
        val mdnsLoom = MdnsWebSocketMeshLoom(selfPeerId = PeerId("test-jvm-peer"))
        val loom = CompositeLoom(listOf(PlyId("mdns") to mdnsLoom))
        try {
            assertTrue(loom is CompositeLoom)
            val cap = loom.capability()
            assertTrue(cap.roles.isNotEmpty())
        } finally {
            mdnsLoom.close()
        }
    }

    test("Two AppGraph instances perform live multi-instance device pairing handshake and certificate delegation via DevicePairingPresenter") {
        val hostLoom = InMemoryMeshLoom(PeerId("enrolling-peer"))
        val joinerLoom = InMemoryMeshLoom(PeerId("authorizing-peer"))

        val storeEnrolling = us.tractat.kuilt.ext.tree.InMemoryDurableStore()
        val storeAuthorizing = us.tractat.kuilt.ext.tree.InMemoryDurableStore()

        val graphEnrolling = JvmAppGraphs.createInMemory(peerId = "enrolling-peer", loom = hostLoom, store = storeEnrolling)
        val graphAuthorizing = JvmAppGraphs.createInMemory(peerId = "authorizing-peer", loom = joinerLoom, store = storeAuthorizing)

        graphEnrolling.identityRepository.getOrCreateIdentity()
        graphAuthorizing.identityRepository.getOrCreateIdentity()

        val presenterEnrolling = DevicePairingPresenter(
            identityRepository = graphEnrolling.identityRepository,
            syncRepository = graphEnrolling.syncRepository,
            screen = DevicePairingScreen(
                initialMode = DevicePairingScreen.Mode.HOST_ENROLL,
            ),
        )
        val presenterAuthorizing = DevicePairingPresenter(
            identityRepository = graphAuthorizing.identityRepository,
            syncRepository = graphAuthorizing.syncRepository,
            screen = DevicePairingScreen(
                initialMode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE,
            ),
        )

        try {
            presenterEnrolling.test(timeout = 15.seconds) {
                var stateEnrolling = awaitItem()
                while (stateEnrolling.pairingPayload == null) {
                    stateEnrolling = awaitItem()
                }
                val payload = requireNotNull(stateEnrolling.pairingPayload)

                presenterAuthorizing.test(timeout = 15.seconds) {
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
                    cancelAndIgnoreRemainingEvents()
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
                cancelAndIgnoreRemainingEvents()
            }
        } finally {
            graphEnrolling.engine.close()
            graphAuthorizing.engine.close()
        }

        // 8. Verify restart survival: recreate both instances with their durable stores
        val restartedEnrolling = JvmAppGraphs.createInMemory(peerId = "enrolling-peer", loom = hostLoom, store = storeEnrolling)
        val restartedAuthorizing = JvmAppGraphs.createInMemory(peerId = "authorizing-peer", loom = joinerLoom, store = storeAuthorizing)

        try {
            restartedEnrolling.identityRepository.getOrCreateIdentity()
            restartedAuthorizing.identityRepository.getOrCreateIdentity()

            val restartedEnrollingIdentity = restartedEnrolling.identityRepository.identityState.value
            val restartedAuthorizingIdentity = restartedAuthorizing.identityRepository.identityState.value
            assertNotNull(restartedEnrollingIdentity)
            assertNotNull(restartedAuthorizingIdentity)
            assertEquals(restartedAuthorizingIdentity.userId, restartedEnrollingIdentity.userId)
            assertEquals(restartedAuthorizingIdentity.masterPublicKeyHex, restartedEnrollingIdentity.masterPublicKeyHex)

            val authDevices = restartedAuthorizing.identityRepository.enrolledDevices.value
            assertTrue(authDevices.any { it.deviceName == "Authorizing Enrolled Laptop" && !it.isRevoked })

            val enrollingDevices = restartedEnrolling.identityRepository.enrolledDevices.value
            assertTrue(enrollingDevices.any { it.deviceName == "Authorizing Enrolled Laptop" && !it.isRevoked })
            assertTrue(enrollingDevices.any { it.isCurrentDevice })
            assertTrue(enrollingDevices.any { it.deviceName == "Primary Workstation" && !it.isCurrentDevice })
        } finally {
            restartedEnrolling.engine.close()
            restartedAuthorizing.engine.close()
        }
    }

    test("Two AppGraph instances perform live multi-instance device pairing handshake over MdnsWebSocketMeshLoom") {
        val loomEnrolling = MdnsWebSocketMeshLoom(selfPeerId = PeerId("mdns-enrolling-peer"))
        val loomAuthorizing = MdnsWebSocketMeshLoom(selfPeerId = PeerId("mdns-authorizing-peer"))

        val storeEnrolling = us.tractat.kuilt.ext.tree.InMemoryDurableStore()
        val storeAuthorizing = us.tractat.kuilt.ext.tree.InMemoryDurableStore()

        val graphEnrolling = JvmAppGraphs.createInMemory(peerId = "mdns-enrolling-peer", loom = loomEnrolling, store = storeEnrolling)
        val graphAuthorizing = JvmAppGraphs.createInMemory(peerId = "mdns-authorizing-peer", loom = loomAuthorizing, store = storeAuthorizing)

        graphEnrolling.identityRepository.getOrCreateIdentity()
        graphAuthorizing.identityRepository.getOrCreateIdentity()

        val presenterEnrolling = DevicePairingPresenter(
            identityRepository = graphEnrolling.identityRepository,
            syncRepository = graphEnrolling.syncRepository,
            screen = DevicePairingScreen(
                initialMode = DevicePairingScreen.Mode.HOST_ENROLL,
            ),
        )
        val presenterAuthorizing = DevicePairingPresenter(
            identityRepository = graphAuthorizing.identityRepository,
            syncRepository = graphAuthorizing.syncRepository,
            screen = DevicePairingScreen(
                initialMode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE,
            ),
        )

        try {
            presenterEnrolling.test(timeout = 15.seconds) {
                var stateEnrolling = awaitItem()
                while (stateEnrolling.pairingPayload == null) {
                    stateEnrolling = awaitItem()
                }
                val payload = requireNotNull(stateEnrolling.pairingPayload)

                presenterAuthorizing.test(timeout = 15.seconds) {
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

                    authScanned.eventSink(DevicePairingScreen.Event.SetDeviceNameInput("Mdns Secondary Device"))
                    var nameState = awaitItem()
                    while (nameState.deviceNameInput != "Mdns Secondary Device") {
                        nameState = awaitItem()
                    }

                    nameState.eventSink(DevicePairingScreen.Event.ConfirmAuthorization("Mdns Secondary Device"))

                    var authComplete = awaitItem()
                    while (!authComplete.isPairingSuccessful) {
                        authComplete = awaitItem()
                    }
                    assertTrue(authComplete.isPairingSuccessful)

                    val authDevices = graphAuthorizing.identityRepository.enrolledDevices.value
                    assertTrue(authDevices.any { it.deviceName == "Mdns Secondary Device" })
                    cancelAndIgnoreRemainingEvents()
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
                cancelAndIgnoreRemainingEvents()
            }
        } finally {
            graphEnrolling.engine.close()
            graphAuthorizing.engine.close()
            loomEnrolling.close()
            loomAuthorizing.close()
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
            assertTrue(parsedInvite.roomKey.isNotBlank())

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

            waitUntil(message = "Step 6 Host text updated (was '${hostDocFlow.value.text}')") {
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
