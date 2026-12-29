package io.github.ptitjes.lava.core.document

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.format.mdld.insertMdLd
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.foundation.storage.write
import io.github.ptitjes.lava.core.text.MdLdRichText
import io.github.ptitjes.lava.core.text.Text
import io.kotest.assertions.nondeterministic.until
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.store.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

val DocumentPersisterTest by testSuite {

    class PersisterFixture(debounceTimeoutMs: Long = 50L) {
        val store = InMemoryDurableStore()
        val metadataResolver = DocumentMetadataAndOfflineResolver(store = store, peerId = ReplicaId("peer-test"))
        val persister =
            DocumentPersister(
                store = store,
                metadataResolver = metadataResolver,
                debounceTimeoutMs = debounceTimeoutMs,
            )

        fun collectEvents(scope: CoroutineScope): Pair<MutableList<DocumentChangeEvent>, Job> {
            val events = mutableListOf<DocumentChangeEvent>()
            val job = scope.launch {
                persister.documentEvents.collect { events.add(it) }
            }
            return events to job
        }

        suspend fun close() {
            persister.close()
        }
    }

    testSuite("Debounced Persistence & Event Emission") {
        testFixture { PersisterFixture(debounceTimeoutMs = 50L) } closeWith { close() } asParameterForEach {
            test("schedules debounced persistence and emits ContentChanged event.") { f ->
                val textDoc = Text(replicaId = ReplicaId("peer-test"))
                f.persister.trackDocument(DocId("doc-1"), textDoc, DocTypeIds.Text)

                val (events, job) = f.collectEvents(this)

                textDoc.edit {
                    insert(0, "Debounced Content")
                }
                f.persister.scheduleDebouncedPersistence(DocId("doc-1"), isRemote = false)

                // Initially not written before debounce completes
                assertNull(f.store.read(DurableStoreKeys.docText(DocId("doc-1"))))

                until(2.seconds) { events.isNotEmpty() }

                val event = events.first() as DocumentChangeEvent.ContentChanged
                assertEquals(DocId("doc-1"), event.docId)
                assertEquals("Debounced Content", event.plainText)
                assertTrue(event.isLocal)

                val persisted = f.store.read(DurableStoreKeys.docText(DocId("doc-1")))
                assertEquals("Debounced Content", persisted)

                val meta = f.store.read(DurableStoreKeys.docMeta(DocId("doc-1")))
                assertNotNull(meta)
                assertEquals(DocTypeIds.TEXT, meta.docTypeId)

                job.cancel()
            }
        }

        testFixture { PersisterFixture(debounceTimeoutMs = 150L) } closeWith { close() } asParameterForEach {
            test("coalesces rapid consecutive edits into a single persistence and event.") { f ->
                val textDoc = Text(replicaId = ReplicaId("peer-test"))
                f.persister.trackDocument(DocId("doc-coalesce"), textDoc, DocTypeIds.Text)

                val (events, job) = f.collectEvents(this)

                for (i in 1..4) {
                    textDoc.edit {
                        insert(length, "Part$i ")
                    }
                    f.persister.scheduleDebouncedPersistence(DocId("doc-coalesce"), isRemote = false)
                    delay(20.milliseconds)
                }

                until(2.seconds) { events.isNotEmpty() }

                assertEquals(1, events.size)
                val event = events.first() as DocumentChangeEvent.ContentChanged
                assertEquals(DocId("doc-coalesce"), event.docId)
                assertEquals("Part1 Part2 Part3 Part4 ", event.plainText)

                val persisted = f.store.read(DurableStoreKeys.docText(DocId("doc-coalesce")))
                assertEquals("Part1 Part2 Part3 Part4 ", persisted)

                job.cancel()
            }
        }
    }

    testSuite("Sequence-Gated Flushing & Dirty State") {
        testFixture { PersisterFixture(debounceTimeoutMs = 5000L) } closeWith { close() } asParameterForEach {
            test("immediate flush persists pending un-debounced edits deterministically.") { f ->
                val textDoc = Text(replicaId = ReplicaId("peer-test"))
                f.persister.trackDocument(DocId("doc-flush"), textDoc, DocTypeIds.Text)

                textDoc.edit {
                    insert(0, "Immediate Flush Value")
                }
                f.persister.scheduleDebouncedPersistence(DocId("doc-flush"), isRemote = false)

                assertTrue(f.persister.hasPendingPersistence(DocId("doc-flush")))

                // Flush explicitly
                f.persister.flush(DocId("doc-flush"))

                assertFalse(f.persister.hasPendingPersistence(DocId("doc-flush")))
                val persisted = f.store.read(DurableStoreKeys.docText(DocId("doc-flush")))
                assertEquals("Immediate Flush Value", persisted)
            }
        }

        testFixture { PersisterFixture(debounceTimeoutMs = 50L) } closeWith { close() } asParameterForEach {
            test("flush handles remote state merge with isLocal = false.") { f ->
                val textDoc = Text(replicaId = ReplicaId("peer-test"))
                f.persister.trackDocument(DocId("doc-remote"), textDoc, DocTypeIds.Text)

                val (events, job) = f.collectEvents(this)

                textDoc.edit {
                    insert(0, "Remote Peer Insert")
                }
                f.persister.flush(DocId("doc-remote"), force = true, forceRemote = true)

                until(2.seconds) { events.isNotEmpty() }

                val event = events.first() as DocumentChangeEvent.ContentChanged
                assertEquals(DocId("doc-remote"), event.docId)
                assertEquals("Remote Peer Insert", event.plainText)
                assertFalse(event.isLocal)

                job.cancel()
            }

            test("preserves isLocal = true when a local edit follows a remote merge within the debounce window.") { f ->
                val textDoc = Text(replicaId = ReplicaId("peer-test"))
                f.persister.trackDocument(DocId("doc-mixed"), textDoc, DocTypeIds.Text)

                val (events, job) = f.collectEvents(this)

                textDoc.edit { insert(0, "Remote ") }
                f.persister.scheduleDebouncedPersistence(DocId("doc-mixed"), isRemote = true)

                textDoc.edit { insert(length, "Local") }
                f.persister.scheduleDebouncedPersistence(DocId("doc-mixed"), isRemote = false)

                until(2.seconds) { events.isNotEmpty() }

                val event = events.single() as DocumentChangeEvent.ContentChanged
                assertEquals("Remote Local", event.plainText)
                assertTrue(event.isLocal)

                job.cancel()
            }
        }
    }

    testSuite("Single-Pass Serialization & Quad Extraction") {
        testFixture { PersisterFixture(debounceTimeoutMs = 50L) } closeWith { close() } asParameterForEach {
            test("extracts RDF quads and formats Markdown-LD document.") { f ->
                @Suppress("UNCHECKED_CAST")
                val mdldDoc = MdLdRichText(replicaId = ReplicaId("peer-test"))
                f.persister.trackDocument(DocId("doc-mdld"), mdldDoc, DocTypeIds.MarkdownLd)

                val (events, job) = f.collectEvents(this)

                mdldDoc.edit<Unit> {
                    insertMdLd(0, "{#entity1 .schema:Thing}")
                }
                f.persister.scheduleDebouncedPersistence(DocId("doc-mdld"), isRemote = false)

                until(2.seconds) {
                    events.isNotEmpty() && (events.last() as DocumentChangeEvent.ContentChanged).quads.isNotEmpty()
                }

                val event = events.last() as DocumentChangeEvent.ContentChanged
                assertEquals(DocId("doc-mdld"), event.docId)
                assertTrue(event.quads.isNotEmpty())
                val persistedText = f.store.read(DurableStoreKeys.docText(DocId("doc-mdld")))
                assertNotNull(persistedText)
                assertEquals(persistedText, event.markdownText)

                // Test readDocumentText helper on open document
                assertEquals(persistedText, f.persister.readDocumentText(DocId("doc-mdld")))

                job.cancel()
            }
        }
    }

    testSuite("Watermark Tracking Across Flushes and Cold Starts") {
        testFixture { PersisterFixture(debounceTimeoutMs = 50L) } closeWith { close() } asParameterForEach {
            test("attaches null previousWatermark on initial flush and captures previous watermark on consecutive flushes.") { f ->
                val textDoc = Text(replicaId = ReplicaId("peer-test"))
                val docId = DocId("doc-wm-1")
                f.persister.trackDocument(docId, textDoc, DocTypeIds.Text)

                val (events, job) = f.collectEvents(this)

                textDoc.edit { insert(0, "First Edit") }
                f.persister.flush(docId)

                until(2.seconds) { events.size == 1 }
                val event1 = events[0] as DocumentChangeEvent.ContentChanged
                assertNull(event1.previousWatermark)

                val summary1 = f.store.read(DurableStoreKeys.docSyncSummary(docId))
                assertNotNull(summary1)

                textDoc.edit { insert(length, " Second Edit") }
                f.persister.flush(docId)

                until(2.seconds) { events.size == 2 }
                val event2 = events[1] as DocumentChangeEvent.ContentChanged
                assertNotNull(event2.previousWatermark)
                assertEquals(summary1.watermark, event2.previousWatermark)

                job.cancel()
            }

            test("captures on-disk DocSyncSummary watermark on the first flush after cold start.") { f ->
                val docId = DocId("doc-cold-start")
                val textDoc1 = Text(replicaId = ReplicaId("peer-test"))
                textDoc1.edit { insert(0, "Cold content on disk") }
                val initialSummary = DocSyncSummary(
                    docTypeId = DocTypeIds.Text,
                    watermark = textDoc1.currentState.causalWatermark(),
                    stateRoot = textDoc1.currentState.causalWatermark().stateRoot(),
                )
                f.store.write(DurableStoreKeys.docSyncSummary(docId), initialSummary)

                val (events, job) = f.collectEvents(this)

                val textDoc2 = Text(replicaId = ReplicaId("peer-test"))
                textDoc2.piece(textDoc1.currentState)
                f.persister.trackDocument(docId, textDoc2, DocTypeIds.Text)

                textDoc2.edit { insert(length, " + local edit") }
                f.persister.flush(docId)

                until(2.seconds) { events.isNotEmpty() }
                val event = events.single() as DocumentChangeEvent.ContentChanged
                assertNotNull(event.previousWatermark)
                assertEquals(initialSummary.watermark, event.previousWatermark)

                job.cancel()
            }
        }
    }
}
