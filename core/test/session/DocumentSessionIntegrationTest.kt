package io.github.ptitjes.lava.core.session

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.text.Text
import io.github.ptitjes.lava.core.document.LavaDocumentStore
import io.github.ptitjes.lava.core.presence.LavaPresenceService
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.sync.CursorPosition
import io.github.ptitjes.lava.core.sync.PeerPresence
import io.kotest.assertions.nondeterministic.until
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

val DocumentSessionIntegrationTest by testSuite {

    testSuite("DocumentStore Leases and Presence CaretAnchor Resolution") {
        test("acquires lease and resolves remote CaretAnchors against live Rope.") {
            val store = InMemoryDurableStore()
            val docStore = LavaDocumentStore(store = store, peerId = "peer-a", evictionTimeoutMs = 0L)
            val presenceService = LavaPresenceService(localPeerId = "peer-a")

            val lease = docStore.acquireLease("doc-session-test", DocTypeIds.TEXT)
            val textDoc = lease.document as Text

            // Initial text: "Hello World"
            textDoc.edit {
                insert(0, "Hello World")
            }

            // Peer B places cursor with CaretAnchor at offset 5 ("Hello")
            val anchorAt5 = textDoc.currentRope.caretAnchorAt(5)
            val remotePresence = PeerPresence(
                peerId = "peer-b",
                cursor = CursorPosition(index = 5, anchor = anchorAt5),
                selection = null,
                updatedAt = 100L,
            )
            presenceService.updateRemotePresence("doc-session-test", remotePresence)

            until(5.seconds) { presenceService.observePresenceState("doc-session-test").value.remoteCarets.isNotEmpty() }

            val carets = presenceService.observePresenceState("doc-session-test").value.remoteCarets
            assertEquals(1, carets.size)
            val peerBCaret = carets.first()
            assertEquals("peer-b", peerBCaret.peerId)
            assertEquals(5, peerBCaret.offset)

            // Local edits text at beginning: "Super Hello World"
            docStore.insertText("doc-session-test", 0, "Super ")

            // Remote anchor should drift-free resolve to 11 ("Super Hello")
            val resolvedOffset = peerBCaret.resolveOffset(textDoc.currentRope)
            assertEquals(11, resolvedOffset)

            lease.release()
            assertTrue(lease.isReleased)

            presenceService.close()
            docStore.close()
            store.close()
        }
    }
}
