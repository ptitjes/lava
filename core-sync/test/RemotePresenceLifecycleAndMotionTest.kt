package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.coalescing.framePaced
import io.github.ptitjes.lava.core.presence.CollaboratorPalette
import io.github.ptitjes.lava.core.presence.LavaPresenceService
import io.github.ptitjes.lava.core.text.base.CaretAnchor
import io.github.ptitjes.lava.core.sync.CursorPosition
import io.github.ptitjes.lava.core.sync.PeerPresence
import io.github.ptitjes.lava.core.sync.PresenceState
import io.kotest.assertions.nondeterministic.until
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

val RemotePresenceLifecycleAndMotionTest by testSuite {

    testSuite("CollaboratorPalette slot stability") {
        test("maps peerIds deterministically to 0..11 slots.") {
            val peerA = ReplicaId("peer-alpha")
            val peerB = ReplicaId("peer-beta")
            val slotA1 = CollaboratorPalette.slotForPeer(peerA)
            val slotA2 = CollaboratorPalette.slotForPeer(peerA)
            val slotB = CollaboratorPalette.slotForPeer(peerB)

            assertEquals(slotA1, slotA2, "Slot mapping must be strictly deterministic")
            assertTrue(slotA1 in 0 until CollaboratorPalette.SLOT_COUNT)
            assertTrue(slotB in 0 until CollaboratorPalette.SLOT_COUNT)

            val hexA = CollaboratorPalette.hexColorForSlot(slotA1, isDark = true)
            val hexB = CollaboratorPalette.hexColorForSlot(slotB, isDark = true)
            assertTrue(hexA.startsWith("#"))
            assertTrue(hexB.startsWith("#"))
        }
    }

    testSuite("Presence Frame Pacing (16ms throttle)") {
        test("framePaced flow coalesces rapid high-frequency presence updates.") {
            val upstream = MutableStateFlow<Map<ReplicaId, PeerPresence>>(emptyMap())
            val pacedFlow = upstream.framePaced(frameDurationMs = 16L)

            val emitted = mutableListOf<Map<ReplicaId, PeerPresence>>()
            val job = launch {
                pacedFlow.collect { emitted.add(it) }
            }

            // Emit 20 rapid presence updates within 10ms
            for (i in 1..20) {
                val p = PeerPresence(
                    peerId = ReplicaId("peer-active"),
                    cursor = CursorPosition(index = i),
                    updatedAt = i.toLong(),
                )
                upstream.value = mapOf(ReplicaId("peer-active") to p)
                delay(1.milliseconds)
            }

            until(2.seconds) {
                emitted.lastOrNull()?.get(ReplicaId("peer-active"))?.cursor?.index == 20
            }
            assertTrue(emitted.isNotEmpty())
            assertTrue(emitted.size < 20, "Frame pacing must throttle 20 rapid emissions down to <20 frames")
            assertEquals(20, emitted.last()[ReplicaId("peer-active")]?.cursor?.index)

            job.cancel()
        }
    }

    testSuite("Presence Lifecycle in LavaPresenceService") {
        test("tracks local carets and merges remote collaborator carets with CaretAnchors.") {
            val service = LavaPresenceService(localPeerId = ReplicaId("peer-local"))
            val docId = DocId("doc-motion-1")
            val presenceFlow = service.observePresence(docId)

            val localAnchor = CaretAnchor(entityId = FugueId(10L, ReplicaId("peer-local"), 1L))
            service.updateLocalCaret(docId, offset = 10, anchor = localAnchor)

            val localEntry = presenceFlow.value[ReplicaId("peer-local")]
            assertNotNull(localEntry)
            assertEquals(10, localEntry.cursor.index)
            assertEquals(localAnchor, localEntry.cursor.anchor)

            // Add remote presence
            val remoteAnchor = CaretAnchor(entityId = FugueId(20L, ReplicaId("peer-remote"), 1L))
            val remoteP = PeerPresence(
                peerId = ReplicaId("peer-remote"),
                cursor = CursorPosition(index = 20, anchor = remoteAnchor),
                updatedAt = 500L,
            )
            service.updateRemotePresence(docId, remoteP)

            assertEquals(2, presenceFlow.value.size)
            assertEquals(20, presenceFlow.value[ReplicaId("peer-remote")]?.cursor?.index)

            // Remove remote presence on peer departure
            service.removePeerPresence(docId, ReplicaId("peer-remote"))
            assertEquals(1, presenceFlow.value.size)
            assertFalse(presenceFlow.value.containsKey(ReplicaId("peer-remote")))

            service.close()
        }

        test("suppresses PresenceState emissions on heartbeat-only timestamp bumps while keeping raw presence updated.") {
            val service = LavaPresenceService(localPeerId = ReplicaId("peer-local"))
            val docId = DocId("doc-heartbeat-eq")
            val remotePeer = ReplicaId("peer-remote")
            val stateFlow = service.observePresenceState(docId)
            val rawFlow = service.observePresence(docId)
            val emissions = mutableListOf<PresenceState>()
            val collector = launch { stateFlow.collect { emissions.add(it) } }
            try {
                until(2.seconds) { emissions.size == 1 }

                service.updateRemotePresence(
                    docId,
                    PeerPresence(
                        peerId = remotePeer,
                        cursor = CursorPosition(index = 12),
                        updatedAt = 1_000L,
                        displayName = "Alice",
                        personaId = "persona:alice",
                    ),
                )
                until(2.seconds) { emissions.size == 2 }
                assertEquals(1_000L, stateFlow.value.remoteCarets.single().lastActiveTimestamp)

                // Heartbeat-only timestamp bumps: raw presence updates, PresenceState does not emit.
                for (ts in listOf(1_100L, 1_200L, 1_300L)) {
                    service.updateRemotePresence(
                        docId,
                        PeerPresence(
                            peerId = remotePeer,
                            cursor = CursorPosition(index = 12),
                            updatedAt = ts,
                            displayName = "Alice",
                            personaId = "persona:alice",
                        ),
                    )
                }
                delay(50.milliseconds)
                assertEquals(1_300L, rawFlow.value[remotePeer]?.updatedAt)
                assertEquals(2, emissions.size, "Heartbeat-only updates must not emit new PresenceState")
                assertEquals(1_000L, stateFlow.value.remoteCarets.single().lastActiveTimestamp)

                // Semantic cursor move emits with updated timestamp.
                service.updateRemotePresence(
                    docId,
                    PeerPresence(
                        peerId = remotePeer,
                        cursor = CursorPosition(index = 15),
                        updatedAt = 1_400L,
                        displayName = "Alice",
                        personaId = "persona:alice",
                    ),
                )
                until(2.seconds) { emissions.size == 3 }
                assertEquals(15, stateFlow.value.remoteCarets.single().offset)
                assertEquals(1_400L, stateFlow.value.remoteCarets.single().lastActiveTimestamp)
            } finally {
                collector.cancel()
                service.close()
            }
        }
    }
}
