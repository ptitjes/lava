package io.github.ptitjes.lava.core.sync

import de.infix.testBalloon.framework.core.testSuite
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verifySuspend
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.presence.LocalPresenceEvent
import io.github.ptitjes.lava.core.presence.PresenceService
import io.kotest.assertions.nondeterministic.until
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.session.test.FakeRoom
import us.tractat.kuilt.session.test.fakeRoomPair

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

private fun mockSenderPresenceService(
    localEvents: MutableSharedFlow<LocalPresenceEvent>,
    currentLocal: () -> Map<DocId, PeerPresence> = { emptyMap() },
): PresenceService =
    mock(MockMode.autofill) {
        every { this@mock.localEvents } returns localEvents
        every { currentLocalPresence() } calls { currentLocal() }
    }

private fun mockReceiverPresenceService(
    onUpdate: (DocId, PeerPresence) -> Unit = { _, _ -> },
    onRemove: (DocId, ReplicaId) -> Unit = { _, _ -> },
): PresenceService =
    mock(MockMode.autofill) {
        every { localEvents } returns emptyFlow()
        every { currentLocalPresence() } returns emptyMap()
        everySuspend { updateRemotePresence(any(), any()) } calls { (docId: DocId, presence: PeerPresence) ->
            onUpdate(docId, presence)
        }
        everySuspend { removePeerPresence(any(), any()) } calls { (docId: DocId, peerId: ReplicaId) ->
            onRemove(docId, peerId)
        }
    }

