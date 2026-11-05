package io.github.ptitjes.lava.core

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.projection.DocumentContent
import io.github.ptitjes.lava.core.projection.FTS5SearchProjection
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Create an in-memory SQLite SqlDriver using SQLDelight's JDBC driver.
 * This creates a fresh in-memory database with all required tables.
 */
private fun createSqliteDriver(): SqlDriver {
    return JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
}

val FTS5SearchProjectionTest by testSuite {

    testSuite("Full-text search") {
        test("indexes and searches document content.") {
            val driver = createSqliteDriver()
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-test-1", projectionDriver = driver)

            ws.treeRepository.createRoot("Workspace", rootId = "ws-1")
            ws.treeRepository.createDocRef("ws-1", "doc-1", "Quick Brown Fox")
            ws.documentRepository.insertText("ws-1", "doc-1", 0, "The quick brown fox jumps over the lazy dog")
            ws.projectionPipeline.flush()

            val results = ws.searchRepository.search("fox")
            assertEquals(1, results.size)
            assertEquals("doc-1", results[0].docId)
            assertTrue(results[0].snippet.contains("fox"))
            ws.close()
        }

        test("returns ranked results for multiple documents.") {
            val driver = createSqliteDriver()
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-test-1", projectionDriver = driver)

            ws.treeRepository.createRoot("Workspace", rootId = "ws-1")
            ws.treeRepository.createDocRef("ws-1", "doc-kotlin", "Kotlin Programming")
            ws.documentRepository.insertText("ws-1", "doc-kotlin", 0, "Kotlin is a great programming language. Kotlin is concise and safe.")

            ws.treeRepository.createDocRef("ws-1", "doc-java", "Java Interop")
            ws.documentRepository.insertText("ws-1", "doc-java", 0, "Java and Kotlin can interoperate seamlessly.")

            ws.projectionPipeline.flush()

            val results = ws.searchRepository.search("kotlin")
            assertEquals(2, results.size)
            assertEquals("doc-kotlin", results[0].docId)
            assertEquals("doc-java", results[1].docId)
            ws.close()
        }

        test("returns empty results for non-matching query.") {
            val driver = createSqliteDriver()
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-test-1", projectionDriver = driver)

            ws.treeRepository.createRoot("Workspace", rootId = "ws-1")
            ws.treeRepository.createDocRef("ws-1", "doc-1", "Hello")
            ws.documentRepository.insertText("ws-1", "doc-1", 0, "Hello world")
            ws.projectionPipeline.flush()

            val results = ws.searchRepository.search("nonexistent")
            assertEquals(0, results.size)
            ws.close()
        }

        test("search works without projection driver.") {
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-test-1")

            val results = ws.searchRepository.search("anything")
            assertEquals(0, results.size)
            ws.close()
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

    testSuite("End-to-end search with SearchRepository") {
        test("searches across documents after indexing multiple documents.") {
            val driver = createSqliteDriver()
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-test-1", projectionDriver = driver)

            ws.treeRepository.createRoot("Workspace", rootId = "ws-1")

            val docs = listOf(
                Triple("doc-1", "Meeting Notes", "Discussed the project timeline and deliverables"),
                Triple("doc-2", "Research Paper", "Machine learning algorithms for natural language processing"),
                Triple("doc-3", "Shopping List", "Milk, eggs, bread, and coffee"),
            )

            for ((docId, title, content) in docs) {
                ws.treeRepository.createDocRef("ws-1", docId, title)
                ws.documentRepository.insertText("ws-1", docId, 0, content)
            }
            ws.projectionPipeline.flush()

            var results = ws.searchRepository.search("project")
            assertEquals(1, results.size)
            assertEquals("doc-1", results[0].docId)

            results = ws.searchRepository.search("learning")
            assertEquals(1, results.size)
            assertEquals("doc-2", results[0].docId)

            results = ws.searchRepository.search("and")
            assertTrue(results.size >= 2)
            ws.close()
        }

        test("handles queries with dots and special punctuation without throwing SQLiteException.") {
            val driver = createSqliteDriver()
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-test-1", projectionDriver = driver)

            ws.treeRepository.createRoot("Workspace", rootId = "ws-1")
            ws.treeRepository.createDocRef("ws-1", "doc-1", "System.out.println guide")
            ws.documentRepository.insertText("ws-1", "doc-1", 0, "Guide on java.lang.String and io.github.ptitjes. Version 1.0.0.")
            ws.projectionPipeline.flush()

            // Testing queries containing dots and other special punctuation
            val dotQueries = listOf(
                ".",
                "..",
                "...",
                "System.out",
                "java.lang.String",
                "1.0.0",
                "1.0.0.",
                "guide.",
                "\"java.lang.String\"",
                "System.out AND String",
                "AND",
                "OR",
                "NOT",
                "AND .",
                "lava:doc:123",
                "user@domain.com",
                "*",
                "()",
                "\"unclosed",
                "   ",
            )

            for (q in dotQueries) {
                val results = ws.searchRepository.search(q)
                // Should not throw SQLiteException (fts5: syntax error near ".")
                assertNotNull(results)
            }

            val matchResults = ws.searchRepository.search("System.out")
            assertEquals(1, matchResults.size)
            assertEquals("doc-1", matchResults[0].docId)

            val versionResults = ws.searchRepository.search("1.0.0")
            assertEquals(1, versionResults.size)
            assertEquals("doc-1", versionResults[0].docId)

            ws.close()
        }
    }
}
