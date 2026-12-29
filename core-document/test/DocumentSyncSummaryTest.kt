package io.github.ptitjes.lava.core.document

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.format.mdld.insertMdLd
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.foundation.storage.write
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
import us.tractat.kuilt.store.InMemoryDurableStore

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

            assertEquals(hotText.docTypeId, coldText.docTypeId)
            assertEquals(hotMd.docTypeId, coldMd.docTypeId)
            assertEquals(hotMdLd.docTypeId, coldMdLd.docTypeId)
            assertEquals(hotText.stateRoot, coldText.stateRoot)
            assertEquals(hotMd.stateRoot, coldMd.stateRoot)
            assertEquals(hotMdLd.stateRoot, coldMdLd.stateRoot)
            assertEquals(hotText.watermark, coldText.watermark)
            assertEquals(hotMd.watermark, coldMd.watermark)
            assertEquals(hotMdLd.watermark, coldMdLd.watermark)
            assertTrue(coldText.contentByteSize > 0)
            assertTrue(coldMd.contentByteSize > 0)
            assertTrue(coldMdLd.contentByteSize > 0)
            assertTrue(coldText.contentHash != 0L)
            assertTrue(coldMd.contentHash != 0L)
            assertTrue(coldMdLd.contentHash != 0L)

            store2.close()
        }
    }

    testSuite("Stale and corrupted sidecar recovery") {
        test("recomputes and rewrites sidecar on contentByteSize mismatch.") {
            val backingStore = InMemoryDurableStore()
            val peerId = ReplicaId("peer-size-mismatch")
            val docId = DocId("doc-size-mismatch")

            val textDoc = Text(replicaId = peerId)
            textDoc.edit { insert(0, "Content for size mismatch test") }
            val savedSnapshot = textDoc.save(backingStore, docId)
            backingStore.write(
                DurableStoreKeys.docMeta(docId),
                DocumentMetadata(DocTypeIds.TEXT),
            )

            // Inject stale sidecar with incorrect contentByteSize
            val staleSummary = savedSnapshot.syncSummary.copy(contentByteSize = 9999L)
            backingStore.write(DurableStoreKeys.docSyncSummary(docId), staleSummary)

            val store = LavaDocumentStore(store = backingStore, peerId = peerId)
            val recovered = assertNotNull(store.getSyncSummary(docId))

            assertEquals(savedSnapshot.syncSummary, recovered)
            val rewritten = backingStore.read(DurableStoreKeys.docSyncSummary(docId))
            assertEquals(savedSnapshot.syncSummary, rewritten)

            store.close()
        }

        test("recomputes and rewrites sidecar when digestVersion is legacy even with matching content hash.") {
            val backingStore = InMemoryDurableStore()
            val peerId = ReplicaId("peer-legacy-version")
            val docId = DocId("doc-legacy-version")

            val mdDoc = MdRichText(replicaId = peerId)
            mdDoc.edit { insert(0, "# Legacy digest heading") }
            val savedSnapshot = mdDoc.saveMd(backingStore, docId)
            backingStore.write(
                DurableStoreKeys.docMeta(docId),
                DocumentMetadata(DocTypeIds.MARKDOWN),
            )

            // Inject legacy sidecar (digestVersion = 0) with matching contentByteSize & contentHash
            val legacySummary =
                savedSnapshot.syncSummary.copy(
                    stateRoot = 0x123456789ABCDEF0L,
                    digestVersion = DocSyncSummary.LEGACY_DIGEST_VERSION,
                )
            backingStore.write(DurableStoreKeys.docSyncSummary(docId), legacySummary)

            val store = LavaDocumentStore(store = backingStore, peerId = peerId)
            val recovered = assertNotNull(store.getSyncSummary(docId))

            assertEquals(DocSyncSummary.CURRENT_DIGEST_VERSION, recovered.digestVersion)
            assertEquals(savedSnapshot.syncSummary.stateRoot, recovered.stateRoot)
            assertEquals(savedSnapshot.syncSummary, recovered)
            val rewritten = backingStore.read(DurableStoreKeys.docSyncSummary(docId))
            assertEquals(savedSnapshot.syncSummary, rewritten)

            store.close()
        }

        test("recomputes and rewrites sidecar deserialized without digestVersion field.") {
            val backingStore = InMemoryDurableStore()
            val peerId = ReplicaId("peer-missing-version")
            val docId = DocId("doc-missing-version")

            val textDoc = Text(replicaId = peerId)
            textDoc.edit { insert(0, "Legacy CBOR without digestVersion") }
            val savedSnapshot = textDoc.save(backingStore, docId)
            backingStore.write(
                DurableStoreKeys.docMeta(docId),
                DocumentMetadata(DocTypeIds.TEXT),
            )

            // Encode using a legacy schema omitting digestVersion (matches old on-disk CBOR)
            @kotlinx.serialization.Serializable
            data class LegacyDocSyncSummary(
                val docTypeId: io.github.ptitjes.lava.core.foundation.DocTypeId,
                val watermark: io.github.ptitjes.lava.core.foundation.sync.CausalWatermark,
                val stateRoot: Long,
                val contentByteSize: Long = 0L,
                val contentHash: Long = 0L,
            )
            val legacyKey =
                io.github.ptitjes.lava.core.foundation.storage.TypedStoreKey(
                    DurableStoreKeys.docSyncSummary(docId).path,
                    LegacyDocSyncSummary.serializer(),
                )
            backingStore.write(
                legacyKey,
                LegacyDocSyncSummary(
                    docTypeId = savedSnapshot.syncSummary.docTypeId,
                    watermark = savedSnapshot.syncSummary.watermark,
                    stateRoot = -999_999L,
                    contentByteSize = savedSnapshot.syncSummary.contentByteSize,
                    contentHash = savedSnapshot.syncSummary.contentHash,
                ),
            )

            val store = LavaDocumentStore(store = backingStore, peerId = peerId)
            val recovered = assertNotNull(store.getSyncSummary(docId))

            assertEquals(DocSyncSummary.CURRENT_DIGEST_VERSION, recovered.digestVersion)
            assertEquals(savedSnapshot.syncSummary.stateRoot, recovered.stateRoot)
            val rewritten = backingStore.read(DurableStoreKeys.docSyncSummary(docId))
            assertEquals(savedSnapshot.syncSummary, rewritten)

            store.close()
        }

        test("recomputes and rewrites sidecar on contentHash mismatch.") {
            val backingStore = InMemoryDurableStore()
            val peerId = ReplicaId("peer-hash-mismatch")
            val docId = DocId("doc-hash-mismatch")

            val textDoc = Text(replicaId = peerId)
            textDoc.edit { insert(0, "Content for hash mismatch test") }
            val savedSnapshot = textDoc.save(backingStore, docId)
            backingStore.write(
                DurableStoreKeys.docMeta(docId),
                DocumentMetadata(DocTypeIds.TEXT),
            )

            // Inject corrupted sidecar with incorrect contentHash
            val corruptedSummary = savedSnapshot.syncSummary.copy(contentHash = 0x1234567890ABCDEFL)
            backingStore.write(DurableStoreKeys.docSyncSummary(docId), corruptedSummary)

            val store = LavaDocumentStore(store = backingStore, peerId = peerId)
            val recovered = assertNotNull(store.getSyncSummary(docId))

            assertEquals(savedSnapshot.syncSummary, recovered)
            val rewritten = backingStore.read(DurableStoreKeys.docSyncSummary(docId))
            assertEquals(savedSnapshot.syncSummary, rewritten)

            store.close()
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
        test("resolves cold sync summaries lazily and memoizes per DocId.") {
            val backingStore = InMemoryDurableStore()
            val peerId = ReplicaId("peer-lazy")
            val store1 = LavaDocumentStore(store = backingStore, peerId = peerId, debounceTimeoutMs = 20L)

            val doc1 = DocId("doc-1")
            val doc2 = DocId("doc-2")
            val doc3 = DocId("doc-3")

            store1.insertText(doc1, 0, "Doc 1 text")
            store1.insertText(doc2, 0, "Doc 2 text")
            store1.insertText(doc3, 0, "Doc 3 text")
            store1.flush()
            store1.close()

            val store2 = LavaDocumentStore(store = backingStore, peerId = peerId, debounceTimeoutMs = 20L)

            // Querying a single cold doc
            val summary1 = assertNotNull(store2.getSyncSummary(doc1))

            // Second query for same docId should hit memoized cache
            val summary1Again = assertNotNull(store2.getSyncSummary(doc1))
            assertEquals(summary1, summary1Again)

            // Querying explicit collection of docIds
            val batchSummaries = store2.listSyncSummaries(listOf(doc2, doc3))
            assertEquals(2, batchSummaries.size)
            assertNotNull(batchSummaries[doc2])
            assertNotNull(batchSummaries[doc3])

            // Querying non-existent docId returns null without error
            val missingSummary = store2.getSyncSummary(DocId("non-existent"))
            assertEquals(null, missingSummary)

            // Creating the missing document later should resolve correctly (no stale null)
            val newDocId = DocId("newly-created")
            assertEquals(null, store2.getSyncSummary(newDocId))
            store2.insertText(newDocId, 0, "Fresh text")
            store2.flush()
            val newSummary = assertNotNull(store2.getSyncSummary(newDocId))
            assertTrue(newSummary.stateRoot != 0L)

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
