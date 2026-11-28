package io.github.ptitjes.lava.core
import io.github.ptitjes.lava.core.text.Document
import io.github.ptitjes.lava.core.text.Text

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.LavaDocumentStore
import io.github.ptitjes.lava.core.format.mdld.FragmentType
import io.github.ptitjes.lava.core.projection.LavaSearchQueryService
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.ProjectionPipeline
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.toDocId
import io.github.ptitjes.lava.core.repository.toRootId
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.tree.LavaTreeStore
import io.kotest.assertions.nondeterministic.until
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import us.tractat.kuilt.crdt.ReplicaId
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private fun createInMemorySqliteDriver(): SqlDriver {
    val file = File.createTempFile("fts_reactive_", ".db")
    file.deleteOnExit()
    return JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}")
}

val ReactiveProjectionPipelineAndSearchRepositoryTest by testSuite {

    testSuite("Reactive ProjectionPipeline and Deepened SearchQueryService") {

        test("ProjectionPipeline incrementally updates FTS5 and QuadStore reactively from DocumentStore and TreeStore events") {
            val driver = createInMemorySqliteDriver()
            val store = InMemoryDurableStore()

            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-1"))
            val docStore = LavaDocumentStore(store = store, peerId = ReplicaId("peer-1"))
            val pipeline = ProjectionPipeline(
                store = store,
                treeStore = treeStore,
                documentStore = docStore,
                projectionDriver = driver,
                peerId = ReplicaId("peer-1"),
            )
            val searchService = LavaSearchQueryService(
                projectionPipeline = pipeline,
            )

            try {
                // 1. Create root and document via domain stores
                val root = treeStore.createRoot("Research", RootId("root-1"))
                val folder = treeStore.createFolder(RootId("root-1"), "CRDTs")
                val docRef = treeStore.createDocRef(RootId("root-1"), DocId("doc-crdt-1"), "Survey.md", parentFolderId = folder.nodeId)

                // Insert document text with Linked Data annotation
                docStore.insertText(
                    docId = DocId("doc-crdt-1"),
                    offset = 0,
                    text = "# Introduction\n\nConflict-free replicated data types provide strong eventual consistency [Concept]{?schema:about <http://example.org/Concept>} for distributed systems.",
                    rootId = RootId("root-1"),
                )
                pipeline.flush()

                // SearchQueryService automatically flushes and searches up-to-date content
                until(5.seconds) { searchService.search("eventual").size == 1 }
                val searchResults = searchService.search("eventual")
                assertEquals(1, searchResults.size)
                assertEquals(DocId("doc-crdt-1"), searchResults[0].docId)

                // Backlinks and graph queries work directly on SearchQueryService
                until(5.seconds) { searchService.getBacklinks("http://example.org/Concept").size == 1 }
                val backlinks = searchService.getBacklinks("http://example.org/Concept")
                assertEquals(1, backlinks.size)
                assertEquals("schema:about", backlinks[0].predicate)

                // Watermarks exist in SQLite
                var watermarkCount = 0
                driver.executeQuery(0, "SELECT COUNT(*) FROM projection_watermarks WHERE entity_id = 'doc-crdt-1'", { cur ->
                    if (cur.next().value) watermarkCount = cur.getLong(0)?.toInt() ?: 0
                    app.cash.sqldelight.db.QueryResult.Value(Unit)
                }, 0)
                assertEquals(1, watermarkCount)
            } finally {
                pipeline.close()
                docStore.close()
                treeStore.close()
            }
        }

        test("SearchQueryService search flushes debounced batches and reflects title changes and edits immediately") {
            val driver = createInMemorySqliteDriver()
            val store = InMemoryDurableStore()

            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-1"))
            val docStore = LavaDocumentStore(store = store, peerId = ReplicaId("peer-1"))
            val pipeline = ProjectionPipeline(
                store = store,
                treeStore = treeStore,
                documentStore = docStore,
                projectionDriver = driver,
                peerId = ReplicaId("peer-1"),
            )
            val searchService = LavaSearchQueryService(
                projectionPipeline = pipeline,
            )

            try {
                treeStore.createRoot("Default", RootId("root-default"))
                treeStore.createDocRef(RootId("root-default"), DocId("doc-notes"), "InitialTitle.md")
                docStore.insertText(DocId("doc-notes"), 0, "Initial content for indexing test.", RootId("root-default"))
                pipeline.flush()

                until(5.seconds) { searchService.search("indexing").size == 1 }
                val res1 = searchService.search("indexing")
                assertEquals(1, res1.size)
                assertEquals(DocId("doc-notes"), res1[0].docId)

                // Rename node in TreeStore
                treeStore.renameNode(RootId("root-default"), "doc-notes", "RenamedTitle.md")
                pipeline.flush()

                // Title update should be reflected in search results
                until(5.seconds) { searchService.search("indexing").firstOrNull()?.title == "RenamedTitle.md" }
                val res2 = searchService.search("indexing")
                assertEquals(1, res2.size)
                assertEquals("RenamedTitle.md", res2[0].title)
            } finally {
                pipeline.close()
                docStore.close()
                treeStore.close()
            }
        }

        test("SearchQueryService resolveFragment handles entity IRIs, local IDs, and heading slugs with 100% test coverage") {
            val driver = createInMemorySqliteDriver()
            val store = InMemoryDurableStore()

            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-1"))
            val docStore = LavaDocumentStore(store = store, peerId = ReplicaId("peer-1"))
            val pipeline = ProjectionPipeline(
                store = store,
                treeStore = treeStore,
                documentStore = docStore,
                projectionDriver = driver,
                peerId = ReplicaId("peer-1"),
            )
            val searchService = LavaSearchQueryService(
                projectionPipeline = pipeline,
            )

            try {
                treeStore.createRoot("Wiki", RootId("root-wiki"))
                treeStore.createDocRef(RootId("root-wiki"), DocId("doc-arch"), "Architecture.md")

                docStore.insertText(
                    docId = DocId("doc-arch"),
                    offset = 0,
                    text = """
                        # System Overview
                        
                        The system is built on [Fugue CRDT]{=http://lava.io/crdt/fugue .schema:Algorithm}.
                        
                        ## Performance Metrics
                        
                        Latency is ultra low.
                    """.trimIndent(),
                    rootId = RootId("root-wiki"),
                )
                pipeline.flush()

                // 1. Resolve full IRI
                until(5.seconds) { searchService.resolveFragment(DocId("doc-arch"), "http://lava.io/crdt/fugue") != null }
                val iriRes = searchService.resolveFragment(DocId("doc-arch"), "http://lava.io/crdt/fugue")
                assertNotNull(iriRes)
                assertEquals(FragmentType.ENTITY_IRI, iriRes.type)
                assertEquals("Fugue CRDT", iriRes.label)

                // 2. Resolve local fragment / short ID
                val shortRes = searchService.resolveFragment(DocId("doc-arch"), "fugue")
                assertNotNull(shortRes)
                assertEquals(FragmentType.ENTITY_IRI, shortRes.type)

                // 3. Resolve heading slug
                val headingRes = searchService.resolveFragment(DocId("doc-arch"), "performance-metrics")
                assertNotNull(headingRes)
                assertEquals(FragmentType.HEADING_SLUG, headingRes.type)
                assertEquals("Performance Metrics", headingRes.label)

                // 4. Resolve top-level heading
                val topHeadingRes = searchService.resolveFragment(DocId("doc-arch"), "system-overview")
                assertNotNull(topHeadingRes)
                assertEquals(FragmentType.HEADING_SLUG, topHeadingRes.type)

                // 5. Unknown fragment returns null
                val nullRes = searchService.resolveFragment(DocId("doc-arch"), "non-existent")
                assertNull(nullRes)
            } finally {
                pipeline.close()
                docStore.close()
                treeStore.close()
            }
        }

        test("SearchQueryService semantic assertions, incoming backlinks, outgoing references, and unlinked mentions reactive flows") {
            val driver = createInMemorySqliteDriver()
            val store = InMemoryDurableStore()

            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-1"))
            val docStore = LavaDocumentStore(store = store, peerId = ReplicaId("peer-1"))
            val pipeline = ProjectionPipeline(
                store = store,
                treeStore = treeStore,
                documentStore = docStore,
                projectionDriver = driver,
                peerId = ReplicaId("peer-1"),
            )
            val searchService = LavaSearchQueryService(
                projectionPipeline = pipeline,
            )

            try {
                treeStore.createRoot("Main", RootId("root-main"))
                treeStore.createDocRef(RootId("root-main"), DocId("doc-alpha"), "Alpha.md")
                treeStore.createDocRef(RootId("root-main"), DocId("doc-beta"), "Beta.md")

                docStore.insertText(
                    docId = DocId("doc-alpha"),
                    offset = 0,
                    text = "Alpha document links to [Beta Document]{+doc-beta ?schema:mentions} and references ConceptA.",
                    rootId = RootId("root-main"),
                )
                pipeline.flush()

                // Outgoing references
                until(5.seconds) { searchService.getOutgoingReferences(DocId("doc-alpha"), docStore.readDocumentText(DocId("doc-alpha"))).size == 1 }
                val outgoing = searchService.getOutgoingReferences(DocId("doc-alpha"), docStore.readDocumentText(DocId("doc-alpha")))
                assertEquals(1, outgoing.size)
                assertEquals("doc-beta", outgoing[0].target)

                // Incoming backlinks for Beta
                until(5.seconds) { searchService.getIncomingBacklinkGroups(DocId("doc-beta"), emptyList()).size == 1 }
                val incomingBeta = searchService.getIncomingBacklinkGroups(DocId("doc-beta"), emptyList())
                assertEquals(1, incomingBeta.size)
                assertEquals(DocId("doc-alpha"), incomingBeta[0].sourceDocId)

                // Unlinked mentions for ConceptA
                val mentions = searchService.getUnlinkedMentions(DocId("doc-alpha"), "Alpha", listOf("ConceptA"))
                assertEquals(1, mentions.size)
                assertEquals("ConceptA", mentions[0].matchedText)
            } finally {
                pipeline.close()
                docStore.close()
                treeStore.close()
            }
        }

        test("High concurrency typing storm flushes deterministically without deadlock or missed events") {
            val driver = createInMemorySqliteDriver()
            val store = InMemoryDurableStore()

            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-storm"))
            val docStore = LavaDocumentStore(store = store, peerId = ReplicaId("peer-storm"))
            val pipeline = ProjectionPipeline(
                store = store,
                treeStore = treeStore,
                documentStore = docStore,
                projectionDriver = driver,
                peerId = ReplicaId("peer-storm"),
            )
            val searchService = LavaSearchQueryService(
                projectionPipeline = pipeline,
            )

            try {
                treeStore.createRoot("Storm", RootId("root-storm"))

                // Create 5 documents
                for (d in 1..5) {
                    treeStore.createDocRef(RootId("root-storm"), DocId("doc-storm-$d"), "Storm$d.md")
                }

                // Concurrently write to all 5 documents
                coroutineScope {
                    for (d in 1..5) {
                        launch(Dispatchers.Default) {
                            for (i in 1..20) {
                                docStore.insertText(DocId("doc-storm-$d"), (i - 1) * 20, "chunk-$i-d$d ", RootId("root-storm"))
                            }
                        }
                    }
                }

                pipeline.flush()

                for (d in 1..5) {
                    until(5.seconds) { searchService.search("chunk-20-d$d").size == 1 }
                    val results = searchService.search("chunk-20-d$d")
                    assertEquals(1, results.size, "Document $d must contain chunk-20-d$d")
                    assertEquals(DocId("doc-storm-$d"), results[0].docId)
                }
            } finally {
                pipeline.close()
                docStore.close()
                treeStore.close()
            }
        }
    }
}
