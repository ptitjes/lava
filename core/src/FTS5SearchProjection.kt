package io.github.ptitjes.lava.core

import app.cash.sqldelight.db.SqlDriver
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

        public fun createTables(driver: SqlDriver) {
            driver.execute(identifier = 0, sql = CREATE_FTS_DOCUMENTS, parameters = 0)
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
        driver.execute(identifier = 0, sql = CREATE_FTS_DOCUMENTS, parameters = 0)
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
        pendingUpdates[docId] = PendingDocUpdate(docId, rootId, title, content)

        // Cancel any pending debounce and schedule a new one (trailing-edge)
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(debounceMs)
            flushPending()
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
        val updates = pendingUpdates.toMap()
        if (updates.isEmpty()) return

        // Batch all updates in a single transaction
        driver.execute(identifier = 0, sql = "BEGIN TRANSACTION", parameters = 0)
        try {
            for ((docId, update) in updates) {
                val sql = """
                    INSERT OR REPLACE INTO fts_documents (doc_id, root_id, title, content)
                    VALUES ('${esc(update.docId)}', '${esc(update.rootId)}', '${esc(update.title)}', '${esc(update.content)}')
                """.trimIndent()
                driver.execute(identifier = 0, sql = sql, parameters = 0)
            }
            driver.execute(identifier = 0, sql = "COMMIT", parameters = 0)
        } catch (e: Exception) {
            try {
                driver.execute(identifier = 0, sql = "ROLLBACK", parameters = 0)
            } catch (_: Exception) {
                // Best effort rollback
            }
            throw e
        }

        pendingUpdates.clear()
    }

    /**
     * Remove a document from the FTS5 index.
     */
    public fun removeDocument(docId: String) {
        pendingUpdates.remove(docId)
        val sql = "DELETE FROM fts_documents WHERE doc_id = '${esc(docId)}'"
        driver.execute(identifier = 0, sql = sql, parameters = 0)
    }

    /**
     * Search across all indexed documents using FTS5 full-text query syntax.
     *
     * Returns matching documents ranked by relevance, with context snippets.
     *
     * @param query the FTS5 query string (e.g., "hello", "hello AND world", "hello NEAR world")
     * @return list of search results ranked by relevance
     */
    public fun search(query: String): List<SearchResult> {
        val results = mutableListOf<SearchResult>()
        val sql = """
            SELECT doc_id, root_id, rank,
                   snippet(fts_documents, 2, '[HIGHLIGHT]', '[/HIGHLIGHT]', '...', 10) as title_snippet,
                   snippet(fts_documents, 3, '[HIGHLIGHT]', '[/HIGHLIGHT]', '...', 10) as content_snippet
            FROM fts_documents
            WHERE fts_documents MATCH '${escFts(query)}'
            ORDER BY rank
        """.trimIndent()

        driver.executeQuery(
            identifier = 0,
            sql = sql,
            mapper = { cursor ->
                while (cursor.next() == app.cash.sqldelight.db.QueryResult.Value(true)) {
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
    public fun rebuildFromDocuments(documents: List<DocumentContent>) {
        driver.execute(identifier = 0, sql = "DELETE FROM fts_documents", parameters = 0)
        if (documents.isEmpty()) return

        driver.execute(identifier = 0, sql = "BEGIN TRANSACTION", parameters = 0)
        try {
            for (doc in documents) {
                val sql = """
                    INSERT INTO fts_documents (doc_id, root_id, title, content)
                    VALUES ('${esc(doc.docId)}', '${esc(doc.rootId)}', '${esc(doc.title)}', '${esc(doc.content)}')
                """.trimIndent()
                driver.execute(identifier = 0, sql = sql, parameters = 0)
            }
            driver.execute(identifier = 0, sql = "COMMIT", parameters = 0)
        } catch (e: Exception) {
            try {
                driver.execute(identifier = 0, sql = "ROLLBACK", parameters = 0)
            } catch (_: Exception) {
                // Best effort rollback
            }
            throw e
        }
    }

    override fun close() {
        debounceJob?.cancel()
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
