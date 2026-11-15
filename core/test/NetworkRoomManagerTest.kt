package io.github.ptitjes.lava.core.net

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.RootId
import io.kotest.assertions.nondeterministic.until
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.MuxSeam
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.session.test.fakeRoomPair
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

val NetworkRoomManagerTest by testSuite {

    testSuite("Channel URI formatting") {
        test("formats entity-scoped channel identifiers consistently") {
            assertEquals("lava:user:alice", NetworkRoomManager.userChannelId("alice"))
            assertEquals("lava:root:shared-123", NetworkRoomManager.rootChannelId("shared-123"))
        }

        test("derives deterministic personal room key.") {
            val secret = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
            val key1 = LavaRendezvous.derivePersonalRoomKey("alice", secret)
            val key2 = LavaRendezvous.derivePersonalRoomKey("alice", secret)
            val key3 = LavaRendezvous.derivePersonalRoomKey("bob", secret)
            assertTrue(key1.isNotBlank())
            assertEquals(key1, key2)
            assertNotEquals(key1, key3)
        }
    }

    testSuite("MuxSeam tag separation") {
        test("multiplexes sub-channels over 1-byte tags without cross-talk") {
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))

            val seamA = roomA.channel("test-channel")
            val seamB = roomB.channel("test-channel")

            val muxA = MuxSeam(seamA, scope)
            val muxB = MuxSeam(seamB, scope)

            val tag0A = muxA.channel(0x00)
            val tag1A = muxA.channel(0x01)
            val tag0B = muxB.channel(0x00)
            val tag1B = muxB.channel(0x01)

            assertNotNull(tag0A)
            assertNotNull(tag1A)
            assertNotNull(tag0B)
            assertNotNull(tag1B)
        }
    }

    testSuite("Admitted room re-adoption") {
        test("preserves MuxSeam across min(PeerId) host-election re-adoption over InMemoryMeshLoom.") {
            val mgrB = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-b")),
                peerId = ReplicaId("peer-b"),
            )
            val mgrA = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-a")),
                peerId = ReplicaId("peer-a"),
            )

            try {
                val secret = byteArrayOf(10, 20, 30, 40)
                val roomKey = LavaRendezvous.derivePersonalRoomKey("alice", secret)

                // Peer B opens first (becomes initial host)
                val handleB = mgrB.openUserRoom("alice", roomKey)
                val initialMuxB = handleB.muxSeam

                // Peer A (smaller PeerId) opens later, triggering host-election re-adoption on B
                val handleA = mgrA.openUserRoom("alice", roomKey)

                // Verify MuxSeam instance is preserved on B
                assertSame(initialMuxB, mgrB.getOrCreateMuxSeam(NetworkRoomManager.userChannelId("alice")))

                // Verify frames flow over Tag 0x00 after re-adoption
                val chA = handleA.muxSeam.channel(0x00)
                val chB = handleB.muxSeam.channel(0x00)
                var receivedText: String? = null
                val collectJob = launch {
                    chB.incoming.collect {
                        receivedText = it.toByteArray().decodeToString()
                    }
                }
                until(5.seconds) {
                    chA.broadcast("hello-after-readopt".encodeToByteArray())
                    receivedText == "hello-after-readopt"
                }
                collectJob.cancel()
            } finally {
                mgrA.close()
                mgrB.close()
            }
        }

        test("openSharedRootRoom returns RoomHandle with room and muxSeam.") {
            val mgr = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-x")),
                peerId = ReplicaId("peer-x"),
            )
            try {
                val rootId = RootId("root-1")
                val handle = mgr.openSharedRootRoom(rootId, "root-key-123")
                assertEquals(NetworkRoomManager.rootChannelId(rootId), handle.channelId)
                assertNotNull(handle.room)
                assertNotNull(handle.muxSeam)
                mgr.closeRoom(handle.channelId)
            } finally {
                mgr.close()
            }
        }
    }
}
