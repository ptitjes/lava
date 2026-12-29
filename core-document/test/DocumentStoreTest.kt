package io.github.ptitjes.lava.core.document

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.text.TextDocumentTypeHandler
import io.github.ptitjes.lava.core.format.mdld.insertMdLd
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.LavaCbor
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.foundation.storage.write
import io.github.ptitjes.lava.core.text.MdLdRichText
import io.github.ptitjes.lava.core.text.MdRichText
import io.github.ptitjes.lava.core.text.RichTextCrdt
import io.github.ptitjes.lava.core.text.Text
import io.github.ptitjes.lava.core.text.TextCrdt
import io.github.ptitjes.lava.core.text.md.MdBlock
import io.github.ptitjes.lava.core.text.md.MdSpan
import io.github.ptitjes.lava.core.text.mdld.MdLdBlock
import io.github.ptitjes.lava.core.text.mdld.MdLdSpan
import io.kotest.assertions.nondeterministic.until
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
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

val DocumentStoreTest by testSuite {

    testSuite("Lease Management & Reference Counting") {
        test("acquiring a lease loads document and persists docTypeId metadata in meta.json.") {
            val store = InMemoryDurableStore()
            val docStore = LavaDocumentStore(store = store, peerId = us.tractat.kuilt.crdt.ReplicaId("peer-test"))

            val lease = docStore.acquireLease(DocId("doc-1"), DocTypeIds.MarkdownLd)
            assertEquals(DocId("doc-1"), lease.docId)
            assertEquals(DocTypeIds.MarkdownLd, lease.docTypeId)
            assertTrue(lease.document is io.github.ptitjes.lava.core.text.RichText<*, *>)
            assertEquals(1, docStore.leaseCount(DocId("doc-1")))

            // Verify meta.json was written
            val meta = store.read(DurableStoreKeys.docMeta(DocId("doc-1")))
            assertNotNull(meta)
            assertEquals(DocTypeIds.MARKDOWN_LD, meta.docTypeId)

            lease.release()
            docStore.close()
        }

        test("multiple leases share canonical in-memory instance and increment reference count.") {
            val store = InMemoryDurableStore()
            val docStore = LavaDocumentStore(store = store, peerId = us.tractat.kuilt.crdt.ReplicaId("peer-test"))

            val lease1 = docStore.acquireLease(DocId("shared-doc"), DocTypeIds.Text)
            assertEquals(1, docStore.leaseCount(DocId("shared-doc")))

            val lease2 = docStore.acquireLease(DocId("shared-doc"))
            assertEquals(2, docStore.leaseCount(DocId("shared-doc")))

            // Must be exact same in-memory Document instance
            assertSame(lease1.document, lease2.document)

            lease1.release()
            assertEquals(1, docStore.leaseCount(DocId("shared-doc")))
            assertFalse(lease2.isReleased)

            lease2.release()
            assertEquals(0, docStore.leaseCount(DocId("shared-doc")))

            docStore.close()
        }

        test("re-acquiring lease within eviction grace period cancels eviction.") {
            val store = InMemoryDurableStore()
            val docStore = LavaDocumentStore(store = store, peerId = us.tractat.kuilt.crdt.ReplicaId("peer-test"), evictionTimeoutMs = 150L)

            val lease1 = docStore.acquireLease(DocId("grace-doc"), DocTypeIds.Text)
            val docInstance = lease1.document
            lease1.release()
            assertEquals(0, docStore.leaseCount(DocId("grace-doc")))

            // Re-acquire before 150ms timeout expires
            delay(50.milliseconds)
            val lease2 = docStore.acquireLease(DocId("grace-doc"))
            assertEquals(1, docStore.leaseCount(DocId("grace-doc")))
            assertSame(docInstance, lease2.document)

            // Now release and let timeout expire
            lease2.release()
            until(5.seconds) { docStore.peekDocument(DocId("grace-doc")) == null }

            // Should have been evicted from active cache
            assertNull(docStore.peekDocument(DocId("grace-doc")))

            docStore.close()
        }
    }

    testSuite("Persistence & Event Emission") {
        test("local edits automatically persist to DurableStore and emit local DocumentChangeEvent.") {
            val store = InMemoryDurableStore()
            val docStore = LavaDocumentStore(store = store, peerId = us.tractat.kuilt.crdt.ReplicaId("peer-test"), debounceTimeoutMs = 50L)

            val events = mutableListOf<DocumentChangeEvent>()
            val job = launch {
                docStore.documentEvents.collect { events.add(it) }
            }

            val lease = docStore.acquireLease(DocId("edit-doc"), DocTypeIds.Text)
            val textDoc = lease.document as Text

            textDoc.edit {
                insert(0, "Hello Local Edit")
            }

            until(5.seconds) { events.isNotEmpty() }

            val event = events.last() as DocumentChangeEvent.ContentChanged
            assertEquals(DocId("edit-doc"), event.docId)
            assertEquals("Hello Local Edit", event.plainText)
            assertTrue(event.isLocal)

            // Verify content was persisted to DurableStore
            val content = store.read(DurableStoreKeys.docText(DocId("edit-doc")))
            assertNotNull(content)
            assertEquals("Hello Local Edit", content)

            job.cancel()
            lease.release()
            docStore.close()
        }

        test("remote state merge applies piece, persists to DurableStore, and emits remote DocumentChangeEvent.") {
            val store = InMemoryDurableStore()
            val docStore = LavaDocumentStore(store = store, peerId = us.tractat.kuilt.crdt.ReplicaId("peer-test"))

            val events = mutableListOf<DocumentChangeEvent>()
            val job = launch {
                docStore.documentEvents.collect { events.add(it) }
            }

            val lease = docStore.acquireLease(DocId("remote-doc"), DocTypeIds.Text)

            // Create remote CRDT state
            val remoteText = Text(replicaId = us.tractat.kuilt.crdt.ReplicaId("peer-remote"))
            remoteText.edit {
                insert(0, "From Remote Peer")
            }
            val remoteBytes = TextCrdt.encode(remoteText.currentState)

            val changed = docStore.mergeRemoteDocumentState(DocId("remote-doc"), remoteBytes)
            assertTrue(changed)

            until(5.seconds) { events.isNotEmpty() }

            val event = events.last() as DocumentChangeEvent.ContentChanged
            assertEquals(DocId("remote-doc"), event.docId)
            assertEquals("From Remote Peer", event.plainText)
            assertFalse(event.isLocal)

            job.cancel()
            lease.release()
            docStore.close()
        }
    }

    testSuite("Debounced Persistence & Immediate Memory Propagation") {
        test("local edits update in-memory Rope immediately without blocking on synchronous disk write") {
            val store = InMemoryDurableStore()
            // Configure a long debounce window to verify in-memory update precedes disk write
            val docStore = LavaDocumentStore(store = store, peerId = us.tractat.kuilt.crdt.ReplicaId("peer-test"), debounceTimeoutMs = 300L)

            val lease = docStore.acquireLease(DocId("async-type-doc"), DocTypeIds.Text)
            val textDoc = lease.document as Text

            textDoc.edit {
                insert(0, "Immediate In-Memory Text")
            }

            // In-memory rope is immediately updated on the keystroke path
            assertEquals("Immediate In-Memory Text", textDoc.currentView.text())

            // At this exact moment, disk write has NOT occurred yet because of debounce
            val immediateDiskBytes = store.read(DurableStoreKeys.docText(DocId("async-type-doc")))
            assertNull(immediateDiskBytes)

            // Once debounce settles, content is persisted to storage
            until(2.seconds) {
                store.read(DurableStoreKeys.docText(DocId("async-type-doc"))) != null
            }
            val persisted = store.read(DurableStoreKeys.docText(DocId("async-type-doc")))
            assertNotNull(persisted)
            assertEquals("Immediate In-Memory Text", persisted)

            lease.release()
            docStore.close()
        }

        test("rapid consecutive typing coalesces into single debounced persistence and event emission") {
            val store = InMemoryDurableStore()
            val docStore = LavaDocumentStore(store = store, peerId = us.tractat.kuilt.crdt.ReplicaId("peer-test"), debounceTimeoutMs = 200L)

            val events = mutableListOf<DocumentChangeEvent>()
            val job = launch {
                docStore.documentEvents.collect { events.add(it) }
            }

            val lease = docStore.acquireLease(DocId("coalesce-doc"), DocTypeIds.Text)
            val textDoc = lease.document as Text

            // Simulate rapid typing burst (5 edits in quick succession)
            for (i in 1..5) {
                textDoc.edit {
                    insert(length, "Char$i ")
                }
                delay(20.milliseconds)
            }

            // In-memory state is complete immediately
            assertEquals("Char1 Char2 Char3 Char4 Char5 ", textDoc.currentView.text())

            // Wait for trailing debounce edge
            until(2.seconds) { events.isNotEmpty() }

            // All rapid keystrokes coalesced into 1 ContentChanged event
            assertEquals(1, events.size)
            val event = events.first() as DocumentChangeEvent.ContentChanged
            assertEquals("Char1 Char2 Char3 Char4 Char5 ", event.plainText)

            val persisted = store.read(DurableStoreKeys.docText(DocId("coalesce-doc")))
            assertEquals("Char1 Char2 Char3 Char4 Char5 ", persisted)

            job.cancel()
            lease.release()
            docStore.close()
        }

        test("deterministic flush persists pending un-debounced edits") {
            val store = InMemoryDurableStore()
            val docStore = LavaDocumentStore(store = store, peerId = us.tractat.kuilt.crdt.ReplicaId("peer-test"), debounceTimeoutMs = 5000L)

            val lease = docStore.acquireLease(DocId("flush-close-doc"), DocTypeIds.Text)
            val textDoc = lease.document as Text

            textDoc.edit {
                insert(0, "Flush On Close Durability")
            }

            // Immediately flush without waiting for the 5-second debounce
            docStore.flush()

            // Verify content was deterministically flushed to DurableStore
            val persisted = store.read(DurableStoreKeys.docText(DocId("flush-close-doc")))
            assertEquals("Flush On Close Durability", persisted)

            lease.release()
            docStore.close()
        }

        test("deterministic flush on eviction persists pending edits") {
            val store = InMemoryDurableStore()
            val docStore = LavaDocumentStore(
                store = store,
                peerId = us.tractat.kuilt.crdt.ReplicaId("peer-test"),
                evictionTimeoutMs = 50L,
                debounceTimeoutMs = 5000L,
            )

            val lease = docStore.acquireLease(DocId("evict-flush-doc"), DocTypeIds.Text)
            val textDoc = lease.document as Text

            textDoc.edit {
                insert(0, "Flush On Eviction")
            }

            // Release lease and let eviction timeout expire
            lease.release()
            until(2.seconds) { docStore.peekDocument(DocId("evict-flush-doc")) == null }

            val persisted = store.read(DurableStoreKeys.docText(DocId("evict-flush-doc")))
            assertEquals("Flush On Eviction", persisted)

            docStore.close()
        }

        test("single serialization pass produces identical formatted text for store and change event") {
            val store = InMemoryDurableStore()
            val docStore = LavaDocumentStore(store = store, peerId = us.tractat.kuilt.crdt.ReplicaId("peer-test"), debounceTimeoutMs = 50L)

            val events = mutableListOf<DocumentChangeEvent>()
            val job = launch {
                docStore.documentEvents.collect { events.add(it) }
            }

            val lease = docStore.acquireLease(DocId("md-doc"), DocTypeIds.MarkdownLd)
            @Suppress("UNCHECKED_CAST")
            val mdldDoc = lease.document as MdLdRichText

            mdldDoc.edit {
                insert(0, "Welcome to Lava")
            }

            until(2.seconds) { events.isNotEmpty() }

            val event = events.last() as DocumentChangeEvent.ContentChanged
            val persistedText = store.read(DurableStoreKeys.docText(DocId("md-doc")))

            assertNotNull(persistedText)
            assertEquals(persistedText, event.markdownText)

            job.cancel()
            lease.release()
            docStore.close()
        }

        test("quad extraction converges on debounced snapshot and prevents phantom quads") {
            val store = InMemoryDurableStore()
            val docStore = LavaDocumentStore(store = store, peerId = us.tractat.kuilt.crdt.ReplicaId("peer-test"), debounceTimeoutMs = 50L)

            val events = mutableListOf<DocumentChangeEvent>()
            val job = launch {
                docStore.documentEvents.collect { events.add(it) }
            }

            val lease = docStore.acquireLease(DocId("quad-doc"), DocTypeIds.MarkdownLd)
            @Suppress("UNCHECKED_CAST")
            val mdldDoc = lease.document as MdLdRichText

            // Insert text with MD-LD entity annotation
            mdldDoc.edit<Unit> {
                insertMdLd(0, "{#person1 .schema:Person}")
            }

            until(2.seconds) { events.isNotEmpty() && (events.last() as DocumentChangeEvent.ContentChanged).quads.isNotEmpty() }

            val event1 = events.last() as DocumentChangeEvent.ContentChanged
            assertTrue(event1.quads.isNotEmpty())

            // Delete the entity span
            mdldDoc.edit<Unit> {
                delete(0..<mdldDoc.currentView.length)
                insert(0, "Plain text only")
            }

            until(2.seconds) {
                events.size >= 2 && (events.last() as DocumentChangeEvent.ContentChanged).plainText == "Plain text only"
            }

            val event2 = events.last() as DocumentChangeEvent.ContentChanged
            assertTrue(event2.quads.isEmpty(), "Deleted entity span must not emit phantom quads")

            job.cancel()
            lease.release()
            docStore.close()
        }

        test("DocumentState constructs and retains text property") {
            val state = DocumentState(
                docId = DocId("state-doc"),
                rootId = io.github.ptitjes.lava.core.foundation.RootId("root"),
                title = "Title",
                text = "Authoritative Text",
            )

            assertEquals(DocId("state-doc"), state.docId)
            assertEquals("Authoritative Text", state.text)
        }

        test("pasting markdown persists across DocumentStore close and reopen") {
            val store = InMemoryDurableStore()
            val docStore1 = LavaDocumentStore(store = store, peerId = us.tractat.kuilt.crdt.ReplicaId("peer-test"))

            val lease1 = docStore1.acquireLease(DocId("doc-md-paste"), DocTypeIds.Markdown)
            @Suppress("UNCHECKED_CAST")
            val mdDoc1 = lease1.document as io.github.ptitjes.lava.core.text.MdRichText
            val parsed = io.github.ptitjes.lava.core.format.markdown.MarkdownCodec.parse("peer-test", "# Title\n\nSome **bold** markdown")
            mdDoc1.piece(parsed.currentState)
            val textBeforeClose = io.github.ptitjes.lava.core.format.markdown.MarkdownCodec.serialize(mdDoc1.currentView)
            assertTrue(textBeforeClose.contains("Title"), "Before close expected Title in: $textBeforeClose")

            lease1.release()
            docStore1.close()

            val docStore2 = LavaDocumentStore(store = store, peerId = us.tractat.kuilt.crdt.ReplicaId("peer-test"))
            val lease2 = docStore2.acquireLease(DocId("doc-md-paste"), DocTypeIds.Markdown)
            @Suppress("UNCHECKED_CAST")
            val mdDoc2 = lease2.document as io.github.ptitjes.lava.core.text.MdRichText
            val serialized = io.github.ptitjes.lava.core.format.markdown.MarkdownCodec.serialize(mdDoc2.currentView)
            assertTrue(serialized.contains("Title"), "Expected Title in: $serialized")
            assertTrue(serialized.contains("**bold**"), "Expected **bold** in: $serialized")

            lease2.release()
            docStore2.close()
        }
    }

    testSuite("Metadata & Offline Text Resolution") {
        test("resolves and sets docTypeId metadata without requiring open lease.") {
            val store = InMemoryDurableStore()
            val docStore = LavaDocumentStore(store = store, peerId = us.tractat.kuilt.crdt.ReplicaId("peer-test"))

            assertNull(docStore.getDocTypeIdOrNull(DocId("doc-meta-1")))
            assertEquals(DocTypeIds.MarkdownLd, docStore.getDocTypeId(DocId("doc-meta-1")))

            docStore.setDocTypeId(DocId("doc-meta-1"), DocTypeIds.Markdown)
            assertEquals(DocTypeIds.Markdown, docStore.getDocTypeIdOrNull(DocId("doc-meta-1")))
            assertEquals(DocTypeIds.Markdown, docStore.getDocTypeId(DocId("doc-meta-1")))

            docStore.close()
        }

        test("falls back to legacy TextCrdt detection when meta.json is missing.") {
            val store = InMemoryDurableStore()
            val docStore = LavaDocumentStore(store = store, peerId = us.tractat.kuilt.crdt.ReplicaId("peer-test"))

            val legacyDoc = Text(replicaId = us.tractat.kuilt.crdt.ReplicaId("peer-legacy"))
            legacyDoc.edit {
                insert(0, "Legacy text content")
            }
            store.write(DurableStoreKeys.docContent(DocId("legacy-doc")), TextCrdt.encode(legacyDoc.currentState))

            assertEquals(DocTypeIds.Text, docStore.getDocTypeIdOrNull(DocId("legacy-doc")))
            assertEquals(DocTypeIds.Text, docStore.getDocTypeId(DocId("legacy-doc")))

            val lease = docStore.acquireLease(DocId("legacy-doc"))
            assertEquals(DocTypeIds.Text, lease.docTypeId)
            assertTrue(lease.document is Text)
            assertEquals("Legacy text content", (lease.document as Text).currentView.text())

            lease.release()
            docStore.close()
        }

        test("reads offline document plain text directly from store when not in memory.") {
            val store = InMemoryDurableStore()
            val docStore = LavaDocumentStore(store = store, peerId = us.tractat.kuilt.crdt.ReplicaId("peer-test"))

            // Case 1: docText key is available
            store.write(DurableStoreKeys.docText(DocId("offline-doc-1")), "Offline Cached Text")
            assertEquals("Offline Cached Text", docStore.readDocumentText(DocId("offline-doc-1")))

            // Case 2: docText key is absent but docContent is present
            val legacyDoc = Text(replicaId = us.tractat.kuilt.crdt.ReplicaId("peer-legacy"))
            legacyDoc.edit {
                insert(0, "Decoded From Content")
            }
            store.write(DurableStoreKeys.docContent(DocId("offline-doc-2")), TextCrdt.encode(legacyDoc.currentState))
            assertEquals("Decoded From Content", docStore.readDocumentText(DocId("offline-doc-2")))

            docStore.close()
        }

        test("does not classify RichTextCrdt or unrelated CBOR payloads as Text when meta.json is missing.") {
            val store = InMemoryDurableStore()
            val docStore = LavaDocumentStore(store = store, peerId = ReplicaId("peer-test"))

            val mdDoc = MdRichText(replicaId = ReplicaId("peer-md"))
            mdDoc.edit { insert(0, "Markdown content") }
            store.write(
                DurableStoreKeys.docContent(DocId("rich-md-doc")),
                RichTextCrdt.encode(mdDoc.currentState, MdBlock.serializer(), MdSpan.serializer()),
            )
            assertNull(docStore.getDocTypeIdOrNull(DocId("rich-md-doc")))

            val emptyMdBytes =
                RichTextCrdt.encode(RichTextCrdt.empty(), MdBlock.serializer(), MdSpan.serializer())
            store.write(DurableStoreKeys.docContent(DocId("empty-rich-md-doc")), emptyMdBytes)
            assertNull(docStore.getDocTypeIdOrNull(DocId("empty-rich-md-doc")))

            val unrelatedBytes =
                LavaCbor.encodeToByteArray(
                    MapSerializer(String.serializer(), String.serializer()),
                    mapOf("foo" to "bar"),
                )
            store.write(DurableStoreKeys.docContent(DocId("unrelated-cbor-doc")), unrelatedBytes)
            assertNull(docStore.getDocTypeIdOrNull(DocId("unrelated-cbor-doc")))

            store.write(
                DurableStoreKeys.docContent(DocId("corrupted-doc")),
                byteArrayOf(0xFF.toByte(), 0x01, 0x02),
            )
            assertNull(docStore.getDocTypeIdOrNull(DocId("corrupted-doc")))

            docStore.close()
        }

        test("Markdown and Markdown-LD loading do not migrate incompatible payloads as empty plain-text documents.") {
            val store = InMemoryDurableStore()
            val replicaId = ReplicaId("peer-test")

            // Incompatible Markdown-LD payload stored under a Markdown docId with cached docText
            val mdldDoc = MdLdRichText(replicaId = ReplicaId("peer-other"))
            mdldDoc.edit<Unit> { insertMdLd(0, "{#entity1 .schema:Thing}") }
            val mdldBytes =
                RichTextCrdt.encode(mdldDoc.currentState, MdLdBlock.serializer(), MdLdSpan.serializer())

            val mdDocId = DocId("md-with-incompatible-content")
            store.write(DurableStoreKeys.docContent(mdDocId), mdldBytes)
            store.write(DurableStoreKeys.docText(mdDocId), "Fallback Markdown Text")

            val loadedMd = loadMdDocument(store, mdDocId, replicaId)
            assertNotNull(loadedMd)
            assertTrue(loadedMd.currentView.text().contains("Fallback Markdown Text"))

            // Incompatible Markdown payload stored under a Markdown-LD docId without docText
            val mdDoc =
                io.github.ptitjes.lava.core.format.markdown.MarkdownCodec.parse(
                    "peer-other",
                    "# Heading\n\nSome **bold** text",
                )
            val mdBytes =
                RichTextCrdt.encode(mdDoc.currentState, MdBlock.serializer(), MdSpan.serializer())

            val mdldDocId = DocId("mdld-with-incompatible-content")
            store.write(DurableStoreKeys.docContent(mdldDocId), mdBytes)
            assertNull(loadMdLdDocument(store, mdldDocId, replicaId))

            // Unrelated CBOR map stored under a Markdown docId without docText
            val unrelatedBytes =
                LavaCbor.encodeToByteArray(
                    MapSerializer(String.serializer(), String.serializer()),
                    mapOf("foo" to "bar"),
                )
            val unrelatedMdDocId = DocId("md-with-unrelated-cbor")
            store.write(DurableStoreKeys.docContent(unrelatedMdDocId), unrelatedBytes)
            assertNull(loadMdDocument(store, unrelatedMdDocId, replicaId))

            val unrelatedMdLdDocId = DocId("mdld-with-unrelated-cbor")
            store.write(DurableStoreKeys.docContent(unrelatedMdLdDocId), unrelatedBytes)
            assertNull(loadMdLdDocument(store, unrelatedMdLdDocId, replicaId))
        }

        test("loadTextDocument falls back to docText or returns null on incompatible or corrupted snapshots.") {
            val store = InMemoryDurableStore()
            val replicaId = ReplicaId("peer-test")

            val mdDoc = MdRichText(replicaId = ReplicaId("peer-other"))
            mdDoc.edit { insert(0, "Not plain text") }
            val mdBytes =
                RichTextCrdt.encode(mdDoc.currentState, MdBlock.serializer(), MdSpan.serializer())

            val docWithFallback = DocId("text-with-rich-and-fallback")
            store.write(DurableStoreKeys.docContent(docWithFallback), mdBytes)
            store.write(DurableStoreKeys.docText(docWithFallback), "Recovered Text")

            val loaded = loadTextDocument(store, docWithFallback, replicaId)
            assertNotNull(loaded)
            assertEquals("Recovered Text", loaded.currentView.text())

            val docWithoutFallback = DocId("text-with-rich-no-fallback")
            store.write(DurableStoreKeys.docContent(docWithoutFallback), mdBytes)
            assertNull(loadTextDocument(store, docWithoutFallback, replicaId))

            val emptyDocId = DocId("text-empty-valid")
            val emptyState = TextCrdt.empty()
            store.write(DurableStoreKeys.docContent(emptyDocId), TextCrdt.encode(emptyState))
            val loadedEmpty = loadTextDocument(store, emptyDocId, replicaId)
            assertNotNull(loadedEmpty)
            assertEquals("", loadedEmpty.currentView.text())
        }

        test("TextDocumentTypeHandler.applyRemotePatch rejects incompatible CBOR payloads.") {
            val handler = TextDocumentTypeHandler()
            val doc = handler.createDocument(ReplicaId("peer-test"))
            handler.insertText(doc, 0, "Existing")

            val mdDoc = MdRichText(replicaId = ReplicaId("peer-other"))
            mdDoc.edit { insert(0, "Markdown") }
            val mdBytes =
                RichTextCrdt.encode(mdDoc.currentState, MdBlock.serializer(), MdSpan.serializer())
            val unrelatedBytes =
                LavaCbor.encodeToByteArray(
                    MapSerializer(String.serializer(), String.serializer()),
                    mapOf("foo" to "bar"),
                )

            assertFalse(handler.applyRemotePatch(doc, mdBytes))
            assertFalse(handler.applyRemotePatch(doc, unrelatedBytes))
            assertEquals("Existing", handler.serializeToText(doc))
        }
    }

    testSuite("Teardown, Idempotency & NonCancellable Lifecycle") {
        test("close() is idempotent and safe to call multiple times.") {
            val store = InMemoryDurableStore()
            val docStore = LavaDocumentStore(store = store, peerId = us.tractat.kuilt.crdt.ReplicaId("peer-test"))

            val lease = docStore.acquireLease(DocId("doc-idem-close"), DocTypeIds.Text)
            val doc = lease.document as Text
            doc.edit { insert(0, "Idempotent Close Content") }
            lease.release()

            docStore.close()
            docStore.close()
            docStore.close()

            val persisted = store.read(DurableStoreKeys.docText(DocId("doc-idem-close")))
            assertEquals("Idempotent Close Content", persisted)
        }

        test("closing DocumentStore under a cancelled coroutine context still flushes pending persistence via NonCancellable.") {
            val store = InMemoryDurableStore()
            val docStore =
                LavaDocumentStore(
                    store = store,
                    peerId = us.tractat.kuilt.crdt.ReplicaId("peer-test"),
                    debounceTimeoutMs = 5000L,
                    evictionTimeoutMs = 5000L,
                )

            val lease = docStore.acquireLease(DocId("doc-cancel-test"), DocTypeIds.Text)
            val doc = lease.document as Text
            doc.edit { insert(0, "NonCancellable Flush Content") }
            lease.release()

            // Persistence is not yet written because of 5000ms debounce
            assertNull(store.read(DurableStoreKeys.docText(DocId("doc-cancel-test"))))

            val job = launch {
                coroutineContext.job.cancel()
                docStore.close()
            }
            job.join()

            val persisted = store.read(DurableStoreKeys.docText(DocId("doc-cancel-test")))
            assertEquals("NonCancellable Flush Content", persisted)
        }
    }
}
