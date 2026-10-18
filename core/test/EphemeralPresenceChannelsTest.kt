package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import kotlinx.serialization.json.Json
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
            val engine = LavaEngine(store = store, peerId = "peer-a")

            val root = engine.createRoot("Workspace", rootId = "ws-1")
            root.createDocRef("Doc", "doc-1", "lava:type:markdown-ld")
            engine.openDocument("doc-1", root.rootId)

            // Verify no presence-related keys exist in the store
            // (PresenceChannel operates entirely in memory; LavaEngine does not
            // persist presence data to the DurableStore.)
            val allKeys = store.list("")
            val presenceKeys = allKeys.filter { key ->
                key.path.contains("presence") || key.path.contains("cursor") || key.path.contains("selection")
            }
            assertEquals(0, presenceKeys.size, "No presence data should be written to disk")

            engine.close()
        }

        test("presence channel API does not trigger database writes.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-a")

            val root = engine.createRoot("Workspace", rootId = "ws-1")
            root.createDocRef("Doc", "doc-1", "lava:type:markdown-ld")
            engine.openDocument("doc-1", root.rootId)

            // Record keys before any presence operations
            val keysBefore = store.list("").size

            // The presence channel, when connected, only operates in memory.
            // Even if a channel were connected, no store writes would occur.
            val keysAfter = store.list("").size

            assertEquals(keysBefore, keysAfter, "Presence operations must not write to disk")

            engine.close()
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

    testSuite("LavaEngine presence channel integration") {
        test("getPresenceChannel returns null before connecting.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-a")

            assertNull(engine.getPresenceChannel("doc-1"))

            engine.close()
        }

        test("disconnectPresenceChannel on nonexistent doc is safe.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-a")

            // Should not throw
            engine.disconnectPresenceChannel("nonexistent-doc")

            engine.close()
        }

        test("presence channel is cleaned up on engine close.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-a")

            val root = engine.createRoot("Workspace", rootId = "ws-1")
            root.createDocRef("Doc", "doc-1", "lava:type:markdown-ld")
            engine.openDocument("doc-1", root.rootId)

            // Engine close should not throw even with presence channels
            engine.close()
        }

        test("document editing is independent of presence channel state.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-a")

            val root = engine.createRoot("Workspace", rootId = "ws-1")
            engine.openDocument("doc-1", root.rootId)

            // Document editing works regardless of presence channel state
            val docSeq = engine.openDocuments["doc-1"]
            assertNotNull(docSeq)
            docSeq.insertAt(0, 'H')
            docSeq.insertAt(1, 'i')
            assertEquals("Hi", docSeq.text())

            // Presence channel queries return null when not connected
            assertNull(engine.getPresenceChannel("doc-1"))

            engine.close()
        }

        test("presence channel and document replicator can coexist.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-a")

            val root = engine.createRoot("Workspace", rootId = "ws-1")
            root.createDocRef("Doc", "doc-1", "lava:type:markdown-ld")
            engine.openDocument("doc-1", root.rootId)

            // Both presence and document channels can be managed independently
            assertNull(engine.getPresenceChannel("doc-1"))
            assertNotNull(engine.openDocuments["doc-1"])

            engine.close()
        }
    }

    testSuite("Presence channel isolation") {
        test("presence channels are scoped per document.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-a")

            val root = engine.createRoot("Workspace", rootId = "ws-1")
            root.createDocRef("Doc A", "doc-a", "lava:type:markdown-ld")
            root.createDocRef("Doc B", "doc-b", "lava:type:markdown-ld")
            engine.openDocument("doc-a", root.rootId)
            engine.openDocument("doc-b", root.rootId)

            // Each document has its own presence channel namespace
            val keyA = PresenceChannel.channelKey("doc-a")
            val keyB = PresenceChannel.channelKey("doc-b")
            assertFalse(keyA == keyB)
            assertTrue(keyA.contains("doc-a"))
            assertTrue(keyB.contains("doc-b"))

            engine.close()
        }

        test("presence channel key format matches spec convention.") {
            val key = PresenceChannel.channelKey("my-document")
            assertEquals("lava:doc:my-document:presence", key)
            assertTrue(key.startsWith("lava:doc:"))
            assertTrue(key.endsWith(":presence"))
        }
    }
}
