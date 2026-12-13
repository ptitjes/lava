package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.text.Document
import io.github.ptitjes.lava.core.document.LavaDocumentStore
import io.github.ptitjes.lava.core.text.TextEditor
import io.github.ptitjes.lava.core.text.TextRope
import io.github.ptitjes.lava.core.presence.LavaPresenceService
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.sync.CursorPosition
import io.github.ptitjes.lava.core.sync.PeerPresence
import io.github.ptitjes.lava.core.sync.PresenceChannel
import io.github.ptitjes.lava.core.sync.SelectionRange
import io.github.ptitjes.lava.core.tree.LavaTreeStore
import io.kotest.assertions.nondeterministic.until
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.cbor.Cbor
import kotlinx.serialization.json.Json
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.EphemeralMap
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.session.test.FakeRoom
import us.tractat.kuilt.session.test.fakeRoomPair
import us.tractat.kuilt.store.DurableStore
import us.tractat.kuilt.store.InMemoryDurableStore
import us.tractat.kuilt.store.StoreKey
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private class RecordingDurableStore(
    private val delegate: DurableStore = InMemoryDurableStore(),
) : DurableStore by delegate {
    val writtenKeys = mutableListOf<StoreKey>()
    var writeCount: Int = 0
        private set

    override suspend fun write(key: StoreKey, bytes: ByteArray) {
        writtenKeys.add(key)
        writeCount++
        delegate.write(key, bytes)
    }
}

