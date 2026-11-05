package io.github.ptitjes.lava.core.session

import de.infix.testBalloon.framework.core.testSuite
import io.kotest.assertions.nondeterministic.until
import io.github.ptitjes.lava.core.crdt.Text
import io.github.ptitjes.lava.core.document.LavaDocumentStore
import io.github.ptitjes.lava.core.editor.model.CaretAnchor
import io.github.ptitjes.lava.core.presence.LavaPresenceService
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.sync.CursorPosition
import io.github.ptitjes.lava.core.sync.PeerPresence
import kotlinx.coroutines.delay
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

val DocumentSessionIntegrationTest by testSuite {

    testSuite("DocumentSession Leases, Presence, and Mention Conversion") {
        test("wraps DocumentStore lease and resolves remote CaretAnchors against live Rope.") {
            val store = InMemoryDurableStore()
            val docStore = LavaDocumentStore(store = store, peerId = "peer-a")
            val presenceService = LavaPresenceService(localPeerId = "peer-a")

            val lease = docStore.acquireLease("doc-session-test", DocTypeIds.TEXT)
            val textDoc = lease.document as Text

            // Initial text: "Hello World"
            textDoc.edit {
                insert(0, "Hello World")
            }

            val session = TextDocumentSession(
                rootId = "root-1",
                docId = "doc-session-test",
                initialTitle = "doc-session-test",
                document = textDoc,
                store = store,
                peerId = "peer-a",
                lease = lease,
                presenceService = presenceService,
            )

            val handle = session.acquire()
            assertEquals(1, session.refCount.value)

            // Peer B places cursor with CaretAnchor at offset 5 ("Hello")
            val anchorAt5 = textDoc.currentRope.caretAnchorAt(5)
            val remotePresence = PeerPresence(
                peerId = "peer-b",
                cursor = CursorPosition(index = 5, anchor = anchorAt5),
                selection = null,
                updatedAt = 100L,
            )
            presenceService.updateRemotePresence("doc-session-test", remotePresence)

            until(5.seconds) { session.presenceState.value.remoteCarets.isNotEmpty() }

            val carets = session.presenceState.value.remoteCarets
            assertEquals(1, carets.size)
            val peerBCaret = carets.first()
            assertEquals("peer-b", peerBCaret.peerId)
            assertEquals(5, peerBCaret.offset)

            // Local edits text at beginning: "Super Hello World"
            session.insertText(0, "Super ")

            // Remote anchor should drift-free resolve to 11 ("Super Hello")
            until(5.seconds) { session.presenceState.value.remoteCarets.firstOrNull()?.offset == 11 }

            val updatedCarets = session.presenceState.value.remoteCarets
            assertEquals(1, updatedCarets.size)
            assertEquals(11, updatedCarets.first().offset)

            handle.release()
            assertEquals(0, session.refCount.value)
            assertTrue(lease.isReleased)

            presenceService.close()
            docStore.close()
            store.close()
        }

        test("converts unlinked mention to document link and semantic entity.") {
            val store = InMemoryDurableStore()
            val docStore = LavaDocumentStore(store = store, peerId = "peer-a")
            val presenceService = LavaPresenceService(localPeerId = "peer-a")

            val lease = docStore.acquireLease("doc-mention-test", DocTypeIds.TEXT)
            val textDoc = lease.document as Text
            textDoc.edit {
                insert(0, "Referencing ProjectAlpha here.")
            }

            val session = TextDocumentSession(
                rootId = "root-1",
                docId = "doc-mention-test",
                initialTitle = "doc-mention-test",
                document = textDoc,
                store = store,
                peerId = "peer-a",
                lease = lease,
                presenceService = presenceService,
            )

            // Convert "ProjectAlpha" at offset 12..24 into [ProjectAlpha](lava:doc:alpha-doc)
            val linkConverted = session.convertUnlinkedMentionToLink(
                offset = 12,
                length = 12,
                mentionText = "ProjectAlpha",
                targetDocId = "alpha-doc",
            )
            assertTrue(linkConverted)
            assertEquals("Referencing [ProjectAlpha](lava:doc:alpha-doc) here.", session.contentState.value.text)

            // Convert to semantic entity
            val entityConverted = session.convertUnlinkedMentionToEntity(
                offset = 0,
                length = 11,
                mentionText = "Referencing",
                entityIri = "http://example.org/ref",
                predicate = "http://example.org/pred",
            )
            assertTrue(entityConverted)
            assertTrue(session.contentState.value.text.startsWith("{=http://example.org/ref {+http://example.org/pred}}Referencing{/}"))

            session.dispose()
            assertTrue(lease.isReleased)

            presenceService.close()
            docStore.close()
            store.close()
        }
    }
}
