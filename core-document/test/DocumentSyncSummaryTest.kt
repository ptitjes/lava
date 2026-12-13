package io.github.ptitjes.lava.core.document

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.format.mdld.insertMdLd
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.text.MdLdRichText
import io.github.ptitjes.lava.core.text.MdRichText
import io.github.ptitjes.lava.core.text.Text
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import us.tractat.kuilt.crdt.ReplicaId

val DocumentSyncSummaryTest by testSuite {
    testSuite("Hot vs cold stateRoot parity") {
        test("matches identically for Text, MdRichText, and MdLdRichText across store restart.") {
            val backingStore = InMemoryDurableStore()
            val peerId = ReplicaId("peer-parity")
            val store1 =
                LavaDocumentStore(
                    store = backingStore,
                    peerId = peerId,
                    debounceTimeoutMs = 20L,
                )

            val textDocId = DocId("doc-text")
            val mdDocId = DocId("doc-md")
            val mdldDocId = DocId("doc-mdld")

            store1.insertText(textDocId, 0, "Plain text content")
            store1.withDocument(mdDocId, DocTypeIds.Markdown) { lease ->
                @Suppress("UNCHECKED_CAST") val md = lease.document as MdRichText
                md.edit { insert(0, "# Heading\n\nBody text") }
            }
            store1.withDocument(mdldDocId, DocTypeIds.MarkdownLd) { lease ->
                @Suppress("UNCHECKED_CAST") val mdld = lease.document as MdLdRichText
                mdld.edit { insertMdLd(0, "# Title\n\n[=ex:Alice]{.ex:Person}") }
            }

            store1.flush()

            val hotText = assertNotNull(store1.getSyncSummary(textDocId))
            val hotMd = assertNotNull(store1.getSyncSummary(mdDocId))
            val hotMdLd = assertNotNull(store1.getSyncSummary(mdldDocId))

            store1.close()

            val store2 =
                LavaDocumentStore(
                    store = backingStore,
                    peerId = peerId,
                    debounceTimeoutMs = 20L,
                )

            val coldText = assertNotNull(store2.getSyncSummary(textDocId))
            val coldMd = assertNotNull(store2.getSyncSummary(mdDocId))
            val coldMdLd = assertNotNull(store2.getSyncSummary(mdldDocId))

            assertEquals(hotText, coldText)
            assertEquals(hotMd, coldMd)
            assertEquals(hotMdLd, coldMdLd)

            store2.close()
        }
    }

    testSuite("Lazy legacy sidecar backfill") {
        test("backfills missing sync-summary.cbor on first index access.") {
            val backingStore = InMemoryDurableStore()
            val peerId = ReplicaId("peer-legacy")
            val docId = DocId("legacy-doc")

            val legacyText = Text(replicaId = peerId)
            legacyText.edit { insert(0, "Legacy content") }
            val savedSnapshot = legacyText.save(backingStore, docId)
            backingStore.write(
                DurableStoreKeys.docMeta(docId),
                DocumentMetadata(DocTypeIds.TEXT),
            )

            assertEquals(null, backingStore.read(DurableStoreKeys.docSyncSummary(docId)))

            val store = LavaDocumentStore(store = backingStore, peerId = peerId)
            val summaries = store.listSyncSummaries(listOf(docId))
            val backfilled = assertNotNull(summaries[docId])

            assertEquals(savedSnapshot.syncSummary, backfilled)
            assertNotNull(backingStore.read(DurableStoreKeys.docSyncSummary(docId)))

            store.close()
        }

        test("backfills missing sync-summary.cbor via getSyncSummary.") {
            val backingStore = InMemoryDurableStore()
            val peerId = ReplicaId("peer-legacy-single")
            val docId = DocId("legacy-doc-single")

            val legacyText = Text(replicaId = peerId)
            legacyText.edit { insert(0, "Single legacy content") }
            val savedSnapshot = legacyText.save(backingStore, docId)
            backingStore.write(
                DurableStoreKeys.docMeta(docId),
                DocumentMetadata(DocTypeIds.TEXT),
            )

            assertEquals(null, backingStore.read(DurableStoreKeys.docSyncSummary(docId)))

            val store = LavaDocumentStore(store = backingStore, peerId = peerId)
            val backfilled = assertNotNull(store.getSyncSummary(docId))

            assertEquals(savedSnapshot.syncSummary, backfilled)
            assertNotNull(backingStore.read(DurableStoreKeys.docSyncSummary(docId)))

            store.close()
        }
    }

    testSuite("Zero prefix scan and lazy per-DocId cold memoization") {
        test("resolves cold sync summaries without calling store.list and memoizes per DocId.") {
            var listCallCount = 0
            val backingStore = InMemoryDurableStore()
            val trackingStore =
                object : io.github.ptitjes.lava.core.foundation.storage.DurableStore by backingStore {
                    override suspend fun list(prefix: String): List<String> {
                        listCallCount++
                        return backingStore.list(prefix)
                    }
                }
            val peerId = ReplicaId("peer-lazy")
            val store1 = LavaDocumentStore(store = trackingStore, peerId = peerId, debounceTimeoutMs = 20L)

            val doc1 = DocId("doc-1")
            val doc2 = DocId("doc-2")
            val doc3 = DocId("doc-3")

            store1.insertText(doc1, 0, "Doc 1 text")
            store1.insertText(doc2, 0, "Doc 2 text")
            store1.insertText(doc3, 0, "Doc 3 text")
            store1.flush()
            store1.close()

            assertEquals(0, listCallCount)

            val store2 = LavaDocumentStore(store = trackingStore, peerId = peerId, debounceTimeoutMs = 20L)

            // Querying a single cold doc should not scan store
            val summary1 = assertNotNull(store2.getSyncSummary(doc1))
            assertEquals(0, listCallCount)

            // Second query for same docId should hit memoized cache
            val summary1Again = assertNotNull(store2.getSyncSummary(doc1))
            assertEquals(summary1, summary1Again)
            assertEquals(0, listCallCount)

            // Querying explicit collection of docIds
            val batchSummaries = store2.listSyncSummaries(listOf(doc2, doc3))
            assertEquals(2, batchSummaries.size)
            assertNotNull(batchSummaries[doc2])
            assertNotNull(batchSummaries[doc3])
            assertEquals(0, listCallCount)

            // Querying non-existent docId returns null without error or scan
            val missingSummary = store2.getSyncSummary(DocId("non-existent"))
            assertEquals(null, missingSummary)
            assertEquals(0, listCallCount)

            // Creating the missing document later should resolve correctly (no stale null)
            val newDocId = DocId("newly-created")
            assertEquals(null, store2.getSyncSummary(newDocId))
            store2.insertText(newDocId, 0, "Fresh text")
            store2.flush()
            val newSummary = assertNotNull(store2.getSyncSummary(newDocId))
            assertTrue(newSummary.stateRoot != 0L)
            assertEquals(0, listCallCount)

            store2.close()
        }
    }

    testSuite("Scoped withDocument remote catch-up") {
        test("schedules debounced persistence with isLocal=false and emits ContentChanged.") {
            val backingStore = InMemoryDurableStore()
            val store =
                LavaDocumentStore(
                    store = backingStore,
                    peerId = ReplicaId("peer-local"),
                    debounceTimeoutMs = 30L,
                )

            val remoteDoc = MdLdRichText(replicaId = ReplicaId("peer-remote"))
            remoteDoc.edit { insertMdLd(0, "Remote paragraph") }

            val docId = DocId("remote-catchup-doc")
            val eventDeferred = CompletableDeferred<DocumentChangeEvent.ContentChanged>()
            val collectorJob = launch {
                store.documentEvents.collect { event ->
                    if (event is DocumentChangeEvent.ContentChanged && event.docId == docId) {
                        eventDeferred.complete(event)
                    }
                }
            }

            store.withDocument(docId, DocTypeIds.MarkdownLd) { lease ->
                @Suppress("UNCHECKED_CAST") val localDoc = lease.document as MdLdRichText
                localDoc.piece(remoteDoc.currentState)
                store.scheduleRemotePersistence(docId)
            }

            val event = withContext(Dispatchers.Default) { withTimeout(5_000L) { eventDeferred.await() } }
            assertEquals(docId, event.docId)
            assertEquals(false, event.isLocal)
            assertTrue(event.plainText.contains("Remote paragraph"))

            collectorJob.cancel()
            store.close()
        }
    }
}
