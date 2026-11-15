package io.github.ptitjes.lava.core.document

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.text.RichText
import io.github.ptitjes.lava.core.document.text.Text
import io.github.ptitjes.lava.core.document.text.TextEditor
import io.github.ptitjes.lava.core.document.text.TextRope
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.toDocId
import io.github.ptitjes.lava.core.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.util.runBlockingPlatform
import io.kotest.assertions.nondeterministic.until
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

val DocumentLeaseManagerTest by testSuite {

    class LeaseManagerFixture(
        evictionTimeoutMs: Long = 30_000L,
        debounceTimeoutMs: Long = 50L,
    ) : AutoCloseable {
        val store = InMemoryDurableStore()
        val metadataResolver = DocumentMetadataAndOfflineResolver(store = store, peerId = ReplicaId("peer-test"))
        val persister =
            DocumentPersister(
                store = store,
                metadataResolver = metadataResolver,
                debounceTimeoutMs = debounceTimeoutMs,
            )
        val leaseManager =
            DocumentLeaseManager(
                store = store,
                metadataResolver = metadataResolver,
                persister = persister,
                peerId = ReplicaId("peer-test"),
                evictionTimeoutMs = evictionTimeoutMs,
            )

        override fun close() {
            runBlockingPlatform(Dispatchers.Default) {
                leaseManager.close()
                persister.close()
            }
            store.close()
        }
    }

    testSuite("Lease Management & Reference Counting") {
        testFixture { LeaseManagerFixture() } asParameterForEach {
            test("acquiring a lease loads document and persists docTypeId metadata in meta.json.") { f ->
                val lease = f.leaseManager.acquireLease(DocId("doc-1"), DocTypeIds.MarkdownLd)
                assertEquals(DocId("doc-1"), lease.docId)
                assertEquals(DocTypeIds.MarkdownLd, lease.docTypeId)
                assertTrue(lease.document is RichText<*, *>)
                assertEquals(1, f.leaseManager.leaseCount(DocId("doc-1")))
                assertFalse(lease.isReleased)

                // Verify meta.json was written
                val metaBytes = f.store.read(DurableStoreKeys.docMeta(DocId("doc-1")))
                assertNotNull(metaBytes)
                assertTrue(metaBytes.decodeToString().contains(DocTypeIds.MARKDOWN_LD))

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
        testFixture { LeaseManagerFixture(evictionTimeoutMs = 150L) } asParameterForEach {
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
                until(2.seconds) { f.leaseManager.peekDocument(DocId("grace-doc")) == null }

                // Should have been evicted from active cache and unregistered from persister
                assertNull(f.leaseManager.peekDocument(DocId("grace-doc")))
                assertFalse(f.leaseManager.activeLeases.value.contains(DocId("grace-doc")))
            }
        }

        testFixture { LeaseManagerFixture(evictionTimeoutMs = 0L) } asParameterForEach {
            test("zero eviction timeout immediately evicts document upon lease release.") { f ->
                val lease = f.leaseManager.acquireLease(DocId("zero-evict-doc"), DocTypeIds.Text)
                val doc = lease.document as Text
                doc.edit { insert(0, "Instant Evict Content") }

                assertEquals(1, f.leaseManager.leaseCount(DocId("zero-evict-doc")))
                assertTrue(f.leaseManager.activeLeases.value.contains(DocId("zero-evict-doc")))

                lease.release()
                until(2.seconds) { f.leaseManager.peekDocument(DocId("zero-evict-doc")) == null }

                assertNull(f.leaseManager.peekDocument(DocId("zero-evict-doc")))
                assertFalse(f.leaseManager.activeLeases.value.contains(DocId("zero-evict-doc")))
            }
        }
    }

    testSuite("Active Leases & getOrCreateDocument") {
        testFixture { LeaseManagerFixture() } asParameterForEach {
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
        testFixture { LeaseManagerFixture() } asParameterForEach {
            test("close flushes active undo group and clears managed documents.") { f ->
                val lease = f.leaseManager.acquireLease(DocId("close-doc"), DocTypeIds.Text)
                val doc = lease.document
                @Suppress("UNCHECKED_CAST")
                (doc as io.github.ptitjes.lava.core.document.Document<*, TextRope<Unit>, TextEditor<Unit>>).edit {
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
