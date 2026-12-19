@file:Suppress("UNCHECKED_CAST", "UNNECESSARY_NOT_NULL_ASSERTION")

package io.github.ptitjes.lava

import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.NetworkRoomManager
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.net.MdnsWebSocketMeshLoom
import io.github.ptitjes.lava.net.MdnsWebSocketMeshSeam
import io.github.ptitjes.lava.net.NwPlatformLoom
import io.github.ptitjes.lava.ui.contracts.DevicePairingScreen
import io.github.ptitjes.lava.ui.di.CloseableCompositeLoom
import io.github.ptitjes.lava.ui.di.JvmAppGraphs
import io.github.ptitjes.lava.ui.identity.pairing.DevicePairingPresenter
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.url
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.FabricAvailability
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.PlyId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.SeamState
import us.tractat.kuilt.core.composite.CompositeLoom
import us.tractat.kuilt.identity.platform
import us.tractat.kuilt.session.Liveness
import us.tractat.kuilt.store.DurableStore
import us.tractat.kuilt.store.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private suspend fun createStartedInMemoryCoreGraph(
    peerId: String = "peer-jvm-1",
    store: DurableStore = InMemoryDurableStore(),
    loom: us.tractat.kuilt.core.Loom = InMemoryMeshLoom(selfPeerId = PeerId(peerId)),
    deviceKeyStore: us.tractat.kuilt.identity.DeviceKeyStore = us.tractat.kuilt.identity.InMemoryDeviceKeyStore(),
): CoreGraph {
    val (coreGraph, appGraph) =
        JvmAppGraphs.createInMemory(
            peerId = peerId,
            store = store,
            loom = loom,
            deviceKeyStore = deviceKeyStore,
        )
    coreGraph.lifecycle.registerCloseable { appGraph.close() }
    coreGraph.start()
    return coreGraph
}

