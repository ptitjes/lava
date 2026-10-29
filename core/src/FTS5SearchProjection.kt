package io.github.ptitjes.lava.core

import app.cash.sqldelight.db.SqlDriver
import io.github.ptitjes.lava.core.util.lavaSynchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/**
 * SQLite FTS5 full-text search projection for document content.
 *
 * Document text updates are queued and debounced with a 300ms trailing-edge window
 * before committing to SQLite, coalescing rapid typing bursts into single transactions.
 *
 * Acts as a read-optimized cache — fully reconstructible from authoritative CRDT snapshots.
 */
public class FTS5SearchProjection(
    private val driver: SqlDriver,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val debounceMs: Long = 300L,
) : AutoCloseable {
    public companion object {
        private val CREATE_FTS_DOCUMENTS: String = """
            CREATE VIRTUAL TABLE IF NOT EXISTS fts_documents USING fts5(
                doc_id UNINDEXED,
                root_id UNINDEXED,
                title,
                content,
                tokenize = 'unicode61'
            )
        """

        public fun createTables(driver: SqlDriver): Unit = lavaSynchronized(driver) {
            driver.execute(identifier = null, sql = CREATE_FTS_DOCUMENTS, parameters = 0)
        }
    }

    // Pending document updates waiting for debounce flush
    private val pendingUpdates = mutableMapOf<String, PendingDocUpdate>()
    private var debounceJob: Job? = null

    /**
     * A pending document update waiting to be flushed to the FTS5 index.
     */
    private data class PendingDocUpdate(
        val docId: String,
        val rootId: String,
        val title: String,
        val content: String,
    )

    init {
        // Enable FTS5 extension for in-memory databases
        createTables(driver)
    }

    /**
     * Queue a document text update for debounced projection into the FTS5 index.
     *
     * Rapid calls for the same [docId] will coalesce — only the latest values
     * are retained until the debounce window fires.
     *
     * @param docId the immutable document identifier
     * @param rootId the root that owns this document
     * @param title the document title for search indexing
     * @param content the full text content for search indexing
     */
    public fun queueUpdate(docId: String, rootId: String, title: String, content: String) {
        lavaSynchronized(pendingUpdates) {
            pendingUpdates[docId] = PendingDocUpdate(docId, rootId, title, content)
        }

        // Cancel any pending debounce and schedule a new one (trailing-edge)
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(debounceMs)
            flushPending()
        }
    }

    /**
     * Queue a document title update for debounced projection into the FTS5 index.
     */
    public fun queueTitleUpdate(docId: String, title: String) {
        val existing = lavaSynchronized(pendingUpdates) { pendingUpdates[docId] }
        if (existing != null) {
            lavaSynchronized(pendingUpdates) {
                pendingUpdates[docId] = existing.copy(title = title)
            }
        } else {
            var existingContent = ""
            var existingRootId = ""
            val sql = "SELECT root_id, content FROM fts_documents WHERE doc_id = '${esc(docId)}'"
            lavaSynchronized(driver) {
                runCatching {
                    createTables(driver)
                    driver.executeQuery(
                        identifier = null,
                        sql = sql,
                        mapper = { cursor ->
                            if (cursor.next().value) {
                                existingRootId = cursor.getString(0) ?: ""
                                existingContent = cursor.getString(1) ?: ""
                            }
                            app.cash.sqldelight.db.QueryResult.Value(Unit)
                        },
                        parameters = 0,
                    )
                }
            }
            queueUpdate(docId, existingRootId, title, existingContent)
        }
    }

    /**
     * Immediately flush all pending updates to the FTS5 index.
     * Used for testing and explicit synchronization.
     */
    public fun flush() {
        debounceJob?.cancel()
        flushPending()
    }

    private fun flushPending() {
        val updates = lavaSynchronized(pendingUpdates) {
            val copy = pendingUpdates.toMap()
            pendingUpdates.clear()
            copy
        }
        if (updates.isEmpty()) return

        lavaSynchronized(driver) {
            for ((_, update) in updates) {
                val delSql = "DELETE FROM fts_documents WHERE doc_id = '${esc(update.docId)}'"
                val insSql = """
                    INSERT INTO fts_documents (doc_id, root_id, title, content)
                    VALUES ('${esc(update.docId)}', '${esc(update.rootId)}', '${esc(update.title)}', '${esc(update.content)}')
                """.trimIndent()
                try {
                    createTables(driver)
                    driver.execute(identifier = null, sql = delSql, parameters = 0)
                    driver.execute(identifier = null, sql = insSql, parameters = 0)
                } catch (_: Exception) {
                }
            }
        }
    }

    /**
     * Immediately insert or update a document in the FTS5 index without debouncing.
     */
    public fun upsertDocument(docId: String, rootId: String, title: String, content: String): Unit = lavaSynchronized(driver) {
        lavaSynchronized(pendingUpdates) {
            pendingUpdates.remove(docId)
        }
        val delSql = "DELETE FROM fts_documents WHERE doc_id = '${esc(docId)}'"
        val insSql = """
            INSERT INTO fts_documents (doc_id, root_id, title, content)
            VALUES ('${esc(docId)}', '${esc(rootId)}', '${esc(title)}', '${esc(content)}')
        """.trimIndent()
        createTables(driver)
        driver.execute(identifier = null, sql = delSql, parameters = 0)
        driver.execute(identifier = null, sql = insSql, parameters = 0)
    }

    /**
     * Remove a document from the FTS5 index.
     */
    public fun removeDocument(docId: String): Unit = lavaSynchronized(driver) {
        lavaSynchronized(pendingUpdates) {
            pendingUpdates.remove(docId)
        }
        val sql = "DELETE FROM fts_documents WHERE doc_id = '${esc(docId)}'"
        createTables(driver)
        driver.execute(identifier = null, sql = sql, parameters = 0)
    }

    /**
     * Search across all indexed documents using FTS5 full-text query syntax.
     *
     * Returns matching documents ranked by relevance, with context snippets.
     *
     * @param query the FTS5 query string (e.g., "hello", "hello AND world", "hello NEAR world")
     * @return list of search results ranked by relevance
     */
    public fun search(query: String): List<SearchResult> = lavaSynchronized(driver) {
        val results = mutableListOf<SearchResult>()
        val sql = """
            SELECT doc_id, root_id, rank,
                   snippet(fts_documents, 2, '[HIGHLIGHT]', '[/HIGHLIGHT]', '...', 10) as title_snippet,
                   snippet(fts_documents, 3, '[HIGHLIGHT]', '[/HIGHLIGHT]', '...', 10) as content_snippet
            FROM fts_documents
            WHERE fts_documents MATCH '${escFts(query)}'
            ORDER BY rank
        """.trimIndent()

        createTables(driver)
        driver.executeQuery(
            identifier = null,
            sql = sql,
            mapper = { cursor ->
                while (cursor.next().value) {
                    val docId = cursor.getString(0) ?: continue
                    val rootId = cursor.getString(1)
                    val rank = cursor.getDouble(2) ?: 0.0
                    val titleSnippet = cursor.getString(3) ?: ""
                    val contentSnippet = cursor.getString(4) ?: ""
                    val snippet = if (contentSnippet.isNotBlank()) contentSnippet else titleSnippet
                    results.add(SearchResult(docId = docId, rootId = rootId, rank = rank, snippet = snippet))
                }
                app.cash.sqldelight.db.QueryResult.Value(Unit)
            },
            parameters = 0,
        )
        return results
    }

    /**
     * Rebuild the FTS5 index from a set of authoritative document states.
     * Clears the existing index and repopulates it.
     */
    public fun rebuildFromDocuments(documents: List<DocumentContent>): Unit = lavaSynchronized(driver) {
        debounceJob?.cancel()
        lavaSynchronized(pendingUpdates) {
            pendingUpdates.clear()
        }
        createTables(driver)
        driver.execute(identifier = null, sql = "DELETE FROM fts_documents", parameters = 0)
        if (documents.isEmpty()) return

        for (doc in documents) {
            val sql = """
                INSERT INTO fts_documents (doc_id, root_id, title, content)
                VALUES ('${esc(doc.docId)}', '${esc(doc.rootId)}', '${esc(doc.title)}', '${esc(doc.content)}')
            """.trimIndent()
            driver.execute(identifier = null, sql = sql, parameters = 0)
        }
    }

    override fun close() {
        debounceJob?.cancel()
        pendingUpdates.clear()
    }

    private fun esc(s: String): String = s.replace("'", "''")

    /**
     * Escape for FTS5 queries — prevents SQL injection in MATCH expressions.
     */
    private fun escFts(s: String): String = s.replace("'", "''")
}

/**
 * Authoritative document content for rebuilding the FTS5 index.
 */
@Serializable
public data class DocumentContent(
    public val docId: String,
    public val rootId: String,
    public val title: String,
    public val content: String,
)

/**
 * A single full-text search result.
 */
@Serializable
public data class SearchResult(
    public val docId: String,
    public val rootId: String?,
    public val rank: Double,
    public val snippet: String,
)
