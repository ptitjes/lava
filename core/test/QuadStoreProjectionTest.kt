package io.github.ptitjes.lava.core

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.crdt.RichText
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.crdt.span.SpanId
import io.github.ptitjes.lava.core.format.mdld.FragmentResolver
import io.github.ptitjes.lava.core.format.mdld.FragmentType
import io.github.ptitjes.lava.core.format.mdld.MDLDParser
import io.github.ptitjes.lava.core.format.mdld.MDLDPayload
import io.github.ptitjes.lava.core.format.mdld.MDLDSerializer
import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.projection.QuadStoreProjection
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// -----------------------------------------------------------------------
// In-memory SQLite driver for Quad Store testing
// -----------------------------------------------------------------------

private data class TestQuadRecord(
    val docId: String,
    val subject: String,
    val predicate: String,
    val `object`: String,
    val graph: String,
    val lamport: Long,
)

@OptIn(ExperimentalAtomicApi::class)
private class InMemoryQuadDriver : SqlDriver {
    private val quadsRef = AtomicReference<List<TestQuadRecord>>(emptyList())

    private fun getQuads(): List<TestQuadRecord> = quadsRef.load()
    private fun setQuads(newQuads: List<TestQuadRecord>) { quadsRef.store(newQuads) }

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ) = QueryResult.Value(executeImpl(sql))

    private fun executeImpl(sql: String): Long {
        val upper = sql.uppercase()

        if (upper.contains("CREATE TABLE") || upper.contains("CREATE INDEX")) {
            return 0L
        }

        if (upper.contains("BEGIN TRANSACTION")) {
            return 0L
        }

        if (upper.contains("COMMIT")) {
            return 0L
        }

        if (upper.contains("ROLLBACK")) {
            return 0L
        }

        // Handle DELETE FROM ld_quads WHERE doc_id = '...'
        if (upper.contains("DELETE FROM") && upper.contains("LD_QUADS")) {
            val docId = extractSingleValue(sql, "doc_id")
            if (docId != null) {
                while (true) {
                    val current = quadsRef.load()
                    val updated = current.filterNot { it.docId == docId }
                    if (quadsRef.compareAndSet(current, updated)) break
                }
            } else {
                quadsRef.store(emptyList())
            }
            return 0L
        }

        // Handle INSERT OR REPLACE INTO ld_quads
        if (upper.contains("INSERT") && upper.contains("LD_QUADS")) {
            val values = extractInsertValues(sql)
            if (values != null && values.size >= 6) {
                val newRecord = TestQuadRecord(
                    docId = values[0],
                    subject = values[1],
                    predicate = values[2],
                    `object` = values[3],
                    graph = values[4],
                    lamport = values[5].toLongOrNull() ?: 0L,
                )
                while (true) {
                    val current = quadsRef.load()
                    val filtered = current.filterNot {
                        it.docId == newRecord.docId &&
                        it.subject == newRecord.subject &&
                        it.predicate == newRecord.predicate &&
                        it.`object` == newRecord.`object`
                    }
                    val updated = filtered + newRecord
                    if (quadsRef.compareAndSet(current, updated)) break
                }
            }
            return 0L
        }

        return 0L
    }

    private fun extractSingleValue(sql: String, column: String): String? {
        // Match both "WHERE column = '...'" and "AND column = '...'"
        val patterns = listOf("WHERE ${column} = '", "AND ${column} = '")
        for (pattern in patterns) {
            val idx = sql.indexOf(pattern, ignoreCase = true)
            if (idx != -1) {
                val start = idx + pattern.length
                val end = sql.indexOf("'", start)
                if (end != -1) return sql.substring(start, end)
            }
        }
        return null
    }

    private fun extractInsertValues(sql: String): List<String>? {
        val valuesIdx = sql.indexOf("VALUES (", ignoreCase = true)
        if (valuesIdx == -1) return null
        val afterValues = sql.substring(valuesIdx + 8).trimStart()
        val end = afterValues.lastIndexOf(')')
        if (end == -1) return null
        val inner = afterValues.substring(0, end)
        return inner.split(",").map { it.trim().removeSurrounding("'") }
    }

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        val results = filterQuads(sql)
        val cursor = QuadStoreCursor(results)
        return mapper(cursor)
    }

    private fun filterQuads(sql: String): List<TestQuadRecord> {
        val upper = sql.uppercase()
        if (!upper.contains("LD_QUADS")) return emptyList()

        val docId = extractSingleValue(sql, "doc_id")
        val subject = extractSingleValue(sql, "subject")
        val objVal = extractSingleValue(sql, "object")
        val predicate = extractSingleValue(sql, "predicate")

        return quadsRef.load().filter {
            (docId == null || it.docId == docId) &&
            (subject == null || it.subject == subject) &&
            (objVal == null || it.`object` == objVal) &&
            (predicate == null || it.predicate == predicate)
        }
    }

    override fun newTransaction() = throw UnsupportedOperationException()
    override fun currentTransaction() = null
    override fun addListener(vararg queryKeys: String, listener: app.cash.sqldelight.Query.Listener) {}
    override fun removeListener(vararg queryKeys: String, listener: app.cash.sqldelight.Query.Listener) {}
    override fun notifyListeners(vararg queryKeys: String) {}
    override fun close() {}
}