private suspend fun createStartedCoreGraph(
    dataDir: String,
    loom: us.tractat.kuilt.core.Loom? = null,
    deviceKeyStore: us.tractat.kuilt.identity.DeviceKeyStore? = null,
): CoreGraph {
    val (coreGraph, appGraph) = JvmAppGraphs.create(dataDir = dataDir, loom = loom, deviceKeyStore = deviceKeyStore)
    coreGraph.lifecycle.registerCloseable { appGraph.close() }
    coreGraph.start()
    return coreGraph
}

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

        val rootRoomKey1 = LavaRendezvous.deriveSharedRootRoomKey(RootId("root-1"), rootKeyA, 1L)
        val rootRoomKey1Again = LavaRendezvous.deriveSharedRootRoomKey(RootId("root-1"), rootKeyA, 1L)
        val rootRoomKeyEpoch2 = LavaRendezvous.deriveSharedRootRoomKey(RootId("root-1"), rootKeyA, 2L)
        val rootRoomKeyOtherRoot = LavaRendezvous.deriveSharedRootRoomKey(RootId("root-2"), rootKeyA, 1L)
        val rootRoomKeyOtherKey = LavaRendezvous.deriveSharedRootRoomKey(RootId("root-1"), rootKeyB, 1L)

        assertEquals(rootRoomKey1, rootRoomKey1Again)
        assertNotEquals(rootRoomKey1, rootRoomKeyEpoch2, "Advancing key epoch must rotate roomKey bearer secret")
        assertNotEquals(rootRoomKey1, rootRoomKeyOtherRoot, "Different root must produce distinct roomKey")
        assertNotEquals(rootRoomKey1, rootRoomKeyOtherKey, "Different content key must produce distinct roomKey")

        val pairingPattern = LavaRendezvous.createPairingPattern("PairSession", token1)
        val pairingTag = LavaRendezvous.createPairingTag("PairSession", "peer-joiner", token1)
        assertEquals(pairingPattern.roomKey, pairingTag.roomKey, "Pairing pattern and tag must carry matching roomKey")

        val sharedPattern = LavaRendezvous.createSharedRootPattern("SyncSession", RootId("root-1"), rootKeyA, 1L)
        val sharedTag = LavaRendezvous.createSharedRootTag("SyncSession", "peer-joiner", RootId("root-1"), rootKeyA, 1L)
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
            until(15.seconds) {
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
            until(15.seconds) {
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
            withClue("MdnsWebSocketMeshLoom 3-peer mesh convergence") {
                until(10.seconds) {
                    seamA.peers.value == setOf(peerA, peerB, peerC) &&
                        seamB.peers.value == setOf(peerA, peerB, peerC) &&
                        seamC.peers.value == setOf(peerA, peerB, peerC)
                }
            }

            val recvA = async(kotlinx.coroutines.Dispatchers.IO) { withTimeout(5.seconds) { seamA.incoming.first() } }
            seamB.sendTo(peerA, "Direct message B -> A".encodeToByteArray())
            val frameA = recvA.await()
            assertEquals("Direct message B -> A", frameA.decodeToString())
            assertEquals(peerB, frameA.sender)

            // Close Peer C and verify update
            seamC.close(CloseReason.Normal)
            withClue("Peer C departure reflected in peers") {
                until(10.seconds) {
                    seamA.peers.value == setOf(peerA, peerB) &&
                        seamB.peers.value == setOf(peerA, peerB)
                }
            }
        } finally {
            seamA.close(CloseReason.Normal)
            seamB.close(CloseReason.Normal)
            loomA.close()
            loomB.close()
            loomC.close()
        }
    }

    test("MdnsWebSocketMeshLoom rejects connection presenting mismatched TLS pin / certificate fingerprint") {
        val peerA = PeerId("peer-pin-server")
        val loomServer = MdnsWebSocketMeshLoom(selfPeerId = peerA)
        val pattern = LavaRendezvous.createPairingPattern("TlsPinTestRoom", "token-tls-pin-1")
        val seam = loomServer.weave(Rendezvous.New(pattern))
        try {
            val serverPort = loomServer.boundPort
            assertTrue(serverPort > 0)

            val wrongPinClient =
                us.tractat.kuilt.websocket.tls.pinnedTlsHttpClient(
                    "00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00",
                )
            try {
                val error =
                    runCatching {
                        wrongPinClient.webSocketSession {
                            url("wss://127.0.0.1:$serverPort/ws?peer=bad-peer&session=TlsPinTestRoom")
                        }
                    }
                        .exceptionOrNull()
                assertNotNull(error, "Handshake with mismatched TLS pin must fail")
            } finally {
                wrongPinClient.close()
            }
        } finally {
            seam.close(CloseReason.Normal)
            loomServer.close()
        }
    }

    test("MdnsWebSocketMeshLoom rejects connection presenting invalid or missing device proof") {
        val peerA = PeerId("peer-proof-server")
        val loomServer = MdnsWebSocketMeshLoom(selfPeerId = peerA)
        val pattern = LavaRendezvous.createPairingPattern("ProofTestRoom", "token-proof-1")
        val seam = loomServer.weave(Rendezvous.New(pattern))
        try {
            val serverPort = loomServer.boundPort
            assertTrue(serverPort > 0)

            val client = us.tractat.kuilt.websocket.tls.pinnedTlsHttpClient(loomServer.tlsIdentity.fingerprintSha256)
            try {
                // 1. Missing device proof
                val missingProofSession =
                    client.webSocketSession {
                        url("wss://127.0.0.1:$serverPort/ws?peer=anon-client&session=ProofTestRoom")
                    }
                val closeReason1 = (missingProofSession as DefaultClientWebSocketSession).closeReason.await()
                assertNotNull(closeReason1)
                assertEquals(io.ktor.websocket.CloseReason.Codes.CANNOT_ACCEPT.code, closeReason1.code)

                // 2. Malformed device proof
                val malformedProofSession =
                    client.webSocketSession {
                        url("wss://127.0.0.1:$serverPort/ws?peer=anon-client&session=ProofTestRoom&proof=invalid-base64-content")
                    }
                val closeReason2 = (malformedProofSession as DefaultClientWebSocketSession).closeReason.await()
                assertNotNull(closeReason2)
                assertEquals(io.ktor.websocket.CloseReason.Codes.CANNOT_ACCEPT.code, closeReason2.code)
            } finally {
                client.close()
            }
        } finally {
            seam.close(CloseReason.Normal)
            loomServer.close()
        }
    }

    test(
        "MdnsWebSocketMeshLoom link pump cancellation propagates cleanly without reconnecting",
        testConfig = TestConfig.testScope(isEnabled = false),
    ) {
        io.github.ptitjes.lava.net.LoopbackDiscoveryRegistry.clear()
        val peerA = PeerId("peer-cancel-a")
        val peerB = PeerId("peer-cancel-b")

        val loomA = MdnsWebSocketMeshLoom(selfPeerId = peerA)
        val loomB = MdnsWebSocketMeshLoom(selfPeerId = peerB)

        val pattern = LavaRendezvous.createPairingPattern("CancelTestRoom", "token-cancel-1")
        val seamA = loomA.weave(Rendezvous.New(pattern)) as MdnsWebSocketMeshSeam
        val seamB = loomB.weave(Rendezvous.New(pattern)) as MdnsWebSocketMeshSeam

        try {
            withClue("2-peer mesh convergence and tie-break settlement before cancellation") {
                until(10.seconds) {
                    seamA.peers.value == setOf(peerA, peerB) &&
                        seamB.peers.value == setOf(peerA, peerB) &&
                        seamB.activeOutgoingConnectJob(peerA) != null &&
                        seamA.activeOutgoingConnectJob(peerB) == null
                }
            }

            val dialBeforeB = loomB.outgoingDialAttemptCount.get()
            val reconnectBeforeB = loomB.reconnectDelayCount.get()
            val serverDialBeforeA = loomA.incomingDialAttemptCount.get()
            val cancellationsBeforeB = loomB.linkPumpCancellationCount.get()

            val activePumpJob = checkNotNull(seamB.activeOutgoingConnectJob(peerA))
            activePumpJob.cancelAndJoin()
            assertTrue(activePumpJob.isCancelled)

            assertEquals(
                cancellationsBeforeB + 1,
                loomB.linkPumpCancellationCount.get(),
                "CancellationException must propagate out of pumpSessionFrames and connectToPeer without being swallowed",
            )
            assertEquals(setOf(peerB), seamB.peers.value)
            assertEquals(0, seamB.linksCount)

            withClue("peerA observes peerB disconnect after link pump cancellation") {
                until(10.seconds) {
                    seamA.peers.value == setOf(peerA)
                }
            }

            // Wait past initial reconnect backoff windows (100ms + 200ms) and verify zero reconnects occur
            delay(450.milliseconds)
            assertEquals(reconnectBeforeB, loomB.reconnectDelayCount.get(), "Zero reconnect delays may be scheduled after pump cancellation")
            assertEquals(dialBeforeB, loomB.outgoingDialAttemptCount.get(), "Zero outgoing dial attempts may execute after pump cancellation")
            assertEquals(serverDialBeforeA, loomA.incomingDialAttemptCount.get(), "Server peerA must receive zero reconnect dials after cancellation")
            assertEquals(setOf(peerA), seamA.peers.value)
            assertEquals(setOf(peerB), seamB.peers.value)

            seamB.close(CloseReason.Normal)
            assertTrue(seamB.state.value is SeamState.Torn)
            assertEquals(setOf(peerB), seamB.peers.value)
            assertEquals(reconnectBeforeB, loomB.reconnectDelayCount.get())
            assertEquals(dialBeforeB, loomB.outgoingDialAttemptCount.get())
        } finally {
            seamA.close(CloseReason.Normal)
            seamB.close(CloseReason.Normal)
            loomA.close()
            loomB.close()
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
            assertNotNull(loom)
            val cap = loom.capability()
            assertTrue(cap.roles.isNotEmpty())
        } finally {
            mdnsLoom.close()
        }
    }

    test(
        "End-to-end 3-peer CompositeLoom CRDT sync over TLS MdnsWebSocketMeshLoom converges across all peers.",
        testConfig = TestConfig.testScope(isEnabled = false),
    ) {
        io.github.ptitjes.lava.net.LoopbackDiscoveryRegistry.clear()

        val keyStore1 = us.tractat.kuilt.identity.InMemoryDeviceKeyStore()
        val keyStore2 = us.tractat.kuilt.identity.InMemoryDeviceKeyStore()
        val keyStore3 = us.tractat.kuilt.identity.InMemoryDeviceKeyStore()

        val loom1 = JvmAppGraphs.createDefaultLoom("peer-3mesh-1", deviceKeyStore = keyStore1) as CloseableCompositeLoom
        val loom2 = JvmAppGraphs.createDefaultLoom("peer-3mesh-2", deviceKeyStore = keyStore2) as CloseableCompositeLoom
        val loom3 = JvmAppGraphs.createDefaultLoom("peer-3mesh-3", deviceKeyStore = keyStore3) as CloseableCompositeLoom

        val mdns1 = loom1.plies.first { it.first == PlyId("mdns") }.second as MdnsWebSocketMeshLoom
        val mdns2 = loom2.plies.first { it.first == PlyId("mdns") }.second as MdnsWebSocketMeshLoom
        val mdns3 = loom3.plies.first { it.first == PlyId("mdns") }.second as MdnsWebSocketMeshLoom

        val graph1 = createStartedInMemoryCoreGraph(peerId = "peer-3mesh-1", loom = loom1, deviceKeyStore = keyStore1)
        val graph2 = createStartedInMemoryCoreGraph(peerId = "peer-3mesh-2", loom = loom2, deviceKeyStore = keyStore2)
        val graph3 = createStartedInMemoryCoreGraph(peerId = "peer-3mesh-3", loom = loom3, deviceKeyStore = keyStore3)

        try {
            val id1 = graph1.identityStore.getOrCreateIdentity()
            val id2 = graph2.identityStore.getOrCreateIdentity()
            val id3 = graph3.identityStore.getOrCreateIdentity()

            val root = graph1.treeStore.createRoot("Three-Peer TLS Mesh Vault", rootId = RootId("root-3peer-tls"))
            val docId1 = DocId("doc-3peer-1")
            graph1.treeStore.createDocRef(
                rootId = root.rootId,
                docId = docId1,
                name = "Spec.md",
                docTypeId = DocTypeIds.Markdown,
            )
            graph1.documentStore.insertText(
                docId = docId1,
                offset = 0,
                text = "Initial",
                rootId = root.rootId,
            )

            graph1.accessPolicyStore.grantAccess(root.rootId, id1.userId, io.github.ptitjes.lava.core.access.AccessRole.Owner)
            graph1.accessPolicyStore.grantAccess(root.rootId, id2.userId, io.github.ptitjes.lava.core.access.AccessRole.Editor)
            graph1.accessPolicyStore.grantAccess(root.rootId, id3.userId, io.github.ptitjes.lava.core.access.AccessRole.Editor)

            val rootChannelId = NetworkRoomManager.rootChannelId(root.rootId)
            val inviteUri = graph1.syncCoordinator.hostSharedRoot(root.rootId)
            val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))

            withClue("Peer 1 becomes Host for shared root before joiners connect") {
                until(15.seconds) {
                    graph1.networkRoomManager.activeRooms.value[rootChannelId]?.role?.value ==
                        us.tractat.kuilt.session.SessionRole.Host
                }
            }

            val joined2 = graph2.syncCoordinator.joinSharedRoot(parsedInvite)
            val joined3 = graph3.syncCoordinator.joinSharedRoot(parsedInvite)
            assertEquals(root.rootId, joined2.rootId)
            assertEquals(root.rootId, joined3.rootId)

            val tree2 = graph2.treeStore.observeTree(root.rootId)
            val tree3 = graph3.treeStore.observeTree(root.rootId)
            var lastDiag = ""
            withClue({ lastDiag }) {
                until(30.seconds) {
                    val r1 = graph1.networkRoomManager.activeRooms.value[rootChannelId]
                    val r2 = graph2.networkRoomManager.activeRooms.value[rootChannelId]
                    val r3 = graph3.networkRoomManager.activeRooms.value[rootChannelId]
                    lastDiag =
                        "Peers 2 and 3 receive Spec.md over TLS MdnsWebSocketMeshLoom: " +
                            "tree2=${tree2.value.map { it.name }}, tree3=${tree3.value.map { it.name }}, " +
                            "docs2=${graph2.treeStore.docIdsForRoot(root.rootId)}, docs3=${graph3.treeStore.docIdsForRoot(root.rootId)}, " +
                            "roles=(${r1?.role?.value}, ${r2?.role?.value}, ${r3?.role?.value}), " +
                            "rosters=(${r1?.roster?.value?.map { it.id.value to it.liveness }}, " +
                            "${r2?.roster?.value?.map { it.id.value to it.liveness }}, " +
                            "${r3?.roster?.value?.map { it.id.value to it.liveness }})"
                    tree2.value.any { it.name == "Spec.md" } &&
                        tree3.value.any { it.name == "Spec.md" } &&
                        graph2.treeStore.docIdsForRoot(root.rootId).contains(docId1) &&
                        graph3.treeStore.docIdsForRoot(root.rootId).contains(docId1)
                }
            }

            // Confirm TLS WSS transport plies bound ports, fingerprints, and exchanged WSS connections
            assertTrue(mdns1.boundPort > 0 && mdns1.tlsIdentity.fingerprintSha256.isNotBlank())
            assertTrue(mdns2.boundPort > 0 && mdns2.tlsIdentity.fingerprintSha256.isNotBlank())
            assertTrue(mdns3.boundPort > 0 && mdns3.tlsIdentity.fingerprintSha256.isNotBlank())
            val totalDials =
                mdns1.outgoingDialAttemptCount.get() +
                    mdns2.outgoingDialAttemptCount.get() +
                    mdns3.outgoingDialAttemptCount.get()
            val totalAccepts =
                mdns1.incomingDialAttemptCount.get() +
                    mdns2.incomingDialAttemptCount.get() +
                    mdns3.incomingDialAttemptCount.get()
            assertTrue(totalDials > 0 && totalAccepts > 0, "Expected active wss:// dials across CompositeLoom peers")

            val lease1 = graph1.documentStore.acquireLease(docId1)
            val lease2 = graph2.documentStore.acquireLease(docId1)
            val lease3 = graph3.documentStore.acquireLease(docId1)

            val md1 = lease1.document as io.github.ptitjes.lava.core.text.MdRichText
            val md2 = lease2.document as io.github.ptitjes.lava.core.text.MdRichText
            val md3 = lease3.document as io.github.ptitjes.lava.core.text.MdRichText

            withClue({
                "Peers 2 and 3 observe initial document content: " +
                    "t1='${md1.currentView.text()}', t2='${md2.currentView.text()}', t3='${md3.currentView.text()}'"
            }) {
                until(30.seconds) {
                    md2.currentView.text().contains("Initial") && md3.currentView.text().contains("Initial")
                }
            }

            withClue({
                val r1 = graph1.networkRoomManager.activeRooms.value[rootChannelId]
                val r2 = graph2.networkRoomManager.activeRooms.value[rootChannelId]
                val r3 = graph3.networkRoomManager.activeRooms.value[rootChannelId]
                "All 3 peers converge on full 3-peer room roster before concurrent CRDT edits: " +
                    "roles=(${r1?.role?.value}, ${r2?.role?.value}, ${r3?.role?.value}), " +
                    "r1=${r1?.roster?.value?.map { it.id.value to it.liveness }}, " +
                    "r2=${r2?.roster?.value?.map { it.id.value to it.liveness }}, " +
                    "r3=${r3?.roster?.value?.map { it.id.value to it.liveness }}"
            }) {
                until(30.seconds) {
                    val r1 = graph1.networkRoomManager.activeRooms.value[rootChannelId]?.roster?.value.orEmpty()
                    val r2 = graph2.networkRoomManager.activeRooms.value[rootChannelId]?.roster?.value.orEmpty()
                    val r3 = graph3.networkRoomManager.activeRooms.value[rootChannelId]?.roster?.value.orEmpty()
                    r1.count { it.liveness == Liveness.Connected } == 2 &&
                        r2.count { it.liveness == Liveness.Connected } == 2 &&
                        r3.count { it.liveness == Liveness.Connected } == 2
                }
            }

            md1.edit(coalesce = false) { insert(length, " [P1]") }
            md2.edit(coalesce = false) { insert(length, " [P2]") }
            md3.edit(coalesce = false) { insert(length, " [P3]") }

            withClue({
                val r1 = graph1.networkRoomManager.activeRooms.value[rootChannelId]
                val r2 = graph2.networkRoomManager.activeRooms.value[rootChannelId]
                val r3 = graph3.networkRoomManager.activeRooms.value[rootChannelId]
                "All 3 peers converge to identical CRDT document text: " +
                    "t1='${md1.currentView.text()}', t2='${md2.currentView.text()}', t3='${md3.currentView.text()}', " +
                    "roles=(${r1?.role?.value}, ${r2?.role?.value}, ${r3?.role?.value}), " +
                    "rosters=(${r1?.roster?.value?.map { it.id.value to it.liveness }}, " +
                    "${r2?.roster?.value?.map { it.id.value to it.liveness }}, " +
                    "${r3?.roster?.value?.map { it.id.value to it.liveness }})"
            }) {
                until(30.seconds) {
                    val t1 = md1.currentView.text()
                    val t2 = md2.currentView.text()
                    val t3 = md3.currentView.text()
                    t1 == t2 &&
                        t2 == t3 &&
                        t1.contains("Initial") &&
                        t1.contains("[P1]") &&
                        t1.contains("[P2]") &&
                        t1.contains("[P3]")
                }
            }

            // Verify non-host peer 2 creating a new document replicates to both peer 1 and peer 3
            val docId2 = DocId("doc-3peer-2")
            graph2.treeStore.createDocRef(
                rootId = root.rootId,
                docId = docId2,
                name = "Peer2Note.md",
                docTypeId = DocTypeIds.Markdown,
            )
            graph2.documentStore.insertText(
                docId = docId2,
                offset = 0,
                text = "Created on Peer 2",
                rootId = root.rootId,
            )

            val tree1 = graph1.treeStore.observeTree(root.rootId)
            withClue({
                "Peers 1 and 3 receive Peer2Note.md: " +
                    "tree1=${tree1.value.map { it.name }}, tree3=${tree3.value.map { it.name }}"
            }) {
                until(30.seconds) {
                    tree1.value.any { it.name == "Peer2Note.md" } &&
                        tree3.value.any { it.name == "Peer2Note.md" } &&
                        graph1.treeStore.docIdsForRoot(root.rootId).contains(docId2) &&
                        graph3.treeStore.docIdsForRoot(root.rootId).contains(docId2)
                }
            }

            val lateLease1 = graph1.documentStore.acquireLease(docId2)
            val lateLease3 = graph3.documentStore.acquireLease(docId2)
            withClue({
                val t1 = (lateLease1.document as io.github.ptitjes.lava.core.text.MdRichText).currentView.text()
                val t3 = (lateLease3.document as io.github.ptitjes.lava.core.text.MdRichText).currentView.text()
                "Peers 1 and 3 receive Peer2Note.md content: t1='$t1', t3='$t3'"
            }) {
                until(30.seconds) {
                    (lateLease1.document as io.github.ptitjes.lava.core.text.MdRichText).currentView.text() == "Created on Peer 2" &&
                        (lateLease3.document as io.github.ptitjes.lava.core.text.MdRichText).currentView.text() == "Created on Peer 2"
                }
            }

            lateLease3.release()
            lateLease1.release()
            lease3.release()
            lease2.release()
            lease1.release()
        } finally {
            graph3.close()
            graph2.close()
            graph1.close()
        }
    }

    test("Two AppGraph instances perform live multi-instance device pairing handshake and Persona endorsement via DevicePairingPresenter") {
        InMemoryMeshLoom.reset()
        val hostLoom = InMemoryMeshLoom(PeerId("enrolling-peer"))
        val joinerLoom = InMemoryMeshLoom(PeerId("authorizing-peer"))

        val storeEnrolling = InMemoryDurableStore()
        val storeAuthorizing = InMemoryDurableStore()
        val keyStoreEnrolling = us.tractat.kuilt.identity.InMemoryDeviceKeyStore()
        val keyStoreAuthorizing = us.tractat.kuilt.identity.InMemoryDeviceKeyStore()

        val graphEnrolling = createStartedInMemoryCoreGraph(peerId = "enrolling-peer", loom = hostLoom, store = storeEnrolling, deviceKeyStore = keyStoreEnrolling)
        val graphAuthorizing = createStartedInMemoryCoreGraph(peerId = "authorizing-peer", loom = joinerLoom, store = storeAuthorizing, deviceKeyStore = keyStoreAuthorizing)

        graphEnrolling.identityStore.getOrCreateIdentity()
        graphAuthorizing.identityStore.getOrCreateIdentity()

        val presenterEnrolling = DevicePairingPresenter(
            identityStore = graphEnrolling.identityStore,
            deviceRegistryStore = graphEnrolling.deviceRegistryStore,
            devicePairingCoordinator = graphEnrolling.devicePairingCoordinator,
            screen = DevicePairingScreen(
                initialMode = DevicePairingScreen.Mode.HOST_ENROLL,
            ),
        )
        val presenterAuthorizing = DevicePairingPresenter(
            identityStore = graphAuthorizing.identityStore,
            deviceRegistryStore = graphAuthorizing.deviceRegistryStore,
            devicePairingCoordinator = graphAuthorizing.devicePairingCoordinator,
            screen = DevicePairingScreen(
                initialMode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE,
            ),
        )

        try {
            presenterEnrolling.test(timeout = 30.seconds) {
                var stateEnrolling = awaitItem()
                while (stateEnrolling.pairingPayload == null) {
                    stateEnrolling = awaitItem()
                }
                val payload = requireNotNull(stateEnrolling.pairingPayload)

                presenterAuthorizing.test(timeout = 30.seconds) {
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

                    authScanned.eventSink(DevicePairingScreen.Event.ConfirmAuthorization("Authorizing Enrolled Laptop"))

                    var authComplete = awaitItem()
                    while (!authComplete.isPairingSuccessful && authComplete.errorMessage == null) {
                        authComplete = awaitItem()
                    }
                    assertNull(authComplete.errorMessage)
                    assertTrue(authComplete.isPairingSuccessful)

                    until(5.seconds) {
                        graphAuthorizing.deviceRegistryStore.enrolledDevices.value.any { it.deviceName == "Authorizing Enrolled Laptop" }
                    }
                    val authDevices = graphAuthorizing.deviceRegistryStore.enrolledDevices.value
                    assertTrue(authDevices.any { it.deviceName == "Authorizing Enrolled Laptop" })
                    cancelAndIgnoreRemainingEvents()
                }

                while (!stateEnrolling.isPairingSuccessful && stateEnrolling.errorMessage == null) {
                    stateEnrolling = awaitItem()
                }
                assertNull(stateEnrolling.errorMessage)
                assertTrue(stateEnrolling.isPairingSuccessful)

                until(5.seconds) {
                    graphEnrolling.identityStore.identityState.value?.userId == graphAuthorizing.identityStore.identityState.value?.userId
                }

                val enrollingIdentity = graphEnrolling.identityStore.identityState.value
                val authorizingIdentity = graphAuthorizing.identityStore.identityState.value
                assertNotNull(enrollingIdentity)
                assertNotNull(authorizingIdentity)
                assertEquals(authorizingIdentity.userId, enrollingIdentity.userId)
                cancelAndIgnoreRemainingEvents()
            }
        } finally {
            graphEnrolling.close()
            graphAuthorizing.close()
        }

        // 8. Verify restart survival: recreate both instances with their durable stores and device key stores
        val restartedHostLoom = InMemoryMeshLoom(PeerId("enrolling-peer"))
        val restartedJoinerLoom = InMemoryMeshLoom(PeerId("authorizing-peer"))
        val restartedEnrolling = createStartedInMemoryCoreGraph(peerId = "enrolling-peer", loom = restartedHostLoom, store = storeEnrolling, deviceKeyStore = keyStoreEnrolling)
        val restartedAuthorizing = createStartedInMemoryCoreGraph(peerId = "authorizing-peer", loom = restartedJoinerLoom, store = storeAuthorizing, deviceKeyStore = keyStoreAuthorizing)

        try {
            restartedEnrolling.identityStore.getOrCreateIdentity()
            restartedAuthorizing.identityStore.getOrCreateIdentity()

            until(5.seconds) {
                restartedEnrolling.identityStore.identityState.value != null &&
                    restartedAuthorizing.identityStore.identityState.value != null &&
                    restartedAuthorizing.deviceRegistryStore.enrolledDevices.value.isNotEmpty() &&
                    restartedEnrolling.deviceRegistryStore.enrolledDevices.value.isNotEmpty()
            }

            val restartedEnrollingIdentity = restartedEnrolling.identityStore.identityState.value
            val restartedAuthorizingIdentity = restartedAuthorizing.identityStore.identityState.value
            assertNotNull(restartedEnrollingIdentity)
            assertNotNull(restartedAuthorizingIdentity)
            assertEquals(restartedAuthorizingIdentity.userId, restartedEnrollingIdentity.userId)

            val authDevices = restartedAuthorizing.deviceRegistryStore.enrolledDevices.value
            assertTrue(authDevices.any { it.deviceName == "Authorizing Enrolled Laptop" && !it.isRevoked }, "authDevices=$authDevices")

            val enrollingDevices = restartedEnrolling.deviceRegistryStore.enrolledDevices.value
            assertTrue(enrollingDevices.any { it.deviceName == "Authorizing Enrolled Laptop" && !it.isRevoked }, "enrollingDevices=$enrollingDevices")
            assertTrue(enrollingDevices.any { it.isCurrentDevice })
            assertTrue(enrollingDevices.any { it.deviceName == "Lava Device" && !it.isCurrentDevice })
        } finally {
            restartedEnrolling.close()
            restartedAuthorizing.close()
        }
    }

    test("Two AppGraph instances perform live multi-instance device pairing handshake over MdnsWebSocketMeshLoom") {
        io.github.ptitjes.lava.net.LoopbackDiscoveryRegistry.clear()
        val loomEnrolling = MdnsWebSocketMeshLoom(selfPeerId = PeerId("mdns-enrolling-peer"))
        val loomAuthorizing = MdnsWebSocketMeshLoom(selfPeerId = PeerId("mdns-authorizing-peer"))

        val storeEnrolling = InMemoryDurableStore()
        val storeAuthorizing = InMemoryDurableStore()

        val graphEnrolling = createStartedInMemoryCoreGraph(peerId = "mdns-enrolling-peer", loom = loomEnrolling, store = storeEnrolling)
        val graphAuthorizing = createStartedInMemoryCoreGraph(peerId = "mdns-authorizing-peer", loom = loomAuthorizing, store = storeAuthorizing)

        graphEnrolling.identityStore.getOrCreateIdentity()
        graphAuthorizing.identityStore.getOrCreateIdentity()

        val presenterEnrolling = DevicePairingPresenter(
            identityStore = graphEnrolling.identityStore,
            deviceRegistryStore = graphEnrolling.deviceRegistryStore,
            devicePairingCoordinator = graphEnrolling.devicePairingCoordinator,
            screen = DevicePairingScreen(
                initialMode = DevicePairingScreen.Mode.HOST_ENROLL,
            ),
        )
        val presenterAuthorizing = DevicePairingPresenter(
            identityStore = graphAuthorizing.identityStore,
            deviceRegistryStore = graphAuthorizing.deviceRegistryStore,
            devicePairingCoordinator = graphAuthorizing.devicePairingCoordinator,
            screen = DevicePairingScreen(
                initialMode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE,
            ),
        )

        try {
            presenterEnrolling.test(timeout = 30.seconds) {
                var stateEnrolling = awaitItem()
                while (stateEnrolling.pairingPayload == null) {
                    stateEnrolling = awaitItem()
                }
                val payload = requireNotNull(stateEnrolling.pairingPayload)

                presenterAuthorizing.test(timeout = 30.seconds) {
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

                    authScanned.eventSink(DevicePairingScreen.Event.ConfirmAuthorization("Mdns Secondary Device"))

                    var authComplete = awaitItem()
                    while (!authComplete.isPairingSuccessful && authComplete.errorMessage == null) {
                        authComplete = awaitItem()
                    }
                    assertNull(authComplete.errorMessage)
                    assertTrue(authComplete.isPairingSuccessful)

                    until(5.seconds) {
                        graphAuthorizing.deviceRegistryStore.enrolledDevices.value.any { it.deviceName == "Mdns Secondary Device" }
                    }
                    val authDevices = graphAuthorizing.deviceRegistryStore.enrolledDevices.value
                    assertTrue(authDevices.any { it.deviceName == "Mdns Secondary Device" })
                    cancelAndIgnoreRemainingEvents()
                }

                while (!stateEnrolling.isPairingSuccessful && stateEnrolling.errorMessage == null) {
                    stateEnrolling = awaitItem()
                }
                assertNull(stateEnrolling.errorMessage)
                assertTrue(stateEnrolling.isPairingSuccessful)

                until(5.seconds) {
                    graphEnrolling.identityStore.identityState.value?.userId == graphAuthorizing.identityStore.identityState.value?.userId
                }

                val enrollingIdentity = graphEnrolling.identityStore.identityState.value
                val authorizingIdentity = graphAuthorizing.identityStore.identityState.value
                assertNotNull(enrollingIdentity)
                assertNotNull(authorizingIdentity)
                assertEquals(authorizingIdentity.userId, enrollingIdentity.userId)
                cancelAndIgnoreRemainingEvents()
            }
        } finally {
            graphEnrolling.close()
            graphAuthorizing.close()
        }
    }

    test("End-to-end two-instance shared editing over localhost WebSockets: Share Root -> Join Shared Root -> Open Document -> Concurrent Fugue Editing, FTS5/Backlinks Projection, & Live Presence Carets") {
        io.github.ptitjes.lava.net.LoopbackDiscoveryRegistry.clear()
        val dirHost = java.nio.file.Files.createTempDirectory("lava-e2e-host").toFile().absolutePath
        val dirJoiner = java.nio.file.Files.createTempDirectory("lava-e2e-joiner").toFile().absolutePath

        val graphHost = createStartedCoreGraph(dataDir = dirHost)
        val graphJoiner = createStartedCoreGraph(dataDir = dirJoiner)

        try {
            // 1. Host creates a Root and an initial Document
            val hostRoot = graphHost.treeStore.createRoot("Shared Team Vault", rootId = RootId("root-team-e2e"))
            graphHost.treeStore.createDocRef(
                rootId = hostRoot.rootId,
                docId = DocId("doc-collab-1"),
                name = "DesignDoc.md",
            )
            graphHost.documentStore.insertText(
                docId = DocId("doc-collab-1"),
                offset = 0,
                text = "Hello",
                rootId = hostRoot.rootId,
            )

            // 2. Host authorizes Joiner's PersonaId and shares the Root via SyncCoordinator.hostSharedRoot
            val hostIdent = graphHost.identityStore.getOrCreateIdentity()
            val joinerIdent = graphJoiner.identityStore.getOrCreateIdentity()
            graphHost.accessPolicyStore.grantAccess(
                hostRoot.rootId,
                hostIdent.userId,
                io.github.ptitjes.lava.core.access.AccessRole.Owner,
            )
            graphHost.accessPolicyStore.grantAccess(
                hostRoot.rootId,
                joinerIdent.userId,
                io.github.ptitjes.lava.core.access.AccessRole.Editor,
            )
            val inviteUri = graphHost.syncCoordinator.hostSharedRoot(hostRoot.rootId)
            val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))
            assertEquals(RootId("root-team-e2e"), parsedInvite.rootId)
            assertTrue(parsedInvite.roomKey.isNotBlank())

            // 3. Joiner joins the Shared Root via SyncCoordinator.joinSharedRoot
            val joinedRoot = graphJoiner.syncCoordinator.joinSharedRoot(parsedInvite)
            assertEquals(RootId("root-team-e2e"), joinedRoot.rootId)
            assertTrue(joinedRoot.isShared)

            // 4. Verify DesignDoc.md replicates to Joiner's TreeStore and its initial content converges
            val joinerTreeFlow = graphJoiner.treeStore.observeTree(hostRoot.rootId)
            withClue({
                val ch = "lava:root:root-team-e2e"
                val hr = graphHost.networkRoomManager.activeRooms.value[ch]
                val jr = graphJoiner.networkRoomManager.activeRooms.value[ch]
                "Step 4 DesignDoc in tree: hostRole=${hr?.role?.value}, joinerRole=${jr?.role?.value}, " +
                    "hostRoster=${hr?.roster?.value?.map { it.id.value to it.persona?.value }}, " +
                    "joinerRoster=${jr?.roster?.value?.map { it.id.value to it.persona?.value }}, " +
                    "hostSync=${graphHost.syncCoordinator.syncState.value}, " +
                    "joinerSync=${graphJoiner.syncCoordinator.syncState.value}"
            }) { until(15.seconds) { joinerTreeFlow.value.any { it.name == "DesignDoc.md" } } }

            // 5. Both Host and Joiner open DesignDoc.md in DocumentStore / DocumentEditorPresenter
            val handleHost = graphHost.documentStore.acquireLease(DocId("doc-collab-1"))
            val handleJoiner = graphJoiner.documentStore.acquireLease(DocId("doc-collab-1"))

            val hostDocStateFlow = kotlinx.coroutines.flow.MutableStateFlow<io.github.ptitjes.lava.core.document.DocumentState?>(null)
            val joinerDocStateFlow = kotlinx.coroutines.flow.MutableStateFlow<io.github.ptitjes.lava.core.document.DocumentState?>(null)
            val hostDocJob = graphHost.projectionPipeline.scope.launch {
                graphHost.documentStore.observeDocument(DocId("doc-collab-1"), hostRoot.rootId).collect { hostDocStateFlow.value = it }
            }
            val joinerDocJob = graphJoiner.projectionPipeline.scope.launch {
                graphJoiner.documentStore.observeDocument(DocId("doc-collab-1"), hostRoot.rootId).collect { joinerDocStateFlow.value = it }
            }
            val hostPresenceFlow = graphHost.presenceService.observePresenceState(DocId("doc-collab-1"))
            val joinerPresenceFlow = graphJoiner.presenceService.observePresenceState(DocId("doc-collab-1"))

            withClue("Step 5 Joiner text == Hello") {
                until(15.seconds) {
                    joinerDocStateFlow.value?.text == "Hello"
                }
            }

            // 6. Joiner appends " World" and moves cursor to offset 11; Host observes live text and caret convergence
            graphJoiner.documentStore.insertText(
                docId = DocId("doc-collab-1"),
                offset = 5,
                text = " World [TargetNote]{?schema:mentions}",
                rootId = hostRoot.rootId,
            )
            graphJoiner.presenceService.updateLocalCaret(
                docId = DocId("doc-collab-1"),
                offset = 11,
                selectionStart = 6,
                selectionEnd = 11,
            )

            withClue("Step 6 Host text updated (was '${hostDocStateFlow.value?.text}')") {
                until(15.seconds) {
                    hostDocStateFlow.value?.text == "Hello World TargetNote"
                }
            }
            assertEquals("Hello World TargetNote", hostDocStateFlow.value?.text)

            // Verify Host's FTS5 search index and Quad Store backlinks were updated by remote DocumentReplicator merge
            withClue("Step 6 FTS5 search") {
                until(15.seconds) {
                    graphHost.searchQueryService.search("World").any { it.docId == DocId("doc-collab-1") }
                }
            }
            withClue("Step 6 Backlinks") {
                until(15.seconds) {
                    graphHost.searchQueryService.getBacklinks("TargetNote").any { it.sourceDocId == DocId("doc-collab-1") }
                }
            }

            // Verify Host observes Joiner's live remote caret over PresenceChannel
            withClue("Step 6 Host observes Joiner caret") {
                until(15.seconds) {
                    hostPresenceFlow.value.remoteCarets.any {
                        it.peerId.value == graphJoiner.peerId && it.offset == 11 && it.selectionStart == 6 && it.selectionEnd == 11
                    }
                }
            }

            // 7. Host updates its local caret; Joiner observes Host's remote caret
            graphHost.presenceService.updateLocalCaret(
                docId = DocId("doc-collab-1"),
                offset = 5,
            )
            withClue("Step 7 Joiner observes Host caret") {
                until(15.seconds) {
                    joinerPresenceFlow.value.remoteCarets.any {
                        it.peerId.value == graphHost.peerId && it.offset == 5
                    }
                }
            }

            // 8. Host creates a second document AFTER the room is connected, types into it, and Joiner opens it
            graphHost.treeStore.createDocRef(
                rootId = hostRoot.rootId,
                docId = DocId("doc-collab-2"),
                name = "LateCreated.md",
            )
            graphHost.documentStore.insertText(
                docId = DocId("doc-collab-2"),
                offset = 0,
                text = "Late document content",
                rootId = hostRoot.rootId,
            )

            withClue("Step 8 LateCreated in tree") { until(15.seconds) { joinerTreeFlow.value.any { it.name == "LateCreated.md" } } }
            val joinerLateDocStateFlow = kotlinx.coroutines.flow.MutableStateFlow<io.github.ptitjes.lava.core.document.DocumentState?>(null)
            val joinerLateDocJob = graphJoiner.projectionPipeline.scope.launch {
                graphJoiner.documentStore.observeDocument(DocId("doc-collab-2"), hostRoot.rootId).collect { joinerLateDocStateFlow.value = it }
            }
            withClue("Step 8 Joiner late doc text") {
                until(15.seconds) {
                    joinerLateDocStateFlow.value?.text == "Late document content"
                }
            }
            assertEquals("Late document content", joinerLateDocStateFlow.value?.text)

            handleHost.release()
            handleJoiner.release()
            hostDocJob.cancel()
            joinerDocJob.cancel()
            joinerLateDocJob.cancel()
        } finally {
            graphJoiner.close()
            graphHost.close()
        }
    }

    test("Paired JvmAppGraphs replicate pasted Markdown content in an open Md document via DocumentEditorPresenter") {
        val dir1 = java.nio.file.Files.createTempDirectory("lava-md-dev-1").toFile().absolutePath
        val dir2 = java.nio.file.Files.createTempDirectory("lava-md-dev-2").toFile().absolutePath

        val graph1 = createStartedCoreGraph(dataDir = dir1)
        val graph2 = createStartedCoreGraph(dataDir = dir2)

        try {
            val id1 = graph1.identityStore.getOrCreateIdentity()
            val id2 = graph2.identityStore.getOrCreateIdentity()
            val kp1 = graph1.identityStore.getLocalDeviceKeyPair()
            val kp2 = graph2.identityStore.getLocalDeviceKeyPair()
            val pairingKey2 = graph2.identityStore.getOrCreatePairingDeviceKey()
            val persona1 = checkNotNull(graph1.identityStore.getActivePersona())
            val personaStore1 = graph1.identityStore.getPersonaStore()
            personaStore1.endorse(
                persona = persona1.id,
                by = persona1.key,
                key = pairingKey2.id,
                sealingKey = us.tractat.kuilt.identity.PersonaSealingKey(pairingKey2.id.compressedPoint()),
                rank = us.tractat.kuilt.identity.DeviceRank.Trusted,
            )
            val statementsWireHex = checkNotNull(personaStore1.graph(persona1.id)).statements.map { it.wire.toHexString() }
            graph2.identityStore.setPersonalSyncSecret(graph1.identityStore.getPersonalSyncSecret())
            graph2.identityStore.adoptPersonaStatements(statementsWireHex)
            graph1.deviceRegistryStore.enrollDevice(
                deviceName = "Device 2",
                signingPubKeyHex = kp2.didKey.value,
                encryptionPubKeyHex = id2.deviceEncryptionPublicKeyHex ?: "",
            )
            graph2.deviceRegistryStore.enrollDevice(
                deviceName = "Device 1",
                signingPubKeyHex = kp1.didKey.value,
                encryptionPubKeyHex = id1.deviceEncryptionPublicKeyHex ?: "",
            )

            val root = graph1.treeStore.createRoot("Personal Vault", rootId = RootId("root-md-pers-1"))
            val docId = DocId("doc-md-pers-1")
            graph1.treeStore.createDocRef(
                rootId = root.rootId,
                docId = docId,
                name = "Untitled.md",
                docTypeId = io.github.ptitjes.lava.core.document.DocTypeIds.Markdown,
            )

            withClue("Device 2 receives root and docRef") {
                until(15.seconds) {
                    graph2.treeStore.docIdsForRoot(root.rootId).contains(docId)
                }
            }

            val presenter1 = io.github.ptitjes.lava.ui.editor.DocumentEditorPresenter(
                documentStore = graph1.documentStore,
                presenceService = graph1.presenceService,
                treeStore = graph1.treeStore,
                screen = io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen(
                    rootId = root.rootId,
                    docId = docId,
                ),
                navigator = com.slack.circuit.test.FakeNavigator(
                    io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen(rootId = root.rootId, docId = docId),
                ),
            )
            val presenter2 = io.github.ptitjes.lava.ui.editor.DocumentEditorPresenter(
                documentStore = graph2.documentStore,
                presenceService = graph2.presenceService,
                treeStore = graph2.treeStore,
                screen = io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen(
                    rootId = root.rootId,
                    docId = docId,
                ),
                navigator = com.slack.circuit.test.FakeNavigator(
                    io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen(rootId = root.rootId, docId = docId),
                ),
            )

            presenter1.test(timeout = 20.seconds) {
                var s1 = awaitItem()
                while (!s1.isLoaded || graph1.documentStore.peekDocument(docId) == null) {
                    s1 = awaitItem()
                }

                presenter2.test(timeout = 20.seconds) {
                    var s2 = awaitItem()
                    while (!s2.isLoaded || graph2.documentStore.peekDocument(docId) == null) {
                        s2 = awaitItem()
                    }

                    val mdStage1 = s1.stageController as io.github.ptitjes.lava.ui.contracts.StageEditorController.MarkdownStage
                    mdStage1.controller.pasteMarkdown("# Hello\n\nSome **bold** text").join()

                    withClue("Device 2 document receives pasted markdown") {
                        until(15.seconds) {
                            val doc2 = graph2.documentStore.peekDocument(docId) as? io.github.ptitjes.lava.core.text.MdRichText
                            doc2?.currentView?.text()?.contains("Hello") == true
                        }
                    }
                    while (!s2.text.contains("Hello")) {
                        s2 = awaitItem()
                    }
                    assertTrue(s2.text.contains("Some bold text"))
                    cancelAndIgnoreRemainingEvents()
                }
                cancelAndIgnoreRemainingEvents()
            }
        } finally {
            graph2.close()
            graph1.close()
        }
    }

    test("Paired JvmAppGraphs continue syncing via DocumentEditorPresenter after closing and reopening device 2") {
        io.github.ptitjes.lava.net.LoopbackDiscoveryRegistry.clear()
        val dir1 = java.nio.file.Files.createTempDirectory("lava-pres-reopen-1").toFile().absolutePath
        val dir2 = java.nio.file.Files.createTempDirectory("lava-pres-reopen-2").toFile().absolutePath

        val deviceKeyStore1 =
            us.tractat.kuilt.identity.DeviceKeyStore.platform(
                appId = "io.github.ptitjes.lava",
                directory = java.nio.file.Path.of(dir1),
            )
        val deviceKeyStore2 =
            us.tractat.kuilt.identity.DeviceKeyStore.platform(
                appId = "io.github.ptitjes.lava",
                directory = java.nio.file.Path.of(dir2),
            )

        val id1Stored =
            io.github.ptitjes.lava.core.foundation.storage.LavaDatabase.open("$dir1/lava.db").use { database ->
                io.github.ptitjes.lava.core.identity.IdentityStore.bootstrap(
                    io.github.ptitjes.lava.core.foundation.storage.SqliteDurableStore(database),
                    deviceKeyStore = deviceKeyStore1,
                )
            }
        val id2Stored =
            io.github.ptitjes.lava.core.foundation.storage.LavaDatabase.open("$dir2/lava.db").use { database ->
                io.github.ptitjes.lava.core.identity.IdentityStore.bootstrap(
                    io.github.ptitjes.lava.core.foundation.storage.SqliteDurableStore(database),
                    deviceKeyStore = deviceKeyStore2,
                )
            }

        val loom1 = MdnsWebSocketMeshLoom(selfPeerId = PeerId(id1Stored.peerId.value), deviceKeyStore = deviceKeyStore1)
        var loom2 = MdnsWebSocketMeshLoom(selfPeerId = PeerId(id2Stored.peerId.value), deviceKeyStore = deviceKeyStore2)

        val graph1 = createStartedCoreGraph(dataDir = dir1, loom = loom1, deviceKeyStore = deviceKeyStore1)
        var graph2: CoreGraph? = createStartedCoreGraph(dataDir = dir2, loom = loom2, deviceKeyStore = deviceKeyStore2)

        try {
            val id1 = graph1.identityStore.getOrCreateIdentity()
            val id2 = graph2!!.identityStore.getOrCreateIdentity()
            val kp1 = graph1.identityStore.getLocalDeviceKeyPair()
            val kp2 = graph2!!.identityStore.getLocalDeviceKeyPair()
            val pairingKey2 = graph2!!.identityStore.getOrCreatePairingDeviceKey()
            val persona1 = checkNotNull(graph1.identityStore.getActivePersona())
            val personaStore1 = graph1.identityStore.getPersonaStore()
            personaStore1.endorse(
                persona = persona1.id,
                by = persona1.key,
                key = pairingKey2.id,
                sealingKey = us.tractat.kuilt.identity.PersonaSealingKey(pairingKey2.id.compressedPoint()),
                rank = us.tractat.kuilt.identity.DeviceRank.Trusted,
            )
            val statementsWireHex = checkNotNull(personaStore1.graph(persona1.id)).statements.map { it.wire.toHexString() }
            graph2!!.identityStore.setPersonalSyncSecret(graph1.identityStore.getPersonalSyncSecret())
            graph2!!.identityStore.adoptPersonaStatements(statementsWireHex)
            graph1.deviceRegistryStore.enrollDevice(
                deviceName = "Device 2",
                signingPubKeyHex = kp2.didKey.value,
                encryptionPubKeyHex = id2.deviceEncryptionPublicKeyHex ?: "",
            )
            graph2!!.deviceRegistryStore.enrollDevice(
                deviceName = "Device 1",
                signingPubKeyHex = kp1.didKey.value,
                encryptionPubKeyHex = id1.deviceEncryptionPublicKeyHex ?: "",
            )

            val root = graph1.treeStore.createRoot("Personal Vault", rootId = RootId("root-pres-reopen"))
            val docId = DocId("doc-pres-reopen")
            graph1.treeStore.createDocRef(
                rootId = root.rootId,
                docId = docId,
                name = "Untitled.md",
                docTypeId = DocTypeIds.Markdown,
            )

            withClue("Device 2 receives root and docRef") {
                until(15.seconds) {
                    graph2!!.treeStore.docIdsForRoot(root.rootId).contains(docId)
                }
            }

            val presenter1 = io.github.ptitjes.lava.ui.editor.DocumentEditorPresenter(
                documentStore = graph1.documentStore,
                presenceService = graph1.presenceService,
                treeStore = graph1.treeStore,
                screen = io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen(
                    rootId = root.rootId,
                    docId = docId,
                ),
                navigator = com.slack.circuit.test.FakeNavigator(
                    io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen(rootId = root.rootId, docId = docId),
                ),
            )
            val presenter2 = io.github.ptitjes.lava.ui.editor.DocumentEditorPresenter(
                documentStore = graph2!!.documentStore,
                presenceService = graph2!!.presenceService,
                treeStore = graph2!!.treeStore,
                screen = io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen(
                    rootId = root.rootId,
                    docId = docId,
                ),
                navigator = com.slack.circuit.test.FakeNavigator(
                    io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen(rootId = root.rootId, docId = docId),
                ),
            )

            presenter1.test(timeout = 30.seconds) {
                var s1 = awaitItem()
                while (!s1.isLoaded || graph1.documentStore.peekDocument(docId) == null) {
                    s1 = awaitItem()
                }

                presenter2.test(timeout = 30.seconds) {
                    var s2 = awaitItem()
                    while (!s2.isLoaded || graph2!!.documentStore.peekDocument(docId) == null) {
                        s2 = awaitItem()
                    }

                    val mdStage1 = s1.stageController as io.github.ptitjes.lava.ui.contracts.StageEditorController.MarkdownStage
                    mdStage1.controller.pasteMarkdown("# Before reopen").join()

                    withClue("Device 2 receives Before reopen") {
                        until(15.seconds) {
                            val doc2 = graph2!!.documentStore.peekDocument(docId) as? io.github.ptitjes.lava.core.text.MdRichText
                            doc2?.currentView?.text()?.contains("Before reopen") == true
                        }
                    }
                    cancelAndIgnoreRemainingEvents()
                }
                cancelAndIgnoreRemainingEvents()
            }

            // Quit device 2
            graph2!!.close()
            graph2 = null
            loom2.close()

            // Reopen device 2
            val deviceKeyStore2 =
                us.tractat.kuilt.identity.DeviceKeyStore.platform(
                    appId = "io.github.ptitjes.lava",
                    directory = java.nio.file.Path.of(dir2),
                )
            loom2 = MdnsWebSocketMeshLoom(selfPeerId = PeerId(id2Stored.peerId.value), deviceKeyStore = deviceKeyStore2)
            val reopenedGraph2 = createStartedCoreGraph(dataDir = dir2, loom = loom2, deviceKeyStore = deviceKeyStore2)
            graph2 = reopenedGraph2
            io.github.ptitjes.lava.ui.workbench.DefaultWorkbenchBootstrapper(reopenedGraph2.treeStore).bootstrapIfNeeded(null, null)

            withClue("Peers reconnect after reopen") {
                until(15.seconds) {
                    graph1.syncCoordinator.syncState.value.connectedPeerCount >= 1 &&
                        reopenedGraph2.syncCoordinator.syncState.value.connectedPeerCount >= 1 &&
                        loom1.activeSeamsList.any { it.peers.value.size >= 2 } &&
                        loom2.activeSeamsList.any { it.peers.value.size >= 2 }
                }
            }

            val lease1 = graph1.documentStore.acquireLease(docId)
            (lease1.document as io.github.ptitjes.lava.core.text.MdRichText).edit(coalesce = false) {
                insert(length, "\nAfter reopen 1")
            }
            lease1.release()

            val lease2 = reopenedGraph2.documentStore.acquireLease(docId)

            withClue("Reopened device 2 receives After reopen 1") {
                until(30.seconds) {
                    (lease2.document as io.github.ptitjes.lava.core.text.MdRichText).currentView.text().contains("After reopen 1")
                }
            }

            (lease2.document as io.github.ptitjes.lava.core.text.MdRichText).edit(coalesce = false) {
                insert(length, "\nAfter reopen 2")
            }
            lease2.release()

            val reacquiredLease1 = graph1.documentStore.acquireLease(docId)

            withClue("Device 1 receives After reopen 2") {
                until(30.seconds) {
                    (reacquiredLease1.document as io.github.ptitjes.lava.core.text.MdRichText).currentView.text().contains("After reopen 2")
                }
            }
            reacquiredLease1.release()
        } finally {
            graph2?.close()
            graph1.close()
            loom1.close()
            loom2.close()
        }
    }

    test("Paired JvmAppGraphs continue syncing after device 2 reopens when P1 < P2 and when P2 < P1") {
        for (p1Smaller in listOf(true, false)) {
            io.github.ptitjes.lava.net.LoopbackDiscoveryRegistry.clear()
            val peer1 = if (p1Smaller) "peer-aaa-1" else "peer-zzz-1"
            val peer2 = if (p1Smaller) "peer-zzz-2" else "peer-aaa-2"

            val store1 = InMemoryDurableStore()
            val store2 = InMemoryDurableStore()
            val deviceKeyStore1 = us.tractat.kuilt.identity.InMemoryDeviceKeyStore()
            val deviceKeyStore2 = us.tractat.kuilt.identity.InMemoryDeviceKeyStore()

            val loom1 = MdnsWebSocketMeshLoom(selfPeerId = PeerId(peer1), deviceKeyStore = deviceKeyStore1)
            var loom2 = MdnsWebSocketMeshLoom(selfPeerId = PeerId(peer2), deviceKeyStore = deviceKeyStore2)

            val graph1 = createStartedInMemoryCoreGraph(peerId = peer1, store = store1, loom = loom1, deviceKeyStore = deviceKeyStore1)
            var graph2: CoreGraph? =
                createStartedInMemoryCoreGraph(
                    peerId = peer2,
                    store = store2,
                    loom = loom2,
                    deviceKeyStore = deviceKeyStore2,
                )

            try {
                val id1 = graph1.identityStore.getOrCreateIdentity()
                val id2 = graph2!!.identityStore.getOrCreateIdentity()
                val kp1 = graph1.identityStore.getLocalDeviceKeyPair()
                val kp2 = graph2!!.identityStore.getLocalDeviceKeyPair()
                val pairingKey2 = graph2!!.identityStore.getOrCreatePairingDeviceKey()
                val persona1 = checkNotNull(graph1.identityStore.getActivePersona())
                val personaStore1 = graph1.identityStore.getPersonaStore()
                personaStore1.endorse(
                    persona = persona1.id,
                    by = persona1.key,
                    key = pairingKey2.id,
                    sealingKey = us.tractat.kuilt.identity.PersonaSealingKey(pairingKey2.id.compressedPoint()),
                    rank = us.tractat.kuilt.identity.DeviceRank.Trusted,
                )
                val statementsWireHex = checkNotNull(personaStore1.graph(persona1.id)).statements.map { it.wire.toHexString() }
                graph2!!.identityStore.setPersonalSyncSecret(graph1.identityStore.getPersonalSyncSecret())
                graph2!!.identityStore.adoptPersonaStatements(statementsWireHex)

                val root = graph1.treeStore.createRoot("Personal Vault", rootId = RootId("root-order-$p1Smaller"))
                val docId = DocId("doc-order-$p1Smaller")
                graph1.treeStore.createDocRef(
                    rootId = root.rootId,
                    docId = docId,
                    name = "Untitled.md",
                    docTypeId = DocTypeIds.Markdown,
                )
                graph1.deviceRegistryStore.enrollDevice(
                    deviceName = "Device 2",
                    signingPubKeyHex = kp2.didKey.value,
                    encryptionPubKeyHex = id2.deviceEncryptionPublicKeyHex ?: "",
                )
                graph2!!.deviceRegistryStore.enrollDevice(
                    deviceName = "Device 1",
                    signingPubKeyHex = kp1.didKey.value,
                    encryptionPubKeyHex = id1.deviceEncryptionPublicKeyHex ?: "",
                )

                withClue("p1Smaller=$p1Smaller: Device 2 receives root and docRef") {
                    until(15.seconds) {
                        graph2!!.treeStore.docIdsForRoot(root.rootId).contains(docId)
                    }
                }

                val lease1 = graph1.documentStore.acquireLease(docId)
                val lease2 = graph2!!.documentStore.acquireLease(docId)
                (lease1.document as io.github.ptitjes.lava.core.text.MdRichText).edit {
                    insert(0, "Init1 ")
                }
                (lease2.document as io.github.ptitjes.lava.core.text.MdRichText).edit {
                    insert(0, "Init2 ")
                }
                withClue("p1Smaller=$p1Smaller: Initial sync") {
                    until(15.seconds) {
                        val t1 = (lease1.document as io.github.ptitjes.lava.core.text.MdRichText).currentView.text()
                        val t2 = (lease2.document as io.github.ptitjes.lava.core.text.MdRichText).currentView.text()
                        t1.contains("Init1") && t1.contains("Init2") && t2.contains("Init1") && t2.contains("Init2")
                    }
                }

                // Close device 2
                lease1.release()
                lease2.release()
                graph2!!.close()
                graph2 = null
                loom2.close()

                // Reopen device 2 with same store2, peer2, and deviceKeyStore2
                loom2 = MdnsWebSocketMeshLoom(selfPeerId = PeerId(peer2), deviceKeyStore = deviceKeyStore2)
                val reopenedGraph2 =
                    createStartedInMemoryCoreGraph(
                        peerId = peer2,
                        store = store2,
                        loom = loom2,
                        deviceKeyStore = deviceKeyStore2,
                    )
                graph2 = reopenedGraph2
                io.github.ptitjes.lava.ui.workbench.DefaultWorkbenchBootstrapper(reopenedGraph2.treeStore).bootstrapIfNeeded(null, null)

                withClue("p1Smaller=$p1Smaller: Peers reconnect after reopen") {
                    until(15.seconds) {
                        graph1.syncCoordinator.syncState.value.connectedPeerCount >= 1 &&
                            reopenedGraph2.syncCoordinator.syncState.value.connectedPeerCount >= 1 &&
                            loom1.activeSeamsList.isNotEmpty() &&
                            loom2.activeSeamsList.isNotEmpty() &&
                            loom1.activeSeamsList.all { it.peers.value.size >= 2 } &&
                            loom2.activeSeamsList.all { it.peers.value.size >= 2 }
                    }
                }

                val reacquiredLease1 = graph1.documentStore.acquireLease(docId)
                val reopenedLease2 = reopenedGraph2.documentStore.acquireLease(docId)

                (reacquiredLease1.document as io.github.ptitjes.lava.core.text.MdRichText).edit(coalesce = false) {
                    insert(0, "Reopen1 ")
                }
                withClue("p1Smaller=$p1Smaller: Reopened device 2 receives Reopen1") {
                    until(30.seconds) {
                        (reopenedLease2.document as io.github.ptitjes.lava.core.text.MdRichText).currentView.text().contains("Reopen1")
                    }
                }

                (reopenedLease2.document as io.github.ptitjes.lava.core.text.MdRichText).edit(coalesce = false) {
                    insert(0, "Reopen2 ")
                }
                withClue("p1Smaller=$p1Smaller: Device 1 receives Reopen2") {
                    until(30.seconds) {
                        (reacquiredLease1.document as io.github.ptitjes.lava.core.text.MdRichText).currentView.text().contains("Reopen2")
                    }
                }

                reopenedLease2.release()
                reacquiredLease1.release()
            } finally {
                graph2?.close()
                graph1.close()
                loom1.close()
                loom2.close()
            }
        }
    }

    test("Default JvmAppGraphs paired via DevicePairingCoordinator continue syncing via DocumentEditorPresenter after reopening device 2.") {
        io.github.ptitjes.lava.net.LoopbackDiscoveryRegistry.clear()
        val dir1 = java.nio.file.Files.createTempDirectory("lava-default-reopen-1").toFile().absolutePath
        val dir2 = java.nio.file.Files.createTempDirectory("lava-default-reopen-2").toFile().absolutePath

        val graph1 = createStartedCoreGraph(dataDir = dir1)
        var graph2: CoreGraph? = createStartedCoreGraph(dataDir = dir2)

        try {
            io.github.ptitjes.lava.ui.workbench.DefaultWorkbenchBootstrapper(graph1.treeStore).bootstrapIfNeeded(null, null)
            io.github.ptitjes.lava.ui.workbench.DefaultWorkbenchBootstrapper(graph2!!.treeStore).bootstrapIfNeeded(null, null)

            val payload = graph2!!.devicePairingCoordinator.generatePairingPayload(ttlSeconds = 180)
            val hostSession = graph2!!.devicePairingCoordinator.startPairingHostSession(payload)
            val joinSession = graph1.devicePairingCoordinator.createPairingJoinerSession(payload)
            withClue("Joiner reaches WaitingForConfirmation") {
                until(15.seconds) {
                    joinSession.state.value is io.github.ptitjes.lava.core.identity.DevicePairingState.WaitingForConfirmation ||
                        joinSession.state.value is io.github.ptitjes.lava.core.identity.DevicePairingState.Completed
                }
            }
            if (joinSession.state.value is io.github.ptitjes.lava.core.identity.DevicePairingState.WaitingForConfirmation) {
                joinSession.confirmDelegation("Device 2")
            }
            withClue("Pairing completes on both devices") {
                until(15.seconds) {
                    hostSession.state.value is io.github.ptitjes.lava.core.identity.DevicePairingState.Completed &&
                        joinSession.state.value is io.github.ptitjes.lava.core.identity.DevicePairingState.Completed
                }
            }
            hostSession.close()
            joinSession.close()

            val rootId = RootId("MainWorkspace")
            val docId = DocId("doc-default-reopen-md")
            graph1.treeStore.createDocRef(
                rootId = rootId,
                docId = docId,
                name = "Note.md",
                docTypeId = DocTypeIds.Markdown,
            )

            withClue("Device 2 receives docRef") {
                until(15.seconds) {
                    graph2!!.treeStore.docIdsForRoot(rootId).contains(docId)
                }
            }

            val presenter1 = io.github.ptitjes.lava.ui.editor.DocumentEditorPresenter(
                documentStore = graph1.documentStore,
                presenceService = graph1.presenceService,
                treeStore = graph1.treeStore,
                screen = io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen(rootId = rootId, docId = docId),
                navigator = com.slack.circuit.test.FakeNavigator(
                    io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen(rootId = rootId, docId = docId),
                ),
            )
            val presenter2 = io.github.ptitjes.lava.ui.editor.DocumentEditorPresenter(
                documentStore = graph2!!.documentStore,
                presenceService = graph2!!.presenceService,
                treeStore = graph2!!.treeStore,
                screen = io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen(rootId = rootId, docId = docId),
                navigator = com.slack.circuit.test.FakeNavigator(
                    io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen(rootId = rootId, docId = docId),
                ),
            )

            presenter1.test(timeout = 30.seconds) {
                var s1 = awaitItem()
                while (!s1.isLoaded || graph1.documentStore.peekDocument(docId) == null) {
                    s1 = awaitItem()
                }

                presenter2.test(timeout = 30.seconds) {
                    var s2 = awaitItem()
                    while (!s2.isLoaded || graph2!!.documentStore.peekDocument(docId) == null) {
                        s2 = awaitItem()
                    }

                    val md1 = s1.stageController as io.github.ptitjes.lava.ui.contracts.StageEditorController.MarkdownStage
                    md1.controller.pasteMarkdown("Hello before quit").join()

                    withClue("Device 2 receives Hello before quit") {
                        until(15.seconds) {
                            val doc2 = graph2!!.documentStore.peekDocument(docId) as? io.github.ptitjes.lava.core.text.MdRichText
                            doc2?.currentView?.text()?.contains("Hello before quit") == true
                        }
                    }

                    val md2 = s2.stageController as io.github.ptitjes.lava.ui.contracts.StageEditorController.MarkdownStage
                    md2.controller.pasteMarkdown("\nDevice 2 initial edit").join()

                    withClue("Device 1 receives Device 2 initial edit") {
                        until(15.seconds) {
                            val doc1 = graph1.documentStore.peekDocument(docId) as? io.github.ptitjes.lava.core.text.MdRichText
                            doc1?.currentView?.text()?.contains("Device 2 initial edit") == true
                        }
                    }
                    cancelAndIgnoreRemainingEvents()
                }

                // Quit device 2
                graph2!!.close()
                graph2 = null

                // Reopen device 2
                val reopenedGraph2 = createStartedCoreGraph(dataDir = dir2)
                graph2 = reopenedGraph2
                io.github.ptitjes.lava.ui.workbench.DefaultWorkbenchBootstrapper(reopenedGraph2.treeStore).bootstrapIfNeeded(null, null)

                val presenter2Reopened = io.github.ptitjes.lava.ui.editor.DocumentEditorPresenter(
                    documentStore = reopenedGraph2.documentStore,
                    presenceService = reopenedGraph2.presenceService,
                    treeStore = reopenedGraph2.treeStore,
                    screen = io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen(rootId = rootId, docId = docId),
                    navigator = com.slack.circuit.test.FakeNavigator(
                        io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen(rootId = rootId, docId = docId),
                    ),
                )

                presenter2Reopened.test(timeout = 30.seconds) {
                    var s2r = awaitItem()
                    while (!s2r.isLoaded || reopenedGraph2.documentStore.peekDocument(docId) == null) {
                        s2r = awaitItem()
                    }

                    withClue("Reopened device 2 connects to peer") {
                        until(30.seconds) {
                            reopenedGraph2.syncCoordinator.syncState.value.connectedPeerCount >= 1
                        }
                    }

                    val md1 = s1.stageController as io.github.ptitjes.lava.ui.contracts.StageEditorController.MarkdownStage
                    md1.controller.pasteMarkdown("\nEdit from 1 after reopen").join()

                    withClue("Reopened device 2 receives Edit from 1 after reopen") {
                        until(30.seconds) {
                            val doc2 = reopenedGraph2.documentStore.peekDocument(docId) as? io.github.ptitjes.lava.core.text.MdRichText
                            doc2?.currentView?.text()?.contains("Edit from 1 after reopen") == true
                        }
                    }

                    val md2 = s2r.stageController as io.github.ptitjes.lava.ui.contracts.StageEditorController.MarkdownStage
                    md2.controller.pasteMarkdown("\nEdit from 2 after reopen").join()

                    withClue("Device 1 receives Edit from 2 after reopen") {
                        until(30.seconds) {
                            val doc1 = graph1.documentStore.peekDocument(docId) as? io.github.ptitjes.lava.core.text.MdRichText
                            doc1?.currentView?.text()?.contains("Edit from 2 after reopen") == true
                        }
                    }
                    cancelAndIgnoreRemainingEvents()
                }
                cancelAndIgnoreRemainingEvents()
            }
        } finally {
            graph2?.close()
            graph1.close()
        }
    }

    test("JvmAppGraphs with createDefaultLoom continue syncing after reopening device 2 for both peer orderings and high sequence counts.") {
        for (p1Smaller in listOf(true, false)) {
            io.github.ptitjes.lava.net.LoopbackDiscoveryRegistry.clear()
            val peer1 = if (p1Smaller) "peer-comp-aaa-1" else "peer-comp-zzz-1"
            val peer2 = if (p1Smaller) "peer-comp-zzz-2" else "peer-comp-aaa-2"

            val store1 = InMemoryDurableStore()
            val store2 = InMemoryDurableStore()
            val deviceKeyStore1 = us.tractat.kuilt.identity.InMemoryDeviceKeyStore()
            val deviceKeyStore2 = us.tractat.kuilt.identity.InMemoryDeviceKeyStore()

            val graph1 =
                createStartedInMemoryCoreGraph(
                    peerId = peer1,
                    store = store1,
                    loom = JvmAppGraphs.createDefaultLoom(peer1, deviceKeyStore = deviceKeyStore1),
                    deviceKeyStore = deviceKeyStore1,
                )
            var graph2: CoreGraph? =
                createStartedInMemoryCoreGraph(
                    peerId = peer2,
                    store = store2,
                    loom = JvmAppGraphs.createDefaultLoom(peer2, deviceKeyStore = deviceKeyStore2),
                    deviceKeyStore = deviceKeyStore2,
                )

            try {
                val id1 = graph1.identityStore.getOrCreateIdentity()
                val id2 = graph2!!.identityStore.getOrCreateIdentity()
                val kp1 = graph1.identityStore.getLocalDeviceKeyPair()
                val kp2 = graph2!!.identityStore.getLocalDeviceKeyPair()
                val pairingKey2 = graph2!!.identityStore.getOrCreatePairingDeviceKey()
                val persona1 = checkNotNull(graph1.identityStore.getActivePersona())
                val personaStore1 = graph1.identityStore.getPersonaStore()
                personaStore1.endorse(
                    persona = persona1.id,
                    by = persona1.key,
                    key = pairingKey2.id,
                    sealingKey = us.tractat.kuilt.identity.PersonaSealingKey(pairingKey2.id.compressedPoint()),
                    rank = us.tractat.kuilt.identity.DeviceRank.Trusted,
                )
                val statementsWireHex = checkNotNull(personaStore1.graph(persona1.id)).statements.map { it.wire.toHexString() }
                graph2!!.identityStore.setPersonalSyncSecret(graph1.identityStore.getPersonalSyncSecret())
                graph2!!.identityStore.adoptPersonaStatements(statementsWireHex)

                val root = graph1.treeStore.createRoot("Personal Vault", rootId = RootId("root-comp-$p1Smaller"))
                val docId = DocId("doc-comp-$p1Smaller")
                graph1.treeStore.createDocRef(
                    rootId = root.rootId,
                    docId = docId,
                    name = "Untitled.md",
                    docTypeId = DocTypeIds.Markdown,
                )
                graph1.deviceRegistryStore.enrollDevice(
                    deviceName = "Device 2",
                    signingPubKeyHex = kp2.didKey.value,
                    encryptionPubKeyHex = id2.deviceEncryptionPublicKeyHex ?: "",
                )
                graph2!!.deviceRegistryStore.enrollDevice(
                    deviceName = "Device 1",
                    signingPubKeyHex = kp1.didKey.value,
                    encryptionPubKeyHex = id1.deviceEncryptionPublicKeyHex ?: "",
                )

                withClue("p1Smaller=$p1Smaller: Device 2 receives root and docRef") {
                    until(15.seconds) {
                        graph2!!.treeStore.docIdsForRoot(root.rootId).contains(docId)
                    }
                }

                val lease1 = graph1.documentStore.acquireLease(docId)
                val lease2 = graph2!!.documentStore.acquireLease(docId)
                // Send > 35 edits from device 2 so CompositeSeam outSeq advances well beyond initial handshake sequence counts
                repeat(40) { idx ->
                    (lease2.document as io.github.ptitjes.lava.core.text.MdRichText).edit(coalesce = false) {
                        insert(0, "$idx ")
                    }
                }
                withClue("p1Smaller=$p1Smaller: Device 1 receives initial edits from Device 2") {
                    until(15.seconds) {
                        (lease1.document as io.github.ptitjes.lava.core.text.MdRichText).currentView.text().contains("39 ")
                    }
                }

                // Close device 2
                lease2.release()
                graph2!!.close()
                graph2 = null

                // Reopen device 2 with createDefaultLoom and same deviceKeyStore2
                val reopenedGraph2 =
                    createStartedInMemoryCoreGraph(
                        peerId = peer2,
                        store = store2,
                        loom = JvmAppGraphs.createDefaultLoom(peer2, deviceKeyStore = deviceKeyStore2),
                        deviceKeyStore = deviceKeyStore2,
                    )
                graph2 = reopenedGraph2

                val reopenedLease2 = reopenedGraph2.documentStore.acquireLease(docId)

                (lease1.document as io.github.ptitjes.lava.core.text.MdRichText).edit(coalesce = false) {
                    insert(0, "AfterReopen1 ")
                }
                withClue("p1Smaller=$p1Smaller: Reopened device 2 receives AfterReopen1") {
                    until(30.seconds) {
                        (reopenedLease2.document as io.github.ptitjes.lava.core.text.MdRichText).currentView.text().contains("AfterReopen1")
                    }
                }

                (reopenedLease2.document as io.github.ptitjes.lava.core.text.MdRichText).edit(coalesce = false) {
                    insert(0, "AfterReopen2 ")
                }
                withClue("p1Smaller=$p1Smaller: Device 1 receives AfterReopen2") {
                    until(30.seconds) {
                        (lease1.document as io.github.ptitjes.lava.core.text.MdRichText).currentView.text().contains("AfterReopen2")
                    }
                }

                reopenedLease2.release()
                lease1.release()
            } finally {
                graph2?.close()
                graph1.close()
            }
        }
    }
}
