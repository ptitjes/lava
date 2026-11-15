package io.github.ptitjes.lava.core.presence

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.editor.model.CaretAnchor
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.toDocId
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
    }
}
