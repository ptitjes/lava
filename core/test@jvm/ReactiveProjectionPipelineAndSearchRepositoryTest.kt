package io.github.ptitjes.lava.core

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.FragmentType
import io.github.ptitjes.lava.core.repository.LavaDocumentRepository
import io.github.ptitjes.lava.core.repository.LavaSearchRepository
import io.github.ptitjes.lava.core.repository.LavaTreeRepository
import io.github.ptitjes.lava.core.repository.ProjectionPipeline
import io.kotest.assertions.nondeterministic.until
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.ptitjes.lava.core.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private fun createInMemorySqliteDriver(): SqlDriver {
    return JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
}

val ReactiveProjectionPipelineAndSearchRepositoryTest by testSuite {

    testSuite("Reactive ProjectionPipeline and Deepened SearchRepository") {

        test("ProjectionPipeline incrementally updates FTS5 and QuadStore reactively from DocumentRepository and TreeRepository events") {
            val driver = createInMemorySqliteDriver()
            val store = InMemoryDurableStore()

            val treeRepo = LavaTreeRepository(store = store, peerId = "peer-1", projectionDriver = driver)
            val docRepo = LavaDocumentRepository(store = store, treeRepository = treeRepo, peerId = "peer-1")
            val pipeline = ProjectionPipeline(
                store = store,
                treeRepository = treeRepo,
                documentRepository = docRepo,
                projectionDriver = driver,
                peerId = "peer-1",
            )
            val searchRepo = LavaSearchRepository(
                projectionPipeline = pipeline,
                treeRepository = treeRepo,
                documentRepository = docRepo,
                peerId = "peer-1",
            )

            // 1. Create root and document via repositories
            val root = treeRepo.createRoot("Research", "root-1")
            val folder = treeRepo.createFolder("root-1", "CRDTs")
            val docRef = treeRepo.createDocRef("root-1", "doc-crdt-1", "Survey.md", folder.nodeId)

            // Insert document text with Linked Data annotation
            docRepo.insertText(
                rootId = "root-1",
                docId = "doc-crdt-1",
                offset = 0,
                text = "# Introduction\n\nConflict-free replicated data types provide strong eventual consistency {?schema:about}http://example.org/Concept{/} for distributed systems.",
            )

            // SearchRepository automatically flushes and searches up-to-date content
            val searchResults = searchRepo.search("eventual")
            assertEquals(1, searchResults.size)
            assertEquals("doc-crdt-1", searchResults[0].docId)

            // Backlinks and graph queries work directly on SearchRepository
            val backlinks = searchRepo.getBacklinks("http://example.org/Concept")
            assertEquals(1, backlinks.size)
            assertEquals("schema:about", backlinks[0].predicate)

            // Watermarks exist in SQLite
            var watermarkCount = 0
            driver.executeQuery(0, "SELECT COUNT(*) FROM projection_watermarks WHERE entity_id = 'doc-crdt-1'", { cur ->
                if (cur.next().value) watermarkCount = cur.getLong(0)?.toInt() ?: 0
                app.cash.sqldelight.db.QueryResult.Value(Unit)
            }, 0)
            assertEquals(1, watermarkCount)

            pipeline.close()
        }

        test("SearchRepository search flushes debounced batches and reflects title changes and edits immediately") {
            val driver = createInMemorySqliteDriver()
            val store = InMemoryDurableStore()

            val treeRepo = LavaTreeRepository(store = store, peerId = "peer-1", projectionDriver = driver)
            val docRepo = LavaDocumentRepository(store = store, treeRepository = treeRepo, peerId = "peer-1")
            val pipeline = ProjectionPipeline(
                store = store,
                treeRepository = treeRepo,
                documentRepository = docRepo,
                projectionDriver = driver,
                peerId = "peer-1",
            )
            val searchRepo = LavaSearchRepository(
                projectionPipeline = pipeline,
                treeRepository = treeRepo,
                documentRepository = docRepo,
                peerId = "peer-1",
            )

            treeRepo.createRoot("Default", "root-default")
            treeRepo.createDocRef("root-default", "doc-notes", "InitialTitle.md")
            docRepo.insertText("root-default", "doc-notes", 0, "Initial content for indexing test.")

            val res1 = searchRepo.search("indexing")
            assertEquals(1, res1.size)
            assertEquals("doc-notes", res1[0].docId)

            // Rename title via tree repository
            val treeNodes = treeRepo.observeTree("root-default").value
            val node = treeNodes.first { it.name == "InitialTitle.md" }
            treeRepo.renameNode("root-default", node.nodeId, "RenamedTitle.md")

            // Append additional keyword
            docRepo.insertText("root-default", "doc-notes", "Initial content for indexing test.".length, " Additional quantum computing data.")

            // Search immediately without manual sleep or flush
            val res2 = searchRepo.search("quantum")
            assertEquals(1, res2.size)
            assertEquals("doc-notes", res2[0].docId)

            // Observe search with title match
            val titleMatches = searchRepo.search("RenamedTitle")
            assertEquals(1, titleMatches.size)
            assertEquals("doc-notes", titleMatches[0].docId)

            pipeline.close()
        }

        test("rebuildProjections shares unified implementation and reconstructs full index from durable store") {
            val driver = createInMemorySqliteDriver()
            val store = InMemoryDurableStore()

            val treeRepo = LavaTreeRepository(store = store, peerId = "peer-1", projectionDriver = driver)
            val docRepo = LavaDocumentRepository(store = store, treeRepository = treeRepo, peerId = "peer-1")
            val pipeline = ProjectionPipeline(
                store = store,
                treeRepository = treeRepo,
                documentRepository = docRepo,
                projectionDriver = driver,
                peerId = "peer-1",
            )
            val searchRepo = LavaSearchRepository(
                projectionPipeline = pipeline,
                treeRepository = treeRepo,
                documentRepository = docRepo,
                peerId = "peer-1",
            )

            treeRepo.createRoot("Workspace", "ws-1")
            treeRepo.createDocRef("ws-1", "doc-a", "DocumentA.md")
            treeRepo.createDocRef("ws-1", "doc-b", "DocumentB.md")

            docRepo.insertText("ws-1", "doc-a", 0, "Document A explores {=http://example.org/TopicA}Topic A{/} and {?skos:related}http://example.org/TopicA{/}.")
            docRepo.insertText("ws-1", "doc-b", 0, "Document B references {=http://example.org/TopicB}Topic B{/} and {?skos:related}http://example.org/TopicB{/}.")

            // Rebuild projections via SearchRepository
            searchRepo.rebuildProjections()

            // Verify search and graph queries post-rebuild
            val resultsA = searchRepo.search("explores")
            assertEquals(1, resultsA.size)
            assertEquals("doc-a", resultsA[0].docId)

            val resultsB = searchRepo.search("references")
            assertEquals(1, resultsB.size)
            assertEquals("doc-b", resultsB[0].docId)

            val backlinks = searchRepo.getBacklinks("http://example.org/TopicA")
            assertEquals(1, backlinks.size)
            assertEquals("skos:related", backlinks[0].predicate)

            val entities = searchRepo.getEntities()
            assertTrue(entities.any { it.iri == "http://example.org/TopicA" })
            assertTrue(entities.any { it.iri == "http://example.org/TopicB" })

            pipeline.close()
        }

        test("SearchRepository resolves fragments for entity IRIs, heading slugs, and span IDs via DocumentRepository") {
            val driver = createInMemorySqliteDriver()
            val store = InMemoryDurableStore()

            val treeRepo = LavaTreeRepository(store = store, peerId = "peer-1", projectionDriver = driver)
            val docRepo = LavaDocumentRepository(store = store, treeRepository = treeRepo, peerId = "peer-1")
            val pipeline = ProjectionPipeline(
                store = store,
                treeRepository = treeRepo,
                documentRepository = docRepo,
                projectionDriver = driver,
                peerId = "peer-1",
            )
            val searchRepo = LavaSearchRepository(
                projectionPipeline = pipeline,
                treeRepository = treeRepo,
                documentRepository = docRepo,
                peerId = "peer-1",
            )

            treeRepo.createRoot("Root", "root-1")
            treeRepo.createDocRef("root-1", "doc-frag", "FragmentDoc.md")

            val docContent = """
                # Section Overview
                
                This is a paragraph with {=http://example.org/Architecture}System Architecture{/} link.
                
                ## Deep Heading
                
                Additional deep text here.
            """.trimIndent()

            docRepo.insertText("root-1", "doc-frag", 0, docContent)

            // Resolve heading slug
            val headingRes = searchRepo.resolveFragment("doc-frag", "#deep-heading")
            assertNotNull(headingRes)
            assertEquals(FragmentType.HEADING_SLUG, headingRes.type)
            assertEquals("Deep Heading", headingRes.label)

            // Resolve Entity IRI
            val entityRes = searchRepo.resolveFragment("doc-frag", "Architecture")
            assertNotNull(entityRes)
            assertEquals(FragmentType.ENTITY_IRI, entityRes.type)
            assertEquals("http://example.org/Architecture", entityRes.label)

            // Non-existent fragment
            val nonExistent = searchRepo.resolveFragment("doc-frag", "does-not-exist")
            assertNull(nonExistent)

            pipeline.close()
        }

        test("confines concurrent FTS5 indexing, RDF quad queries, and tree projection updates to single-thread sqliteDispatcher without races") {
            val driver = createInMemorySqliteDriver()
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(
                store = store,
                peerId = "peer-concurrent",
                projectionDriver = driver,
            )

            try {
                ws.treeRepository.createRoot("Concurrent Root", "root-conc")

                val docCount = 12
                // Concurrently create documents, insert rich MD-LD text, and run FTS5 + Quad queries across Dispatchers.Default
                coroutineScope {
                    val writers = (1..docCount).map { idx ->
                        launch(Dispatchers.Default) {
                            val docId = "doc-conc-$idx"
                            ws.treeRepository.createDocRef("root-conc", docId, "Title-$idx.md")
                            ws.documentRepository.insertText(
                                "root-conc",
                                docId,
                                0,
                                "Concurrentkeyword$idx {=http://example.org/Entity$idx}Entity $idx{/} {?skos:related}http://example.org/Entity$idx{/} and {?skos:related}http://example.org/Target{/}.",
                            )
                        }
                    }

                    val readers = (1..6).map {
                        launch(Dispatchers.Default) {
                            repeat(5) {
                                ws.searchRepository.search("Concurrentkeyword")
                                ws.searchRepository.getBacklinks("http://example.org/Target")
                                ws.searchRepository.getEntities()
                            }
                        }
                    }

                    writers.forEach { it.join() }
                    readers.forEach { it.join() }
                }

                ws.searchRepository.flush()

                until(15.seconds) {
                    ws.searchRepository.getBacklinks("http://example.org/Target").size == docCount
                }

                // Verify all 12 documents are indexed in FTS5 and QuadStore
                for (idx in 1..docCount) {
                    val searchRes = ws.searchRepository.search("Concurrentkeyword$idx")
                    assertTrue(searchRes.any { it.docId == "doc-conc-$idx" }, "Expected doc-conc-$idx in FTS5 search")
                }

                val backlinks = ws.searchRepository.getBacklinks("http://example.org/Target")
                assertEquals(docCount, backlinks.size, "Expected $docCount backlinks to Target")

                val entities = ws.searchRepository.getEntities()
                for (idx in 1..docCount) {
                    assertTrue(entities.any { it.iri == "http://example.org/Entity$idx" }, "Expected Entity$idx in QuadStore")
                }
            } finally {
                ws.close()
                driver.close()
            }
        }
    }
}