val RoomPresenceReplicatorTest by testSuite {

    testSuite("Multi-peer RoomPresenceReplicator convergence") {
        test("converges cursor and selection across peers over Tag 0x01.") {
            val scopeA = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val scopeB = CoroutineScope(Dispatchers.Default + SupervisorJob())

            val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
            val seamA = roomA.channel("presence")
            val seamB = roomB.channel("presence")
            wireFakeRoomsForPresence(roomA, roomB, "presence", scopeB)

            val eventsA = MutableSharedFlow<LocalPresenceEvent>(extraBufferCapacity = 16)
            val presenceA = mockSenderPresenceService(eventsA)
            val receivedUpdates = mutableMapOf<Pair<DocId, ReplicaId>, PeerPresence>()
            val presenceB = mockReceiverPresenceService(
                onUpdate = { docId, presence -> receivedUpdates[docId to presence.peerId] = presence },
            )

            val repA = RoomPresenceReplicator(
                localPeerId = ReplicaId("peer-a"),
                presenceSeam = seamA,
                presenceService = presenceA,
                scope = scopeA,
            )
            val repB = RoomPresenceReplicator(
                localPeerId = ReplicaId("peer-b"),
                presenceSeam = seamB,
                presenceService = presenceB,
                scope = scopeB,
            )

            try {
                val docId = DocId("doc-1")
                val localPresence = PeerPresence(
                    peerId = ReplicaId("peer-a"),
                    cursor = CursorPosition(index = 42),
                    selection = SelectionRange(start = 10, end = 42),
                )
                eventsA.emit(LocalPresenceEvent.Updated(docId, localPresence))

                until(5.seconds) {
                    receivedUpdates[docId to ReplicaId("peer-a")]?.cursor?.index == 42
                }

                val remote = receivedUpdates[docId to ReplicaId("peer-a")]
                assertEquals(42, remote?.cursor?.index)
                assertEquals(10, remote?.selection?.start)
                assertEquals(42, remote?.selection?.end)
            } finally {
                repA.close()
                repB.close()
                scopeA.cancel()
                scopeB.cancel()
            }
        }
    }

    testSuite("Boot-epoch clock dominance") {
        test("restarted peer dominates prior leave tombstones.") {
            val scopeA1 = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val scopeA2 = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val scopeB = CoroutineScope(Dispatchers.Default + SupervisorJob())

            val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
            val seamA = roomA.channel("presence")
            val seamB = roomB.channel("presence")
            wireFakeRoomsForPresence(roomA, roomB, "presence", scopeB)

            val eventsA = MutableSharedFlow<LocalPresenceEvent>(extraBufferCapacity = 16)
            val presenceA = mockSenderPresenceService(eventsA)
            val remoteByPeer = mutableMapOf<Pair<DocId, ReplicaId>, PeerPresence?>()
            val presenceB = mockReceiverPresenceService(
                onUpdate = { docId, presence -> remoteByPeer[docId to presence.peerId] = presence },
                onRemove = { docId, peerId -> remoteByPeer[docId to peerId] = null },
            )

            val repA1 = RoomPresenceReplicator(
                localPeerId = ReplicaId("peer-a"),
                presenceSeam = seamA,
                presenceService = presenceA,
                scope = scopeA1,
                bootEpoch = 100L,
            )
            val repB = RoomPresenceReplicator(
                localPeerId = ReplicaId("peer-b"),
                presenceSeam = seamB,
                presenceService = presenceB,
                scope = scopeB,
                bootEpoch = 100L,
            )

            try {
                val docId = DocId("doc-restart")
                eventsA.emit(
                    LocalPresenceEvent.Updated(
                        docId,
                        PeerPresence(
                            peerId = ReplicaId("peer-a"),
                            cursor = CursorPosition(index = 5),
                            selection = null,
                        ),
                    ),
                )
                until(5.seconds) {
                    remoteByPeer[docId to ReplicaId("peer-a")]?.cursor?.index == 5
                }

                // Peer A clears presence (sends leave tombstone) and closes
                eventsA.emit(LocalPresenceEvent.Cleared(docId))
                until(5.seconds) {
                    remoteByPeer[docId to ReplicaId("peer-a")] == null
                }
                repA1.close()
                scopeA1.cancel()

                // Peer A restarts with a newer bootEpoch
                val repA2 = RoomPresenceReplicator(
                    localPeerId = ReplicaId("peer-a"),
                    presenceSeam = seamA,
                    presenceService = presenceA,
                    scope = scopeA2,
                    bootEpoch = 200L,
                )
                try {
                    eventsA.emit(
                        LocalPresenceEvent.Updated(
                            docId,
                            PeerPresence(
                                peerId = ReplicaId("peer-a"),
                                cursor = CursorPosition(index = 99),
                                selection = null,
                            ),
                        ),
                    )
                    until(5.seconds) {
                        remoteByPeer[docId to ReplicaId("peer-a")]?.cursor?.index == 99
                    }
                    assertEquals(99, remoteByPeer[docId to ReplicaId("peer-a")]?.cursor?.index)
                } finally {
                    repA2.close()
                }
            } finally {
                repB.close()
                scopeA2.cancel()
                scopeB.cancel()
            }
        }
    }

    testSuite("TTL cursor expiry") {
        test("evicts stale remote peer presence when TTL expires.") {
            val scopeA = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val scopeB = CoroutineScope(Dispatchers.Default + SupervisorJob())

            var nowB = 1_000L
            val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
            val seamA = roomA.channel("presence")
            val seamB = roomB.channel("presence")
            wireFakeRoomsForPresence(roomA, roomB, "presence", scopeB)

            val eventsA = MutableSharedFlow<LocalPresenceEvent>(extraBufferCapacity = 16)
            val presenceA = mockSenderPresenceService(eventsA)
            val remoteByPeer = mutableMapOf<Pair<DocId, ReplicaId>, PeerPresence?>()
            val presenceB = mockReceiverPresenceService(
                onUpdate = { docId, presence -> remoteByPeer[docId to presence.peerId] = presence },
                onRemove = { docId, peerId -> remoteByPeer[docId to peerId] = null },
            )

            val repA = RoomPresenceReplicator(
                localPeerId = ReplicaId("peer-a"),
                presenceSeam = seamA,
                presenceService = presenceA,
                scope = scopeA,
                ttlMs = 500L,
            )
            val repB = RoomPresenceReplicator(
                localPeerId = ReplicaId("peer-b"),
                presenceSeam = seamB,
                presenceService = presenceB,
                scope = scopeB,
                ttlMs = 500L,
                clock = { nowB },
            )

            try {
                val docId = DocId("doc-ttl")
                eventsA.emit(
                    LocalPresenceEvent.Updated(
                        docId,
                        PeerPresence(
                            peerId = ReplicaId("peer-a"),
                            cursor = CursorPosition(index = 15),
                            selection = null,
                        ),
                    ),
                )
                until(5.seconds) {
                    remoteByPeer[docId to ReplicaId("peer-a")]?.cursor?.index == 15
                }

                // Stop A so no more heartbeats arrive, then advance B's clock past TTL
                repA.close()
                scopeA.cancel()

                nowB += 1_000L
                repB.sweepExpiredRemotePeers()

                verifySuspend { presenceB.removePeerPresence(docId, ReplicaId("peer-a")) }
            } finally {
                repB.close()
                scopeB.cancel()
            }
        }
    }
}
