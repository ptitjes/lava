package io.github.ptitjes.lava.core.presence

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.text.base.CaretAnchor
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.toDocId
import io.github.ptitjes.lava.core.sync.CursorPosition
import io.github.ptitjes.lava.core.sync.PeerPresence
import io.kotest.assertions.nondeterministic.until
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

val PresenceServiceTest by testSuite {

    testSuite("Ephemeral Peer Presence Lifecycle") {
        test("manages per-document ephemeral PeerPresence state with CaretAnchor and fallback offset.") {
            val service = LavaPresenceService(localPeerId = ReplicaId("peer-local"))

            val flow = service.observePresence(DocId("doc-pres-1"))
            assertTrue(flow.value.isEmpty())

            val anchor = CaretAnchor(entityId = FugueId(42L, ReplicaId("peer-1"), 1L))
            val selStartAnchor = CaretAnchor(entityId = FugueId(40L, ReplicaId("peer-1"), 2L))
            val selEndAnchor = CaretAnchor(entityId = FugueId(45L, ReplicaId("peer-1"), 3L))

            service.updateLocalCaret(
                docId = DocId("doc-pres-1"),
                offset = 15,
                anchor = anchor,
                selectionStart = 12,
                selectionEnd = 18,
                selectionStartAnchor = selStartAnchor,
                selectionEndAnchor = selEndAnchor,
            )

            val current = flow.value
            assertEquals(1, current.size)
            val localPresence = current[ReplicaId("peer-local")]
            assertNotNull(localPresence)
            assertEquals(15, localPresence.cursor.index)
            assertEquals(anchor, localPresence.cursor.anchor)
            val selection = localPresence.selection
            assertNotNull(selection)
            assertEquals(12, selection.start)
            assertEquals(18, selection.end)
            assertEquals(selStartAnchor, selection.startAnchor)
            assertEquals(selEndAnchor, selection.endAnchor)

            service.close()
        }

        test("merges remote presence and handles peer removal and clear.") {
            val service = LavaPresenceService(localPeerId = ReplicaId("peer-local"))
            val flow = service.observePresence(DocId("doc-pres-2"))

            val remotePresence = PeerPresence(
                peerId = ReplicaId("peer-remote-1"),
                cursor = CursorPosition(index = 25, anchor = null),
                selection = null,
                updatedAt = 1000L,
            )
            service.updateRemotePresence(DocId("doc-pres-2"), remotePresence)

            assertEquals(1, flow.value.size)
            assertEquals(25, flow.value[ReplicaId("peer-remote-1")]?.cursor?.index)

            service.removePeerPresence(DocId("doc-pres-2"), ReplicaId("peer-remote-1"))
            assertTrue(flow.value.isEmpty())

            service.updateRemotePresence(DocId("doc-pres-2"), remotePresence)
            assertEquals(1, flow.value.size)

            service.clearPresence(DocId("doc-pres-2"))
            assertTrue(flow.value.isEmpty())

            service.close()
        }

        test("exposes frame-paced presence flow throttled to 16ms.") {
            val service = LavaPresenceService(localPeerId = ReplicaId("peer-local"))
            val framePacedFlow = service.observePresenceFramePaced(DocId("doc-pres-3"), frameDurationMs = 16L)

            val emittedMaps = mutableListOf<Map<ReplicaId, PeerPresence>>()
            val job = launch {
                framePacedFlow.collect { emittedMaps.add(it) }
            }

            for (i in 1..5) {
                service.updateLocalCaret(DocId("doc-pres-3"), offset = i)
                delay(2.milliseconds)
            }

            until(2.seconds) { emittedMaps.isNotEmpty() }
            assertTrue(emittedMaps.isNotEmpty())
            assertTrue(emittedMaps.size < 5, "Frame pacing must throttle rapid consecutive emissions")

            job.cancel()
            service.close()
        }

        test("updates shared presence density and clears local presence when incognito is enabled.") {
            val service = LavaPresenceService(localPeerId = ReplicaId("peer-local"))
            val docId = DocId("doc-incognito")
            val events = mutableListOf<LocalPresenceEvent>()
            val collector = launch { service.localEvents.collect { events.add(it) } }
            // Ensure collector is subscribed before emitting events
            delay(10.milliseconds)

            assertEquals(PresenceDensity.FullAwareness, service.presenceDensity.value)
            service.setPresenceDensity(PresenceDensity.SubtleGutter)
            assertEquals(PresenceDensity.SubtleGutter, service.presenceDensity.value)

            service.updateLocalCaret(docId = docId, offset = 7)
            assertNotNull(service.currentLocalPresence()[docId])
            assertNotNull(service.observePresence(docId).value[ReplicaId("peer-local")])

            // Enabling incognito clears local presence, emits Cleared, and suppresses future updates
            service.setIncognito(true)
            assertTrue(service.isIncognito.value)
            assertNull(service.currentLocalPresence()[docId])
            assertNull(service.observePresence(docId).value[ReplicaId("peer-local")])
            until(2.seconds) { events.any { it is LocalPresenceEvent.Cleared && it.docId == docId } }

            service.updateLocalCaret(docId = docId, offset = 12)
            assertNull(service.currentLocalPresence()[docId])

            // Disabling incognito re-enables local presence broadcasting
            service.setIncognito(false)
            service.updateLocalCaret(docId = docId, offset = 14)
            assertEquals(14, service.currentLocalPresence()[docId]?.cursor?.index)

            // Direct removePeerPresence for local peer also clears localPresenceByDoc and emits Cleared
            val clearedBefore = events.count { it is LocalPresenceEvent.Cleared && it.docId == docId }
            service.removePeerPresence(docId, ReplicaId("peer-local"))
            assertNull(service.currentLocalPresence()[docId])
            until(2.seconds) {
                events.count { it is LocalPresenceEvent.Cleared && it.docId == docId } == clearedBefore + 1
            }

            // Removing a remote peer does not emit LocalPresenceEvent.Cleared
            val remotePeer = ReplicaId("peer-remote")
            service.updateRemotePresence(
                docId,
                PeerPresence(
                    peerId = remotePeer,
                    cursor = CursorPosition(index = 3, anchor = null),
                    selection = null,
                    updatedAt = 500L,
                ),
            )
            service.removePeerPresence(docId, remotePeer)
            delay(20.milliseconds)
            assertEquals(
                clearedBefore + 1,
                events.count { it is LocalPresenceEvent.Cleared && it.docId == docId },
            )

            collector.cancel()
            service.close()
        }
    }
}
