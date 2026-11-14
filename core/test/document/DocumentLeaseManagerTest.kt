package io.github.ptitjes.lava.core.document

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.text.RichText
import io.github.ptitjes.lava.core.document.text.Text
import io.github.ptitjes.lava.core.document.text.TextEditor
import io.github.ptitjes.lava.core.document.text.TextRope
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.kotest.assertions.nondeterministic.until
import kotlinx.coroutines.delay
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
        val metadataResolver = DocumentMetadataAndOfflineResolver(store = store, peerId = "peer-test")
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
                peerId = "peer-test",
                evictionTimeoutMs = evictionTimeoutMs,
            )

        override fun close() {
            leaseManager.close()
            persister.close()
            store.close()
        }
    }

    testSuite("Lease Management & Reference Counting") {
        testFixture { LeaseManagerFixture() } asParameterForEach {
            test("acquiring a lease loads document and persists docTypeId metadata in meta.json.") { f ->
                val lease = f.leaseManager.acquireLease("doc-1", DocTypeIds.MARKDOWN_LD)
                assertEquals("doc-1", lease.docId)
                assertEquals(DocTypeIds.MARKDOWN_LD, lease.docTypeId)
                assertTrue(lease.document is RichText<*, *>)
                assertEquals(1, f.leaseManager.leaseCount("doc-1"))
                assertFalse(lease.isReleased)

                // Verify meta.json was written
                val metaBytes = f.store.read(DurableStoreKeys.docMeta("doc-1"))
                assertNotNull(metaBytes)
                assertTrue(metaBytes.decodeToString().contains(DocTypeIds.MARKDOWN_LD))

                lease.release()
                assertTrue(lease.isReleased)
                assertEquals(0, f.leaseManager.leaseCount("doc-1"))
            }

            test("multiple leases share canonical in-memory instance and increment reference count.") { f ->
                val lease1 = f.leaseManager.acquireLease("shared-doc", DocTypeIds.TEXT)
                assertEquals(1, f.leaseManager.leaseCount("shared-doc"))

                val lease2 = f.leaseManager.acquireLease("shared-doc")
                assertEquals(2, f.leaseManager.leaseCount("shared-doc"))

                // Must be exact same in-memory Document instance
                assertSame(lease1.document, lease2.document)

                lease1.release()
                assertTrue(lease1.isReleased)
                assertFalse(lease2.isReleased)
                assertEquals(1, f.leaseManager.leaseCount("shared-doc"))

                lease2.release()
                assertTrue(lease2.isReleased)
                assertEquals(0, f.leaseManager.leaseCount("shared-doc"))
            }

            test("updateDocTypeId updates active document docTypeId in memory and in persister.") { f ->
                val lease = f.leaseManager.acquireLease("type-doc", DocTypeIds.TEXT)
                assertEquals(DocTypeIds.TEXT, f.leaseManager.peekDocTypeId("type-doc"))

                f.leaseManager.updateDocTypeId("type-doc", DocTypeIds.MARKDOWN_LD)
                assertEquals(DocTypeIds.MARKDOWN_LD, f.leaseManager.peekDocTypeId("type-doc"))

                lease.release()
            }
        }
    }

    testSuite("Eviction Grace Period & Lifecycle") {
        testFixture { LeaseManagerFixture(evictionTimeoutMs = 150L) } asParameterForEach {
            test("re-acquiring lease within eviction grace period cancels eviction.") { f ->
                val lease1 = f.leaseManager.acquireLease("grace-doc", DocTypeIds.TEXT)
                val docInstance = lease1.document
                lease1.release()
                assertEquals(0, f.leaseManager.leaseCount("grace-doc"))

                // Re-acquire before 150ms timeout expires
                delay(50.milliseconds)
                val lease2 = f.leaseManager.acquireLease("grace-doc")
                assertEquals(1, f.leaseManager.leaseCount("grace-doc"))
                assertSame(docInstance, lease2.document)

                // Now release and let timeout expire
                lease2.release()
                until(2.seconds) { f.leaseManager.peekDocument("grace-doc") == null }

                // Should have been evicted from active cache and unregistered from persister
                assertNull(f.leaseManager.peekDocument("grace-doc"))
                assertFalse(f.leaseManager.activeLeases.value.contains("grace-doc"))
            }
        }

        testFixture { LeaseManagerFixture(evictionTimeoutMs = 0L) } asParameterForEach {
            test("zero eviction timeout immediately evicts document upon lease release.") { f ->
                val lease = f.leaseManager.acquireLease("zero-evict-doc", DocTypeIds.TEXT)
                val doc = lease.document as Text
                doc.edit { insert(0, "Instant Evict Content") }

                assertEquals(1, f.leaseManager.leaseCount("zero-evict-doc"))
                assertTrue(f.leaseManager.activeLeases.value.contains("zero-evict-doc"))

                lease.release()
                until(2.seconds) { f.leaseManager.peekDocument("zero-evict-doc") == null }

                assertNull(f.leaseManager.peekDocument("zero-evict-doc"))
                assertFalse(f.leaseManager.activeLeases.value.contains("zero-evict-doc"))
            }
        }
    }

    testSuite("Active Leases & getOrCreateDocument") {
        testFixture { LeaseManagerFixture() } asParameterForEach {
            test("activeLeases reflects loaded and active documents.") { f ->
                assertTrue(f.leaseManager.activeLeases.value.isEmpty())

                val lease = f.leaseManager.acquireLease("tracked-doc", DocTypeIds.TEXT)
                assertTrue(f.leaseManager.activeLeases.value.contains("tracked-doc"))

                lease.release()
            }

            test("getOrCreateDocument initializes canonical document with refCount 0 without acquiring a lease.") { f ->
                val doc = f.leaseManager.getOrCreateDocument("created-doc", DocTypeIds.TEXT)
                assertNotNull(doc)
                assertEquals(0, f.leaseManager.leaseCount("created-doc"))
                assertSame(doc, f.leaseManager.peekDocument("created-doc"))
                assertTrue(f.leaseManager.activeLeases.value.contains("created-doc"))

                val doc2 = f.leaseManager.getOrCreateDocument("created-doc", DocTypeIds.TEXT)
                assertSame(doc, doc2)
            }
        }
    }

    testSuite("Shutdown Flushing on Close") {
        testFixture { LeaseManagerFixture() } asParameterForEach {
            test("close flushes active undo group and clears managed documents.") { f ->
                val lease = f.leaseManager.acquireLease("close-doc", DocTypeIds.TEXT)
                val doc = lease.document
                @Suppress("UNCHECKED_CAST")
                (doc as io.github.ptitjes.lava.core.document.Document<*, TextRope<Unit>, TextEditor<Unit>>).edit {
                    insert(0, "Pending Group")
                }

                f.leaseManager.close()

                assertEquals(1, doc.undoStackDepth(), "Active undo group must be flushed on close()")
                assertNull(f.leaseManager.peekDocument("close-doc"))
                assertTrue(f.leaseManager.activeLeases.value.isEmpty())
            }
        }
    }
}
