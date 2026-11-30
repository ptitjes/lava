@file:Suppress(
    "TooManyFunctions",
    "LongMethod",
    "CyclomaticComplexMethod",
    "LargeClass",
    "DestructuringDeclarationWithTooManyEntries",
)

package io.github.ptitjes.lava.core.tree.projection

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.core.foundation.toDocId
import io.github.ptitjes.lava.core.foundation.toRootId
import io.github.ptitjes.lava.core.foundation.util.defaultSqliteDispatcher
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/**
 * SQLite FTS5 full-text search projection for document content.
 *
 * Document text updates are queued and debounced with a 300ms trailing-edge window before
 * committing to SQLite, coalescing rapid typing bursts into single transactions.
 *
 * Acts as a read-optimized cache — fully reconstructible from authoritative CRDT snapshots.
 */
@OptIn(ExperimentalAtomicApi::class)
public class FTS5SearchProjection(
    public val database: LavaDatabase,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val debounceMs: Long = 300L,
    private val sqliteDispatcher: CoroutineDispatcher = defaultSqliteDispatcher,
) : AutoCloseable {
    public companion object {
        private const val CREATE_FTS_DOCUMENTS: String =
            """
            CREATE VIRTUAL TABLE IF NOT EXISTS fts_documents USING fts5(
                doc_id UNINDEXED,
                root_id UNINDEXED,
                title,
                content,
                tokenize = 'unicode61'
            )
        """

        public suspend fun createTables(
            database: LavaDatabase,
            sqliteDispatcher: CoroutineDispatcher = defaultSqliteDispatcher,
        ): Unit =
            withContext(sqliteDispatcher) {
                database.withConnection { connection ->
                    createTablesOnConnection(connection)
                }
            }

        internal suspend fun createTablesOnConnection(connection: SQLiteConnection) {
            connection.execSQL(CREATE_FTS_DOCUMENTS)
        }

        private val TOKEN_PATTERN: Regex = Regex("\"([^\"]*)\"?|(\\S+)")

        /**
         * Sanitizes a user query into valid FTS5 MATCH syntax.
         *
         * Unquoted terms containing punctuation characters like '.', ':', '-', '/', '(', ')', etc.
         * cause syntax errors in SQLite FTS5 if not enclosed in double quotes. This function quotes
         * individual terms safely, preserves user-specified quoted phrases, supports prefix queries
         * ('*'), and validates boolean operators (AND, OR, NOT).
         */
        internal fun sanitizeFtsQuery(query: String): String {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return ""

            val matches = TOKEN_PATTERN.findAll(trimmed).toList()
            if (matches.isEmpty()) return ""

            val rawTokens = mutableListOf<String>()
            for (m in matches) {
                val phrase = m.groups[1]?.value
                val bareTerm = m.groups[2]?.value

                if (phrase != null) {
                    val cleanPhrase = phrase.trim()
                    if (cleanPhrase.isNotEmpty()) {
                        val escaped = cleanPhrase.replace("\"", "\"\"")
                        rawTokens.add("\"$escaped\"")
                    }
                } else if (bareTerm != null) {
                    val upper = bareTerm.uppercase()
                    if ((upper == "AND" || upper == "OR" || upper == "NOT") && bareTerm == upper) {
                        rawTokens.add(upper)
                    } else {
                        val isPrefix = bareTerm.endsWith('*') && bareTerm.length > 1
                        val termWithoutPrefix = if (isPrefix) bareTerm.dropLast(1) else bareTerm
                        val cleanTerm = termWithoutPrefix.replace("\"", "\"\"")
                        if (cleanTerm.isNotEmpty()) {
                            if (isPrefix) {
                                rawTokens.add("\"$cleanTerm\"*")
                            } else {
                                rawTokens.add("\"$cleanTerm\"")
                            }
                        }
                    }
                }
            }

            if (rawTokens.isEmpty()) return ""

            val validTokens = mutableListOf<String>()
            for (i in rawTokens.indices) {
                val tok = rawTokens[i]
                if (tok == "AND" || tok == "OR" || tok == "NOT") {
                    if (validTokens.isEmpty() || i == rawTokens.size - 1) {
                        validTokens.add("\"$tok\"")
                    } else {
                        validTokens.add(tok)
                    }
                } else {
                    validTokens.add(tok)
                }
            }

            val resultTokens = mutableListOf<String>()
            for (tok in validTokens) {
                if ((tok == "AND" || tok == "OR" || tok == "NOT") && resultTokens.isNotEmpty()) {
                    val last = resultTokens.last()
                    if (last == "AND" || last == "OR" || last == "NOT") {
                        resultTokens.add("\"$tok\"")
                        continue
                    }
                }
                resultTokens.add(tok)
            }

            while (
                resultTokens.isNotEmpty() &&
                    (resultTokens.last() == "AND" ||
                        resultTokens.last() == "OR" ||
                        resultTokens.last() == "NOT")
            ) {
                val op = resultTokens.removeAt(resultTokens.size - 1)
                resultTokens.add("\"$op\"")
            }

            return resultTokens.joinToString(" ")
        }
    }

    // Pending document updates waiting for debounce flush
    private val pendingUpdates = AtomicReference<Map<DocId, PendingDocUpdate>>(emptyMap())
    private val debounceJobRef = AtomicReference<Job?>(null)

    /** A pending document update waiting to be flushed to the FTS5 index. */
    private data class PendingDocUpdate(
        val docId: DocId,
        val rootId: RootId,
        val title: String,
        val content: String,
    )

    init {
        scope.launch(sqliteDispatcher) {
            runSuspendCatching {
                database.withConnection { connection ->
                    createTablesOnConnection(connection)
                }
            }
        }
    }

    /**
     * Queue a document text update for debounced projection into the FTS5 index.
     *
     * Rapid calls for the same [docId] will coalesce — only the latest values are retained until
     * the debounce window fires.
     */
    public fun queueUpdate(docId: DocId, rootId: RootId, title: String, content: String) {
        pendingUpdates.update { current ->
            current + (docId to PendingDocUpdate(docId, rootId, title, content))
        }

        debounceJobRef.exchange(null)?.cancel()
        val newJob = scope.launch {
            delay(debounceMs.coerceAtLeast(1L))
            flushPendingFromDebounce()
        }
        debounceJobRef.exchange(newJob)?.cancel()
    }

    public fun queueUpdate(docId: String, rootId: String, title: String, content: String) {
        queueUpdate(docId.toDocId(), rootId.toRootId(), title, content)
    }

    /** Queue a document title update for debounced projection into the FTS5 index. */
    public suspend fun queueTitleUpdate(docId: DocId, title: String) {
        val existing = pendingUpdates.load()[docId]
        if (existing != null) {
            pendingUpdates.update { current ->
                val cur = current[docId]
                if (cur != null) {
                    current + (docId to cur.copy(title = title))
                } else {
                    current
                }
            }
        } else {
            var existingContent = ""
            var existingRootId = ""
            withContext(sqliteDispatcher) {
                runSuspendCatching {
                    database.withConnection { connection ->
                        createTablesOnConnection(connection)
                        val sql = "SELECT root_id, content FROM fts_documents WHERE doc_id = ?"
                        connection.prepare(sql).use { stmt ->
                            stmt.bindText(1, docId.value)
                            if (stmt.step()) {
                                existingRootId = stmt.getText(0)
                                existingContent = stmt.getText(1)
                            }
                        }
                    }
                }
            }
            queueUpdate(docId, existingRootId.toRootId(), title, existingContent)
        }
    }

    public suspend fun queueTitleUpdate(docId: String, title: String) {
        queueTitleUpdate(docId.toDocId(), title)
    }

    /**
     * Immediately flush all pending updates to the FTS5 index. Used for testing and explicit
     * synchronization.
     */
    public suspend fun flush() {
        debounceJobRef.exchange(null)?.cancel()
        withContext(sqliteDispatcher) {
            val updates = pendingUpdates.exchange(emptyMap())
            if (updates.isNotEmpty()) {
                database.withConnection { connection ->
                    flushUpdatesOnConnection(connection, updates)
                }
            }
        }
    }

    private suspend fun flushPendingFromDebounce() {
        withContext(sqliteDispatcher) {
            val updates = pendingUpdates.exchange(emptyMap())
            if (updates.isNotEmpty()) {
                database.withConnection { connection ->
                    flushUpdatesOnConnection(connection, updates)
                }
            }
        }
    }

    internal suspend fun flushPendingOnConnection(connection: SQLiteConnection) {
        debounceJobRef.exchange(null)?.cancel()
        val updates = pendingUpdates.exchange(emptyMap())
        if (updates.isEmpty()) return
        flushUpdatesOnConnection(connection, updates)
    }

    private suspend fun flushUpdatesOnConnection(
        connection: SQLiteConnection,
        updates: Map<DocId, PendingDocUpdate>,
    ) {
        createTablesOnConnection(connection)
        val delSql = "DELETE FROM fts_documents WHERE doc_id = ?"
        val insSql =
            """
            INSERT INTO fts_documents (doc_id, root_id, title, content)
            VALUES (?, ?, ?, ?)
            """
                .trimIndent()

        for ((_, update) in updates) {
            try {
                connection.prepare(delSql).use { stmt ->
                    stmt.bindText(1, update.docId.value)
                    stmt.step()
                }
                connection.prepare(insSql).use { stmt ->
                    stmt.bindText(1, update.docId.value)
                    stmt.bindText(2, update.rootId.value)
                    stmt.bindText(3, update.title)
                    stmt.bindText(4, update.content)
                    stmt.step()
                }
            } catch (_: Exception) {}
        }
    }

    /** Immediately insert or update a document in the FTS5 index without debouncing. */
    public suspend fun upsertDocument(
        docId: DocId,
        rootId: RootId,
        title: String,
        content: String,
    ): Unit =
        withContext(sqliteDispatcher) {
            database.withConnection { connection ->
                upsertDocumentOnConnection(connection, docId, rootId, title, content)
            }
        }

    public suspend fun upsertDocument(
        docId: String,
        rootId: String,
        title: String,
        content: String,
    ): Unit = upsertDocument(docId.toDocId(), rootId.toRootId(), title, content)

    internal suspend fun upsertDocumentOnConnection(
        connection: SQLiteConnection,
        docId: DocId,
        rootId: RootId,
        title: String,
        content: String,
    ) {
        pendingUpdates.update { it - docId }
        createTablesOnConnection(connection)
        val delSql = "DELETE FROM fts_documents WHERE doc_id = ?"
        val insSql =
            """
            INSERT INTO fts_documents (doc_id, root_id, title, content)
            VALUES (?, ?, ?, ?)
            """
                .trimIndent()
        connection.prepare(delSql).use { stmt ->
            stmt.bindText(1, docId.value)
            stmt.step()
        }
        connection.prepare(insSql).use { stmt ->
            stmt.bindText(1, docId.value)
            stmt.bindText(2, rootId.value)
            stmt.bindText(3, title)
            stmt.bindText(4, content)
            stmt.step()
        }
    }

    /** Remove a document from the FTS5 index. */
    public suspend fun removeDocument(docId: DocId): Unit =
        withContext(sqliteDispatcher) {
            pendingUpdates.update { it - docId }
            database.withConnection { connection ->
                createTablesOnConnection(connection)
                connection.prepare("DELETE FROM fts_documents WHERE doc_id = ?").use { stmt ->
                    stmt.bindText(1, docId.value)
                    stmt.step()
                }
            }
        }

    public suspend fun removeDocument(docId: String): Unit = removeDocument(docId.toDocId())

    /**
     * Search across all indexed documents using FTS5 full-text query syntax.
     *
     * Returns matching documents ranked by relevance, with context snippets.
     *
     * @param query the FTS5 query string (e.g., "hello", "hello AND world", "hello NEAR world")
     * @return list of search results ranked by relevance
     */
    public suspend fun search(query: String): List<SearchResult> =
        withContext(sqliteDispatcher) {
            database.withConnection { connection ->
                searchOnConnection(connection, query)
            }
        }

    internal suspend fun searchOnConnection(
        connection: SQLiteConnection,
        query: String,
    ): List<SearchResult> {
        val sanitizedQuery = sanitizeFtsQuery(query)
        if (sanitizedQuery.isBlank()) return emptyList()

        val results = mutableListOf<SearchResult>()
        val sql =
            """
            SELECT doc_id, root_id, title,
                   snippet(fts_documents, -1, '[HIGHLIGHT]', '[/HIGHLIGHT]', '...', 10) as snippet
            FROM fts_documents
            WHERE fts_documents MATCH ?
            ORDER BY rank
            """
                .trimIndent()

        createTablesOnConnection(connection)
        try {
            connection.prepare(sql).use { stmt ->
                stmt.bindText(1, sanitizedQuery)
                while (stmt.step()) {
                    val docIdStr = stmt.getText(0)
                    val rootIdStr = if (stmt.isNull(1)) null else stmt.getText(1)
                    val title = if (stmt.isNull(2)) docIdStr else stmt.getText(2)
                    val snippet = if (stmt.isNull(3)) "" else stmt.getText(3)
                    results.add(
                        SearchResult(
                            docId = docIdStr.toDocId(),
                            rootId = rootIdStr?.toRootId(),
                            title = title,
                            rank = -1.0,
                            snippet = snippet,
                        ),
                    )
                }
            }
        } catch (_: Throwable) {
            return emptyList()
        }
        return results
    }

    /**
     * Rebuild the FTS5 index from a set of authoritative document states. Clears the existing index
     * and repopulates it.
     */
    public suspend fun rebuildFromDocuments(
        documents: List<DocumentContent>,
    ): Unit =
        withContext(sqliteDispatcher) {
            database.withConnection { connection ->
                rebuildFromDocumentsOnConnection(connection, documents)
            }
        }

    internal suspend fun rebuildFromDocumentsOnConnection(
        connection: SQLiteConnection,
        documents: List<DocumentContent>,
    ) {
        debounceJobRef.exchange(null)?.cancel()
        pendingUpdates.store(emptyMap())
        createTablesOnConnection(connection)
        connection.execSQL("DELETE FROM fts_documents")
        if (documents.isEmpty()) return

        val sql =
            """
            INSERT INTO fts_documents (doc_id, root_id, title, content)
            VALUES (?, ?, ?, ?)
            """
                .trimIndent()
        for (doc in documents) {
            connection.prepare(sql).use { stmt ->
                stmt.bindText(1, doc.docId.value)
                stmt.bindText(2, doc.rootId.value)
                stmt.bindText(3, doc.title)
                stmt.bindText(4, doc.content)
                stmt.step()
            }
        }
    }

    override fun close() {
        debounceJobRef.exchange(null)?.cancel()
        pendingUpdates.store(emptyMap())
        scope.cancel()
    }
}

/** Authoritative document content for rebuilding the FTS5 index. */
@Serializable
public data class DocumentContent(
    public val docId: DocId,
    public val rootId: RootId,
    public val title: String,
    public val content: String,
)

/** A single full-text search result. */
@Serializable
public data class SearchResult(
    public val docId: DocId,
    public val rootId: RootId?,
    public val title: String = docId.value,
    public val rank: Double,
    public val snippet: String,
)