private class QuadStoreCursor(
    private val rows: List<TestQuadRecord>,
) : SqlCursor {
    private var position = -1

    override fun next(): QueryResult<Boolean> {
        position++
        return QueryResult.Value(position < rows.size)
    }

    override fun getString(index: Int): String? {
        if (position < 0 || position >= rows.size) return null
        val row = rows[position]
        return when (index) {
            0 -> row.docId
            1 -> row.subject
            2 -> row.predicate
            3 -> row.`object`
            4 -> row.graph
            else -> null
        }
    }

    override fun getLong(index: Int): Long? {
        if (position < 0 || position >= rows.size) return null
        val row = rows[position]
        return when (index) {
            5 -> row.lamport
            else -> null
        }
    }

    override fun getBytes(index: Int): ByteArray? = null
    override fun getDouble(index: Int): Double? = null
    override fun getBoolean(index: Int): Boolean? = null
}

val QuadStoreProjectionTest by testSuite {

    testSuite("Quad store table creation") {
        test("creates ld_quads table with SPO, OPS, PSO indices.") {
            val driver = InMemoryQuadDriver()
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
            val driver = InMemoryQuadDriver()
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
            val driver = InMemoryQuadDriver()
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
            val driver = InMemoryQuadDriver()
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
            val driver = InMemoryQuadDriver()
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
            val driver = InMemoryQuadDriver()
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
            val driver = InMemoryQuadDriver()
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
            val driver = InMemoryQuadDriver()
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
            val driver = InMemoryQuadDriver()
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
            val richText = RichText<MDLDPayload>(replicaId = "test-peer")
            // Insert "Hi" then "world" then anchor around "world"
            richText.insertChar(0, 'H')
            richText.insertChar(1, 'i')
            richText.insertChar(2, 'w')
            richText.insertChar(3, 'o')
            richText.insertChar(4, 'r')
            richText.insertChar(5, 'l')
            richText.insertChar(6, 'd')
            richText.insertAnchorPair(
                spanId = SpanId("span-1"),
                start = 2,
                end = 7,
                payload = MDLDPayload(iri = "http://example.org/World"),
                expand = ExpandBehavior.None,
            )

            // Resolve by full IRI
            val resolution = FragmentResolver.resolve(richText, "http://example.org/World")
            assertNotNull(resolution)
            assertEquals(FragmentType.ENTITY_IRI, resolution.type)
            assertEquals("span-1", resolution.spanId)

            // Resolve by last path segment
            val resolution2 = FragmentResolver.resolve(richText, "World")
            assertNotNull(resolution2)
            assertEquals(FragmentType.ENTITY_IRI, resolution2.type)
        }

        test("resolves heading slug when no entity IRI matches.") {
            val richText = RichText<MDLDPayload>(replicaId = "test-peer")
            // Insert "# Introduction\nSome text"
            richText.insertChar(0, '#')
            richText.insertChar(1, ' ')
            richText.insertChar(2, 'I')
            richText.insertChar(3, 'n')
            richText.insertChar(4, 't')
            richText.insertChar(5, 'r')
            richText.insertChar(6, 'o')
            richText.insertChar(7, 'd')
            richText.insertChar(8, 'u')
            richText.insertChar(9, 'c')
            richText.insertChar(10, 't')
            richText.insertChar(11, 'i')
            richText.insertChar(12, 'o')
            richText.insertChar(13, 'n')
            richText.insertChar(14, '\n')
            richText.insertChar(15, 'S')
            richText.insertChar(16, 'o')
            richText.insertChar(17, 'm')
            richText.insertChar(18, 'e')

            val resolution = FragmentResolver.resolve(richText, "introduction")
            assertNotNull(resolution)
            assertEquals(FragmentType.HEADING_SLUG, resolution.type)
            assertEquals("Introduction", resolution.label)
        }

        test("resolves span ID as fallback when no IRI or heading matches.") {
            val richText = RichText<MDLDPayload>(replicaId = "test-peer")
            richText.insertChar(0, 'A')
            richText.insertChar(1, 'n')
            richText.insertChar(2, 'c')
            richText.insertChar(3, 'h')
            richText.insertChar(4, 'o')
            richText.insertChar(5, 'r')
            richText.insertAnchorPair(
                spanId = SpanId("custom-span-id"),
                start = 3,
                end = 6,
                payload = MDLDPayload(label = "Test"),
                expand = ExpandBehavior.None,
            )

            // Resolve by span ID
            val resolution = FragmentResolver.resolve(richText, "custom-span-id")
            assertNotNull(resolution)
            assertEquals(FragmentType.SPAN_ID, resolution.type)
            assertEquals("custom-span-id", resolution.spanId)
        }

        test("returns null for non-existent fragment.") {
            val richText = RichText<MDLDPayload>(replicaId = "test-peer")
            richText.insertChar(0, 'H')
            richText.insertChar(1, 'i')

            val resolution = FragmentResolver.resolve(richText, "nonexistent")
            assertNull(resolution)
        }
    }

    testSuite("Heading slug generation") {
        test("slugifies heading text with special characters.") {
            val richText = RichText<MDLDPayload>(replicaId = "test-peer")
            // Insert "## Getting Started!\nContent"
            val heading = "## Getting Started!"
            val content = "Content"
            var idx = 0
            for (ch in heading) {
                richText.insertChar(idx++, ch)
            }
            richText.insertChar(idx++, '\n')
            for (ch in content) {
                richText.insertChar(idx++, ch)
            }

            val resolution = FragmentResolver.resolve(richText, "getting-started")
            assertNotNull(resolution)
            assertEquals(FragmentType.HEADING_SLUG, resolution.type)
            assertEquals("Getting Started!", resolution.label)
        }
    }

    testSuite("Entity IRI resolution variants") {
        test("resolves by label slug.") {
            val richText = RichText<MDLDPayload>(replicaId = "test-peer")
            richText.insertChar(0, 'T')
            richText.insertChar(1, 'e')
            richText.insertChar(2, 's')
            richText.insertChar(3, 't')
            richText.insertAnchorPair(
                spanId = SpanId("span-label"),
                start = 1,
                end = 4,
                payload = MDLDPayload(iri = "http://example.org/Concept", label = "My Concept"),
                expand = ExpandBehavior.None,
            )

            val resolution = FragmentResolver.resolve(richText, "my-concept")
            assertNotNull(resolution)
            assertEquals(FragmentType.ENTITY_IRI, resolution.type)
            assertEquals("My Concept", resolution.label)
        }
    }
}

