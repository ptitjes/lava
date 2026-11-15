package io.github.ptitjes.lava.core.sync

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaNetworkRoomManager
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.presence.LavaPresenceService
import io.github.ptitjes.lava.core.repository.DocId
import io.kotest.assertions.nondeterministic.until
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.ReplicaId

val RoomPresenceReplicatorTest by testSuite {

    testSuite("Multi-peer RoomPresenceReplicator convergence") {
        test("converges cursor and selection across peers over Tag 0x01.") {
            val scopeA = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val scopeB = CoroutineScope(Dispatchers.Default + SupervisorJob())

            val mgrA = LavaNetworkRoomManager(InMemoryMeshLoom(PeerId("peer-a")), ReplicaId("peer-a"))
            val mgrB = LavaNetworkRoomManager(InMemoryMeshLoom(PeerId("peer-b")), ReplicaId("peer-b"))

            val presenceA = LavaPresenceService(ReplicaId("peer-a"))
            val presenceB = LavaPresenceService(ReplicaId("peer-b"))

            val roomKey = LavaRendezvous.derivePersonalRoomKey("alice", byteArrayOf(1, 2, 3, 4))
            val handleA = mgrA.openUserRoom("alice", roomKey)
            val handleB = mgrB.openUserRoom("alice", roomKey)

            val repA = RoomPresenceReplicator(
                localPeerId = ReplicaId("peer-a"),
                presenceSeam = handleA.muxSeam.channel(RoomPresenceReplicator.TAG_PRESENCE),
                presenceService = presenceA,
                scope = scopeA,
            )
            val repB = RoomPresenceReplicator(
                localPeerId = ReplicaId("peer-b"),
                presenceSeam = handleB.muxSeam.channel(RoomPresenceReplicator.TAG_PRESENCE),
                presenceService = presenceB,
                scope = scopeB,
            )

            try {
                val docId = DocId("doc-1")
                presenceA.updateLocalCaret(docId, offset = 42, selectionStart = 10, selectionEnd = 42)

                until(5.seconds) {
                    presenceB.observeAllPresence().value[docId]?.get(ReplicaId("peer-a"))?.cursor?.index == 42
                }

                val remote = presenceB.observePresence(docId).value[ReplicaId("peer-a")]
                assertEquals(42, remote?.cursor?.index)
                assertEquals(10, remote?.selection?.start)
                assertEquals(42, remote?.selection?.end)
            } finally {
                repA.close()
                repB.close()
                scopeA.cancel()
                scopeB.cancel()
                mgrA.close()
                mgrB.close()
                presenceA.close()
                presenceB.close()
            }
        }
    }

    testSuite("Boot-epoch clock dominance") {
        test("restarted peer dominates prior leave tombstones.") {
            val scopeA1 = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val scopeA2 = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val scopeB = CoroutineScope(Dispatchers.Default + SupervisorJob())

            val mgrA = LavaNetworkRoomManager(InMemoryMeshLoom(PeerId("peer-a")), ReplicaId("peer-a"))
            val mgrB = LavaNetworkRoomManager(InMemoryMeshLoom(PeerId("peer-b")), ReplicaId("peer-b"))

            val presenceA = LavaPresenceService(ReplicaId("peer-a"))
            val presenceB = LavaPresenceService(ReplicaId("peer-b"))

            val roomKey = LavaRendezvous.derivePersonalRoomKey("alice", byteArrayOf(5, 6, 7, 8))
            val handleA = mgrA.openUserRoom("alice", roomKey)
            val handleB = mgrB.openUserRoom("alice", roomKey)

            val repA1 = RoomPresenceReplicator(
                localPeerId = ReplicaId("peer-a"),
                presenceSeam = handleA.muxSeam.channel(RoomPresenceReplicator.TAG_PRESENCE),
                presenceService = presenceA,
                scope = scopeA1,
                bootEpoch = 100L,
            )
            val repB = RoomPresenceReplicator(
                localPeerId = ReplicaId("peer-b"),
                presenceSeam = handleB.muxSeam.channel(RoomPresenceReplicator.TAG_PRESENCE),
                presenceService = presenceB,
                scope = scopeB,
                bootEpoch = 100L,
            )

            try {
                val docId = DocId("doc-restart")
                presenceA.updateLocalCaret(docId, offset = 5)
                until(5.seconds) {
                    presenceB.observePresence(docId).value[ReplicaId("peer-a")]?.cursor?.index == 5
                }

                // Peer A clears presence (sends leave tombstone) and closes
                presenceA.clearPresence(docId)
                until(5.seconds) {
                    presenceB.observePresence(docId).value[ReplicaId("peer-a")] == null
                }
                repA1.close()
                scopeA1.cancel()

                // Peer A restarts with a newer bootEpoch
                val repA2 = RoomPresenceReplicator(
                    localPeerId = ReplicaId("peer-a"),
                    presenceSeam = handleA.muxSeam.channel(RoomPresenceReplicator.TAG_PRESENCE),
                    presenceService = presenceA,
                    scope = scopeA2,
                    bootEpoch = 200L,
                )
                try {
                    presenceA.updateLocalCaret(docId, offset = 99)
                    until(5.seconds) {
                        presenceB.observePresence(docId).value[ReplicaId("peer-a")]?.cursor?.index == 99
                    }
                    assertEquals(99, presenceB.observePresence(docId).value[ReplicaId("peer-a")]?.cursor?.index)
                } finally {
                    repA2.close()
                }
            } finally {
                repB.close()
                scopeA2.cancel()
                scopeB.cancel()
                mgrA.close()
                mgrB.close()
                presenceA.close()
                presenceB.close()
            }
        }
    }

    testSuite("TTL cursor expiry") {
        test("evicts stale remote peer presence when TTL expires.") {
            val scopeA = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val scopeB = CoroutineScope(Dispatchers.Default + SupervisorJob())

            var nowB = 1_000L
            val mgrA = LavaNetworkRoomManager(InMemoryMeshLoom(PeerId("peer-a")), ReplicaId("peer-a"))
            val mgrB = LavaNetworkRoomManager(InMemoryMeshLoom(PeerId("peer-b")), ReplicaId("peer-b"))

            val presenceA = LavaPresenceService(ReplicaId("peer-a"))
            val presenceB = LavaPresenceService(ReplicaId("peer-b"))

            val roomKey = LavaRendezvous.derivePersonalRoomKey("alice", byteArrayOf(9, 10, 11, 12))
            val handleA = mgrA.openUserRoom("alice", roomKey)
            val handleB = mgrB.openUserRoom("alice", roomKey)

            val repA = RoomPresenceReplicator(
                localPeerId = ReplicaId("peer-a"),
                presenceSeam = handleA.muxSeam.channel(RoomPresenceReplicator.TAG_PRESENCE),
                presenceService = presenceA,
                scope = scopeA,
                ttlMs = 500L,
            )
            val repB = RoomPresenceReplicator(
                localPeerId = ReplicaId("peer-b"),
                presenceSeam = handleB.muxSeam.channel(RoomPresenceReplicator.TAG_PRESENCE),
                presenceService = presenceB,
                scope = scopeB,
                ttlMs = 500L,
                clock = { nowB },
            )

            try {
                val docId = DocId("doc-ttl")
                presenceA.updateLocalCaret(docId, offset = 15)
                until(5.seconds) {
                    presenceB.observePresence(docId).value[ReplicaId("peer-a")]?.cursor?.index == 15
                }

                // Stop A so no more heartbeats arrive, then advance B's clock past TTL
                repA.close()
                scopeA.cancel()

                nowB += 1_000L
                repB.sweepExpiredRemotePeers()

                assertNull(presenceB.observePresence(docId).value[ReplicaId("peer-a")])
            } finally {
                repB.close()
                scopeB.cancel()
                mgrA.close()
                mgrB.close()
                presenceA.close()
                presenceB.close()
            }
        }
    }
}
