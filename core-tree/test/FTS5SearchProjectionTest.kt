package io.github.ptitjes.lava.core.tree

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.foundation.storage.TestDatabaseFactory
import io.github.ptitjes.lava.core.tree.projection.DocumentContent
import io.github.ptitjes.lava.core.tree.projection.FTS5SearchProjection
import io.kotest.assertions.nondeterministic.until
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import us.tractat.kuilt.crdt.ReplicaId

val FTS5SearchProjectionTest by testSuite {

    testSuite("Full-text search") {
        test("indexes and searches document content.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val store = InMemoryDurableStore()
            val ws = createTestTreeGraph(store = store, peerId = "peer-test-1", database = database)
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
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val store = InMemoryDurableStore()
            val ws = createTestTreeGraph(store = store, peerId = "peer-test-1", database = database)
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
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val store = InMemoryDurableStore()
            val ws = createTestTreeGraph(store = store, peerId = "peer-test-1", database = database)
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
    }

    testSuite("Debouncing") {
        test("rapid typing bursts coalesce into single database transactions.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val fts = FTS5SearchProjection(database = database, debounceMs = 100L)
            try {
                repeat(10) { i ->
                    fts.queueUpdate(
                        docId = DocId("doc-typing"),
                        rootId = RootId("ws-1"),
                        title = "Draft",
                        content = "Typing revision $i",
                    )
                }

                fts.flush()

                val results = fts.search("revision 9")
                assertEquals(1, results.size)
                assertEquals(DocId("doc-typing"), results[0].docId)

                val oldResults = fts.search("revision 0")
                assertEquals(0, oldResults.size)
            } finally {
                fts.close()
            }
        }
    }

    testSuite("Title updates") {
        test("updates title without changing content.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val fts = FTS5SearchProjection(database = database, debounceMs = 0L)
            try {
                fts.upsertDocument(
                    docId = DocId("doc-1"),
                    rootId = RootId("ws-1"),
                    title = "Original Title",
                    content = "Some searchable body content",
                )
                fts.flush()

                fts.queueTitleUpdate(DocId("doc-1"), "New Title")
                fts.flush()

                val titleResults = fts.search("New Title")
                assertEquals(1, titleResults.size)
                assertEquals("New Title", titleResults[0].title)

                val contentResults = fts.search("searchable")
                assertEquals(1, contentResults.size)
            } finally {
                fts.close()
            }
        }
    }

    testSuite("Document removal") {
        test("removes document from index.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val fts = FTS5SearchProjection(database = database, debounceMs = 0L)
            try {
                fts.upsertDocument(
                    docId = DocId("doc-to-delete"),
                    rootId = RootId("ws-1"),
                    title = "Doomed",
                    content = "This content will be deleted",
                )
                fts.flush()

                assertEquals(1, fts.search("Doomed").size)

                fts.removeDocument(DocId("doc-to-delete"))
                fts.flush()

                assertEquals(0, fts.search("Doomed").size)
            } finally {
                fts.close()
            }
        }
    }

    testSuite("Rebuild from documents") {
        test("rebuilds index from provided documents.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val fts = FTS5SearchProjection(database = database, debounceMs = 0L)
            try {
                fts.upsertDocument(
                    docId = DocId("doc-old"),
                    rootId = RootId("ws-1"),
                    title = "Old",
                    content = "Old content",
                )
                fts.flush()

                val newDocs =
                    listOf(
                        DocumentContent(
                            docId = DocId("doc-rebuilt-1"),
                            rootId = RootId("ws-1"),
                            title = "Rebuilt 1",
                            content = "Rebuilt content alpha",
                        ),
                        DocumentContent(
                            docId = DocId("doc-rebuilt-2"),
                            rootId = RootId("ws-1"),
                            title = "Rebuilt 2",
                            content = "Rebuilt content beta",
                        ),
                    )

                fts.rebuildFromDocuments(newDocs)

                assertEquals(0, fts.search("Old").size)
                assertEquals(1, fts.search("alpha").size)
                assertEquals(1, fts.search("beta").size)
            } finally {
                fts.close()
            }
        }
    }

    testSuite("FTS5 query sanitization") {
        test("sanitizes queries with punctuation.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val fts = FTS5SearchProjection(database = database, debounceMs = 0L)
            try {
                fts.upsertDocument(
                    docId = DocId("doc-url"),
                    rootId = RootId("ws-1"),
                    title = "URL Doc",
                    content = "Visit https://example.org/path?q=1 for more info",
                )
                fts.flush()

                val results = fts.search("example.org")
                assertEquals(1, results.size)
            } finally {
                fts.close()
            }
        }

        test("handles boolean operators.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val fts = FTS5SearchProjection(database = database, debounceMs = 0L)
            try {
                fts.upsertDocument(
                    docId = DocId("doc-and-1"),
                    rootId = RootId("ws-1"),
                    title = "Alpha Beta",
                    content = "Contains both alpha and beta terms",
                )
                fts.upsertDocument(
                    docId = DocId("doc-and-2"),
                    rootId = RootId("ws-1"),
                    title = "Alpha Only",
                    content = "Contains only alpha term",
                )
                fts.flush()

                val andResults = fts.search("alpha AND beta")
                assertEquals(1, andResults.size)
                assertEquals(DocId("doc-and-1"), andResults[0].docId)

                val orResults = fts.search("alpha OR beta")
                assertEquals(2, orResults.size)

                val notResults = fts.search("alpha NOT beta")
                assertEquals(1, notResults.size)
                assertEquals(DocId("doc-and-2"), notResults[0].docId)
            } finally {
                fts.close()
            }
        }

        test("handles prefix queries.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val fts = FTS5SearchProjection(database = database, debounceMs = 0L)
            try {
                fts.upsertDocument(
                    docId = DocId("doc-prefix"),
                    rootId = RootId("ws-1"),
                    title = "Kotlin Multiplatform",
                    content = "Programming in Kotlin Multiplatform Mobile",
                )
                fts.flush()

                val results = fts.search("Multi*")
                assertEquals(1, results.size)
            } finally {
                fts.close()
            }
        }

        test("handles exact phrase queries.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val fts = FTS5SearchProjection(database = database, debounceMs = 0L)
            try {
                fts.upsertDocument(
                    docId = DocId("doc-phrase"),
                    rootId = RootId("ws-1"),
                    title = "Phrase Test",
                    content = "The quick brown fox jumps over the lazy dog",
                )
                fts.flush()

                val results = fts.search("\"brown fox\"")
                assertEquals(1, results.size)
            } finally {
                fts.close()
            }
        }
    }
}
