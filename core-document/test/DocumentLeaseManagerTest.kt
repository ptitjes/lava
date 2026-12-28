package io.github.ptitjes.lava.core.document

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.text.RichText
import io.github.ptitjes.lava.core.text.Text
import io.github.ptitjes.lava.core.text.TextEditor
import io.github.ptitjes.lava.core.text.TextRope
import io.kotest.assertions.nondeterministic.until
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.delay
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.store.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

val DocumentLeaseManagerTest by testSuite {

    class QueuingDispatcher : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            queue.addLast(block)
        }

        fun drain() {
            while (queue.isNotEmpty()) {
                queue.removeFirst().run()
            }
        }
    }

    class LeaseManagerFixture(
        evictionTimeoutMs: Long = 30_000L,
        debounceTimeoutMs: Long = 50L,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) {
        val store = InMemoryDurableStore()
        val metadataResolver = DocumentMetadataAndOfflineResolver(store = store, peerId = ReplicaId("peer-test"))
        val persister =
            DocumentPersister(
                store = store,
                metadataResolver = metadataResolver,
                debounceTimeoutMs = debounceTimeoutMs,
                dispatcher = dispatcher,
            )
        val leaseManager =
            DocumentLeaseManager(
                store = store,
                metadataResolver = metadataResolver,
                persister = persister,
                peerId = ReplicaId("peer-test"),
                evictionTimeoutMs = evictionTimeoutMs,
                dispatcher = dispatcher,
            )

        suspend fun close() {
            leaseManager.close()
            persister.close()
        }
    }

    testSuite("Lease Management & Reference Counting") {
        testFixture { LeaseManagerFixture() } closeWith { close() } asParameterForEach {
            test("acquiring a lease loads document and persists docTypeId metadata in meta.json.") { f ->
                val lease = f.leaseManager.acquireLease(DocId("doc-1"), DocTypeIds.MarkdownLd)
                assertEquals(DocId("doc-1"), lease.docId)
                assertEquals(DocTypeIds.MarkdownLd, lease.docTypeId)
                assertTrue(lease.document is RichText<*, *>)
                assertEquals(1, f.leaseManager.leaseCount(DocId("doc-1")))
                assertFalse(lease.isReleased)

                // Verify meta.json was written
                val meta = f.store.read(DurableStoreKeys.docMeta(DocId("doc-1")))
                assertNotNull(meta)
                assertEquals(DocTypeIds.MARKDOWN_LD, meta.docTypeId)

                lease.release()
                assertTrue(lease.isReleased)
                assertEquals(0, f.leaseManager.leaseCount(DocId("doc-1")))
            }

            test("multiple leases share canonical in-memory instance and increment reference count.") { f ->
                val lease1 = f.leaseManager.acquireLease(DocId("shared-doc"), DocTypeIds.Text)
                assertEquals(1, f.leaseManager.leaseCount(DocId("shared-doc")))

                val lease2 = f.leaseManager.acquireLease(DocId("shared-doc"))
                assertEquals(2, f.leaseManager.leaseCount(DocId("shared-doc")))

                // Must be exact same in-memory Document instance
                assertSame(lease1.document, lease2.document)

                lease1.release()
                assertTrue(lease1.isReleased)
                assertFalse(lease2.isReleased)
                assertEquals(1, f.leaseManager.leaseCount(DocId("shared-doc")))

                lease2.release()
                assertTrue(lease2.isReleased)
                assertEquals(0, f.leaseManager.leaseCount(DocId("shared-doc")))
            }

            test("updateDocTypeId updates active document docTypeId in memory and in persister.") { f ->
                val lease = f.leaseManager.acquireLease(DocId("type-doc"), DocTypeIds.Text)
                assertEquals(DocTypeIds.Text, f.leaseManager.peekDocTypeId(DocId("type-doc")))

                f.leaseManager.updateDocTypeId(DocId("type-doc"), DocTypeIds.MarkdownLd)
                assertEquals(DocTypeIds.MarkdownLd, f.leaseManager.peekDocTypeId(DocId("type-doc")))

                lease.release()
            }
        }
    }

    testSuite("Eviction Grace Period & Lifecycle") {
        testFixture { LeaseManagerFixture(evictionTimeoutMs = 150L) } closeWith { close() } asParameterForEach {
            test("re-acquiring lease within eviction grace period cancels eviction.") { f ->
                val lease1 = f.leaseManager.acquireLease(DocId("grace-doc"), DocTypeIds.Text)
                val docInstance = lease1.document
                lease1.release()
                assertEquals(0, f.leaseManager.leaseCount(DocId("grace-doc")))

                // Re-acquire before 150ms timeout expires
                delay(50.milliseconds)
                val lease2 = f.leaseManager.acquireLease(DocId("grace-doc"))
                assertEquals(1, f.leaseManager.leaseCount(DocId("grace-doc")))
                assertSame(docInstance, lease2.document)

                // Now release and let timeout expire
                lease2.release()
                until(5.seconds) { f.leaseManager.peekDocument(DocId("grace-doc")) == null }

                // Should have been evicted from active cache and unregistered from persister
                assertNull(f.leaseManager.peekDocument(DocId("grace-doc")))
                assertFalse(f.leaseManager.activeLeases.value.contains(DocId("grace-doc")))
            }
        }

        testFixture { LeaseManagerFixture(evictionTimeoutMs = 0L) } closeWith { close() } asParameterForEach {
            test("zero eviction timeout immediately evicts document upon lease release.") { f ->
                val lease = f.leaseManager.acquireLease(DocId("zero-evict-doc"), DocTypeIds.Text)
                val doc = lease.document as Text
                doc.edit { insert(0, "Instant Evict Content") }

                assertEquals(1, f.leaseManager.leaseCount(DocId("zero-evict-doc")))
                assertTrue(f.leaseManager.activeLeases.value.contains(DocId("zero-evict-doc")))

                lease.release()
                until(5.seconds) { f.leaseManager.peekDocument(DocId("zero-evict-doc")) == null }

                assertNull(f.leaseManager.peekDocument(DocId("zero-evict-doc")))
                assertFalse(f.leaseManager.activeLeases.value.contains(DocId("zero-evict-doc")))
            }
        }

        testFixture {
            val dispatcher = QueuingDispatcher()
            dispatcher to
                LeaseManagerFixture(
                    evictionTimeoutMs = 0L,
                    debounceTimeoutMs = 0L,
                    dispatcher = dispatcher,
                )
        } closeWith { second.close() } asParameterForEach {
            test("re-acquiring while zero-timeout eviction flush is pending preserves content and tracking.") {
                (dispatcher, f) ->
                val docId = DocId("zero-evict-race-doc")
                val lease1 = f.leaseManager.acquireLease(docId, DocTypeIds.Text)
                val doc1 = lease1.document as Text
                doc1.edit { insert(0, "Initial") }

                lease1.release()

                // Immediately re-acquire before the queued eviction flush executes.
                val lease2 = f.leaseManager.acquireLease(docId)
                val doc2 = lease2.document as Text
                assertEquals("Initial", doc2.currentView.text())
                assertSame(doc1, doc2)

                // Subsequent edit must still be observed and persisted across release and reload.
                doc2.edit { insert(length, " + Updated") }
                dispatcher.drain()

                lease2.release()
                dispatcher.drain()

                assertNull(f.leaseManager.peekDocument(docId))
                assertEquals("Initial + Updated", f.store.read(DurableStoreKeys.docText(docId)))

                val lease3 = f.leaseManager.acquireLease(docId)
                val doc3 = lease3.document as Text
                assertEquals("Initial + Updated", doc3.currentView.text())
                lease3.release()
                dispatcher.drain()
            }

            test("draining after zero-timeout release evicts document and persists edits to store.") {
                (dispatcher, f) ->
                val docId = DocId("zero-evict-drain-doc")
                val lease1 = f.leaseManager.acquireLease(docId, DocTypeIds.Text)
                val doc1 = lease1.document as Text
                doc1.edit { insert(0, "Initial") }

                lease1.release()
                dispatcher.drain()

                assertNull(f.leaseManager.peekDocument(docId))
                assertFalse(f.leaseManager.activeLeases.value.contains(docId))
                assertEquals("Initial", f.store.read(DurableStoreKeys.docText(docId)))

                val lease2 = f.leaseManager.acquireLease(docId)
                val doc2 = lease2.document as Text
                assertEquals("Initial", doc2.currentView.text())
                lease2.release()
                dispatcher.drain()
            }
        }
    }

    testSuite("Active Leases & getOrCreateDocument") {
        testFixture { LeaseManagerFixture() } closeWith { close() } asParameterForEach {
            test("activeLeases reflects loaded and active documents.") { f ->
                assertTrue(f.leaseManager.activeLeases.value.isEmpty())

                val lease = f.leaseManager.acquireLease(DocId("tracked-doc"), DocTypeIds.Text)
                assertTrue(f.leaseManager.activeLeases.value.contains(DocId("tracked-doc")))

                lease.release()
            }

            test("getOrCreateDocument initializes canonical document with refCount 0 without acquiring a lease.") { f ->
                val doc = f.leaseManager.getOrCreateDocument(DocId("created-doc"), DocTypeIds.Text)
                assertNotNull(doc)
                assertEquals(0, f.leaseManager.leaseCount(DocId("created-doc")))
                assertSame(doc, f.leaseManager.peekDocument(DocId("created-doc")))
                assertTrue(f.leaseManager.activeLeases.value.contains(DocId("created-doc")))

                val doc2 = f.leaseManager.getOrCreateDocument(DocId("created-doc"), DocTypeIds.Text)
                assertSame(doc, doc2)
            }
        }
    }

    testSuite("Shutdown Flushing on Close") {
        testFixture { LeaseManagerFixture() } closeWith { close() } asParameterForEach {
            test("close flushes active undo group and clears managed documents.") { f ->
                val lease = f.leaseManager.acquireLease(DocId("close-doc"), DocTypeIds.Text)
                val doc = lease.document
                @Suppress("UNCHECKED_CAST")
                (doc as io.github.ptitjes.lava.core.text.Document<*, TextRope<Unit>, TextEditor<Unit>>).edit {
                    insert(0, "Pending Group")
                }

                f.leaseManager.close()

                assertEquals(1, doc.undoStackDepth(), "Active undo group must be flushed on close()")
                assertNull(f.leaseManager.peekDocument(DocId("close-doc")))
                assertTrue(f.leaseManager.activeLeases.value.isEmpty())
            }
        }
    }
}