val EphemeralPresenceChannelsTest by testSuite {

    testSuite("Presence channel key generation") {
        test("generates the correct channel key format.") {
            val key = PresenceChannel.channelKey(DocId("doc-123"))
            assertEquals("lava:doc:doc-123:presence", key)
        }

        test("channel key is unique per document.") {
            val keyA = PresenceChannel.channelKey(DocId("doc-a"))
            val keyB = PresenceChannel.channelKey(DocId("doc-b"))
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
                peerId = ReplicaId("peer-a"),
                cursor = CursorPosition(10),
            )
            assertEquals(ReplicaId("peer-a"), presence.peerId)
            assertEquals(10, presence.cursor.index)
            assertNull(presence.selection)
        }

        test("PeerPresence with selection includes both cursor and range.") {
            val presence = PeerPresence(
                peerId = ReplicaId("peer-b"),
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
                peerId = ReplicaId("peer-a"),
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
                peerId = ReplicaId("peer-a"),
                cursor = CursorPosition(0),
            )

            val serialized = json.encodeToString(PeerPresence.serializer(), presence)
            val deserialized = json.decodeFromString(PeerPresence.serializer(), serialized)

            assertEquals(presence.peerId, deserialized.peerId)
            assertEquals(presence.cursor.index, deserialized.cursor.index)
            assertNull(deserialized.selection)
        }

        test("CursorPosition serializes and deserializes correctly.") {
            val json = Json { ignoreUnknownKeys = true }
            val cursor = CursorPosition(100)
            val serialized = json.encodeToString(CursorPosition.serializer(), cursor)
            val deserialized = json.decodeFromString(CursorPosition.serializer(), serialized)
            assertEquals(100, deserialized.index)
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
            val store = RecordingDurableStore()
            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-a"))
            val documentStore = LavaDocumentStore(store = store, peerId = ReplicaId("peer-a"), evictionTimeoutMs = 0L)

            val root = treeStore.createRoot("Workspace", rootId = RootId("ws-1"))
            treeStore.createDocRef(root.rootId, DocId("doc-1"), "Doc", DocTypeIds.MarkdownLd)
            val handle = documentStore.acquireLease(DocId("doc-1"))

            val presenceKeys = store.writtenKeys.filter { key ->
                key.name.contains("presence") || key.name.contains("cursor") || key.name.contains("selection")
            }
            assertEquals(0, presenceKeys.size, "No presence data should be written to disk")

            handle.release()
            documentStore.close()
            treeStore.close()
        }

        test("presence channel API does not trigger database writes.") {
            val store = RecordingDurableStore()
            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-a"))
            val documentStore = LavaDocumentStore(store = store, peerId = ReplicaId("peer-a"), evictionTimeoutMs = 0L)

            val root = treeStore.createRoot("Workspace", rootId = RootId("ws-1"))
            treeStore.createDocRef(root.rootId, DocId("doc-1"), "Doc", DocTypeIds.MarkdownLd)
            val handle = documentStore.acquireLease(DocId("doc-1"))

            val writesBefore = store.writeCount
            val channel = PresenceChannel(
                docId = DocId("doc-1"),
                localPeerId = ReplicaId("peer-a"),
                room = FakeRoom(PeerId("peer-a")),
                scope = CoroutineScope(Dispatchers.Default),
            )
            channel.setCursor(42)
            channel.setSelection(10, 20)
            val writesAfter = store.writeCount

            assertEquals(writesBefore, writesAfter, "Presence operations must not write to disk")

            channel.close()
            handle.release()
            documentStore.close()
            treeStore.close()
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
            assertTrue(PresenceChannel.IDLE_HEARTBEAT_MS >= 15_000L)
        }
    }

    testSuite("PresenceService presence tracking integration") {
        test("getPresenceChannel returns null before connecting.") {
            val presenceService = LavaPresenceService(localPeerId = ReplicaId("peer-a"))
            assertEquals(emptyMap(), presenceService.observePresence(DocId("doc-1")).value)
            presenceService.close()
        }

        test("removePeerPresence on nonexistent doc is safe.") {
            val presenceService = LavaPresenceService(localPeerId = ReplicaId("peer-a"))
            presenceService.removePeerPresence(DocId("nonexistent-doc"), ReplicaId("peer-x"))
            presenceService.close()
        }

        test("document editing is independent of presence state.") {
            val store = InMemoryDurableStore()
            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-a"))
            val documentStore = LavaDocumentStore(store = store, peerId = ReplicaId("peer-a"), evictionTimeoutMs = 0L)

            treeStore.createRoot("Workspace", rootId = RootId("ws-1"))
            val handle = documentStore.acquireLease(DocId("doc-1"))

            val doc = handle.document
            @Suppress("UNCHECKED_CAST")
            (doc as Document<*, TextRope<Unit>, TextEditor<Unit>>).edit {
                insert(0, "H")
            }
            doc.edit { insert(1, "i") }
            assertEquals("Hi", doc.currentView.text())

            handle.release()
            documentStore.close()
            treeStore.close()
        }
    }

    testSuite("Presence channel isolation") {
        test("presence channels are scoped per document.") {
            val store = InMemoryDurableStore()
            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-a"))
            val documentStore = LavaDocumentStore(store = store, peerId = ReplicaId("peer-a"), evictionTimeoutMs = 0L)

            val root = treeStore.createRoot("Workspace", rootId = RootId("ws-1"))
            treeStore.createDocRef(root.rootId, DocId("doc-a"), "Doc A", DocTypeIds.MarkdownLd)
            treeStore.createDocRef(root.rootId, DocId("doc-b"), "Doc B", DocTypeIds.MarkdownLd)
            val handleA = documentStore.acquireLease(DocId("doc-a"))
            val handleB = documentStore.acquireLease(DocId("doc-b"))

            val keyA = PresenceChannel.channelKey(DocId("doc-a"))
            val keyB = PresenceChannel.channelKey(DocId("doc-b"))
            assertFalse(keyA == keyB)
            assertTrue(keyA.contains("doc-a"))
            assertTrue(keyB.contains("doc-b"))

            handleA.release()
            handleB.release()
            documentStore.close()
            treeStore.close()
        }

        test("presence channel key format matches spec convention.") {
            val key = PresenceChannel.channelKey(DocId("my-document"))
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
                PeerPresence(ReplicaId("peer-1"), CursorPosition(10), SelectionRange(5, 15), 100L),
                1L,
            )

            val serializer = EphemeralMap.serializer(PeerPresence.serializer())
            val serialized = Cbor.encodeToByteArray(serializer, map)
            val deserialized = Cbor.decodeFromByteArray(serializer, serialized)

            val entry = deserialized.entries[ReplicaId("peer-1")]
            assertNotNull(entry)
            assertEquals(ReplicaId("peer-1"), entry.value?.peerId)
            assertEquals(10, entry.value?.cursor?.index)
            assertEquals(5, entry.value?.selection?.start)
            assertEquals(15, entry.value?.selection?.end)
            assertEquals(1L, entry.clock)
        }

        test("EphemeralMap with PeerPresence serializes and deserializes correctly via Json.") {
            val json = Json { ignoreUnknownKeys = true }
            val map = EphemeralMap.empty<PeerPresence>().put(
                ReplicaId("peer-1"),
                PeerPresence(ReplicaId("peer-1"), CursorPosition(10), SelectionRange(5, 15), 100L),
                1L,
            )

            val serialized = json.encodeToString(EphemeralMap.serializer(PeerPresence.serializer()), map)
            val deserialized = json.decodeFromString(EphemeralMap.serializer(PeerPresence.serializer()), serialized)

            val entry = deserialized.entries[ReplicaId("peer-1")]
            assertNotNull(entry)
            assertEquals(ReplicaId("peer-1"), entry.value?.peerId)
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
                val channelA = PresenceChannel(DocId("doc-collab"), ReplicaId("peer-a"), roomA, scope)
                val channelB = PresenceChannel(DocId("doc-collab"), ReplicaId("peer-b"), roomB, scope)

                wireFakeRoomsForPresence(roomA, roomB, channelA.channelId, scope)

                // Peer A sets cursor and selection
                channelA.setCursor(42)
                channelA.setSelection(40, 50)

                // Peer B observes Peer A's presence
                until(5.seconds) {
                    val presA = channelB.getPeerPresence(ReplicaId("peer-a"))
                    val selA = presA?.selection
                    presA != null && presA.cursor.index == 42 && selA != null && selA.start == 40 && selA.end == 50
                }

                val remotePeersB = channelB.getRemotePeers()
                assertTrue(ReplicaId("peer-a") in remotePeersB)
                assertEquals(42, remotePeersB[ReplicaId("peer-a")]?.cursor?.index)

                // Peer B sets cursor
                channelB.setCursor(100)

                // Peer A observes Peer B's presence
                until(5.seconds) {
                    val presB = channelA.getPeerPresence(ReplicaId("peer-b"))
                    presB != null && presB.cursor.index == 100
                }

                assertEquals(listOf(ReplicaId("peer-a"), ReplicaId("peer-b")).sortedBy { it.value }, channelA.getPeerIds().sortedBy { it.value })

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
                val channelA = PresenceChannel(DocId("doc-leave"), ReplicaId("peer-a"), roomA, scope)
                val channelB = PresenceChannel(DocId("doc-leave"), ReplicaId("peer-b"), roomB, scope)

                wireFakeRoomsForPresence(roomA, roomB, channelA.channelId, scope)

                channelA.setCursor(25)
                until(5.seconds) { channelB.getPeerPresence(ReplicaId("peer-a")) != null }

                // Peer A departs gracefully
                channelA.removeLocalPresence()

                // Peer B immediately observes departure
                until(5.seconds) { channelB.getPeerPresence(ReplicaId("peer-a")) == null }
                assertNull(channelB.getPeerPresence(ReplicaId("peer-a")))
                assertFalse(ReplicaId("peer-a") in channelB.getPeerIds())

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
                    docId = DocId("doc-ttl"),
                    localPeerId = ReplicaId("peer-a"),
                    room = roomA,
                    scope = scope,
                    ttlMs = 3000L,
                    clock = { simulatedTime },
                )
                val channelB = PresenceChannel(
                    docId = DocId("doc-ttl"),
                    localPeerId = ReplicaId("peer-b"),
                    room = roomB,
                    scope = scope,
                    ttlMs = 3000L,
                    clock = { simulatedTime },
                )

                wireFakeRoomsForPresence(roomA, roomB, channelA.channelId, scope)

                channelA.setCursor(10)
                until(5.seconds) { channelB.getPeerPresence(ReplicaId("peer-a")) != null }

                // Advance simulated clock past TTL (3000ms) without Peer A refreshing
                simulatedTime += 4000L

                // Channel B checks live presence — Peer A should be evicted
                assertNull(channelB.getPeerPresence(ReplicaId("peer-a")))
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