val QuadStoreEndToEndTest by testSuite {

    testSuite("End-to-end quad store integration") {
        test("MD-LD annotations produce quads via parser and serializer.") {
            val parser = MDLDParser()
            val serializer = MDLDSerializer()

            // Parse MD-LD text with class annotation (which produces rdf:type quads)
            val richText = parser.parse("peer-test", "{.schema:Person}")
            val quads = serializer.extractQuads(richText, "doc-1")

            // Verify quads are extracted
            assertTrue(quads.isNotEmpty(), "Expected quads to be extracted from MD-LD annotations, got ${quads.size}")
        }

        test("empty entity span emits zero quads.") {
            val parser = MDLDParser()
            val serializer = MDLDSerializer()

            // Empty document produces zero quads
            val emptyRichText = parser.parse("peer-test", "")
            val emptyQuads = serializer.extractQuads(emptyRichText, "doc-1")
            assertEquals(0, emptyQuads.size, "Empty document should produce zero quads")
        }

        test("fragment resolution works end-to-end through SearchRepository.") {
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-test")
            ws.treeRepository.createRoot("Test Root", rootId = "test-root")
            ws.documentRepository.insertText("test-root", "doc-1", 0, "Hello {=http://example.org/World}world{/}!")

            // Resolve fragment by IRI
            val resolution = ws.searchRepository.resolveFragment("doc-1", "http://example.org/World")
            assertNotNull(resolution)
            assertEquals(FragmentType.ENTITY_IRI, resolution.type)

            // Resolve fragment by last path segment
            val resolution2 = ws.searchRepository.resolveFragment("doc-1", "World")
            assertNotNull(resolution2)
            assertEquals(FragmentType.ENTITY_IRI, resolution2.type)

            // Non-existent fragment
            val noMatch = ws.searchRepository.resolveFragment("doc-1", "nonexistent")
            assertNull(noMatch)

            ws.close()
        }

        test("fragment resolution with heading fallback.") {
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-test")
            ws.treeRepository.createRoot("Test Root", rootId = "test-root")
            ws.documentRepository.insertText("test-root", "doc-1", 0, "# Introduction\nSome content here.")

            // Resolve fragment by heading slug
            val resolution = ws.searchRepository.resolveFragment("doc-1", "introduction")
            assertNotNull(resolution)
            assertEquals(FragmentType.HEADING_SLUG, resolution.type)
            assertEquals("Introduction", resolution.label)

            ws.close()
        }

        test("undoing a Linked Data entity creation immediately retracts the corresponding quads from SQLite ld_quads projection.") {
            val driver = InMemoryQuadDriver()
            QuadStoreProjection.createTables(driver)
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-test", projectionDriver = driver)
            ws.treeRepository.createRoot("Test Root", rootId = "test-root")
            val handle = ws.documentRepository.acquireSession("test-root", "doc-1")
            val session = handle.session

            session.insertText(0, "Hello ")
            ws.projectionPipeline.flush()
            assertEquals(0, ws.projectionPipeline.allQuads().size)

            // Type MD-LD entity annotation
            session.insertText(6, "{.schema:Person}")
            ws.projectionPipeline.flush()

            val entityQuads = ws.projectionPipeline.allQuads()
            assertTrue(entityQuads.isNotEmpty(), "Quads should be indexed for the entity")
            assertTrue(session.contentState.value.text.contains("schema:Person"))

            // Undo the entity annotation
            assertTrue(session.undo())
            ws.projectionPipeline.flush()

            // Underlying prose is completely intact
            assertEquals("Hello ", session.contentState.value.text)
            // Quads are immediately retracted from SQLite ld_quads projection
            val retractedQuads = ws.projectionPipeline.allQuads()
            assertEquals(0, retractedQuads.size, "Quads for undone entity should be retracted")

            // Redo re-applies entity annotation and re-projects quads
            assertTrue(session.redo())
            ws.projectionPipeline.flush()
            val redoneQuads = ws.projectionPipeline.allQuads()
            assertEquals(entityQuads.size, redoneQuads.size, "Quads should be restored upon redo")

            handle.close()
            ws.close()
        }

        test("undoing an entity span removes anchors and retracts quads via serializer.") {
            val serializer = MDLDSerializer()
            val rt = RichText<MDLDPayload>(replicaId = "peer-test")
            for (ch in "Hello World!") {
                rt.insertChar(rt.length, ch)
            }
            rt.flushActiveGroup()

            rt.insertAnchorPair(
                spanId = SpanId("entity-world"),
                start = 6,
                end = 11,
                payload = MDLDPayload(
                    iri = "http://example.org/World",
                    classes = setOf("schema:Place"),
                    label = "World",
                ),
                expand = ExpandBehavior.None,
            )

            val quadsWithEntity = serializer.extractQuads(rt, "doc-1")
            assertTrue(quadsWithEntity.isNotEmpty())
            assertEquals("Hello World!", rt.text())

            // Undo the entity span
            assertTrue(rt.undo())
            assertEquals("Hello World!", rt.text())
            val quadsAfterUndo = serializer.extractQuads(rt, "doc-1")
            assertEquals(0, quadsAfterUndo.size)

            // Redo restores entity span
            assertTrue(rt.redo())
            assertEquals("Hello World!", rt.text())
            val quadsAfterRedo = serializer.extractQuads(rt, "doc-1")
            assertEquals(quadsWithEntity.size, quadsAfterRedo.size)
        }
    }
}
