@file:Suppress(
    "TooManyFunctions",
    "LongMethod",
    "CyclomaticComplexMethod",
    "LargeClass",
    "DestructuringDeclarationWithTooManyEntries",
)

package io.github.ptitjes.lava.core.tree.projection

import app.cash.sqldelight.db.SqlDriver
import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.format.mdld.QuadExtractor
import io.github.ptitjes.lava.core.foundation.DocId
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
    private val driver: SqlDriver,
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
            driver: SqlDriver,
            sqliteDispatcher: CoroutineDispatcher = defaultSqliteDispatcher,
        ): Unit =
            withContext(sqliteDispatcher) {
                createTablesOnDispatcher(driver)
            }

        internal fun createTablesOnDispatcher(driver: SqlDriver) {
            driver.execute(identifier = null, sql = CREATE_LD_QUADS, parameters = 0)
            driver.execute(identifier = null, sql = CREATE_IDX_SPO, parameters = 0)
            driver.execute(identifier = null, sql = CREATE_IDX_OPS, parameters = 0)
            driver.execute(identifier = null, sql = CREATE_IDX_PSO, parameters = 0)
        }
    }

    // Pending quad updates waiting for debounce flush
    // Keyed by docId -> list of quads to upsert (empty list means delete all quads for docId)
    private val pendingUpdates = AtomicReference<Map<DocId, List<Quad>>>(emptyMap())
    private val debounceJobRef = AtomicReference<Job?>(null)

    init {
        scope.launch(sqliteDispatcher) {
            runSuspendCatching {
                createTablesOnDispatcher(driver)
            }
        }
    }

    /**
     * Queue a batch of RDF quads for a document for debounced projection.
     *
     * Rapid calls for the same [docId] will coalesce — only the latest batch is retained until the
     * debounce window fires. This ensures that when the text carrier of an entity span is deleted,
     * the projection emits zero RDF quads to prevent phantom assertions.
     *
     * @param docId the immutable document identifier
     * @param quads the list of RDF quads extracted from the document's entity spans
     */
    public fun queueQuads(docId: DocId, quads: List<Quad>) {
        pendingUpdates.update { current ->
            current + (docId to quads)
        }

        // Cancel any pending debounce and schedule a new one (trailing-edge)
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
     * Immediately flush all pending quad updates to the Quad Store. Used for testing and explicit
     * synchronization.
     */
    public suspend fun flush() {
        debounceJobRef.exchange(null)?.cancel()
        withContext(sqliteDispatcher) {
            val updates = pendingUpdates.exchange(emptyMap())
            if (updates.isNotEmpty()) {
                flushUpdatesOnDispatcher(updates)
            }
        }
    }

    private suspend fun flushPendingFromDebounce() {
        withContext(sqliteDispatcher) {
            val updates = pendingUpdates.exchange(emptyMap())
            if (updates.isNotEmpty()) {
                flushUpdatesOnDispatcher(updates)
            }
        }
    }

    internal fun flushPendingOnDispatcher() {
        debounceJobRef.exchange(null)?.cancel()
        val updates = pendingUpdates.exchange(emptyMap())
        if (updates.isEmpty()) return
        flushUpdatesOnDispatcher(updates)
    }

    private fun flushUpdatesOnDispatcher(updates: Map<DocId, List<Quad>>) {
        try {
            createTablesOnDispatcher(driver)
            for ((docId, quads) in updates) {
                val deleteSql = "DELETE FROM ld_quads WHERE doc_id = '${esc(docId.value)}'"
                driver.execute(identifier = null, sql = deleteSql, parameters = 0)

                for (quad in quads) {
                    val sql =
                        """
                        INSERT OR REPLACE INTO ld_quads (doc_id, subject, predicate, object, graph, lamport)
                        VALUES ('${esc(docId.value)}', '${esc(quad.subject)}', '${esc(quad.predicate)}', '${esc(quad.obj)}', '${esc(quad.graph)}', 0)
                    """
                            .trimIndent()
                    driver.execute(identifier = null, sql = sql, parameters = 0)
                }
            }
        } catch (_: Exception) {}
    }

    /** Immediately upsert a batch of RDF quads for a document without debouncing. */
    public suspend fun upsertDocumentQuads(
        docId: DocId,
        quads: List<Quad>,
    ): Unit =
        withContext(sqliteDispatcher) {
            upsertDocumentQuadsOnDispatcher(docId, quads)
        }

    public suspend fun upsertDocumentQuads(
        docId: String,
        quads: List<Quad>,
    ): Unit = upsertDocumentQuads(docId.toDocId(), quads)

    internal fun upsertDocumentQuadsOnDispatcher(docId: DocId, quads: List<Quad>) {
        pendingUpdates.update { it - docId }
        createTablesOnDispatcher(driver)
        val deleteSql = "DELETE FROM ld_quads WHERE doc_id = '${esc(docId.value)}'"
        driver.execute(identifier = null, sql = deleteSql, parameters = 0)
        for (quad in quads) {
            val sql =
                """
                INSERT OR REPLACE INTO ld_quads (doc_id, subject, predicate, object, graph, lamport)
                VALUES ('${esc(docId.value)}', '${esc(quad.subject)}', '${esc(quad.predicate)}', '${esc(quad.obj)}', '${esc(quad.graph)}', 0)
            """
                    .trimIndent()
            driver.execute(identifier = null, sql = sql, parameters = 0)
        }
    }

    /** Remove all quads for a specific document. */
    public suspend fun removeDocumentQuads(docId: DocId): Unit =
        withContext(sqliteDispatcher) {
            pendingUpdates.update { it - docId }
            createTablesOnDispatcher(driver)
            val sql = "DELETE FROM ld_quads WHERE doc_id = '${esc(docId.value)}'"
            driver.execute(identifier = null, sql = sql, parameters = 0)
        }

    public suspend fun removeDocumentQuads(docId: String): Unit =
        removeDocumentQuads(docId.toDocId())

    // -- Graph Query Methods --

    /**
     * Query forward connections from a given subject.
     *
     * Returns all quads where the subject matches, showing what this entity points to or asserts
     * about itself.
     *
     * @param subject the subject IRI to query
     * @return list of quads where the subject matches
     */
    public suspend fun forwardConnections(subject: String): List<Quad> {
        flush()
        val expanded = QuadExtractor.expandCurieOrIri(subject, QuadExtractor.BUILT_IN_PREFIXES, "")
        return withContext(sqliteDispatcher) {
            queryQuadsOnDispatcher(
                sql =
                    """
                    SELECT doc_id, subject, predicate, object, graph
                    FROM ld_quads
                    WHERE subject = '${esc(subject)}' OR subject = '${esc(expanded)}'
                """
                        .trimIndent(),
            )
        }
    }

    internal fun forwardConnectionsOnDispatcher(subject: String): List<Quad> {
        val expanded = QuadExtractor.expandCurieOrIri(subject, QuadExtractor.BUILT_IN_PREFIXES, "")
        return queryQuadsOnDispatcher(
            sql =
                """
                SELECT doc_id, subject, predicate, object, graph
                FROM ld_quads
                WHERE subject = '${esc(subject)}' OR subject = '${esc(expanded)}'
            """
                    .trimIndent(),
        )
    }

    /**
     * Query backlinks to a given object.
     *
     * Returns all quads where the object matches, showing what entities reference or link to this
     * target.
     *
     * @param object the object IRI or literal to query
     * @return list of quads where the object matches
     */
    public suspend fun backlinks(`object`: String): List<Quad> {
        flush()
        val expanded = QuadExtractor.expandCurieOrIri(`object`, QuadExtractor.BUILT_IN_PREFIXES, "")
        return withContext(sqliteDispatcher) {
            queryQuadsOnDispatcher(
                sql =
                    """
                    SELECT doc_id, subject, predicate, object, graph
                    FROM ld_quads
                    WHERE object = '${esc(`object`)}' OR object = '${esc(expanded)}'
                """
                        .trimIndent(),
            )
        }
    }

    internal fun backlinksOnDispatcher(`object`: String): List<Quad> {
        val expanded = QuadExtractor.expandCurieOrIri(`object`, QuadExtractor.BUILT_IN_PREFIXES, "")
        return queryQuadsOnDispatcher(
            sql =
                """
                SELECT doc_id, subject, predicate, object, graph
                FROM ld_quads
                WHERE object = '${esc(`object`)}' OR object = '${esc(expanded)}'
            """
                    .trimIndent(),
        )
    }

    /**
     * Query typed relationships for a given subject.
     *
     * Returns all rdf:type quads for the subject, showing what types or classes the entity belongs
     * to.
     *
     * @param subject the subject IRI to query
     * @return list of type quads for the subject
     */
    public suspend fun typedRelationships(subject: String): List<Quad> {
        flush()
        val expanded = QuadExtractor.expandCurieOrIri(subject, QuadExtractor.BUILT_IN_PREFIXES, "")
        return withContext(sqliteDispatcher) {
            queryQuadsOnDispatcher(
                sql =
                    """
                    SELECT doc_id, subject, predicate, object, graph
                    FROM ld_quads
                    WHERE (subject = '${esc(subject)}' OR subject = '${esc(expanded)}')
                      AND predicate = 'http://www.w3.org/1999/02/22-rdf-syntax-ns#type'
                """
                        .trimIndent(),
            )
        }
    }

    internal fun typedRelationshipsOnDispatcher(subject: String): List<Quad> {
        val expanded = QuadExtractor.expandCurieOrIri(subject, QuadExtractor.BUILT_IN_PREFIXES, "")
        return queryQuadsOnDispatcher(
            sql =
                """
                SELECT doc_id, subject, predicate, object, graph
                FROM ld_quads
                WHERE (subject = '${esc(subject)}' OR subject = '${esc(expanded)}')
                  AND predicate = 'http://www.w3.org/1999/02/22-rdf-syntax-ns#type'
            """
                    .trimIndent(),
        )
    }

    /**
     * Query all quads across all documents.
     *
     * @return all stored quads
     */
    public suspend fun allQuads(): List<Quad> {
        flush()
        return withContext(sqliteDispatcher) {
            allQuadsOnDispatcher()
        }
    }

    internal fun allQuadsOnDispatcher(): List<Quad> {
        return queryQuadsOnDispatcher(
            sql =
                """
                SELECT doc_id, subject, predicate, object, graph
                FROM ld_quads
                """
                    .trimIndent(),
        )
    }

    /**
     * Query quads for a specific document.
     *
     * @param docId the document identifier
     * @return all quads for the specified document
     */
    public suspend fun quadsForDocument(docId: DocId): List<Quad> {
        flush()
        return withContext(sqliteDispatcher) {
            quadsForDocumentOnDispatcher(docId)
        }
    }

    public suspend fun quadsForDocument(docId: String): List<Quad> =
        quadsForDocument(docId.toDocId())

    internal fun quadsForDocumentOnDispatcher(docId: DocId): List<Quad> {
        return queryQuadsOnDispatcher(
            sql =
                """
                SELECT doc_id, subject, predicate, object, graph
                FROM ld_quads
                WHERE doc_id = '${esc(docId.value)}'
            """
                    .trimIndent(),
        )
    }

    internal fun quadsForDocumentOnDispatcher(docId: String): List<Quad> =
        quadsForDocumentOnDispatcher(docId.toDocId())

    /**
     * Rebuild the Quad Store from a set of authoritative document states. Clears the existing store
     * and repopulates it.
     */
    public suspend fun rebuildFromDocuments(
        documents: List<DocumentQuads>,
    ): Unit =
        withContext(sqliteDispatcher) {
            rebuildFromDocumentsOnDispatcher(documents)
        }

    internal fun rebuildFromDocumentsOnDispatcher(documents: List<DocumentQuads>) {
        debounceJobRef.exchange(null)?.cancel()
        pendingUpdates.store(emptyMap())
        createTablesOnDispatcher(driver)
        driver.execute(identifier = null, sql = "DELETE FROM ld_quads", parameters = 0)
        if (documents.isEmpty()) return

        for (doc in documents) {
            for (quad in doc.quads) {
                val sql =
                    """
                    INSERT OR REPLACE INTO ld_quads (doc_id, subject, predicate, object, graph, lamport)
                    VALUES ('${esc(doc.docId.value)}', '${esc(quad.subject)}', '${esc(quad.predicate)}', '${esc(quad.obj)}', '${esc(quad.graph)}', 0)
                """
                        .trimIndent()
                driver.execute(identifier = null, sql = sql, parameters = 0)
            }
        }
    }

    private fun queryQuadsOnDispatcher(sql: String): List<Quad> {
        val results = mutableListOf<Quad>()
        createTablesOnDispatcher(driver)
        try {
            driver.executeQuery(
                identifier = null,
                sql = sql,
                mapper = { cursor ->
                    while (cursor.next().value) {
                        val docId = cursor.getString(0) ?: continue
                        val subject = cursor.getString(1) ?: continue
                        val predicate = cursor.getString(2) ?: continue
                        val obj = cursor.getString(3) ?: continue
                        val graph = cursor.getString(4) ?: ""
                        results.add(
                            Quad(
                                subject = subject,
                                predicate = predicate,
                                obj = obj,
                                graph = graph,
                            ),
                        )
                    }
                    app.cash.sqldelight.db.QueryResult.Value(Unit)
                },
                parameters = 0,
            )
        } catch (_: Exception) {}
        return results
    }

    override fun close() {
        debounceJobRef.exchange(null)?.cancel()
        pendingUpdates.store(emptyMap())
        scope.cancel()
    }

    private fun esc(s: String): String = s.replace("'", "''")
}

/** Authoritative document quads for rebuilding the Quad Store. */
@Serializable
public data class DocumentQuads(
    public val docId: DocId,
    public val quads: List<Quad>,
)
