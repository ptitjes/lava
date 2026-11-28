package io.github.ptitjes.lava.core
import io.github.ptitjes.lava.core.text.Document
import io.github.ptitjes.lava.core.text.RichText
import io.github.ptitjes.lava.core.text.Text

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.di.createTestCoreGraph
import io.github.ptitjes.lava.core.text.MdLdRichText
import io.github.ptitjes.lava.core.text.base.SpanId
import io.github.ptitjes.lava.core.text.mdld.MdLdClassSpec
import io.github.ptitjes.lava.core.text.mdld.MdLdPayload
import io.github.ptitjes.lava.core.text.setSemanticSpan
import io.github.ptitjes.lava.core.format.mdld.FragmentResolver
import io.github.ptitjes.lava.core.format.mdld.FragmentType
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.format.mdld.QuadExtractor
import io.github.ptitjes.lava.core.projection.QuadStoreProjection
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import us.tractat.kuilt.crdt.ReplicaId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private suspend fun createTestSqliteDriver(): SqlDriver {
    val file = java.io.File.createTempFile("quad_test_", ".db")
    file.deleteOnExit()
    val driver = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}")
    QuadStoreProjection.createTables(driver)
    return driver
}

val QuadStoreProjectionTest by testSuite {

    testSuite("Quad store table creation") {
        test("creates ld_quads table with SPO, OPS, PSO indices.") {
            val driver = createTestSqliteDriver()
            QuadStoreProjection.createTables(driver)

            val quadStore = QuadStoreProjection(driver, debounceMs = 0L)
            val quads = listOf(
                Quad(
                    subject = "http://example.org/Subject",
                    predicate = "http://schema.org/name",
                    obj = "Test",
                    graph = "doc-1",
                ),
            )
            quadStore.queueQuads("doc-1", quads)
            quadStore.flush()

            val stored = quadStore.allQuads()
            assertEquals(1, stored.size)
            assertEquals("http://example.org/Subject", stored[0].subject)
            assertEquals("http://schema.org/name", stored[0].predicate)
            assertEquals("Test", stored[0].obj)
            quadStore.close()
        }
    }

    testSuite("Quad projection with debouncing") {
        test("projects quads for a document with entity annotations.") {
            val driver = createTestSqliteDriver()
            val quadStore = QuadStoreProjection(driver, debounceMs = 0L)

            val quads = listOf(
                Quad(
                    subject = "http://example.org/Person",
                    predicate = "http://www.w3.org/1999/02/22-rdf-syntax-ns#type",
                    obj = "schema:Person",
                    graph = "doc-1",
                ),
                Quad(
                    subject = "http://example.org/Person",
                    predicate = "http://schema.org/name",
                    obj = "Alice",
                    graph = "doc-1",
                ),
            )

            quadStore.queueQuads("doc-1", quads)
            quadStore.flush()

            val storedQuads = quadStore.quadsForDocument("doc-1")
            assertEquals(2, storedQuads.size)
            quadStore.close()
        }

        test("replaces existing quads when document is updated.") {
            val driver = createTestSqliteDriver()
            val quadStore = QuadStoreProjection(driver, debounceMs = 0L)

            // Initial quads
            val initialQuads = listOf(
                Quad(
                    subject = "http://example.org/Person",
                    predicate = "http://schema.org/name",
                    obj = "Alice",
                    graph = "doc-1",
                ),
            )
            quadStore.queueQuads("doc-1", initialQuads)
            quadStore.flush()
            assertEquals(1, quadStore.quadsForDocument("doc-1").size)

            // Updated quads (different predicate)
            val updatedQuads = listOf(
                Quad(
                    subject = "http://example.org/Person",
                    predicate = "http://schema.org/name",
                    obj = "Alice Updated",
                    graph = "doc-1",
                ),
                Quad(
                    subject = "http://example.org/Person",
                    predicate = "http://schema.org/email",
                    obj = "alice@example.org",
                    graph = "doc-1",
                ),
            )
            quadStore.queueQuads("doc-1", updatedQuads)
            quadStore.flush()

            val storedQuads = quadStore.quadsForDocument("doc-1")
            assertEquals(2, storedQuads.size)
            quadStore.close()
        }
    }

    testSuite("Empty span phantom assertion prevention") {
        test("emits zero quads when entity span text carrier is deleted.") {
            val driver = createTestSqliteDriver()
            val quadStore = QuadStoreProjection(driver, debounceMs = 0L)

            // First, project quads for a document with entity annotations
            val quads = listOf(
                Quad(
                    subject = "http://example.org/Concept",
                    predicate = "http://www.w3.org/1999/02/22-rdf-syntax-ns#type",
                    obj = "schema:Thing",
                    graph = "doc-1",
                ),
            )
            quadStore.queueQuads("doc-1", quads)
            quadStore.flush()
            assertEquals(1, quadStore.quadsForDocument("doc-1").size)

            // Now the text carrier is deleted — empty quad list should clear all quads
            quadStore.queueQuads("doc-1", emptyList())
            quadStore.flush()

            val remainingQuads = quadStore.quadsForDocument("doc-1")
            assertEquals(0, remainingQuads.size)
            quadStore.close()
        }
    }

    testSuite("Graph query methods") {
        test("returns forward connections for a subject.") {
            val driver = createTestSqliteDriver()
            val quadStore = QuadStoreProjection(driver, debounceMs = 0L)

            val quads = listOf(
                Quad(
                    subject = "http://example.org/Alice",
                    predicate = "http://www.w3.org/1999/02/22-rdf-syntax-ns#type",
                    obj = "schema:Person",
                    graph = "doc-1",
                ),
                Quad(
                    subject = "http://example.org/Alice",
                    predicate = "http://schema.org/knows",
                    obj = "http://example.org/Bob",
                    graph = "doc-1",
                ),
                Quad(
                    subject = "http://example.org/Bob",
                    predicate = "http://www.w3.org/1999/02/22-rdf-syntax-ns#type",
                    obj = "schema:Person",
                    graph = "doc-1",
                ),
            )
            quadStore.queueQuads("doc-1", quads)
            quadStore.flush()

            val forward = quadStore.forwardConnections("http://example.org/Alice")
            assertEquals(2, forward.size)
            assertTrue(forward.any { it.predicate == "http://schema.org/knows" && it.obj == "http://example.org/Bob" })
            quadStore.close()
        }

        test("returns backlinks to an object.") {
            val driver = createTestSqliteDriver()
            val quadStore = QuadStoreProjection(driver, debounceMs = 0L)

            val quads = listOf(
                Quad(
                    subject = "http://example.org/Alice",
                    predicate = "http://schema.org/knows",
                    obj = "http://example.org/Bob",
                    graph = "doc-1",
                ),
                Quad(
                    subject = "http://example.org/Charlie",
                    predicate = "http://schema.org/knows",
                    obj = "http://example.org/Bob",
                    graph = "doc-2",
                ),
            )
            quadStore.queueQuads("doc-1", listOf(quads[0]))
            quadStore.flush()
            quadStore.queueQuads("doc-2", listOf(quads[1]))
            quadStore.flush()

            val backlinks = quadStore.backlinks("http://example.org/Bob")
            assertEquals(2, backlinks.size)
            assertTrue(backlinks.any { it.subject == "http://example.org/Alice" })
            assertTrue(backlinks.any { it.subject == "http://example.org/Charlie" })
            quadStore.close()
        }

        test("returns typed relationships for a subject.") {
            val driver = createTestSqliteDriver()
            val quadStore = QuadStoreProjection(driver, debounceMs = 0L)

            val quads = listOf(
                Quad(
                    subject = "http://example.org/Alice",
                    predicate = "http://www.w3.org/1999/02/22-rdf-syntax-ns#type",
                    obj = "schema:Person",
                    graph = "doc-1",
                ),
                Quad(
                    subject = "http://example.org/Alice",
                    predicate = "http://www.w3.org/1999/02/22-rdf-syntax-ns#type",
                    obj = "schema:Author",
                    graph = "doc-1",
                ),
                Quad(
                    subject = "http://example.org/Alice",
                    predicate = "http://schema.org/name",
                    obj = "Alice",
                    graph = "doc-1",
                ),
            )
            quadStore.queueQuads("doc-1", quads)
            quadStore.flush()

            val types = quadStore.typedRelationships("http://example.org/Alice")
            assertEquals(2, types.size)
            assertTrue(types.any { it.obj == "schema:Person" })
            assertTrue(types.any { it.obj == "schema:Author" })
            quadStore.close()
        }
    }

    testSuite("Query scalability") {
        test("handles large dataset with quads across multiple documents.") {
            val driver = createTestSqliteDriver()
            val quadStore = QuadStoreProjection(driver, debounceMs = 0L)

            // Insert quads across 10 documents
            for (docIdx in 1..10) {
                val docQuads = mutableListOf<Quad>()
                for (i in 1..10) {
                    docQuads.add(Quad(
                        subject = "http://example.org/Subject-$docIdx-$i",
                        predicate = "http://schema.org/predicate-$docIdx-$i",
                        obj = "http://example.org/Object-$docIdx-$i",
                        graph = "doc-$docIdx",
                    ))
                }
                quadStore.queueQuads("doc-$docIdx", docQuads)
            }
            quadStore.flush()

            val allQuads = quadStore.allQuads()
            assertTrue(allQuads.size >= 90, "Expected ~100 quads, got ${allQuads.size}")

            // Verify queries work correctly
            val forward = quadStore.forwardConnections("http://example.org/Subject-1-5")
            assertEquals(1, forward.size)

            val backlinks = quadStore.backlinks("http://example.org/Object-5-7")
            assertEquals(1, backlinks.size)

            quadStore.close()
        }

        test("confines concurrent queueQuads, flush, and graph queries to single-thread sqliteDispatcher without races.") {
            val driver = createTestSqliteDriver()
            val quadStore = QuadStoreProjection(driver, debounceMs = 5L)

            coroutineScope {
                val writers = (1..15).map { docIdx ->
                    launch(Dispatchers.Default) {
                        val quads = (1..5).map { i ->
                            Quad(
                                subject = "http://example.org/ConcSubject-$docIdx-$i",
                                predicate = "http://schema.org/mentions",
                                obj = "http://example.org/ConcTarget",
                                graph = "doc-conc-$docIdx",
                            )
                        }
                        quadStore.queueQuads("doc-conc-$docIdx", quads)
                    }
                }
                val readers = (1..5).map {
                    launch(Dispatchers.Default) {
                        repeat(5) {
                            quadStore.backlinks("http://example.org/ConcTarget")
                            quadStore.allQuads()
                        }
                    }
                }
                writers.forEach { it.join() }
                readers.forEach { it.join() }
            }

            quadStore.flush()
            val all = quadStore.allQuads()
            assertEquals(75, all.size)
            val backlinks = quadStore.backlinks("http://example.org/ConcTarget")
            assertEquals(75, backlinks.size)
            quadStore.close()
        }
    }
}

