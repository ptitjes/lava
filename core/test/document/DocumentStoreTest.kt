package io.github.ptitjes.lava.core.document

import de.infix.testBalloon.framework.core.testSuite
import io.kotest.assertions.nondeterministic.until
import io.github.ptitjes.lava.core.crdt.Text
import io.github.ptitjes.lava.core.crdt.TextCrdt
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichText
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.DocumentChangeEvent
import io.github.ptitjes.lava.core.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

val DocumentStoreTest by testSuite {

    testSuite("Lease Management & Reference Counting") {
        test("acquiring a lease loads document and persists docTypeId metadata in meta.json.") {
            val store = InMemoryDurableStore()
            val docStore = LavaDocumentStore(store = store, peerId = "peer-test")

            val lease = docStore.acquireLease("doc-1", DocTypeIds.MARKDOWN_LD)
            assertEquals("doc-1", lease.docId)
            assertEquals(DocTypeIds.MARKDOWN_LD, lease.docTypeId)
            assertTrue(lease.document is io.github.ptitjes.lava.core.crdt.RichText<*, *>)
            assertEquals(1, docStore.leaseCount("doc-1"))

            // Verify meta.json was written
            val metaBytes = store.read(DurableStoreKeys.docMeta("doc-1"))
            assertNotNull(metaBytes)
            assertTrue(metaBytes.decodeToString().contains(DocTypeIds.MARKDOWN_LD))

            lease.release()
            docStore.close()
            store.close()
        }

        test("multiple leases share canonical in-memory instance and increment reference count.") {
            val store = InMemoryDurableStore()
            val docStore = LavaDocumentStore(store = store, peerId = "peer-test")

            val lease1 = docStore.acquireLease("shared-doc", DocTypeIds.TEXT)
            assertEquals(1, docStore.leaseCount("shared-doc"))

            val lease2 = docStore.acquireLease("shared-doc")
            assertEquals(2, docStore.leaseCount("shared-doc"))

            // Must be exact same in-memory Document instance
            assertSame(lease1.document, lease2.document)

            lease1.release()
            assertEquals(1, docStore.leaseCount("shared-doc"))
            assertFalse(lease2.isReleased)

            lease2.release()
            assertEquals(0, docStore.leaseCount("shared-doc"))

            docStore.close()
            store.close()
        }

        test("re-acquiring lease within eviction grace period cancels eviction.") {
            val store = InMemoryDurableStore()
            val docStore = LavaDocumentStore(store = store, peerId = "peer-test", evictionTimeoutMs = 150L)

            val lease1 = docStore.acquireLease("grace-doc", DocTypeIds.TEXT)
            val docInstance = lease1.document
            lease1.release()
            assertEquals(0, docStore.leaseCount("grace-doc"))

            // Re-acquire before 150ms timeout expires
            delay(50.milliseconds)
            val lease2 = docStore.acquireLease("grace-doc")
            assertEquals(1, docStore.leaseCount("grace-doc"))
            assertSame(docInstance, lease2.document)

            // Now release and let timeout expire
            lease2.release()
            until(2.seconds) { docStore.peekDocument("grace-doc") == null }

            // Should have been evicted from active cache
            assertNull(docStore.peekDocument("grace-doc"))

            docStore.close()
            store.close()
        }
    }

    testSuite("Persistence & Event Emission") {
        test("local edits automatically persist to DurableStore and emit local DocumentChangeEvent.") {
            val store = InMemoryDurableStore()
            val docStore = LavaDocumentStore(store = store, peerId = "peer-test")

            val events = mutableListOf<DocumentChangeEvent>()
            val job = launch {
                docStore.documentEvents.collect { events.add(it) }
            }

            val lease = docStore.acquireLease("edit-doc", DocTypeIds.TEXT)
            val textDoc = lease.document as Text

            textDoc.edit {
                insert(0, "Hello Local Edit")
            }

            until(5.seconds) { events.isNotEmpty() }

            val event = events.last() as DocumentChangeEvent.ContentChanged
            assertEquals("edit-doc", event.docId)
            assertEquals("Hello Local Edit", event.plainText)
            assertTrue(event.isLocal)

            // Verify content was persisted to DurableStore
            val contentBytes = store.read(DurableStoreKeys.docText("edit-doc"))
            assertNotNull(contentBytes)
            assertEquals("Hello Local Edit", contentBytes.decodeToString())

            job.cancel()
            lease.release()
            docStore.close()
            store.close()
        }

        test("remote state merge applies piece, persists to DurableStore, and emits remote DocumentChangeEvent.") {
            val store = InMemoryDurableStore()
            val docStore = LavaDocumentStore(store = store, peerId = "peer-test")

            val events = mutableListOf<DocumentChangeEvent>()
            val job = launch {
                docStore.documentEvents.collect { events.add(it) }
            }

            val lease = docStore.acquireLease("remote-doc", DocTypeIds.TEXT)

            // Create remote CRDT state
            val remoteText = Text(replicaId = us.tractat.kuilt.crdt.ReplicaId("peer-remote"))
            remoteText.edit {
                insert(0, "From Remote Peer")
            }
            val remoteBytes = TextCrdt.encode(remoteText.currentState)

            val changed = docStore.mergeRemoteDocumentState("remote-doc", remoteBytes)
            assertTrue(changed)

            until(5.seconds) { events.isNotEmpty() }

            val event = events.last() as DocumentChangeEvent.ContentChanged
            assertEquals("remote-doc", event.docId)
            assertEquals("From Remote Peer", event.plainText)
            assertFalse(event.isLocal)

            job.cancel()
            lease.release()
            docStore.close()
            store.close()
        }
    }
}
