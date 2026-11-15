package io.github.ptitjes.lava.core.presence

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.editor.model.CaretAnchor
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.sync.CursorPosition
import io.github.ptitjes.lava.core.sync.PeerPresence
import io.github.ptitjes.lava.core.sync.SelectionRange
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import us.tractat.kuilt.crdt.ReplicaId

val PresenceServiceTest by testSuite {

    testSuite("Ephemeral Peer Presence Lifecycle") {
        test("manages per-document ephemeral PeerPresence state with CaretAnchor and fallback offset.") {
            val service = LavaPresenceService(peerId = "peer-local")

            val flow = service.observePresence(DocId("doc-pres-1"))
            assertTrue(flow.value.isEmpty())

            val anchor = CaretAnchor(entityId = us.tractat.kuilt.crdt.FugueId(42L, us.tractat.kuilt.crdt.ReplicaId("peer-1"), 1L))
            val selStartAnchor = CaretAnchor(entityId = us.tractat.kuilt.crdt.FugueId(40L, us.tractat.kuilt.crdt.ReplicaId("peer-1"), 2L))
            val selEndAnchor = CaretAnchor(entityId = us.tractat.kuilt.crdt.FugueId(45L, us.tractat.kuilt.crdt.ReplicaId("peer-1"), 3L))

            service.updateLocalCaret(
                docId = "doc-pres-1",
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
            val service = LavaPresenceService(peerId = "peer-local")
            val flow = service.observePresence(DocId("doc-pres-2"))

            val remotePresence = PeerPresence(
                peerId = ReplicaId("peer-remote-1"),
                cursor = CursorPosition(index = 25, anchor = null),
                selection = null,
                updatedAt = 1000L,
            )
            service.updateRemotePresence("doc-pres-2", remotePresence)

            assertEquals(1, flow.value.size)
            assertEquals(25, flow.value[ReplicaId("peer-remote-1")]?.cursor?.index)

            service.removePeerPresence("doc-pres-2", "peer-remote-1")
            assertTrue(flow.value.isEmpty())

            service.updateRemotePresence("doc-pres-2", remotePresence)
            assertEquals(1, flow.value.size)

            service.clearPresence("doc-pres-2")
            assertTrue(flow.value.isEmpty())

            service.close()
        }

        test("exposes frame-paced presence flow throttled to 16ms.") {
            val service = LavaPresenceService(peerId = "peer-local")
            val framePacedFlow = service.observePresenceFramePaced(DocId("doc-pres-3"), frameDurationMs = 16L)

            val emittedMaps = mutableListOf<Map<ReplicaId, PeerPresence>>()
            val job = launch {
                framePacedFlow.collect { emittedMaps.add(it) }
            }

            delay(30.milliseconds)

            // Emit rapid updates
            for (i in 1..10) {
                service.updateLocalCaret("doc-pres-3", offset = i)
            }

            delay(60.milliseconds)

            assertTrue(emittedMaps.isNotEmpty())
            // Should have been conflated to fewer emissions than 10
            assertTrue(emittedMaps.size < 10)
            assertEquals(10, emittedMaps.last()[ReplicaId("peer-local")]?.cursor?.index)

            job.cancel()
            service.close()
        }
    }
}