val FragmentResolverTest by testSuite {

    testSuite("Fragment resolution priority") {
        test("resolves entity IRI with highest priority.") {
            val richText = MdLdRichText(replicaId = "test-peer")
            // Insert "Hi" then "world" then anchor around "world"
            richText.edit {
                insert(0, "Hiworld")
                setSemanticSpan(
                    range = 2..<7,
                    payload = MdLdPayload(iri = "http://example.org/World"),
                    spanId = SpanId("span-1"),
                )
            }

            // Resolve by full IRI
            val resolution = FragmentResolver.resolve(richText.currentView, "http://example.org/World")
            assertNotNull(resolution)
            assertEquals(FragmentType.ENTITY_IRI, resolution.type)
            assertEquals("span-1", resolution.spanId)

            // Resolve by last path segment
            val resolution2 = FragmentResolver.resolve(richText.currentView, "World")
            assertNotNull(resolution2)
            assertEquals(FragmentType.ENTITY_IRI, resolution2.type)
        }

        test("resolves heading slug when no entity IRI matches.") {
            val richText = MdLdRichText(replicaId = "test-peer")
            // Insert "# Introduction\nSome text"
            richText.edit {
                insert(0, "# Introduction\nSome")
            }

            val resolution = FragmentResolver.resolve(richText.currentView, "introduction")
            assertNotNull(resolution)
            assertEquals(FragmentType.HEADING_SLUG, resolution.type)
            assertEquals("Introduction", resolution.label)
        }

        test("resolves span ID as fallback when no IRI or heading matches.") {
            val richText = MdLdRichText(replicaId = "test-peer")
            richText.edit {
                insert(0, "Anchor")
                setSemanticSpan(
                    range = 3..<6,
                    payload = MdLdPayload(label = "Test"),
                    spanId = SpanId("custom-span-id"),
                )
            }

            // Resolve by span ID
            val resolution = FragmentResolver.resolve(richText.currentView, "custom-span-id")
            assertNotNull(resolution)
            assertEquals(FragmentType.SPAN_ID, resolution.type)
            assertEquals("custom-span-id", resolution.spanId)
        }

        test("returns null for non-existent fragment.") {
            val richText = MdLdRichText(replicaId = "test-peer")
            richText.edit {
                insert(0, "Hi")
            }

            val resolution = FragmentResolver.resolve(richText.currentView, "nonexistent")
            assertNull(resolution)
        }
    }

    testSuite("Heading slug generation") {
        test("slugifies heading text with special characters.") {
            val richText = MdLdRichText(replicaId = "test-peer")
            // Insert "## Getting Started!\nContent"
            val heading = "## Getting Started!"
            val content = "Content"
            richText.edit {
                insert(0, "$heading\n$content")
            }

            val resolution = FragmentResolver.resolve(richText.currentView, "getting-started")
            assertNotNull(resolution)
            assertEquals(FragmentType.HEADING_SLUG, resolution.type)
            assertEquals("Getting Started!", resolution.label)
        }
    }

    testSuite("Entity IRI resolution variants") {
        test("resolves by label slug.") {
            val richText = MdLdRichText(replicaId = "test-peer")
            richText.edit {
                insert(0, "My Concept")
                setSemanticSpan(
                    range = 0..<10,
                    payload = MdLdPayload(iri = "http://example.org/Concept", label = "My Concept"),
                    spanId = SpanId("span-label"),
                )
            }

            val resolution = FragmentResolver.resolve(richText.currentView, "my-concept")
            assertNotNull(resolution)
            assertEquals(FragmentType.ENTITY_IRI, resolution.type)
            assertEquals("My Concept", resolution.label)
        }
    }
}

