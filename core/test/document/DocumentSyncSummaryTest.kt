package io.github.ptitjes.lava.core.document

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.text.MdLdRichText
import io.github.ptitjes.lava.core.document.text.MdRichText
import io.github.ptitjes.lava.core.document.text.Text
import io.github.ptitjes.lava.core.format.mdld.insertMdLd
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.DocumentChangeEvent
import io.github.ptitjes.lava.core.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.storage.save
import io.github.ptitjes.lava.core.storage.saveMd
import io.github.ptitjes.lava.core.storage.saveMdLd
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
            backingStore.writeAtomically(
                DurableStoreKeys.docMeta(docId),
                """{"docTypeId":"${DocTypeIds.TEXT}"}""".encodeToByteArray(),
            )

            assertEquals(null, backingStore.read(DurableStoreKeys.docSyncSummary(docId)))

            val store = LavaDocumentStore(store = backingStore, peerId = peerId)
            val summaries = store.listSyncSummaries()
            val backfilled = assertNotNull(summaries[docId])

            assertEquals(savedSnapshot.syncSummary, backfilled)
            assertNotNull(backingStore.read(DurableStoreKeys.docSyncSummary(docId)))

            store.close()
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
