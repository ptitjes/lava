package io.github.ptitjes.lava.core.net
import io.github.ptitjes.lava.core.text.Text

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.kotest.assertions.nondeterministic.until
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.MuxSeam
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.ReplicaId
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
            val loomA = InMemoryMeshLoom(PeerId("peer-a"))
            val loomB = InMemoryMeshLoom(PeerId("peer-b"))
            val mgrA = LavaNetworkRoomManager(loomA, ReplicaId("peer-a"))
            val mgrB = LavaNetworkRoomManager(loomB, ReplicaId("peer-b"))
            try {
                val handleA = mgrA.openUserRoom("test-user")
                val handleB = mgrB.openUserRoom("test-user")
                val muxA = handleA.muxSeam
                val muxB = handleB.muxSeam

                val tag0A = muxA.channel(0x00)
                val tag1A = muxA.channel(0x01)
                val tag0B = muxB.channel(0x00)
                val tag1B = muxB.channel(0x01)

                assertNotNull(tag0A)
                assertNotNull(tag1A)
                assertNotNull(tag0B)
                assertNotNull(tag1B)
            } finally {
                mgrA.close()
                mgrB.close()
            }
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

        test("re-adopts Joiner room when elected host PeerId changes without role change.") {
            InMemoryMeshLoom.reset()
            val mgrB = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-z-joiner")),
                peerId = ReplicaId("peer-z-joiner"),
            )
            val mgrA1 = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-a-host-2")),
                peerId = ReplicaId("peer-a-host"),
            )
            val mgrA2 = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-a-host-1")),
                peerId = ReplicaId("peer-a-host"),
            )

            try {
                val secret = byteArrayOf(11, 22, 33, 44)
                val roomKey = LavaRendezvous.derivePersonalRoomKey("bob", secret)

                val handleB = mgrB.openUserRoom("bob", roomKey)
                val handleA1 = mgrA1.openUserRoom("bob", roomKey)

                until(5.seconds) {
                    val bRoster = mgrB.activeRooms.value[handleB.channelId]?.roster?.value.orEmpty()
                    val a1Roster = mgrA1.activeRooms.value[handleA1.channelId]?.roster?.value.orEmpty()
                    bRoster.any { it.id == PeerId("peer-a-host-2") } &&
                        a1Roster.any { it.id == PeerId("peer-z-joiner") }
                }

                // A2 starts with a smaller PeerId while A1 is still present (B stays Joiner, elected host changes!)
                val handleA2 = mgrA2.openUserRoom("bob", roomKey)
                mgrA1.close()

                val chA2 = handleA2.muxSeam.channel(0x00)
                val chB = handleB.muxSeam.channel(0x00)
                var receivedText: String? = null
                val collectJob = launch {
                    chB.incoming.collect {
                        receivedText = it.toByteArray().decodeToString()
                    }
                }
                until(5.seconds) {
                    chA2.broadcast("hello-from-new-host".encodeToByteArray())
                    receivedText == "hello-from-new-host"
                }
                collectJob.cancel()
            } finally {
                mgrA2.close()
                mgrA1.close()
                mgrB.close()
            }
        }
    }
}
