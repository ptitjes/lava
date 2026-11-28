package io.github.ptitjes.lava.core
import io.github.ptitjes.lava.core.text.Document
import io.github.ptitjes.lava.core.text.Text

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.di.createTestCoreGraph
import io.github.ptitjes.lava.core.projection.DocumentContent
import io.github.ptitjes.lava.core.projection.FTS5SearchProjection
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.kotest.assertions.nondeterministic.until
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * Create an in-memory SQLite SqlDriver using SQLDelight's JDBC driver.
 * This creates a fresh in-memory database with all required tables.
 */
private fun createSqliteDriver(): SqlDriver {
    val file = java.io.File.createTempFile("fts_test_", ".db")
    file.deleteOnExit()
    return JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}")
}

val FTS5SearchProjectionTest by testSuite {

    testSuite("Full-text search") {
        test("indexes and searches document content.") {
            val driver = createSqliteDriver()
            val store = InMemoryDurableStore()
            val ws = createTestCoreGraph(store = store, peerId = "peer-test-1", projectionDriver = driver)
            try {
                ws.treeStore.createRoot("Workspace", rootId = RootId("ws-1"))
                ws.treeStore.createDocRef(RootId("ws-1"), DocId("doc-1"), "Quick Brown Fox")
                ws.documentStore.insertText(DocId("doc-1"), 0, "The quick brown fox jumps over the lazy dog", RootId("ws-1"))

                withContext(Dispatchers.Default) { until(5.seconds) { ws.searchQueryService.search("fox").isNotEmpty() } }
                val results = ws.searchQueryService.search("fox")
                assertEquals(1, results.size)
                assertEquals(DocId("doc-1"), results[0].docId)
                assertTrue(results[0].snippet.contains("fox", ignoreCase = true))
            } finally {
                ws.close()
            }
        }

        test("returns ranked results for multiple documents.") {
            val driver = createSqliteDriver()
            val store = InMemoryDurableStore()
            val ws = createTestCoreGraph(store = store, peerId = "peer-test-1", projectionDriver = driver)
            try {
                ws.treeStore.createRoot("Workspace", rootId = RootId("ws-1"))
                ws.treeStore.createDocRef(RootId("ws-1"), DocId("doc-kotlin"), "Kotlin Programming")
                ws.documentStore.insertText(DocId("doc-kotlin"), 0, "Kotlin is a great programming language. Kotlin is concise and safe.", RootId("ws-1"))

                ws.treeStore.createDocRef(RootId("ws-1"), DocId("doc-java"), "Java Interop")
                ws.documentStore.insertText(DocId("doc-java"), 0, "Java and Kotlin can interoperate seamlessly.", RootId("ws-1"))

                withContext(Dispatchers.Default) { until(5.seconds) { ws.searchQueryService.search("kotlin").size == 2 } }
                val results = ws.searchQueryService.search("kotlin")
                assertEquals(2, results.size)
                assertEquals(DocId("doc-kotlin"), results[0].docId)
                assertEquals(DocId("doc-java"), results[1].docId)
            } finally {
                ws.close()
            }
        }

        test("returns empty results for non-matching query.") {
            val driver = createSqliteDriver()
            val store = InMemoryDurableStore()
            val ws = createTestCoreGraph(store = store, peerId = "peer-test-1", projectionDriver = driver)
            try {
                ws.treeStore.createRoot("Workspace", rootId = RootId("ws-1"))
                ws.treeStore.createDocRef(RootId("ws-1"), DocId("doc-1"), "Hello")
                ws.documentStore.insertText(DocId("doc-1"), 0, "Hello world", RootId("ws-1"))

                withContext(Dispatchers.Default) { until(5.seconds) { ws.searchQueryService.search("Hello").isNotEmpty() } }
                val results = ws.searchQueryService.search("nonexistent")
                assertEquals(0, results.size)
            } finally {
                ws.close()
            }
        }

        test("search works without projection driver.") {
            val store = InMemoryDurableStore()
            val ws = createTestCoreGraph(store = store, peerId = "peer-test-1")
            try {
                val results = ws.searchQueryService.search("anything")
                assertEquals(0, results.size)
            } finally {
                ws.close()
            }
        }
    }

    testSuite("Debouncing") {
        test("rapid typing bursts coalesce into single database transactions.") {
            val driver = createSqliteDriver()
            val fts = FTS5SearchProjection(driver = driver, debounceMs = 100L)
            try {
                repeat(10) { i ->
                    fts.queueUpdate(
                        docId = DocId("doc-1"),
                        rootId = RootId("ws-1"),
                        title = "Draft",
                        content = "typing burst iteration $i",
                    )
                }

                var results = fts.search("burst")
                assertEquals(0, results.size)

                fts.flush()

                results = fts.search("burst")
                assertEquals(1, results.size)
                assertEquals(DocId("doc-1"), results[0].docId)
                assertTrue(results[0].snippet.contains("9"))
            } finally {
                fts.close()
            }
        }

        test("multiple documents coalesce independently.") {
            val driver = createSqliteDriver()
            val fts = FTS5SearchProjection(driver = driver, debounceMs = 100L)
            try {
                fts.queueUpdate(DocId("doc-a"), RootId("ws-1"), "Doc A", "content of document a")
                fts.queueUpdate(DocId("doc-b"), RootId("ws-1"), "Doc B", "content of document b")
                fts.queueUpdate(DocId("doc-a"), RootId("ws-1"), "Doc A Updated", "updated content of document a")

                fts.flush()

                val results = fts.search("document")
                assertEquals(2, results.size)

                val docA = results.find { it.docId == DocId("doc-a") }
                assertNotNull(docA)
                assertTrue(docA.snippet.contains("updated"))
            } finally {
                fts.close()
            }
        }
    }

    testSuite("Index rebuild") {
        test("rebuilds FTS5 index from authoritative document states.") {
            val driver = createSqliteDriver()
            val fts = FTS5SearchProjection(driver = driver)
            try {
                fts.queueUpdate(DocId("doc-1"), RootId("ws-1"), "Original", "original content")
                fts.flush()

                assertEquals(1, fts.search("original").size)

                fts.rebuildFromDocuments(
                    listOf(
                        DocumentContent(DocId("doc-2"), RootId("ws-1"), "Rebuilt", "rebuilt content here"),
                        DocumentContent(DocId("doc-3"), RootId("ws-1"), "Another", "another document"),
                    ),
                )

                assertEquals(0, fts.search("original").size)
                assertEquals(1, fts.search("rebuilt").size)
                assertEquals(1, fts.search("another").size)
            } finally {
                fts.close()
            }
        }
    }

    testSuite("End-to-end search with SearchQueryService") {
        test("searches across documents after indexing multiple documents.") {
            val driver = createSqliteDriver()
            val store = InMemoryDurableStore()
            val ws = createTestCoreGraph(store = store, peerId = "peer-test-1", projectionDriver = driver)
            try {
                ws.treeStore.createRoot("Workspace", rootId = RootId("ws-1"))

                val docs = listOf(
                    Triple(DocId("doc-1"), "Meeting Notes", "Discussed the project timeline and deliverables"),
                    Triple(DocId("doc-2"), "Research Paper", "Machine learning algorithms for natural language processing"),
                    Triple(DocId("doc-3"), "Shopping List", "Milk, eggs, bread, and coffee"),
                )

                for ((docId, title, content) in docs) {
                    ws.treeStore.createDocRef(RootId("ws-1"), docId, title)
                    ws.documentStore.insertText(docId, 0, content, RootId("ws-1"))
                }

                withContext(Dispatchers.Default) { until(5.seconds) { ws.searchQueryService.search("project").size == 1 } }
                var results = ws.searchQueryService.search("project")
                assertEquals(1, results.size)
                assertEquals(DocId("doc-1"), results[0].docId)

                withContext(Dispatchers.Default) { until(5.seconds) { ws.searchQueryService.search("learning").size == 1 } }
                results = ws.searchQueryService.search("learning")
                assertEquals(1, results.size)
                assertEquals(DocId("doc-2"), results[0].docId)

                withContext(Dispatchers.Default) { until(5.seconds) { ws.searchQueryService.search("coffee").size == 1 } }
                results = ws.searchQueryService.search("coffee")
                assertEquals(1, results.size)
                assertEquals(DocId("doc-3"), results[0].docId)
            } finally {
                ws.close()
            }
        }

        test("handles queries with dots and special punctuation without throwing SQLiteException.") {
            val driver = createSqliteDriver()
            val store = InMemoryDurableStore()
            val ws = createTestCoreGraph(store = store, peerId = "peer-test-1", projectionDriver = driver)
            try {
                ws.treeStore.createRoot("Workspace", rootId = RootId("ws-1"))
                ws.treeStore.createDocRef(RootId("ws-1"), DocId("doc-1"), "System.out.println guide")
                ws.documentStore.insertText(DocId("doc-1"), 0, "Guide on java.lang.String and io.github.ptitjes. Version 1.0.0.", RootId("ws-1"))

                withContext(Dispatchers.Default) { until(5.seconds) { ws.searchQueryService.search("java.lang.String").isNotEmpty() } }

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
                    "c++ programming",
                    "file.name.ext",
                    "foo-bar-baz",
                    "(parentheses)",
                    "[brackets]",
                    "{braces}",
                    "query with 'single quotes'",
                    "*",
                    "^",
                    "~",
                    ":",
                    "!",
                    "?",
                )

                for (query in dotQueries) {
                    val results = ws.searchQueryService.search(query)
                    assertNotNull(results)
                }

                val dotResults = ws.searchQueryService.search("java.lang.String")
                assertTrue(dotResults.isNotEmpty(), "Should find document containing java.lang.String")
                assertEquals(DocId("doc-1"), dotResults[0].docId)
            } finally {
                ws.close()
            }
        }
    }
}