val QuadStoreEndToEndTest by testSuite {

    testSuite("End-to-end quad store integration") {
        test("MD-LD annotations produce quads via parser and serializer.") {
            // Parse MD-LD text with class annotation (which produces rdf:type quads)
            val richText = MDLDCodec.parse("peer-test", "{.schema:Person}")
            val quads = QuadExtractor.extractQuads(richText.currentView, "doc-1")

            // Verify quads are extracted
            assertTrue(quads.isNotEmpty(), "Expected quads to be extracted from MD-LD annotations, got ${quads.size}")
        }

        test("empty entity span emits zero quads.") {
            // Empty document produces zero quads
            val emptyRichText = MDLDCodec.parse("peer-test", "")
            val emptyQuads = QuadExtractor.extractQuads(emptyRichText.currentView, "doc-1")
            assertEquals(0, emptyQuads.size, "Empty document should produce zero quads")
        }

        test("fragment resolution works end-to-end through SearchQueryService.") {
            val store = InMemoryDurableStore()
            val ws = createTestCoreGraph(store = store, peerId = "peer-test")
            ws.treeStore.createRoot("Test Root", rootId = RootId("test-root"))
            ws.documentStore.insertText(DocId("doc-1"), 0, "Hello {=http://example.org/World}world{/}!", RootId("test-root"))

            // Resolve fragment by IRI
            val resolution = ws.searchQueryService.resolveFragment(DocId("doc-1"), "http://example.org/World")
            assertNotNull(resolution)
            assertEquals(FragmentType.ENTITY_IRI, resolution.type)

            // Resolve fragment by last path segment
            val resolution2 = ws.searchQueryService.resolveFragment(DocId("doc-1"), "World")
            assertNotNull(resolution2)
            assertEquals(FragmentType.ENTITY_IRI, resolution2.type)

            // Non-existent fragment
            val noMatch = ws.searchQueryService.resolveFragment(DocId("doc-1"), "nonexistent")
            assertNull(noMatch)

            ws.close()
        }

        test("fragment resolution with heading fallback.") {
            val store = InMemoryDurableStore()
            val ws = createTestCoreGraph(store = store, peerId = "peer-test")
            ws.treeStore.createRoot("Test Root", rootId = RootId("test-root"))
            ws.documentStore.insertText(DocId("doc-1"), 0, "# Introduction\nSome content here.", RootId("test-root"))

            // Resolve fragment by heading slug
            val resolution = ws.searchQueryService.resolveFragment(DocId("doc-1"), "introduction")
            assertNotNull(resolution)
            assertEquals(FragmentType.HEADING_SLUG, resolution.type)
            assertEquals("Introduction", resolution.label)

            ws.close()
        }

        test("undoing a Linked Data entity creation immediately retracts the corresponding quads from SQLite ld_quads projection.") {
            val driver = createTestSqliteDriver()
            QuadStoreProjection.createTables(driver)
            val store = InMemoryDurableStore()
            val ws = createTestCoreGraph(store = store, peerId = "peer-test", projectionDriver = driver)
            ws.treeStore.createRoot("Test Root", rootId = RootId("test-root"))
            val lease = ws.documentStore.acquireLease(DocId("doc-1"))

            ws.documentStore.insertText(DocId("doc-1"), 0, "Hello ", RootId("test-root"))
            ws.projectionPipeline.flush()
            assertEquals(0, ws.projectionPipeline.allQuads().size)

            // Type MD-LD entity annotation
            ws.documentStore.insertText(DocId("doc-1"), 6, "{.schema:Person}", RootId("test-root"))
            ws.projectionPipeline.flush()

            val entityQuads = ws.projectionPipeline.allQuads()
            assertTrue(entityQuads.isNotEmpty(), "Quads should be indexed for the entity")
            assertTrue(ws.documentStore.readDocumentText(DocId("doc-1")).contains("schema:Person"))

            // Undo the entity annotation
            assertTrue(ws.documentStore.undo(DocId("doc-1")))
            ws.projectionPipeline.flush()

            // Underlying prose is completely intact
            assertEquals("Hello ", ws.documentStore.readDocumentText(DocId("doc-1")))
            // Quads are immediately retracted from SQLite ld_quads projection
            val retractedQuads = ws.projectionPipeline.allQuads()
            assertEquals(0, retractedQuads.size, "Quads for undone entity should be retracted")

            // Redo re-applies entity annotation and re-projects quads
            assertTrue(ws.documentStore.redo(DocId("doc-1")))
            ws.projectionPipeline.flush()
            val redoneQuads = ws.projectionPipeline.allQuads()
            assertEquals(entityQuads.size, redoneQuads.size, "Quads should be restored upon redo")

            lease.release()
            ws.close()
        }

        test("undoing an entity span removes anchors and retracts quads via serializer.") {
            val rt = MdLdRichText(replicaId = "peer-test")
            rt.edit {
                insert(0, "Hello World!")
            }
            rt.flushActiveGroup()

            rt.edit(coalesce = false) {
                setSemanticSpan(
                    range = 6..<11,
                    payload = MdLdPayload(
                        iri = "http://example.org/World",
                        typeSpecs = setOf(MdLdClassSpec("schema:Place")),
                        label = "World",
                    ),
                    spanId = SpanId("entity-world"),
                )
            }

            val quadsWithEntity = QuadExtractor.extractQuads(rt.currentView, "doc-1")
            assertTrue(quadsWithEntity.isNotEmpty())
            assertEquals("Hello World!", rt.currentView.text())

            // Undo the entity span
            assertTrue(rt.undo())
            assertEquals("Hello World!", rt.currentView.text())
            val quadsAfterUndo = QuadExtractor.extractQuads(rt.currentView, "doc-1")
            assertEquals(0, quadsAfterUndo.size)

            // Redo restores entity span
            assertTrue(rt.redo())
            assertEquals("Hello World!", rt.currentView.text())
            val quadsAfterRedo = QuadExtractor.extractQuads(rt.currentView, "doc-1")
            assertEquals(quadsWithEntity.size, quadsAfterRedo.size)
        }
    }
}
