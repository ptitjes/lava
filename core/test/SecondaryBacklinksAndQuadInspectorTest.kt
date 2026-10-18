package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.circuit.InspectorSection
import io.github.ptitjes.lava.core.circuit.InspectorTab
import io.github.ptitjes.lava.core.circuit.WorkbenchPresenter
import io.github.ptitjes.lava.core.circuit.WorkbenchScreen
import io.github.ptitjes.lava.core.circuit.WorkbenchUiEvent
import io.github.ptitjes.lava.core.repository.LavaDocumentRepository
import io.github.ptitjes.lava.core.repository.LavaSearchRepository
import io.github.ptitjes.lava.core.repository.OutgoingReferenceKind
import io.github.ptitjes.lava.core.repository.SearchDocumentMetadata
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

@OptIn(ExperimentalCoroutinesApi::class)
val SecondaryBacklinksAndQuadInspectorTest by testSuite {

    suspend fun waitUntil(timeoutMs: Long = 3000, condition: () -> Boolean) {
        val mark = TimeSource.Monotonic.markNow()
        while (mark.elapsedNow().inWholeMilliseconds < timeoutMs) {
            if (condition()) return
            delay(10)
        }
        assertTrue(condition(), "Condition was not met within ${timeoutMs}ms")
    }

    testSuite("Incoming Backlinks & Context Snippets") {
        test("discovers incoming explicit markdown links and quads grouped by source document.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-inspector-1")
            val root = engine.createRoot("Research", rootId = "root-research")
            val searchRepo = LavaSearchRepository(engine)

            searchRepo.registerDocumentMetadata(
                SearchDocumentMetadata(docId = "doc-target", rootId = "root-research", title = "Distributed Consensus")
            )
            searchRepo.registerDocumentMetadata(
                SearchDocumentMetadata(docId = "doc-source-1", rootId = "root-research", title = "Paxos vs Raft")
            )
            searchRepo.registerDocumentMetadata(
                SearchDocumentMetadata(docId = "doc-source-2", rootId = "root-research", title = "CRDT Overview")
            )

            // Setup source doc 1 content referencing doc-target
            val seq1 = engine.openDocument("doc-source-1", "root-research")
            seq1.appendText("# Paxos Comparison\nSee [Distributed Consensus](lava:doc:doc-target) for fundamentals.\n")

            // Setup source doc 2 content referencing doc-target
            val seq2 = engine.openDocument("doc-source-2", "root-research")
            seq2.appendText("Related reading: [Consensus Theory](lava:doc:doc-target).\n")

            val groups = searchRepo.getIncomingBacklinkGroups("doc-target")

            assertEquals(2, groups.size)
            val titles = groups.map { it.sourceTitle }.toSet()
            assertTrue(titles.contains("Paxos vs Raft"))
            assertTrue(titles.contains("CRDT Overview"))

            val group1 = groups.first { it.sourceDocId == "doc-source-1" }
            assertEquals(1, group1.items.size)
            assertEquals("lava:linksTo", group1.items[0].predicate)
            assertTrue(group1.items[0].snippet.contains("Distributed Consensus"))

            engine.close()
        }
    }

    testSuite("Outgoing References Extraction") {
        test("enumerates explicit markdown links, canonical URLs, and web links.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-inspector-2")
            val searchRepo = LavaSearchRepository(engine)

            val content = """
                # Architecture Document
                For core models, see [Domain Models](lava:doc:doc-models).
                External documentation is at [Kotlin Lang](https://kotlinlang.org).
                Direct canonical link: lava:doc:doc-peritext.
            """.trimIndent()

            val refs = searchRepo.getOutgoingReferences("doc-arch", content)

            assertTrue(refs.any { it.kind == OutgoingReferenceKind.CANONICAL_URL && it.target == "lava:doc:doc-models" })
            assertTrue(refs.any { it.kind == OutgoingReferenceKind.WEB_LINK && it.target == "https://kotlinlang.org" })
            assertTrue(refs.any { it.kind == OutgoingReferenceKind.CANONICAL_URL && it.target == "lava:doc:doc-peritext" })

            engine.close()
        }
    }

    testSuite("Semantic Assertions Grouped by Predicate") {
        test("groups RDF quads by predicate label with subject/object roles.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-inspector-3")
            val searchRepo = LavaSearchRepository(engine)

            val text = "{.Concept}"

            val seq = engine.openDocument("doc-ai", "root-main")
            seq.appendText(text)
            engine.indexDocumentText("doc-ai", "root-main", "doc-ai")
            engine.flushQuadStore()

            val groups = searchRepo.getSemanticAssertionGroups("doc-ai")

            assertTrue(groups.any { it.predicateLabel == "rdf:type" || it.predicate.contains("type") })

            engine.close()
        }
    }

    testSuite("Unlinked Fuzzy Mentions & One-Click Conversions") {
        test("detects unlinked mentions and converts to canonical link atomically.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-inspector-4")
            val root = engine.createRoot("Workspace", rootId = "root-ws")
            val docRepo = LavaDocumentRepository(engine)
            val searchRepo = LavaSearchRepository(engine)

            searchRepo.registerDocumentMetadata(
                SearchDocumentMetadata(docId = "doc-quantum", rootId = "root-ws", title = "Quantum Computing")
            )
            searchRepo.registerDocumentMetadata(
                SearchDocumentMetadata(docId = "doc-notes", rootId = "root-ws", title = "Physics Notes")
            )

            docRepo.insertText("root-ws", "doc-notes", 0, "We should study Quantum Computing for cryptographic security.\n")

            val mentions = searchRepo.getUnlinkedMentions("doc-quantum", "Quantum Computing")
            assertEquals(1, mentions.size)
            assertEquals("doc-notes", mentions[0].sourceDocId)
            assertEquals("Quantum Computing", mentions[0].matchedText)

            // Convert to canonical link
            val success = searchRepo.convertUnlinkedMentionToLink(
                rootId = "root-ws",
                sourceDocId = mentions[0].sourceDocId,
                offset = mentions[0].charOffset,
                length = mentions[0].matchedText.length,
                mentionText = mentions[0].matchedText,
                targetDocId = "doc-quantum",
                docRepo = docRepo,
            )
            assertTrue(success)

            val notesSeq = engine.openDocument("doc-notes", "root-ws")
            assertEquals(
                "We should study [Quantum Computing](lava:doc:doc-quantum) for cryptographic security.\n",
                notesSeq.text()
            )

            // Undo the conversion
            docRepo.undo("root-ws", "doc-notes")
            assertEquals(
                "We should study Quantum Computing for cryptographic security.\n",
                notesSeq.text()
            )

            engine.close()
        }

        test("converts unlinked mention to MD-LD semantic entity annotation atomically.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-inspector-5")
            val root = engine.createRoot("Workspace", rootId = "root-ws")
            val docRepo = LavaDocumentRepository(engine)
            val searchRepo = LavaSearchRepository(engine)

            searchRepo.registerDocumentMetadata(
                SearchDocumentMetadata(docId = "doc-peritext", rootId = "root-ws", title = "Peritext CRDT")
            )
            searchRepo.registerDocumentMetadata(
                SearchDocumentMetadata(docId = "doc-collab", rootId = "root-ws", title = "Rich Text Collaboration")
            )

            docRepo.insertText("root-ws", "doc-collab", 0, "The Peritext CRDT ensures concurrent rich-text formatting.\n")

            val mentions = searchRepo.getUnlinkedMentions("doc-peritext", "Peritext CRDT")
            assertEquals(1, mentions.size)

            val success = searchRepo.convertUnlinkedMentionToEntity(
                rootId = "root-ws",
                sourceDocId = mentions[0].sourceDocId,
                offset = mentions[0].charOffset,
                length = mentions[0].matchedText.length,
                mentionText = mentions[0].matchedText,
                entityIri = "lava:doc:doc-peritext",
                predicate = "http://www.w3.org/2004/02/skos/core#related",
                docRepo = docRepo,
            )
            assertTrue(success)

            val collabSeq = engine.openDocument("doc-collab", "root-ws")
            assertEquals(
                "The {=lava:doc:doc-peritext {+http://www.w3.org/2004/02/skos/core#related}}Peritext CRDT{/} ensures concurrent rich-text formatting.\n",
                collabSeq.text()
            )

            // Undo the conversion
            docRepo.undo("root-ws", "doc-collab")
            assertEquals(
                "The Peritext CRDT ensures concurrent rich-text formatting.\n",
                collabSeq.text()
            )

            engine.close()
        }
    }

    testSuite("WorkbenchPresenter Inspector State Binding") {
        test("presenter updates collapsible sections and backlink groups.") {
            val presenter = WorkbenchPresenter(
                WorkbenchScreen(initialRootId = "root-1", initialDocId = "doc-1")
            )
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val flow = presenter.present(scope)

            presenter.historyManager.recordNavigation(io.github.ptitjes.lava.core.navigation.NavPosition("root-1", "doc-1"))

            // Select Links tab
            flow.value.eventSink(WorkbenchUiEvent.SelectInspectorTab(InspectorTab.BACKLINKS))
            waitUntil { flow.value.activeInspectorTab == InspectorTab.BACKLINKS && flow.value.isInspectorVisible }

            // Toggle section collapse
            flow.value.eventSink(WorkbenchUiEvent.ToggleInspectorSection(InspectorSection.INCOMING_BACKLINKS))
            waitUntil { flow.value.collapsedInspectorSections.contains(InspectorSection.INCOMING_BACKLINKS) }

            // Toggle backlink group collapse
            flow.value.eventSink(WorkbenchUiEvent.ToggleBacklinkGroup("doc-source"))
            waitUntil { flow.value.collapsedBacklinkDocIds.contains("doc-source") }

            scope.cancel()
        }
    }
}
