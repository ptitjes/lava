package io.github.ptitjes.lava.core.tree

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.format.mdld.FragmentResolver
import io.github.ptitjes.lava.core.format.mdld.FragmentType
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.storage.TestDatabaseFactory
import io.github.ptitjes.lava.core.tree.projection.QuadStoreProjection
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val QuadStoreProjectionTest by testSuite {

    testSuite("Quad store table creation") {
        test("creates ld_quads table with SPO, OPS, PSO indices.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            QuadStoreProjection.createTables(database)

            val quadStore = QuadStoreProjection(database, debounceMs = 0L)
            val quads = listOf(
                Quad(
                    subject = "http://example.org/Subject",
                    predicate = "http://schema.org/name",
                    obj = "Test",
                    graph = "doc-1",
                ),
            )
            quadStore.queueQuads(DocId("doc-1"), quads)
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
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val quadStore = QuadStoreProjection(database, debounceMs = 0L)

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

            quadStore.queueQuads(DocId("doc-1"), quads)
            quadStore.flush()

            val storedQuads = quadStore.queryQuads(docId = DocId("doc-1"))
            assertEquals(2, storedQuads.size)
            quadStore.close()
        }

        test("replaces existing quads when document is updated.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val quadStore = QuadStoreProjection(database, debounceMs = 0L)

            // Initial quads
            val initialQuads = listOf(
                Quad(
                    subject = "http://example.org/Person",
                    predicate = "http://schema.org/name",
                    obj = "Alice",
                    graph = "doc-1",
                ),
            )
            quadStore.queueQuads(DocId("doc-1"), initialQuads)
            quadStore.flush()

            assertEquals(1, quadStore.queryQuads(docId = DocId("doc-1")).size)

            // Updated quads (name changed from Alice to Bob)
            val updatedQuads = listOf(
                Quad(
                    subject = "http://example.org/Person",
                    predicate = "http://schema.org/name",
                    obj = "Bob",
                    graph = "doc-1",
                ),
            )
            quadStore.upsertQuads(DocId("doc-1"), updatedQuads)
            quadStore.flush()

            val stored = quadStore.queryQuads(docId = DocId("doc-1"))
            assertEquals(1, stored.size)
            assertEquals("Bob", stored[0].obj)
            quadStore.close()
        }

        test("clears quads when document is deleted.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val quadStore = QuadStoreProjection(database, debounceMs = 0L)

            val quads = listOf(
                Quad(
                    subject = "http://example.org/Person",
                    predicate = "http://schema.org/name",
                    obj = "Alice",
                    graph = "doc-1",
                ),
            )
            quadStore.queueQuads(DocId("doc-1"), quads)
            quadStore.flush()

            assertEquals(1, quadStore.queryQuads(docId = DocId("doc-1")).size)

            quadStore.removeDocumentQuads(DocId("doc-1"))
            quadStore.flush()

            assertEquals(0, quadStore.queryQuads(docId = DocId("doc-1")).size)
            quadStore.close()
        }

        test("debounces rapid quad updates.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val quadStore = QuadStoreProjection(database, debounceMs = 100L)

            // Queue multiple rapid updates
            repeat(5) { i ->
                val quads = listOf(
                    Quad(
                        subject = "http://example.org/Person",
                        predicate = "http://schema.org/name",
                        obj = "Name-$i",
                        graph = "doc-1",
                    ),
                )
                quadStore.queueQuads(DocId("doc-1"), quads)
            }

            quadStore.flush()

            val stored = quadStore.queryQuads(docId = DocId("doc-1"))
            assertEquals(1, stored.size)
            assertEquals("Name-4", stored[0].obj)
            quadStore.close()
        }
    }

    testSuite("Forward connections query") {
        test("retrieves all quads for a given subject IRI.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val quadStore = QuadStoreProjection(database, debounceMs = 0L)

            val quads = listOf(
                Quad(
                    subject = "http://example.org/Alice",
                    predicate = "http://schema.org/knows",
                    obj = "http://example.org/Bob",
                    graph = "doc-1",
                ),
                Quad(
                    subject = "http://example.org/Alice",
                    predicate = "http://schema.org/knows",
                    obj = "http://example.org/Charlie",
                    graph = "doc-1",
                ),
                Quad(
                    subject = "http://example.org/Bob",
                    predicate = "http://schema.org/knows",
                    obj = "http://example.org/David",
                    graph = "doc-2",
                ),
            )
            quadStore.queueQuads(DocId("doc-1"), quads.subList(0, 2))
            quadStore.queueQuads(DocId("doc-2"), quads.subList(2, 3))
            quadStore.flush()

            val aliceConnections = quadStore.forwardConnections("http://example.org/Alice")
            assertEquals(2, aliceConnections.size)
            assertTrue(aliceConnections.any { it.obj == "http://example.org/Bob" })
            assertTrue(aliceConnections.any { it.obj == "http://example.org/Charlie" })

            val bobConnections = quadStore.forwardConnections("http://example.org/Bob")
            assertEquals(1, bobConnections.size)
            assertEquals("http://example.org/David", bobConnections[0].obj)
            quadStore.close()
        }
    }

    testSuite("Backlinks query") {
        test("retrieves all incoming references to a given entity IRI.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val quadStore = QuadStoreProjection(database, debounceMs = 0L)

            val quadsDoc1 = listOf(
                Quad(
                    subject = "http://example.org/Alice",
                    predicate = "http://schema.org/knows",
                    obj = "http://example.org/Target",
                    graph = "doc-1",
                ),
            )
            val quadsDoc2 = listOf(
                Quad(
                    subject = "http://example.org/Bob",
                    predicate = "http://schema.org/knows",
                    obj = "http://example.org/Target",
                    graph = "doc-2",
                ),
            )
            quadStore.queueQuads(DocId("doc-1"), quadsDoc1)
            quadStore.queueQuads(DocId("doc-2"), quadsDoc2)
            quadStore.flush()

            val backlinks = quadStore.backlinks("http://example.org/Target")
            assertEquals(2, backlinks.size)
            assertTrue(backlinks.any { it.graph == "doc-1" })
            assertTrue(backlinks.any { it.graph == "doc-2" })
            quadStore.close()
        }
    }

    testSuite("Typed relationships query") {
        test("filters by rdf:type predicate.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val quadStore = QuadStoreProjection(database, debounceMs = 0L)

            val quads = listOf(
                Quad(
                    subject = "http://example.org/Alice",
                    predicate = "http://www.w3.org/1999/02/22-rdf-syntax-ns#type",
                    obj = "http://schema.org/Person",
                    graph = "doc-1",
                ),
                Quad(
                    subject = "http://example.org/Alice",
                    predicate = "http://schema.org/name",
                    obj = "Alice",
                    graph = "doc-1",
                ),
            )
            quadStore.queueQuads(DocId("doc-1"), quads)
            quadStore.flush()

            val types = quadStore.typedRelationships("http://example.org/Alice")
            assertEquals(1, types.size)
            assertEquals("http://schema.org/Person", types[0].obj)
            quadStore.close()
        }
    }

    testSuite("Fragment resolution") {
        test("resolves heading anchor fragment.") {
            val raw = "# Introduction\n\nSome text under intro.\n\n## Section Two\n\nMore text."
            val parsed = MDLDCodec.parse("peer-1", raw)
            val rope = parsed.currentView

            val res = FragmentResolver.resolve(rope, "#introduction")
            assertNotNull(res)
            assertEquals(FragmentType.HEADING_SLUG, res.type)
            assertEquals("Introduction", res.label)
        }

        test("resolves entity iri fragment.") {
            val raw = "Here is [Concept]{<http://example.org/Concept>}."
            val parsed = MDLDCodec.parse("peer-1", raw)
            val rope = parsed.currentView

            val res = FragmentResolver.resolve(rope, "#http://example.org/Concept")
            assertNotNull(res)
            assertEquals(FragmentType.ENTITY_IRI, res.type)
            assertEquals("Concept", res.label)
        }

        test("returns null for non-matching fragment.") {
            val raw = "# Introduction\n\nSome text."
            val parsed = MDLDCodec.parse("peer-1", raw)
            val rope = parsed.currentView

            val res = FragmentResolver.resolve(rope, "#nonexistent")
            assertNull(res)
        }
    }
}
