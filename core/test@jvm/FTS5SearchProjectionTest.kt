package io.github.ptitjes.lava.core

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.cash.sqldelight.db.SqlDriver
import de.infix.testBalloon.framework.core.testSuite
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Create an in-memory SQLite SqlDriver using SQLDelight's JDBC driver.
 * This creates a fresh in-memory database with all required tables.
 */
private fun createSqliteDriver(): SqlDriver {
    return JdbcSqliteDriver("jdbc:sqlite:file:fts_test_${System.nanoTime()}?mode=memory&cache=shared")
}

val FTS5SearchProjectionTest by testSuite {

    testSuite("Full-text search") {
        test("indexes and searches document content.") {
            val driver = createSqliteDriver()
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test-1", projectionDriver = driver)

            engine.createRoot("Workspace", rootId = "ws-1")
            val docSeq = engine.openDocument("doc-1", "ws-1")
            docSeq.appendText("The quick brown fox jumps over the lazy dog")

            engine.indexDocumentText("doc-1", "ws-1", "Quick Brown Fox")
            engine.flushSearchIndex()

            val results = engine.searchDocuments("fox")
            assertEquals(1, results.size)
            assertEquals("doc-1", results[0].docId)
            assertTrue(results[0].snippet.contains("fox"))
        }

        test("returns ranked results for multiple documents.") {
            val driver = createSqliteDriver()
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test-1", projectionDriver = driver)

            engine.createRoot("Workspace", rootId = "ws-1")

            val doc1 = engine.openDocument("doc-kotlin", "ws-1")
            doc1.appendText("Kotlin is a great programming language. Kotlin is concise and safe.")
            engine.indexDocumentText("doc-kotlin", "ws-1", "Kotlin Programming")

            val doc2 = engine.openDocument("doc-java", "ws-1")
            doc2.appendText("Java and Kotlin can interoperate seamlessly.")
            engine.indexDocumentText("doc-java", "ws-1", "Java Interop")

            engine.flushSearchIndex()

            val results = engine.searchDocuments("kotlin")
            assertEquals(2, results.size)
            assertEquals("doc-kotlin", results[0].docId)
            assertEquals("doc-java", results[1].docId)
        }

        test("returns empty results for non-matching query.") {
            val driver = createSqliteDriver()
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test-1", projectionDriver = driver)

            engine.createRoot("Workspace", rootId = "ws-1")
            val doc = engine.openDocument("doc-1", "ws-1")
            doc.appendText("Hello world")
            engine.indexDocumentText("doc-1", "ws-1", "Hello")
            engine.flushSearchIndex()

            val results = engine.searchDocuments("nonexistent")
            assertEquals(0, results.size)
        }

        test("search works without projection driver.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test-1")

            val results = engine.searchDocuments("anything")
            assertEquals(0, results.size)
        }
    }

    testSuite("Debouncing") {
        test("rapid typing bursts coalesce into single database transactions.") {
            val driver = createSqliteDriver()
            val fts = FTS5SearchProjection(driver = driver, debounceMs = 100L)

            repeat(10) { i ->
                fts.queueUpdate(
                    docId = "doc-1",
                    rootId = "ws-1",
                    title = "Draft",
                    content = "typing burst iteration $i",
                )
            }

            var results = fts.search("burst")
            assertEquals(0, results.size)

            fts.flush()

            results = fts.search("burst")
            assertEquals(1, results.size)
            assertEquals("doc-1", results[0].docId)
            assertTrue(results[0].snippet.contains("9"))

            fts.close()
        }

        test("multiple documents coalesce independently.") {
            val driver = createSqliteDriver()
            val fts = FTS5SearchProjection(driver = driver, debounceMs = 100L)

            fts.queueUpdate("doc-a", "ws-1", "Doc A", "content of document a")
            fts.queueUpdate("doc-b", "ws-1", "Doc B", "content of document b")
            fts.queueUpdate("doc-a", "ws-1", "Doc A Updated", "updated content of document a")

            fts.flush()

            val results = fts.search("document")
            assertEquals(2, results.size)

            val docA = results.find { it.docId == "doc-a" }
            assertNotNull(docA)
            assertTrue(docA.snippet.contains("updated"))

            fts.close()
        }
    }

    testSuite("Index rebuild") {
        test("rebuilds FTS5 index from authoritative document states.") {
            val driver = createSqliteDriver()
            val fts = FTS5SearchProjection(driver = driver)

            fts.queueUpdate("doc-1", "ws-1", "Original", "original content")
            fts.flush()

            assertEquals(1, fts.search("original").size)

            fts.rebuildFromDocuments(
                listOf(
                    DocumentContent("doc-2", "ws-1", "Rebuilt", "rebuilt content here"),
                    DocumentContent("doc-3", "ws-1", "Another", "another document"),
                ),
            )

            assertEquals(0, fts.search("original").size)
            assertEquals(1, fts.search("rebuilt").size)
            assertEquals(1, fts.search("another").size)

            fts.close()
        }
    }

    testSuite("End-to-end search with LavaEngine") {
        test("searches across documents after indexing multiple documents.") {
            val driver = createSqliteDriver()
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test-1", projectionDriver = driver)

            engine.createRoot("Workspace", rootId = "ws-1")

            val docs = listOf(
                Triple("doc-1", "Meeting Notes", "Discussed the project timeline and deliverables"),
                Triple("doc-2", "Research Paper", "Machine learning algorithms for natural language processing"),
                Triple("doc-3", "Shopping List", "Milk, eggs, bread, and coffee"),
            )

            for ((docId, title, content) in docs) {
                val docSeq = engine.openDocument(docId, "ws-1")
                docSeq.appendText(content)
                engine.indexDocumentText(docId, "ws-1", title)
            }
            engine.flushSearchIndex()

            var results = engine.searchDocuments("project")
            assertEquals(1, results.size)
            assertEquals("doc-1", results[0].docId)

            results = engine.searchDocuments("learning")
            assertEquals(1, results.size)
            assertEquals("doc-2", results[0].docId)

            results = engine.searchDocuments("and")
            assertTrue(results.size >= 2)
        }
    }
}
