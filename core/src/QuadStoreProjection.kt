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
 * SQLite Quad Store projection for Linked Data semantic graph indexing.
 *
 * Semantic annotations from MD-LD entity spans are projected into the
 * `ld_quads` table with indexed (subject, predicate, object) triples
 * for sub-millisecond forward connection, backlink, and typed relationship queries.
 *
 * Updates are debounced with a 300ms trailing-edge window to coalesce
 * rapid typing bursts into single SQLite transactions.
 *
 * Acts as a read-optimized cache — fully reconstructible from authoritative CRDT snapshots.
 */
public class QuadStoreProjection(
    private val driver: SqlDriver,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val debounceMs: Long = 300L,
) : AutoCloseable {

    public companion object {
        private val CREATE_LD_QUADS: String = """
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

        private val CREATE_IDX_SPO: String = """
            CREATE INDEX IF NOT EXISTS idx_quads_spo ON ld_quads(subject, predicate, object)
        """

        private val CREATE_IDX_OPS: String = """
            CREATE INDEX IF NOT EXISTS idx_quads_ops ON ld_quads(object, predicate, subject)
        """

        private val CREATE_IDX_PSO: String = """
            CREATE INDEX IF NOT EXISTS idx_quads_pso ON ld_quads(predicate, subject, object)
        """

        /**
         * Create the ld_quads table and all required indices.
         */
        public fun createTables(driver: SqlDriver): Unit = lavaSynchronized(driver) {
            driver.execute(identifier = null, sql = CREATE_LD_QUADS, parameters = 0)
            driver.execute(identifier = null, sql = CREATE_IDX_SPO, parameters = 0)
            driver.execute(identifier = null, sql = CREATE_IDX_OPS, parameters = 0)
            driver.execute(identifier = null, sql = CREATE_IDX_PSO, parameters = 0)
        }
    }

    // Pending quad updates waiting for debounce flush
    // Keyed by docId -> list of quads to upsert
    private val pendingQuads = mutableMapOf<String, List<Quad>>()
    // Pending document deletions (clear all quads for a doc)
    private val pendingDocDeletions = mutableSetOf<String>()
    private var debounceJob: Job? = null

    init {
        createTables(driver)
    }

    /**
     * Queue a batch of RDF quads for a document for debounced projection.
     *
     * Rapid calls for the same [docId] will coalesce — only the latest batch
     * is retained until the debounce window fires. This ensures that when the
     * text carrier of an entity span is deleted, the projection emits zero
     * RDF quads to prevent phantom assertions.
     *
     * @param docId the immutable document identifier
     * @param quads the list of RDF quads extracted from the document's entity spans
     */
    public fun queueQuads(docId: String, quads: List<Quad>) {
        lavaSynchronized(pendingQuads) {
            if (quads.isEmpty()) {
                // Empty quad list means the document has no active entity spans
                // Clear existing quads for this document to prevent phantom assertions
                pendingDocDeletions.add(docId)
                pendingQuads.remove(docId)
            } else {
                pendingQuads[docId] = quads
                pendingDocDeletions.remove(docId)
            }
        }

        // Cancel any pending debounce and schedule a new one (trailing-edge)
        debounceJob?.cancel()
        if (debounceMs <= 0L) {
            flushPending()
        } else {
            debounceJob = scope.launch {
                delay(debounceMs)
                flushPending()
            }
        }
    }

    /**
     * Immediately flush all pending quad updates to the Quad Store.
     * Used for testing and explicit synchronization.
     */
    public fun flush() {
        debounceJob?.cancel()
        flushPending()
    }

    private fun flushPending() {
        val (deletions, updates) = lavaSynchronized(pendingQuads) {
            val d = pendingDocDeletions.toSet()
            val u = pendingQuads.toMap()
            pendingQuads.clear()
            pendingDocDeletions.clear()
            Pair(d, u)
        }

        if (deletions.isEmpty() && updates.isEmpty()) return

        lavaSynchronized(driver) {
            try {
                createTables(driver)
                // Delete quads for documents with no active entity spans
                for (docId in deletions) {
                    val sql = "DELETE FROM ld_quads WHERE doc_id = '${esc(docId)}'"
                    driver.execute(identifier = null, sql = sql, parameters = 0)
                }

                // Upsert quads for documents with active entity spans
                for ((docId, quads) in updates) {
                    // First, delete existing quads for this document to replace with latest
                    val deleteSql = "DELETE FROM ld_quads WHERE doc_id = '${esc(docId)}'"
                    driver.execute(identifier = null, sql = deleteSql, parameters = 0)

                    // Then insert the new quads
                    for (quad in quads) {
                        val sql = """
                            INSERT OR REPLACE INTO ld_quads (doc_id, subject, predicate, object, graph, lamport)
                            VALUES ('${esc(docId)}', '${esc(quad.subject)}', '${esc(quad.predicate)}', '${esc(quad.obj)}', '${esc(quad.graph)}', 0)
                        """.trimIndent()
                        driver.execute(identifier = null, sql = sql, parameters = 0)
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Immediately upsert a batch of RDF quads for a document without debouncing.
     */
    public fun upsertDocumentQuads(docId: String, quads: List<Quad>): Unit = lavaSynchronized(driver) {
        lavaSynchronized(pendingQuads) {
            pendingQuads.remove(docId)
            pendingDocDeletions.remove(docId)
        }
        createTables(driver)
        val deleteSql = "DELETE FROM ld_quads WHERE doc_id = '${esc(docId)}'"
        driver.execute(identifier = null, sql = deleteSql, parameters = 0)
        for (quad in quads) {
            val sql = """
                INSERT OR REPLACE INTO ld_quads (doc_id, subject, predicate, object, graph, lamport)
                VALUES ('${esc(docId)}', '${esc(quad.subject)}', '${esc(quad.predicate)}', '${esc(quad.obj)}', '${esc(quad.graph)}', 0)
            """.trimIndent()
            driver.execute(identifier = null, sql = sql, parameters = 0)
        }
    }

    /**
     * Remove all quads for a specific document.
     */
    public fun removeDocumentQuads(docId: String): Unit = lavaSynchronized(driver) {
        lavaSynchronized(pendingQuads) {
            pendingQuads.remove(docId)
            pendingDocDeletions.add(docId)
        }
        createTables(driver)
        val sql = "DELETE FROM ld_quads WHERE doc_id = '${esc(docId)}'"
        driver.execute(identifier = null, sql = sql, parameters = 0)
    }

    // -- Graph Query Methods --

    /**
     * Query forward connections from a given subject.
     *
     * Returns all quads where the subject matches, showing what this entity
     * points to or asserts about itself.
     *
     * @param subject the subject IRI to query
     * @return list of quads where the subject matches
     */
    public fun forwardConnections(subject: String): List<Quad> {
        return queryQuads(
            sql = """
                SELECT doc_id, subject, predicate, object, graph
                FROM ld_quads
                WHERE subject = '${esc(subject)}'
            """.trimIndent()
        )
    }

    /**
     * Query backlinks to a given object.
     *
     * Returns all quads where the object matches, showing what entities
     * reference or link to this target.
     *
     * @param object the object IRI or literal to query
     * @return list of quads where the object matches
     */
    public fun backlinks(`object`: String): List<Quad> {
        return queryQuads(
            sql = """
                SELECT doc_id, subject, predicate, object, graph
                FROM ld_quads
                WHERE object = '${esc(`object`)}'
            """.trimIndent()
        )
    }

    /**
     * Query typed relationships for a given subject.
     *
     * Returns all rdf:type quads for the subject, showing what types
     * or classes the entity belongs to.
     *
     * @param subject the subject IRI to query
     * @return list of type quads for the subject
     */
    public fun typedRelationships(subject: String): List<Quad> {
        return queryQuads(
            sql = """
                SELECT doc_id, subject, predicate, object, graph
                FROM ld_quads
                WHERE subject = '${esc(subject)}'
                  AND predicate = 'http://www.w3.org/1999/02/22-rdf-syntax-ns#type'
            """.trimIndent()
        )
    }

    /**
     * Query all quads across all documents.
     *
     * @return all stored quads
     */
    public fun allQuads(): List<Quad> {
        return queryQuads(
            sql = """
                SELECT doc_id, subject, predicate, object, graph
                FROM ld_quads
            """.trimIndent()
        )
    }

    /**
     * Query quads for a specific document.
     *
     * @param docId the document identifier
     * @return all quads for the specified document
     */
    public fun quadsForDocument(docId: String): List<Quad> {
        return queryQuads(
            sql = """
                SELECT doc_id, subject, predicate, object, graph
                FROM ld_quads
                WHERE doc_id = '${esc(docId)}'
            """.trimIndent()
        )
    }

    /**
     * Rebuild the Quad Store from a set of authoritative document states.
     * Clears the existing store and repopulates it.
     */
    public fun rebuildFromDocuments(documents: List<DocumentQuads>): Unit = lavaSynchronized(driver) {
        debounceJob?.cancel()
        lavaSynchronized(pendingQuads) {
            pendingQuads.clear()
            pendingDocDeletions.clear()
        }
        createTables(driver)
        driver.execute(identifier = null, sql = "DELETE FROM ld_quads", parameters = 0)
        if (documents.isEmpty()) return

        for (doc in documents) {
            for (quad in doc.quads) {
                val sql = """
                    INSERT OR REPLACE INTO ld_quads (doc_id, subject, predicate, object, graph, lamport)
                    VALUES ('${esc(doc.docId)}', '${esc(quad.subject)}', '${esc(quad.predicate)}', '${esc(quad.obj)}', '${esc(quad.graph)}', 0)
                """.trimIndent()
                driver.execute(identifier = null, sql = sql, parameters = 0)
            }
        }
    }

    private fun queryQuads(sql: String): List<Quad> = lavaSynchronized(driver) {
        val results = mutableListOf<Quad>()
        createTables(driver)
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
                    results.add(Quad(
                        subject = subject,
                        predicate = predicate,
                        obj = obj,
                        graph = graph,
                    ))
                }
                app.cash.sqldelight.db.QueryResult.Value(Unit)
            },
            parameters = 0,
        )
        return results
    }

    override fun close() {
        debounceJob?.cancel()
        pendingQuads.clear()
        pendingDocDeletions.clear()
    }

    private fun esc(s: String): String = s.replace("'", "''")
}

/**
 * Authoritative document quads for rebuilding the Quad Store.
 */
@Serializable
public data class DocumentQuads(
    public val docId: String,
    public val quads: List<Quad>,
)
