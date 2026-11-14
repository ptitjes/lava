package io.github.ptitjes.lava.core.projection

import app.cash.sqldelight.db.SqlDriver
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.toDocId
import io.github.ptitjes.lava.core.repository.toDocTypeId
import io.github.ptitjes.lava.core.tree.LavaNodeKind
import io.github.ptitjes.lava.core.tree.LavaNodeMetadata
import io.github.ptitjes.lava.core.tree.ReplicatedTree
import io.github.ptitjes.lava.core.util.defaultSqliteDispatcher
import kotlin.jvm.JvmName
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
public class TreeProjection(
    private val driver: SqlDriver,
    private val rootId: RootId,
    private val userId: String,
    private val sqliteDispatcher: CoroutineDispatcher = defaultSqliteDispatcher,
) {
    public companion object {
        private const val CREATE_TREE_NODES: String =
            """
            CREATE TABLE IF NOT EXISTS tree_nodes (
                node_id TEXT NOT NULL PRIMARY KEY,
                root_id TEXT NOT NULL,
                parent_node_id TEXT,
                name TEXT NOT NULL,
                type TEXT NOT NULL,
                target_doc_id TEXT,
                doc_type_id TEXT,
                sort_order REAL NOT NULL DEFAULT 0.0,
                updated_at INTEGER NOT NULL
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
            driver: SqlDriver,
            sqliteDispatcher: CoroutineDispatcher = defaultSqliteDispatcher,
        ): Unit =
            withContext(sqliteDispatcher) {
                createTablesOnDispatcher(driver)
            }

        internal fun createTablesOnDispatcher(driver: SqlDriver) {
            driver.execute(identifier = null, sql = CREATE_TREE_NODES, parameters = 0)
            driver.execute(identifier = null, sql = CREATE_DOCUMENTS, parameters = 0)
            driver.execute(identifier = null, sql = CREATE_PROJECTION_WATERMARKS, parameters = 0)
            driver.execute(identifier = null, sql = CREATE_TREE_EXPANSION_STATES, parameters = 0)
            FTS5SearchProjection.createTablesOnDispatcher(driver)
            QuadStoreProjection.createTablesOnDispatcher(driver)
        }
    }

    // -- Tree node projection (write-only, using string interpolation for simplicity) --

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
            isAlreadyProjectedOnDispatcher(nodeId, lamportTimestamp)
        }

    internal fun isAlreadyProjectedOnDispatcher(nodeId: String, lamportTimestamp: Long): Boolean {
        val sql =
            "SELECT watermark_lamport FROM projection_watermarks WHERE entity_id = '${esc(nodeId)}'"
        var storedLamport: Long? = null
        driver.executeQuery(
            identifier = null,
            sql = sql,
            mapper = { cur ->
                if (cur.next() == app.cash.sqldelight.db.QueryResult.Value(true)) {
                    storedLamport = cur.getLong(0)
                }
                app.cash.sqldelight.db.QueryResult.Value(Unit)
            },
            parameters = 0,
        )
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
            upsertWatermarkOnDispatcher(entityId, lamportTimestamp, stateHash)
        }

    internal fun upsertWatermarkOnDispatcher(
        entityId: String,
        lamportTimestamp: Long,
        stateHash: String,
    ) {
        val sql =
            """
            INSERT INTO projection_watermarks (entity_id, watermark_lamport, watermark_hash, projected_at)
            VALUES ('${esc(entityId)}', $lamportTimestamp, '${esc(stateHash)}', ${Clock.System.now().toEpochMilliseconds()})
            ON CONFLICT(entity_id) DO UPDATE SET
                watermark_lamport = MAX(excluded.watermark_lamport, projection_watermarks.watermark_lamport),
                watermark_hash = excluded.watermark_hash,
                projected_at = excluded.projected_at
        """
                .trimIndent()
        driver.execute(identifier = null, sql = sql, parameters = 0)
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
            upsertNodeOnDispatcher(
                nodeId,
                parentNodeId,
                name,
                type,
                targetDocId,
                docTypeId,
                sortOrder,
                updatedAt,
            )
        }

    @JvmName("upsertNodeByString")
    public suspend fun upsertNode(
        nodeId: String,
        parentNodeId: String?,
        name: String,
        type: String,
        targetDocId: String?,
        docTypeId: String?,
        sortOrder: Double,
        updatedAt: Long,
    ): Unit =
        upsertNode(
            nodeId,
            parentNodeId,
            name,
            type,
            targetDocId?.toDocId(),
            docTypeId?.toDocTypeId(),
            sortOrder,
            updatedAt,
        )

    internal fun upsertNodeOnDispatcher(
        nodeId: String,
        parentNodeId: String?,
        name: String,
        type: String,
        targetDocId: DocId?,
        docTypeId: DocTypeId?,
        sortOrder: Double,
        updatedAt: Long,
    ) {
        val sql =
            buildUpsertSql(
                nodeId = nodeId,
                rootId = rootId.value,
                parentNodeId = parentNodeId,
                name = name,
                type = type,
                targetDocId = targetDocId?.value,
                docTypeId = docTypeId?.value,
                sortOrder = sortOrder,
                updatedAt = updatedAt,
            )
        driver.execute(identifier = null, sql = sql, parameters = 0)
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
            upsertDocumentOnDispatcher(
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

    @JvmName("upsertDocumentByString")
    public suspend fun upsertDocument(
        docId: String,
        docTypeId: String,
        title: String,
        primarySubject: String? = null,
        primaryType: String? = null,
        primaryLabel: String? = null,
        primaryComment: String? = null,
        versionLamport: Long = 0L,
        updatedAt: Long,
    ): Unit =
        upsertDocument(
            docId = docId.toDocId(),
            docTypeId = docTypeId.toDocTypeId(),
            title = title,
            primarySubject = primarySubject,
            primaryType = primaryType,
            primaryLabel = primaryLabel,
            primaryComment = primaryComment,
            versionLamport = versionLamport,
            updatedAt = updatedAt,
        )

    internal fun upsertDocumentOnDispatcher(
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
        val subjectVal = if (primarySubject != null) "'${esc(primarySubject)}'" else "NULL"
        val typeVal = if (primaryType != null) "'${esc(primaryType)}'" else "NULL"
        val labelVal = if (primaryLabel != null) "'${esc(primaryLabel)}'" else "NULL"
        val commentVal = if (primaryComment != null) "'${esc(primaryComment)}'" else "NULL"
        val sql =
            """
            INSERT INTO documents (doc_id, root_id, doc_type_id, title, primary_subject, primary_type, primary_label, primary_comment, version_lamport, updated_at)
            VALUES ('${esc(docId.value)}', '${esc(rootId.value)}', '${esc(docTypeId.value)}', '${esc(title)}', $subjectVal, $typeVal, $labelVal, $commentVal, $versionLamport, $updatedAt)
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
        driver.execute(identifier = null, sql = sql, parameters = 0)
    }

    /**
     * Rebuild the entire projection from the authoritative CRDT tree state. Clears and repopulates
     * all tree_nodes for this root.
     */
    public suspend fun rebuildFromTree(
        tree: ReplicatedTree<LavaNodeKind, LavaNodeMetadata>,
    ): Unit =
        withContext(sqliteDispatcher) {
            rebuildFromTreeOnDispatcher(tree)
        }

    internal fun rebuildFromTreeOnDispatcher(tree: ReplicatedTree<LavaNodeKind, LavaNodeMetadata>) {
        driver.execute(
            identifier = null,
            sql = "DELETE FROM tree_nodes WHERE root_id = '${esc(rootId.value)}'",
            parameters = 0,
        )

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
            val parent = tree.parentOf(nodeId)
            val parentForDb = if (parent == ReplicatedTree.ROOT_ID) null else parent

            val (type, targetDocId, docTypeId) =
                when (kind) {
                    is LavaNodeKind.Folder -> Triple("Folder", null, null)
                    is LavaNodeKind.DocRef -> Triple("DocRef", kind.docId, kind.docTypeId)
                    is LavaNodeKind.DocAlias -> Triple("DocAlias", kind.docId, kind.docTypeId)
                }

            upsertNodeOnDispatcher(
                nodeId,
                parentForDb,
                meta.name,
                type,
                targetDocId,
                docTypeId,
                meta.sortOrder,
                meta.updatedAt,
            )

            if (kind is LavaNodeKind.DocRef) {
                upsertDocumentOnDispatcher(
                    docId = kind.docId,
                    docTypeId = kind.docTypeId,
                    title = meta.name,
                    versionLamport = tree.lamportClock,
                    updatedAt = meta.updatedAt,
                )
                upsertWatermarkOnDispatcher(
                    entityId = kind.docId.value,
                    lamportTimestamp = tree.lamportClock,
                    stateHash = "doc:${kind.docId.value}:${meta.name}".hashCode().toString(),
                )
            }

            val stateContent = "${parent}:${meta.name}:${meta.sortOrder}:${kind}"
            val stateHash = stateContent.hashCode().toString()
            upsertWatermarkOnDispatcher(nodeId, tree.lamportClock, stateHash)
        }
    }

    // -- In-memory resolution (delegates to LavaRoot's tree) --

    /** Resolve a Canonical URL (`lava:doc:<docId>`) by scanning the in-memory tree. */
    public fun resolveCanonicalUrlFromTree(
        docId: DocId,
        tree: ReplicatedTree<LavaNodeKind, LavaNodeMetadata>,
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
                    pathAlias = buildPathAlias(nodeId, tree),
                )
            }
        }
        return null
    }

    @JvmName("resolveCanonicalUrlFromTreeByString")
    public fun resolveCanonicalUrlFromTree(
        docId: String,
        tree: ReplicatedTree<LavaNodeKind, LavaNodeMetadata>,
    ): CanonicalUrlResolution? = resolveCanonicalUrlFromTree(docId.toDocId(), tree)

    /** Resolve a Path Alias by walking the in-memory tree. */
    public fun resolvePathAliasFromTree(
        pathSegments: List<String>,
        tree: ReplicatedTree<LavaNodeKind, LavaNodeMetadata>,
    ): PathAliasResolution? {
        if (pathSegments.isEmpty()) return null

        var currentParent: String = ReplicatedTree.ROOT_ID

        for (i in pathSegments.indices) {
            val segment = pathSegments[i]
            val isLast = i == pathSegments.size - 1

            val childId = findChildByName(tree, currentParent, segment) ?: return null
            currentParent = childId

            if (!isLast) {
                val kind = tree.getKind(childId)
                if (kind !is LavaNodeKind.Folder) return null
            }
        }

        val kind = tree.getKind(currentParent) ?: return null
        val meta = tree.getMetadata(currentParent) ?: return null
        val parent = tree.parentOf(currentParent)
        val parentForDb = if (parent == ReplicatedTree.ROOT_ID) null else parent

        return when (kind) {
            is LavaNodeKind.Folder ->
                PathAliasResolution(
                    nodeId = currentParent,
                    parentNodeId = parentForDb,
                    name = meta.name,
                    type = "Folder",
                    targetDocId = null,
                    docTypeId = null,
                )
            is LavaNodeKind.DocRef ->
                PathAliasResolution(
                    nodeId = currentParent,
                    parentNodeId = parentForDb,
                    name = meta.name,
                    type = "DocRef",
                    targetDocId = kind.docId,
                    docTypeId = kind.docTypeId,
                )
            is LavaNodeKind.DocAlias ->
                PathAliasResolution(
                    nodeId = currentParent,
                    parentNodeId = parentForDb,
                    name = meta.name,
                    type = "DocAlias",
                    targetDocId = kind.docId,
                    docTypeId = kind.docTypeId,
                )
        }
    }

    private fun findChildByName(
        tree: ReplicatedTree<LavaNodeKind, LavaNodeMetadata>,
        parent: String,
        name: String,
    ): String? {
        for (childId in tree.childrenOf(parent)) {
            val meta = tree.getMetadata(childId) ?: continue
            if (meta.name == name) return childId
        }
        return null
    }

    private fun buildPathAlias(
        nodeId: String,
        tree: ReplicatedTree<LavaNodeKind, LavaNodeMetadata>,
    ): String {
        val pathParts = mutableListOf<String>()
        var current = nodeId
        while (true) {
            val meta = tree.getMetadata(current) ?: break
            pathParts.add(0, meta.name)
            val parent = tree.parentOf(current)
            if (parent == ReplicatedTree.ROOT_ID || parent == null) break
            current = parent
        }
        return "lava:$userId/${rootId.value}/${pathParts.joinToString("/")}"
    }

    // -- Helpers --

    private fun esc(s: String): String = s.replace("'", "''")

    private fun buildUpsertSql(
        nodeId: String,
        rootId: String,
        parentNodeId: String?,
        name: String,
        type: String,
        targetDocId: String?,
        docTypeId: String?,
        sortOrder: Double,
        updatedAt: Long,
    ): String {
        val parentVal = parentNodeId?.let { "'${esc(it)}'" } ?: "NULL"
        val targetVal = targetDocId?.let { "'${esc(it)}'" } ?: "NULL"
        val docTypeVal = docTypeId?.let { "'${esc(it)}'" } ?: "NULL"
        return """
            INSERT INTO tree_nodes (node_id, root_id, parent_node_id, name, type, target_doc_id, doc_type_id, sort_order, updated_at)
            VALUES ('${esc(nodeId)}', '${esc(rootId)}', $parentVal, '${esc(name)}', '${esc(type)}', $targetVal, $docTypeVal, $sortOrder, $updatedAt)
            ON CONFLICT(node_id) DO UPDATE SET
                parent_node_id = excluded.parent_node_id,
                name = excluded.name,
                type = excluded.type,
                target_doc_id = excluded.target_doc_id,
                doc_type_id = excluded.doc_type_id,
                sort_order = excluded.sort_order,
                updated_at = excluded.updated_at
        """
            .trimIndent()
    }
}

@Serializable
public data class ProjectedTreeNode(
    public val nodeId: String,
    public val parentNodeId: String?,
    public val name: String,
    public val type: String,
    public val targetDocId: DocId?,
    public val docTypeId: DocTypeId?,
    public val sortOrder: Double,
    public val updatedAt: Long,
)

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

@Serializable
public data class PathAliasResolution(
    public val nodeId: String,
    public val parentNodeId: String?,
    public val name: String,
    public val type: String,
    public val targetDocId: DocId?,
    public val docTypeId: DocTypeId?,
)
