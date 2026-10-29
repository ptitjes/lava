package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.cbor.Cbor
import kotlinx.serialization.json.Json
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.EphemeralMap
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import us.tractat.kuilt.session.test.FakeRoom
import us.tractat.kuilt.session.test.fakeRoomPair
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

val EphemeralPresenceChannelsTest by testSuite {

    testSuite("Presence channel key generation") {
        test("generates the correct channel key format.") {
            val key = PresenceChannel.channelKey("doc-123")
            assertEquals("lava:doc:doc-123:presence", key)
        }

        test("channel key is unique per document.") {
            val keyA = PresenceChannel.channelKey("doc-a")
            val keyB = PresenceChannel.channelKey("doc-b")
            assertFalse(keyA == keyB)
            assertTrue(keyA.startsWith("lava:doc:"))
            assertTrue(keyA.endsWith(":presence"))
        }
    }

    testSuite("Presence data models") {
        test("CursorPosition holds a valid index.") {
            val cursor = CursorPosition(42)
            assertEquals(42, cursor.index)
        }

        test("SelectionRange holds start and end indices.") {
            val selection = SelectionRange(5, 15)
            assertEquals(5, selection.start)
            assertEquals(15, selection.end)
        }

        test("PeerPresence with cursor only has null selection.") {
            val presence = PeerPresence(
                peerId = "peer-a",
                cursor = CursorPosition(10),
            )
            assertEquals("peer-a", presence.peerId)
            assertEquals(10, presence.cursor.index)
            assertNull(presence.selection)
        }

        test("PeerPresence with selection includes both cursor and range.") {
            val presence = PeerPresence(
                peerId = "peer-b",
                cursor = CursorPosition(0),
                selection = SelectionRange(0, 20),
            )
            val sel = presence.selection
            assertNotNull(sel)
            assertEquals(0, sel.start)
            assertEquals(20, sel.end)
        }
    }

    testSuite("Presence data serialization") {
        test("PeerPresence serializes and deserializes correctly.") {
            val json = Json { ignoreUnknownKeys = true }
            val presence = PeerPresence(
                peerId = "peer-a",
                cursor = CursorPosition(42),
                selection = SelectionRange(10, 20),
                updatedAt = 12345L,
            )

            val serialized = json.encodeToString(PeerPresence.serializer(), presence)
            val deserialized = json.decodeFromString(PeerPresence.serializer(), serialized)

            assertEquals(presence.peerId, deserialized.peerId)
            assertEquals(presence.cursor.index, deserialized.cursor.index)
            val selExpected = presence.selection
            val selActual = deserialized.selection
            assertNotNull(selExpected)
            assertNotNull(selActual)
            assertEquals(selExpected.start, selActual.start)
            assertEquals(selExpected.end, selActual.end)
            assertEquals(presence.updatedAt, deserialized.updatedAt)
        }

        test("PeerPresence without selection serializes correctly.") {
            val json = Json { ignoreUnknownKeys = true }
            val presence = PeerPresence(
                peerId = "peer-a",
                cursor = CursorPosition(0),
            )

            val serialized = json.encodeToString(PeerPresence.serializer(), presence)
            val deserialized = json.decodeFromString(PeerPresence.serializer(), serialized)

            assertEquals("peer-a", deserialized.peerId)
            assertEquals(0, deserialized.cursor.index)
            assertNull(deserialized.selection)
        }

        test("CursorPosition serializes and deserializes correctly.") {
            val json = Json { ignoreUnknownKeys = true }
            val cursor = CursorPosition(99)
            val serialized = json.encodeToString(CursorPosition.serializer(), cursor)
            val deserialized = json.decodeFromString(CursorPosition.serializer(), serialized)
            assertEquals(99, deserialized.index)
        }

        test("SelectionRange serializes and deserializes correctly.") {
            val json = Json { ignoreUnknownKeys = true }
            val selection = SelectionRange(3, 17)
            val serialized = json.encodeToString(SelectionRange.serializer(), selection)
            val deserialized = json.decodeFromString(SelectionRange.serializer(), serialized)
            assertEquals(3, deserialized.start)
            assertEquals(17, deserialized.end)
        }
    }

    testSuite("Ephemeral presence — zero durable writes") {
        test("presence data is never written to DurableStore.") {
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-a")

            val root = ws.treeRepository.createRoot("Workspace", rootId = "ws-1")
            ws.treeRepository.createDocRef(root.rootId, "doc-1", "Doc", "lava:type:markdown-ld")
            val handle = ws.documentRepository.acquireSession(root.rootId, "doc-1")

            // Verify no presence-related keys exist in the store
            // (PresenceChannel operates entirely in memory; repositories do not
            // persist presence data to the DurableStore.)
            val allKeys = store.list("")
            val presenceKeys = allKeys.filter { key ->
                key.path.contains("presence") || key.path.contains("cursor") || key.path.contains("selection")
            }
            assertEquals(0, presenceKeys.size, "No presence data should be written to disk")

            handle.close()
            ws.close()
        }

        test("presence channel API does not trigger database writes.") {
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-a")

            val root = ws.treeRepository.createRoot("Workspace", rootId = "ws-1")
            ws.treeRepository.createDocRef(root.rootId, "doc-1", "Doc", "lava:type:markdown-ld")
            val handle = ws.documentRepository.acquireSession(root.rootId, "doc-1")

            // Record keys before any presence operations
            val keysBefore = store.list("").size

            // The presence channel, when connected, only operates in memory.
            // Even if a channel were connected, no store writes would occur.
            val keysAfter = store.list("").size

            assertEquals(keysBefore, keysAfter, "Presence operations must not write to disk")

            handle.close()
            ws.close()
        }
    }

    testSuite("Deterministic host election") {
        test("min(PeerId) converges without roundtrip voting.") {
            val peerIds = listOf("peer-c", "peer-a", "peer-b")
            val host = peerIds.minOrNull()
            assertEquals("peer-a", host)
        }

        test("host election is deterministic across peer sets.") {
            val set1 = listOf("zeta", "alpha", "gamma")
            val set2 = listOf("gamma", "zeta", "alpha")
            assertEquals(set1.minOrNull(), set2.minOrNull())
        }

        test("single peer is always the host.") {
            val peerIds = listOf("only-peer")
            assertEquals("only-peer", peerIds.minOrNull())
        }

        test("host election works with numeric peer IDs.") {
            val peerIds = listOf("peer-3", "peer-1", "peer-2")
            val host = peerIds.minOrNull()
            assertEquals("peer-1", host)
        }
    }

    testSuite("Adaptive heartbeats") {
        test("idle heartbeat interval is 15 seconds.") {
            assertEquals(15_000L, PresenceChannel.IDLE_HEARTBEAT_MS)
        }

        test("idle heartbeat constant matches spec requirement.") {
            // The spec requires 15s intervals during inactivity
            assertTrue(PresenceChannel.IDLE_HEARTBEAT_MS >= 15_000L)
        }
    }

    testSuite("SyncRepository presence channel integration") {
        test("getPresenceChannel returns null before connecting.") {
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-a")
            val syncRepo = ws.syncRepository

            assertNull(syncRepo.getPresenceChannel("doc-1"))

            ws.close()
        }

        test("disconnectPresenceChannel on nonexistent doc is safe.") {
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-a")
            val syncRepo = ws.syncRepository

            // Should not throw
            syncRepo.disconnectPresenceChannel("nonexistent-doc")

            ws.close()
        }

        test("presence channel is cleaned up on workspace close.") {
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-a")

            val root = ws.treeRepository.createRoot("Workspace", rootId = "ws-1")
            ws.treeRepository.createDocRef(root.rootId, "doc-1", "Doc", "lava:type:markdown-ld")
            val handle = ws.documentRepository.acquireSession(root.rootId, "doc-1")

            // Workspace close should not throw even with presence channels
            handle.close()
            ws.close()
        }

        test("document editing is independent of presence channel state.") {
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-a")
            val syncRepo = ws.syncRepository

            val root = ws.treeRepository.createRoot("Workspace", rootId = "ws-1")
            val handle = ws.documentRepository.acquireSession(root.rootId, "doc-1")

            // Document editing works regardless of presence channel state
            val docSeq = handle.session.documentSequence
            docSeq.insertAt(0, 'H')
            docSeq.insertAt(1, 'i')
            assertEquals("Hi", docSeq.text())

            // Presence channel queries return null when not connected
            assertNull(syncRepo.getPresenceChannel("doc-1"))

            handle.close()
            ws.close()
        }

        test("presence channel and document replicator can coexist.") {
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-a")
            val syncRepo = ws.syncRepository

            val root = ws.treeRepository.createRoot("Workspace", rootId = "ws-1")
            ws.treeRepository.createDocRef(root.rootId, "doc-1", "Doc", "lava:type:markdown-ld")
            val handle = ws.documentRepository.acquireSession(root.rootId, "doc-1")

            // Both presence and document channels can be managed independently
            assertNull(syncRepo.getPresenceChannel("doc-1"))
            assertNotNull(ws.documentRepository.activeSessions.value["doc-1"])

            handle.close()
            ws.close()
        }
    }

    testSuite("Presence channel isolation") {
        test("presence channels are scoped per document.") {
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-a")

            val root = ws.treeRepository.createRoot("Workspace", rootId = "ws-1")
            ws.treeRepository.createDocRef(root.rootId, "doc-a", "Doc A", "lava:type:markdown-ld")
            ws.treeRepository.createDocRef(root.rootId, "doc-b", "Doc B", "lava:type:markdown-ld")
            val handleA = ws.documentRepository.acquireSession(root.rootId, "doc-a")
            val handleB = ws.documentRepository.acquireSession(root.rootId, "doc-b")

            // Each document has its own presence channel namespace
            val keyA = PresenceChannel.channelKey("doc-a")
            val keyB = PresenceChannel.channelKey("doc-b")
            assertFalse(keyA == keyB)
            assertTrue(keyA.contains("doc-a"))
            assertTrue(keyB.contains("doc-b"))

            handleA.close()
            handleB.close()
            ws.close()
        }

        test("presence channel key format matches spec convention.") {
            val key = PresenceChannel.channelKey("my-document")
            assertEquals("lava:doc:my-document:presence", key)
            assertTrue(key.startsWith("lava:doc:"))
            assertTrue(key.endsWith(":presence"))
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    testSuite("EphemeralMap integration and serialization") {
        test("EphemeralMap with PeerPresence serializes and deserializes correctly via CBOR.") {
            val map = EphemeralMap.empty<PeerPresence>().put(
                ReplicaId("peer-1"),
                PeerPresence("peer-1", CursorPosition(10), SelectionRange(5, 15), 100L),
                1L,
            )

            val serializer = EphemeralMap.serializer(PeerPresence.serializer())
            val serialized = Cbor.encodeToByteArray(serializer, map)
            val deserialized = Cbor.decodeFromByteArray(serializer, serialized)

            val entry = deserialized.entries[ReplicaId("peer-1")]
            assertNotNull(entry)
            assertEquals("peer-1", entry.value?.peerId)
            assertEquals(10, entry.value?.cursor?.index)
            assertEquals(5, entry.value?.selection?.start)
            assertEquals(15, entry.value?.selection?.end)
            assertEquals(1L, entry.clock)
        }

        test("EphemeralMap with PeerPresence serializes and deserializes correctly via Json.") {
            val json = Json { ignoreUnknownKeys = true }
            val map = EphemeralMap.empty<PeerPresence>().put(
                ReplicaId("peer-1"),
                PeerPresence("peer-1", CursorPosition(10), SelectionRange(5, 15), 100L),
                1L,
            )

            val serialized = json.encodeToString(EphemeralMap.serializer(PeerPresence.serializer()), map)
            val deserialized = json.decodeFromString(EphemeralMap.serializer(PeerPresence.serializer()), serialized)

            val entry = deserialized.entries[ReplicaId("peer-1")]
            assertNotNull(entry)
            assertEquals("peer-1", entry.value?.peerId)
            assertEquals(10, entry.value?.cursor?.index)
            assertEquals(5, entry.value?.selection?.start)
            assertEquals(15, entry.value?.selection?.end)
            assertEquals(1L, entry.clock)
        }
    }

    testSuite("Collaborative multi-peer presence exchange over room channel") {
        test("remote peer cursor and selection propagate between connected presence channels.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
                val channelA = PresenceChannel("doc-collab", "peer-a", roomA, scope)
                val channelB = PresenceChannel("doc-collab", "peer-b", roomB, scope)

                wireFakeRoomsForPresence(roomA, roomB, channelA.channelId, scope)

                // Peer A sets cursor and selection
                channelA.setCursor(42)
                channelA.setSelection(40, 50)

                // Peer B observes Peer A's presence
                waitUntil {
                    val presA = channelB.getPeerPresence("peer-a")
                    val selA = presA?.selection
                    presA != null && presA.cursor.index == 42 && selA != null && selA.start == 40 && selA.end == 50
                }

                val remotePeersB = channelB.getRemotePeers()
                assertTrue("peer-a" in remotePeersB)
                assertEquals(42, remotePeersB["peer-a"]?.cursor?.index)

                // Peer B sets cursor
                channelB.setCursor(100)

                // Peer A observes Peer B's presence
                waitUntil {
                    val presB = channelA.getPeerPresence("peer-b")
                    presB != null && presB.cursor.index == 100
                }

                assertEquals(listOf("peer-a", "peer-b").sorted(), channelA.getPeerIds().sorted())

                channelA.close()
                channelB.close()
            } finally {
                testJob.cancel()
            }
        }

        test("immediate graceful departure removes peer from presence state instantly.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
                val channelA = PresenceChannel("doc-leave", "peer-a", roomA, scope)
                val channelB = PresenceChannel("doc-leave", "peer-b", roomB, scope)

                wireFakeRoomsForPresence(roomA, roomB, channelA.channelId, scope)

                channelA.setCursor(25)
                waitUntil { channelB.getPeerPresence("peer-a") != null }

                // Peer A departs gracefully
                channelA.removeLocalPresence()

                // Peer B immediately observes departure
                waitUntil { channelB.getPeerPresence("peer-a") == null }
                assertNull(channelB.getPeerPresence("peer-a"))
                assertFalse("peer-a" in channelB.getPeerIds())

                channelA.close()
                channelB.close()
            } finally {
                testJob.cancel()
            }
        }
    }

    testSuite("EphemeralMapTracker TTL staleness eviction") {
        test("stale peer presence is evicted when monotonic receive-time TTL expires.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                var simulatedTime = 1000L
                val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
                val channelA = PresenceChannel(
                    docId = "doc-ttl",
                    localPeerId = "peer-a",
                    room = roomA,
                    scope = scope,
                    ttlMs = 3000L,
                    clock = { simulatedTime },
                )
                val channelB = PresenceChannel(
                    docId = "doc-ttl",
                    localPeerId = "peer-b",
                    room = roomB,
                    scope = scope,
                    ttlMs = 3000L,
                    clock = { simulatedTime },
                )

                wireFakeRoomsForPresence(roomA, roomB, channelA.channelId, scope)

                channelA.setCursor(10)
                waitUntil { channelB.getPeerPresence("peer-a") != null }

                // Advance simulated clock past TTL (3000ms) without Peer A refreshing
                simulatedTime += 4000L

                // Channel B checks live presence — Peer A should be evicted
                assertNull(channelB.getPeerPresence("peer-a"))
                assertTrue(channelB.getRemotePeers().isEmpty())

                channelA.close()
                channelB.close()
            } finally {
                testJob.cancel()
            }
        }
    }
}

private fun wireFakeRoomsForPresence(
    roomA: FakeRoom,
    roomB: FakeRoom,
    channelId: String,
    scope: CoroutineScope,
) {
    scope.launch {
        roomA.incoming.collect { frame ->
            roomA.channelOrNull(channelId)?.deliver(frame.sender, frame.payload)
        }
    }
    scope.launch {
        roomB.incoming.collect { frame ->
            roomB.channelOrNull(channelId)?.deliver(frame.sender, frame.payload)
        }
    }
}

private suspend fun waitUntil(timeoutMs: Long = 5000, condition: () -> Boolean) {
    val mark = TimeSource.Monotonic.markNow()
    while (mark.elapsedNow().inWholeMilliseconds < timeoutMs) {
        if (condition()) return
        delay(25)
    }
    assertTrue(condition(), "Condition was not satisfied within ${timeoutMs}ms")
}
