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
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.core.foundation.toDocId
import io.github.ptitjes.lava.core.foundation.toDocTypeId
import io.github.ptitjes.lava.core.foundation.util.defaultSqliteDispatcher
import io.github.ptitjes.lava.core.tree.LavaNodeKind
import io.github.ptitjes.lava.core.tree.LavaNodeMetadata
import io.github.ptitjes.lava.core.tree.ReplicatedTree
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/**
 * SQLite-derived projection of a Root's tree hierarchy.
 *
 * Acts as a read-optimized cache — fully reconstructible from authoritative CRDT snapshots.
 * Structural mutations (moves, renames, creates) are projected with 0ms debounce.
 */
internal class TreeProjection(
    public val database: LavaDatabase,
    private val rootId: RootId,
    private val userId: String,
    private val sqliteDispatcher: CoroutineDispatcher = defaultSqliteDispatcher,
) {
    public companion object {
        private const val CREATE_TREE_NODES: String =
            """
            CREATE TABLE IF NOT EXISTS tree_nodes (
                node_id TEXT NOT NULL,
                root_id TEXT NOT NULL,
                parent_node_id TEXT,
                name TEXT NOT NULL,
                type TEXT NOT NULL,
                target_doc_id TEXT,
                doc_type_id TEXT,
                sort_order REAL NOT NULL DEFAULT 0.0,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY (root_id, node_id)
            )
        """

        private const val CREATE_DOCUMENTS: String =
            """
            CREATE TABLE IF NOT EXISTS documents (
                doc_id TEXT NOT NULL PRIMARY KEY,
                root_id TEXT NOT NULL,
                doc_type_id TEXT NOT NULL,
                title TEXT NOT NULL,
                primary_subject TEXT,
                primary_type TEXT,
                primary_label TEXT,
                primary_comment TEXT,
                version_lamport INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
        """

        private const val CREATE_PROJECTION_WATERMARKS: String =
            """
            CREATE TABLE IF NOT EXISTS projection_watermarks (
                entity_id TEXT NOT NULL PRIMARY KEY,
                watermark_lamport INTEGER NOT NULL,
                watermark_hash TEXT NOT NULL,
                projected_at INTEGER NOT NULL
            )
        """

        private const val CREATE_TREE_EXPANSION_STATES: String =
            """
            CREATE TABLE IF NOT EXISTS tree_expansion_states (
                root_id TEXT NOT NULL,
                node_id TEXT NOT NULL,
                is_expanded INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY (root_id, node_id)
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
            connection.execSQL(CREATE_TREE_NODES)
            connection.execSQL(CREATE_DOCUMENTS)
            connection.execSQL(CREATE_PROJECTION_WATERMARKS)
            connection.execSQL(CREATE_TREE_EXPANSION_STATES)
            FTS5SearchProjection.createTablesOnConnection(connection)
            QuadStoreProjection.createTablesOnConnection(connection)
        }
    }

    /**
     * Check whether a node has already been projected at the given Lamport timestamp. Returns true
     * if the watermark indicates the node was already projected at this timestamp or higher,
     * meaning the upsert can be skipped (idempotency guard).
     */
    public suspend fun isAlreadyProjected(
        nodeId: String,
        lamportTimestamp: Long,
    ): Boolean =
        withContext(sqliteDispatcher) {
            database.withConnection { connection ->
                isAlreadyProjectedOnConnection(connection, nodeId, lamportTimestamp)
            }
        }

    internal suspend fun isAlreadyProjectedOnConnection(
        connection: SQLiteConnection,
        nodeId: String,
        lamportTimestamp: Long,
    ): Boolean {
        createTablesOnConnection(connection)
        val sql = "SELECT watermark_lamport FROM projection_watermarks WHERE entity_id = ?"
        val storedLamport =
            connection.prepare(sql).use { stmt ->
                stmt.bindText(1, nodeId)
                if (stmt.step()) stmt.getLong(0) else null
            }
        val stored = storedLamport ?: return false
        return stored >= lamportTimestamp && lamportTimestamp > 0L
    }

    /**
     * Record a projection watermark for the given entity. This tracks the highest Lamport timestamp
     * and a state hash to prevent duplicate or out-of-order projection writes during multi-peer
     * sync.
     */
    public suspend fun upsertWatermark(
        entityId: String,
        lamportTimestamp: Long,
        stateHash: String,
    ): Unit =
        withContext(sqliteDispatcher) {
            database.withConnection { connection ->
                upsertWatermarkOnConnection(connection, entityId, lamportTimestamp, stateHash)
            }
        }

    internal suspend fun upsertWatermarkOnConnection(
        connection: SQLiteConnection,
        entityId: String,
        lamportTimestamp: Long,
        stateHash: String,
    ) {
        createTablesOnConnection(connection)
        val sql =
            """
            INSERT INTO projection_watermarks (entity_id, watermark_lamport, watermark_hash, projected_at)
            VALUES (?, ?, ?, ?)
            ON CONFLICT(entity_id) DO UPDATE SET
                watermark_lamport = MAX(excluded.watermark_lamport, projection_watermarks.watermark_lamport),
                watermark_hash = excluded.watermark_hash,
                projected_at = excluded.projected_at
            """
                .trimIndent()
        connection.prepare(sql).use { stmt ->
            stmt.bindText(1, entityId)
            stmt.bindLong(2, lamportTimestamp)
            stmt.bindText(3, stateHash)
            stmt.bindLong(4, Clock.System.now().toEpochMilliseconds())
            stmt.step()
        }
    }

    public suspend fun upsertNode(
        nodeId: String,
        parentNodeId: String?,
        name: String,
        type: String,
        targetDocId: DocId?,
        docTypeId: DocTypeId?,
        sortOrder: Double,
        updatedAt: Long,
    ): Unit =
        withContext(sqliteDispatcher) {
            database.withConnection { connection ->
                upsertNodeOnConnection(
                    connection = connection,
                    nodeId = nodeId,
                    parentNodeId = parentNodeId,
                    name = name,
                    type = type,
                    targetDocId = targetDocId,
                    docTypeId = docTypeId,
                    sortOrder = sortOrder,
                    updatedAt = updatedAt,
                )
            }
        }

    internal suspend fun upsertNodeOnConnection(
        connection: SQLiteConnection,
        nodeId: String,
        parentNodeId: String?,
        name: String,
        type: String,
        targetDocId: DocId?,
        docTypeId: DocTypeId?,
        sortOrder: Double,
        updatedAt: Long,
    ) {
        createTablesOnConnection(connection)
        val sql =
            """
            INSERT INTO tree_nodes (node_id, root_id, parent_node_id, name, type, target_doc_id, doc_type_id, sort_order, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(root_id, node_id) DO UPDATE SET
                parent_node_id = excluded.parent_node_id,
                name = excluded.name,
                type = excluded.type,
                target_doc_id = excluded.target_doc_id,
                doc_type_id = excluded.doc_type_id,
                sort_order = excluded.sort_order,
                updated_at = excluded.updated_at
            """
                .trimIndent()
        connection.prepare(sql).use { stmt ->
            stmt.bindText(1, nodeId)
            stmt.bindText(2, rootId.value)
            if (parentNodeId != null) stmt.bindText(3, parentNodeId) else stmt.bindNull(3)
            stmt.bindText(4, name)
            stmt.bindText(5, type)
            if (targetDocId != null) stmt.bindText(6, targetDocId.value) else stmt.bindNull(6)
            if (docTypeId != null) stmt.bindText(7, docTypeId.value) else stmt.bindNull(7)
            stmt.bindDouble(8, sortOrder)
            stmt.bindLong(9, updatedAt)
            stmt.step()
        }
    }

    public suspend fun deleteNode(nodeId: String): Unit =
        withContext(sqliteDispatcher) {
            database.withConnection { connection ->
                deleteNodeOnConnection(connection, nodeId)
            }
        }

    internal suspend fun deleteNodeOnConnection(connection: SQLiteConnection, nodeId: String) {
        createTablesOnConnection(connection)
        connection.prepare("DELETE FROM tree_nodes WHERE node_id = ?").use { stmt ->
            stmt.bindText(1, nodeId)
            stmt.step()
        }
    }

    public suspend fun upsertDocument(
        docId: DocId,
        docTypeId: DocTypeId,
        title: String,
        primarySubject: String? = null,
        primaryType: String? = null,
        primaryLabel: String? = null,
        primaryComment: String? = null,
        versionLamport: Long = 0L,
        updatedAt: Long,
    ): Unit =
        withContext(sqliteDispatcher) {
            database.withConnection { connection ->
                upsertDocumentOnConnection(
                    connection = connection,
                    docId = docId,
                    docTypeId = docTypeId,
                    title = title,
                    primarySubject = primarySubject,
                    primaryType = primaryType,
                    primaryLabel = primaryLabel,
                    primaryComment = primaryComment,
                    versionLamport = versionLamport,
                    updatedAt = updatedAt,
                )
            }
        }

    internal suspend fun upsertDocumentOnConnection(
        connection: SQLiteConnection,
        docId: DocId,
        docTypeId: DocTypeId,
        title: String,
        primarySubject: String? = null,
        primaryType: String? = null,
        primaryLabel: String? = null,
        primaryComment: String? = null,
        versionLamport: Long = 0L,
        updatedAt: Long,
    ) {
        createTablesOnConnection(connection)
        val sql =
            """
            INSERT INTO documents (doc_id, root_id, doc_type_id, title, primary_subject, primary_type, primary_label, primary_comment, version_lamport, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(doc_id) DO UPDATE SET
                title = excluded.title,
                primary_subject = excluded.primary_subject,
                primary_type = excluded.primary_type,
                primary_label = excluded.primary_label,
                primary_comment = excluded.primary_comment,
                version_lamport = excluded.version_lamport,
                updated_at = excluded.updated_at
            """
                .trimIndent()
        connection.prepare(sql).use { stmt ->
            stmt.bindText(1, docId.value)
            stmt.bindText(2, rootId.value)
            stmt.bindText(3, docTypeId.value)
            stmt.bindText(4, title)
            if (primarySubject != null) stmt.bindText(5, primarySubject) else stmt.bindNull(5)
            if (primaryType != null) stmt.bindText(6, primaryType) else stmt.bindNull(6)
            if (primaryLabel != null) stmt.bindText(7, primaryLabel) else stmt.bindNull(7)
            if (primaryComment != null) stmt.bindText(8, primaryComment) else stmt.bindNull(8)
            stmt.bindLong(9, versionLamport)
            stmt.bindLong(10, updatedAt)
            stmt.step()
        }
    }

    public suspend fun deleteDocument(docId: DocId): Unit =
        withContext(sqliteDispatcher) {
            database.withConnection { connection ->
                deleteDocumentOnConnection(connection, docId)
            }
        }

    internal suspend fun deleteDocumentOnConnection(connection: SQLiteConnection, docId: DocId) {
        createTablesOnConnection(connection)
        connection.prepare("DELETE FROM documents WHERE doc_id = ?").use { stmt ->
            stmt.bindText(1, docId.value)
            stmt.step()
        }
    }

    public suspend fun resolveCanonicalUrl(docId: DocId): CanonicalUrlResolution? =
        withContext(sqliteDispatcher) {
            database.withConnection { connection ->
                resolveCanonicalUrlOnConnection(connection, docId)
            }
        }

    internal suspend fun resolveCanonicalUrlOnConnection(
        connection: SQLiteConnection,
        docId: DocId,
    ): CanonicalUrlResolution? {
        createTablesOnConnection(connection)
        val sql =
            "SELECT node_id, parent_node_id, name, type, doc_type_id FROM tree_nodes WHERE target_doc_id = ? LIMIT 1"
        return connection.prepare(sql).use { stmt ->
            stmt.bindText(1, docId.value)
            if (stmt.step()) {
                val nodeId = stmt.getText(0)
                val parentNodeId = if (stmt.isNull(1)) null else stmt.getText(1)
                val name = stmt.getText(2)
                val type = stmt.getText(3)
                val docTypeId = stmt.getText(4).toDocTypeId()
                val pathAlias = buildPathAliasFromDb(connection, nodeId)
                CanonicalUrlResolution(
                    docId = docId,
                    nodeId = nodeId,
                    parentNodeId = parentNodeId,
                    name = name,
                    type = type,
                    docTypeId = docTypeId,
                    pathAlias = pathAlias,
                )
            } else {
                null
            }
        }
    }

    public suspend fun resolvePathAlias(pathSegments: List<String>): PathAliasResolution? =
        withContext(sqliteDispatcher) {
            database.withConnection { connection ->
                resolvePathAliasOnConnection(connection, pathSegments)
            }
        }

    internal suspend fun resolvePathAliasOnConnection(
        connection: SQLiteConnection,
        pathSegments: List<String>,
    ): PathAliasResolution? {
        if (pathSegments.isEmpty()) return null
        createTablesOnConnection(connection)

        var currentParent: String? = null
        for (i in pathSegments.indices) {
            val segment = pathSegments[i]
            val isLast = (i == pathSegments.lastIndex)

            val sql =
                if (currentParent == null) {
                    "SELECT node_id, parent_node_id, name, type, target_doc_id, doc_type_id FROM tree_nodes WHERE root_id = ? AND parent_node_id IS NULL AND name = ?"
                } else {
                    "SELECT node_id, parent_node_id, name, type, target_doc_id, doc_type_id FROM tree_nodes WHERE root_id = ? AND parent_node_id = ? AND name = ?"
                }

            val result =
                connection.prepare(sql).use { stmt ->
                    stmt.bindText(1, rootId.value)
                    if (currentParent == null) {
                        stmt.bindText(2, segment)
                    } else {
                        stmt.bindText(2, currentParent)
                        stmt.bindText(3, segment)
                    }
                    if (stmt.step()) {
                        val nodeId = stmt.getText(0)
                        val parentNodeId = if (stmt.isNull(1)) null else stmt.getText(1)
                        val name = stmt.getText(2)
                        val type = stmt.getText(3)
                        val targetDocId = if (stmt.isNull(4)) null else stmt.getText(4).toDocId()
                        val docTypeId = if (stmt.isNull(5)) null else stmt.getText(5).toDocTypeId()
                        PathAliasResolution(
                            nodeId = nodeId,
                            parentNodeId = parentNodeId,
                            name = name,
                            type = type,
                            targetDocId = targetDocId,
                            docTypeId = docTypeId,
                        )
                    } else {
                        null
                    }
                } ?: return null

            if (isLast) {
                return result
            } else {
                currentParent = result.nodeId
            }
        }
        return null
    }

    public suspend fun resolvePathAlias(url: String): PathAliasResolution? =
        resolvePathAlias(url.removePrefix("lava:").split("/").filter { it.isNotBlank() })

    private suspend fun buildPathAliasFromDb(connection: SQLiteConnection, nodeId: String): String {
        val segments = mutableListOf<String>()
        var cur: String? = nodeId
        while (cur != null) {
            val sql = "SELECT name, parent_node_id FROM tree_nodes WHERE node_id = ?"
            val (name, parent) =
                connection.prepare(sql).use { stmt ->
                    stmt.bindText(1, cur)
                    if (stmt.step()) {
                        stmt.getText(0) to if (stmt.isNull(1)) null else stmt.getText(1)
                    } else {
                        null to null
                    }
                }
            if (name != null) {
                segments.add(0, name)
            }
            cur = parent
        }
        return "lava:$userId/${rootId.value}/${segments.joinToString("/")}"
    }

    public suspend fun setExpansionState(nodeId: String, isExpanded: Boolean): Unit =
        withContext(sqliteDispatcher) {
            database.withConnection { connection ->
                setExpansionStateOnConnection(connection, nodeId, isExpanded)
            }
        }

    internal suspend fun setExpansionStateOnConnection(
        connection: SQLiteConnection,
        nodeId: String,
        isExpanded: Boolean,
    ) {
        createTablesOnConnection(connection)
        val sql =
            """
            INSERT INTO tree_expansion_states (root_id, node_id, is_expanded, updated_at)
            VALUES (?, ?, ?, ?)
            ON CONFLICT(root_id, node_id) DO UPDATE SET
                is_expanded = excluded.is_expanded,
                updated_at = excluded.updated_at
            """
                .trimIndent()
        connection.prepare(sql).use { stmt ->
            stmt.bindText(1, rootId.value)
            stmt.bindText(2, nodeId)
            stmt.bindLong(3, if (isExpanded) 1L else 0L)
            stmt.bindLong(4, Clock.System.now().toEpochMilliseconds())
            stmt.step()
        }
    }

    public suspend fun isExpanded(nodeId: String): Boolean =
        withContext(sqliteDispatcher) {
            database.withConnection { connection ->
                isExpandedOnConnection(connection, nodeId)
            }
        }

    internal suspend fun isExpandedOnConnection(
        connection: SQLiteConnection,
        nodeId: String,
    ): Boolean {
        createTablesOnConnection(connection)
        val sql = "SELECT is_expanded FROM tree_expansion_states WHERE root_id = ? AND node_id = ?"
        return connection.prepare(sql).use { stmt ->
            stmt.bindText(1, rootId.value)
            stmt.bindText(2, nodeId)
            if (stmt.step()) stmt.getLong(0) == 1L else false
        }
    }

    public suspend fun deleteExpansionState(nodeId: String): Unit =
        withContext(sqliteDispatcher) {
            database.withConnection { connection ->
                deleteExpansionStateOnConnection(connection, nodeId)
            }
        }

    internal suspend fun deleteExpansionStateOnConnection(
        connection: SQLiteConnection,
        nodeId: String,
    ) {
        createTablesOnConnection(connection)
        connection
            .prepare("DELETE FROM tree_expansion_states WHERE root_id = ? AND node_id = ?")
            .use { stmt ->
                stmt.bindText(1, rootId.value)
                stmt.bindText(2, nodeId)
                stmt.step()
            }
    }

    public suspend fun allTreeNodes(): List<ProjectedTreeNode> =
        withContext(sqliteDispatcher) {
            database.withConnection { connection ->
                allTreeNodesOnConnection(connection)
            }
        }

    internal suspend fun allTreeNodesOnConnection(
        connection: SQLiteConnection,
    ): List<ProjectedTreeNode> {
        createTablesOnConnection(connection)
        val results = mutableListOf<ProjectedTreeNode>()
        val sql =
            """
            SELECT node_id, root_id, parent_node_id, name, type, target_doc_id, doc_type_id, sort_order, updated_at
            FROM tree_nodes
            WHERE root_id = ?
            ORDER BY sort_order ASC
            """
                .trimIndent()
        connection.prepare(sql).use { stmt ->
            stmt.bindText(1, rootId.value)
            while (stmt.step()) {
                val targetDocId = if (stmt.isNull(5)) null else stmt.getText(5).toDocId()
                val docTypeId = if (stmt.isNull(6)) null else stmt.getText(6).toDocTypeId()
                results.add(
                    ProjectedTreeNode(
                        nodeId = stmt.getText(0),
                        rootId = stmt.getText(1).let(::RootId),
                        parentNodeId = if (stmt.isNull(2)) null else stmt.getText(2),
                        name = stmt.getText(3),
                        type = stmt.getText(4),
                        targetDocId = targetDocId,
                        docTypeId = docTypeId,
                        sortOrder = stmt.getDouble(7),
                        updatedAt = stmt.getLong(8),
                    ),
                )
            }
        }
        return results
    }

    /**
     * Rebuild the entire projection from the authoritative CRDT tree state. Clears and repopulates
     * all tree_nodes for this root.
     */
    public suspend fun rebuildFromTree(
        tree: ReplicatedTree<LavaNodeKind, LavaNodeMetadata>,
    ): Unit =
        withContext(sqliteDispatcher) {
            database.withConnection { connection ->
                rebuildFromTreeOnConnection(connection, tree)
            }
        }

    internal suspend fun rebuildFromTreeOnConnection(
        connection: SQLiteConnection,
        tree: ReplicatedTree<LavaNodeKind, LavaNodeMetadata>,
    ) {
        createTablesOnConnection(connection)
        connection.prepare("DELETE FROM tree_nodes WHERE root_id = ?").use { stmt ->
            stmt.bindText(1, rootId.value)
            stmt.step()
        }

        val allNodeIds = mutableSetOf<String>()
        for (nodeId in tree.allNodes()) {
            if (nodeId != ReplicatedTree.ROOT_ID) {
                allNodeIds.add(nodeId)
            }
        }

        for (nodeId in allNodeIds) {
            val kind = tree.getKind(nodeId) ?: continue
            val meta = tree.getMetadata(nodeId) ?: continue
            val parent = tree.parentOf(nodeId)
            val parentForDb = if (parent == ReplicatedTree.ROOT_ID) null else parent

            val (type, targetDocId, docTypeId) =
                when (kind) {
                    is LavaNodeKind.Folder -> Triple("Folder", null, null)
                    is LavaNodeKind.DocRef -> Triple("DocRef", kind.docId, kind.docTypeId)
                    is LavaNodeKind.DocAlias -> Triple("DocAlias", kind.docId, kind.docTypeId)
                }

            upsertNodeOnConnection(
                connection = connection,
                nodeId = nodeId,
                parentNodeId = parentForDb,
                name = meta.name,
                type = type,
                targetDocId = targetDocId,
                docTypeId = docTypeId,
                sortOrder = meta.sortOrder,
                updatedAt = meta.updatedAt,
            )

            if (kind is LavaNodeKind.DocRef) {
                upsertDocumentOnConnection(
                    connection = connection,
                    docId = kind.docId,
                    docTypeId = kind.docTypeId,
                    title = meta.name,
                    versionLamport = tree.lamportClock,
                    updatedAt = meta.updatedAt,
                )
                upsertWatermarkOnConnection(
                    connection = connection,
                    entityId = kind.docId.value,
                    lamportTimestamp = tree.lamportClock,
                    stateHash = "doc:${kind.docId.value}:${meta.name}".hashCode().toString(),
                )
            }

            val stateContent = "$parent:${meta.name}:${meta.sortOrder}:$kind"
            val stateHash = stateContent.hashCode().toString()
            upsertWatermarkOnConnection(
                connection = connection,
                entityId = nodeId,
                lamportTimestamp = tree.lamportClock,
                stateHash = stateHash,
            )
        }
    }
}

/** Resolve a Canonical URL (`lava:doc:<docId>`) by scanning the in-memory tree. */
internal fun resolveCanonicalUrlFromTree(
    docId: DocId,
    tree: ReplicatedTree<LavaNodeKind, LavaNodeMetadata>,
    rootId: RootId,
    userId: String,
): CanonicalUrlResolution? {
    val allNodeIds = mutableSetOf<String>()
    fun collectChildren(parent: String) {
        for (childId in tree.childrenOf(parent)) {
            allNodeIds.add(childId)
            collectChildren(childId)
        }
    }
    collectChildren(ReplicatedTree.ROOT_ID)

    for (nodeId in allNodeIds) {
        val kind = tree.getKind(nodeId) ?: continue
        val meta = tree.getMetadata(nodeId) ?: continue
        if (kind is LavaNodeKind.DocRef && kind.docId == docId) {
            val parent = tree.parentOf(nodeId)
            val parentForDb = if (parent == ReplicatedTree.ROOT_ID) null else parent
            return CanonicalUrlResolution(
                docId = docId,
                nodeId = nodeId,
                parentNodeId = parentForDb,
                name = meta.name,
                type = "DocRef",
                docTypeId = kind.docTypeId,
                pathAlias = buildPathAlias(nodeId, tree, rootId, userId),
            )
        }
    }
    return null
}

/** Resolve a Path Alias by walking the in-memory tree. */
internal fun resolvePathAliasFromTree(
    pathSegments: List<String>,
    tree: ReplicatedTree<LavaNodeKind, LavaNodeMetadata>,
): PathAliasResolution? {
    if (pathSegments.isEmpty()) return null

    var currentParent: String = ReplicatedTree.ROOT_ID

    for (i in pathSegments.indices) {
        val segment = pathSegments[i]
        val isLast = (i == pathSegments.lastIndex)

        val children = tree.childrenOf(currentParent)
        var matchedChildId: String? = null

        for (childId in children) {
            val meta = tree.getMetadata(childId)
            if (meta?.name == segment) {
                matchedChildId = childId
                break
            }
        }

        if (matchedChildId == null) {
            return null
        }

        if (isLast) {
            val kind = tree.getKind(matchedChildId) ?: return null
            val meta = tree.getMetadata(matchedChildId) ?: return null
            val parentForDb = if (currentParent == ReplicatedTree.ROOT_ID) null else currentParent

            val (type, targetDocId, docTypeId) =
                when (kind) {
                    is LavaNodeKind.Folder -> Triple("Folder", null, null)
                    is LavaNodeKind.DocRef -> Triple("DocRef", kind.docId, kind.docTypeId)
                    is LavaNodeKind.DocAlias -> Triple("DocAlias", kind.docId, kind.docTypeId)
                }

            return PathAliasResolution(
                nodeId = matchedChildId,
                parentNodeId = parentForDb,
                name = meta.name,
                type = type,
                targetDocId = targetDocId,
                docTypeId = docTypeId,
            )
        } else {
            currentParent = matchedChildId
        }
    }

    return null
}

private fun buildPathAlias(
    nodeId: String,
    tree: ReplicatedTree<LavaNodeKind, LavaNodeMetadata>,
    rootId: RootId,
    userId: String,
): String {
    val segments = mutableListOf<String>()
    var cur: String? = nodeId
    while (cur != null && cur != ReplicatedTree.ROOT_ID) {
        val meta = tree.getMetadata(cur)
        if (meta != null) {
            segments.add(0, meta.name)
        }
        cur = tree.parentOf(cur)
    }
    return "lava:$userId/${rootId.value}/${segments.joinToString("/")}"
}

/** A projected tree node row from the `tree_nodes` SQLite table. */
@Serializable
public data class ProjectedTreeNode(
    public val nodeId: String,
    public val rootId: RootId,
    public val parentNodeId: String?,
    public val name: String,
    public val type: String,
    public val targetDocId: DocId?,
    public val docTypeId: DocTypeId?,
    public val sortOrder: Double,
    public val updatedAt: Long,
)

/** The result of resolving a Canonical URL (`lava:doc:<docId>`). */
@Serializable
public data class CanonicalUrlResolution(
    public val docId: DocId,
    public val nodeId: String,
    public val parentNodeId: String?,
    public val name: String,
    public val type: String,
    public val docTypeId: DocTypeId,
    public val pathAlias: String,
)

/** The result of resolving a Path Alias (`lava:user/root/path/to/doc`). */
@Serializable
public data class PathAliasResolution(
    public val nodeId: String,
    public val parentNodeId: String?,
    public val name: String,
    public val type: String,
    public val targetDocId: DocId?,
    public val docTypeId: DocTypeId?,
)
