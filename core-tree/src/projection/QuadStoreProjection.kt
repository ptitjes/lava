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
import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.format.mdld.QuadExtractor
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.core.foundation.toDocId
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
 * SQLite Quad Store projection for Linked Data semantic graph indexing.
 *
 * Semantic annotations from MD-LD entity spans are projected into the `ld_quads` table with indexed
 * (subject, predicate, object) triples for sub-millisecond forward connection, backlink, and typed
 * relationship queries.
 *
 * Updates are debounced with a 300ms trailing-edge window to coalesce rapid typing bursts into
 * single SQLite transactions.
 *
 * Acts as a read-optimized cache — fully reconstructible from authoritative CRDT snapshots.
 */
@OptIn(ExperimentalAtomicApi::class)
public class QuadStoreProjection(
    public val database: LavaDatabase,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val debounceMs: Long = 300L,
    private val sqliteDispatcher: CoroutineDispatcher = defaultSqliteDispatcher,
) : AutoCloseable {

    public companion object {
        private const val CREATE_LD_QUADS: String =
            """
            CREATE TABLE IF NOT EXISTS ld_quads (
                doc_id TEXT NOT NULL,
                subject TEXT NOT NULL,
                predicate TEXT NOT NULL,
                object TEXT NOT NULL,
                graph TEXT NOT NULL DEFAULT '',
                lamport INTEGER NOT NULL,
                PRIMARY KEY (doc_id, subject, predicate, object, graph)
            )
        """

        private const val CREATE_IDX_SPO: String =
            """
            CREATE INDEX IF NOT EXISTS idx_quads_spo ON ld_quads(subject, predicate, object)
        """

        private const val CREATE_IDX_OPS: String =
            """
            CREATE INDEX IF NOT EXISTS idx_quads_ops ON ld_quads(object, predicate, subject)
        """

        private const val CREATE_IDX_PSO: String =
            """
            CREATE INDEX IF NOT EXISTS idx_quads_pso ON ld_quads(predicate, subject, object)
        """

        /** Create the ld_quads table and all required indices. */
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
            connection.execSQL(CREATE_LD_QUADS)
            connection.execSQL(CREATE_IDX_SPO)
            connection.execSQL(CREATE_IDX_OPS)
            connection.execSQL(CREATE_IDX_PSO)
        }
    }

    // Pending quad updates waiting for debounce flush
    // Keyed by docId -> list of quads to upsert (empty list means delete all quads for docId)
    private val pendingUpdates = AtomicReference<Map<DocId, List<Quad>>>(emptyMap())
    private val debounceJobRef = AtomicReference<Job?>(null)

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
     * Queue extracted semantic quads for debounced projection into the `ld_quads` table.
     *
     * Rapid calls for the same [docId] coalesce — only the latest quads list is retained until the
     * debounce window fires.
     *
     * @param docId the immutable document identifier
     * @param quads the complete set of quads currently active in the document (empty to clear)
     */
    public fun queueQuads(docId: DocId, quads: List<Quad>) {
        pendingUpdates.update { current ->
            current + (docId to quads)
        }

        debounceJobRef.exchange(null)?.cancel()
        val newJob = scope.launch {
            delay(debounceMs.coerceAtLeast(1L))
            flushPendingFromDebounce()
        }
        debounceJobRef.exchange(newJob)?.cancel()
    }

    public fun queueQuads(docId: String, quads: List<Quad>) {
        queueQuads(docId.toDocId(), quads)
    }

    /**
     * Immediately flush all pending quad updates to SQLite. Used for testing and explicit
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
        updates: Map<DocId, List<Quad>>,
    ) {
        createTablesOnConnection(connection)
        val delSql = "DELETE FROM ld_quads WHERE doc_id = ?"
        val insSql =
            """
            INSERT OR REPLACE INTO ld_quads (doc_id, subject, predicate, object, graph, lamport)
            VALUES (?, ?, ?, ?, ?, ?)
            """
                .trimIndent()

        for ((docId, quads) in updates) {
            try {
                connection.prepare(delSql).use { stmt ->
                    stmt.bindText(1, docId.value)
                    stmt.step()
                }
                for (quad in quads) {
                    connection.prepare(insSql).use { stmt ->
                        stmt.bindText(1, docId.value)
                        stmt.bindText(2, quad.subject)
                        stmt.bindText(3, quad.predicate)
                        stmt.bindText(4, quad.obj)
                        stmt.bindText(5, quad.graph)
                        stmt.bindLong(6, 0L)
                        stmt.step()
                    }
                }
            } catch (_: Exception) {}
        }
    }

    /** Immediately replace all quads for a document without debouncing. */
    public suspend fun upsertQuads(docId: DocId, quads: List<Quad>): Unit =
        withContext(sqliteDispatcher) {
            database.withConnection { connection ->
                upsertQuadsOnConnection(connection, docId, quads)
            }
        }

    public suspend fun upsertQuads(docId: String, quads: List<Quad>): Unit =
        upsertQuads(docId.toDocId(), quads)

    internal suspend fun upsertQuadsOnConnection(
        connection: SQLiteConnection,
        docId: DocId,
        quads: List<Quad>,
    ) {
        pendingUpdates.update { it - docId }
        createTablesOnConnection(connection)
        connection.prepare("DELETE FROM ld_quads WHERE doc_id = ?").use { stmt ->
            stmt.bindText(1, docId.value)
            stmt.step()
        }
        val insSql =
            """
            INSERT OR REPLACE INTO ld_quads (doc_id, subject, predicate, object, graph, lamport)
            VALUES (?, ?, ?, ?, ?, ?)
            """
                .trimIndent()
        for (quad in quads) {
            connection.prepare(insSql).use { stmt ->
                stmt.bindText(1, docId.value)
                stmt.bindText(2, quad.subject)
                stmt.bindText(3, quad.predicate)
                stmt.bindText(4, quad.obj)
                stmt.bindText(5, quad.graph)
                stmt.bindLong(6, 0L)
                stmt.step()
            }
        }
    }

    /** Remove all quads for a document. */
    public suspend fun removeDocumentQuads(docId: DocId): Unit =
        withContext(sqliteDispatcher) {
            pendingUpdates.update { it - docId }
            database.withConnection { connection ->
                createTablesOnConnection(connection)
                connection.prepare("DELETE FROM ld_quads WHERE doc_id = ?").use { stmt ->
                    stmt.bindText(1, docId.value)
                    stmt.step()
                }
            }
        }

    public suspend fun removeDocumentQuads(docId: String): Unit =
        removeDocumentQuads(docId.toDocId())

    /** Query forward connections: all quads where [subject] is the subject IRI. */
    public suspend fun forwardConnections(subject: String): List<Quad> =
        withContext(sqliteDispatcher) {
            database.withConnection { connection ->
                forwardConnectionsOnConnection(connection, subject)
            }
        }

    internal suspend fun forwardConnectionsOnConnection(
        connection: SQLiteConnection,
        subject: String,
    ): List<Quad> {
        val sql = "SELECT doc_id, subject, predicate, object, graph FROM ld_quads WHERE subject = ?"
        return queryQuadsWithParams(connection, sql, listOf(subject))
    }

    /** Query backlinks: all quads where [object] is the object IRI. */
    public suspend fun backlinks(`object`: String): List<Quad> =
        withContext(sqliteDispatcher) {
            database.withConnection { connection ->
                backlinksOnConnection(connection, `object`)
            }
        }

    internal suspend fun backlinksOnConnection(
        connection: SQLiteConnection,
        `object`: String,
    ): List<Quad> {
        val sql = "SELECT doc_id, subject, predicate, object, graph FROM ld_quads WHERE object = ?"
        return queryQuadsWithParams(connection, sql, listOf(`object`))
    }

    /** Query typed relationships: all `rdf:type` quads for the given [subject]. */
    public suspend fun typedRelationships(subject: String): List<Quad> =
        withContext(sqliteDispatcher) {
            database.withConnection { connection ->
                typedRelationshipsOnConnection(connection, subject)
            }
        }

    internal suspend fun typedRelationshipsOnConnection(
        connection: SQLiteConnection,
        subject: String,
    ): List<Quad> {
        val sql =
            "SELECT doc_id, subject, predicate, object, graph FROM ld_quads WHERE subject = ? AND predicate = ?"
        return queryQuadsWithParams(connection, sql, listOf(subject, QuadExtractor.RDF_TYPE))
    }

    /**
     * Query all quads matching optional filters (SPO pattern matching).
     *
     * Any null parameter acts as a wildcard matching any value.
     */
    public suspend fun queryQuads(
        subject: String? = null,
        predicate: String? = null,
        `object`: String? = null,
        graph: String? = null,
        docId: DocId? = null,
    ): List<Quad> =
        withContext(sqliteDispatcher) {
            database.withConnection { connection ->
                queryQuadsOnConnection(
                    connection = connection,
                    subject = subject,
                    predicate = predicate,
                    `object` = `object`,
                    graph = graph,
                    docId = docId,
                )
            }
        }

    internal suspend fun queryQuadsOnConnection(
        connection: SQLiteConnection,
        subject: String? = null,
        predicate: String? = null,
        `object`: String? = null,
        graph: String? = null,
        docId: DocId? = null,
    ): List<Quad> {
        val conditions = mutableListOf<String>()
        val params = mutableListOf<String>()

        if (subject != null) {
            conditions.add("subject = ?")
            params.add(subject)
        }
        if (predicate != null) {
            conditions.add("predicate = ?")
            params.add(predicate)
        }
        if (`object` != null) {
            conditions.add("object = ?")
            params.add(`object`)
        }
        if (graph != null) {
            conditions.add("graph = ?")
            params.add(graph)
        }
        if (docId != null) {
            conditions.add("doc_id = ?")
            params.add(docId.value)
        }

        val whereClause =
            if (conditions.isEmpty()) "" else "WHERE " + conditions.joinToString(" AND ")
        val sql = "SELECT doc_id, subject, predicate, object, graph FROM ld_quads $whereClause"

        return queryQuadsWithParams(connection, sql, params)
    }

    /** Retrieve all quads stored in the index. */
    public suspend fun allQuads(): List<Quad> = queryQuads()

    /** Query quads for a specific document. */
    public suspend fun quadsForDocument(docId: DocId): List<Quad> = queryQuads(docId = docId)

    public suspend fun quadsForDocument(docId: String): List<Quad> =
        quadsForDocument(docId.toDocId())

    /**
     * Rebuild the entire Quad Store from a list of authoritative document states. Clears all
     * existing quads and repopulates from the provided list.
     */
    public suspend fun rebuildFromDocuments(
        documents: List<DocumentQuads>,
    ): Unit =
        withContext(sqliteDispatcher) {
            database.withConnection { connection ->
                rebuildFromDocumentsOnConnection(connection, documents)
            }
        }

    internal suspend fun rebuildFromDocumentsOnConnection(
        connection: SQLiteConnection,
        documents: List<DocumentQuads>,
    ) {
        debounceJobRef.exchange(null)?.cancel()
        pendingUpdates.store(emptyMap())
        createTablesOnConnection(connection)
        connection.execSQL("DELETE FROM ld_quads")
        if (documents.isEmpty()) return

        val insSql =
            """
            INSERT OR REPLACE INTO ld_quads (doc_id, subject, predicate, object, graph, lamport)
            VALUES (?, ?, ?, ?, ?, ?)
            """
                .trimIndent()
        for (doc in documents) {
            for (quad in doc.quads) {
                connection.prepare(insSql).use { stmt ->
                    stmt.bindText(1, doc.docId.value)
                    stmt.bindText(2, quad.subject)
                    stmt.bindText(3, quad.predicate)
                    stmt.bindText(4, quad.obj)
                    stmt.bindText(5, quad.graph)
                    stmt.bindLong(6, 0L)
                    stmt.step()
                }
            }
        }
    }

    private suspend fun queryQuadsWithParams(
        connection: SQLiteConnection,
        sql: String,
        params: List<String>,
    ): List<Quad> {
        val results = mutableListOf<Quad>()
        createTablesOnConnection(connection)
        try {
            connection.prepare(sql).use { stmt ->
                for (i in params.indices) {
                    stmt.bindText(i + 1, params[i])
                }
                while (stmt.step()) {
                    val subject = stmt.getText(1)
                    val predicate = stmt.getText(2)
                    val obj = stmt.getText(3)
                    val graph = stmt.getText(4)
                    results.add(
                        Quad(
                            subject = subject,
                            predicate = predicate,
                            obj = obj,
                            graph = graph,
                        ),
                    )
                }
            }
        } catch (_: Exception) {}
        return results
    }

    override fun close() {
        debounceJobRef.exchange(null)?.cancel()
        pendingUpdates.store(emptyMap())
        scope.cancel()
    }
}

/** Authoritative document quads for rebuilding the Quad Store. */
@Serializable
public data class DocumentQuads(
    public val docId: DocId,
    public val quads: List<Quad>,
)
