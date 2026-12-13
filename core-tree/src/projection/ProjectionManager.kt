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
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.document.loadMdLdDocument
import io.github.ptitjes.lava.core.document.loadTextDocument
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.format.mdld.QuadExtractor
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.DurableStore
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.foundation.util.defaultSqliteDispatcher
import io.github.ptitjes.lava.core.text.MdLdRichTextRope
import io.github.ptitjes.lava.core.text.mdld.MdLdPayload
import io.github.ptitjes.lava.core.text.mdld.MdLdSpan
import io.github.ptitjes.lava.core.tree.LavaNodeKind
import io.github.ptitjes.lava.core.tree.LavaNodeMetadata
import io.github.ptitjes.lava.core.tree.ReplicatedTree
import io.github.ptitjes.lava.core.tree.readLocalRootIndex
import io.github.ptitjes.lava.core.tree.readPersonalRootCatalog
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.ReplicaId

/** Metadata about a document collected from tree projections. */
public data class ProjectedDocMeta(
    public val rootId: RootId,
    public val title: String,
    public val docTypeId: DocTypeId,
)

/**
 * Manages the derived SQLite projection tier, orchestrating projection rebuilding, self-healing,
 * and synchronization from authoritative CRDT snapshots in [DurableStore].
 *
 * Implements disposable index recovery: if the SQLite database is corrupted, lost, or deleted,
 * [rebuildAll] drops or clears all projection tables and completely repopulates relational tables,
 * full-text search indices, graph quads, and watermarks from authoritative CRDT snapshots with 100%
 * data fidelity.
 */
public class ProjectionManager(
    public val store: DurableStore,
    public val database: LavaDatabase,
    public val peerId: ReplicaId = ReplicaId("peer-default"),
    public val userId: String = peerId.value,
    private val sqliteDispatcher: CoroutineDispatcher = defaultSqliteDispatcher,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private fun extractPrimaryMetadata(
        rope: MdLdRichTextRope,
    ): Array<String?> {
        var primarySubject: String? = null
        var primaryType: String? = null
        var primaryLabel: String? = null
        var primaryComment: String? = null

        fun inspect(payload: MdLdPayload) {
            if (primarySubject == null && payload.iri.isNotBlank()) {
                primarySubject = payload.iri
            }
            if (primaryType == null && payload.classes.isNotEmpty()) {
                primaryType = payload.classes.first()
            }
            if (primaryLabel == null && payload.label.isNotBlank()) {
                primaryLabel = payload.label
            }
            if (primaryComment == null && payload.comment.isNotBlank()) {
                primaryComment = payload.comment
            }
        }

        for (block in rope.blocks) {
            block.attributes.ld?.let(::inspect)
        }
        for (span in rope.spans) {
            (span.payload as? MdLdSpan.Semantic)?.payload?.let(::inspect)
        }
        return arrayOf(primarySubject, primaryType, primaryLabel, primaryComment)
    }

    /**
     * Drop or clear existing SQLite tables and replay all authoritative CRDT states through their
     * registered projection sinks.
     *
     * Repopulates:
     * - `tree_nodes`
     * - `documents`
     * - `fts_documents`
     * - `ld_quads`
     * - `projection_watermarks`
     */
    public suspend fun rebuildAll() {
        // 1. Ensure all projection tables exist
        TreeProjection.createTables(database, sqliteDispatcher)

        // 2. Clear all projection tables
        clearAllTables()

        val docMetaMap = mutableMapOf<DocId, ProjectedDocMeta>()

        // 3. Rebuild Tree Projections from roots
        val localIndex = store.readLocalRootIndex()
        val catalog = store.readPersonalRootCatalog()?.entries?.values ?: emptyList()
        val allRootIds = localIndex + catalog.map { it.rootId }

        for (rootId in allRootIds) {
            val rootIdStr = rootId.value
            val tree =
                ReplicatedTree.load(
                    store = store,
                    keyPrefix = "roots/$rootIdStr",
                    replicaId = peerId,
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                )
                    ?: ReplicatedTree.load(
                        store = store,
                        keyPrefix = "roots/$rootIdStr/tree",
                        replicaId = peerId,
                        kindSerializer = LavaNodeKind.serializer(),
                        metadataSerializer = LavaNodeMetadata.serializer(),
                    )
            if (tree != null) {
                val treeProj =
                    TreeProjection(
                        database = database,
                        rootId = rootId,
                        userId = userId,
                        sqliteDispatcher = sqliteDispatcher,
                    )
                treeProj.rebuildFromTree(tree)

                // Collect metadata about all DocRefs and DocAliases for document projection pass
                val allNodeIds = mutableSetOf<String>()
                fun collectChildren(parent: String) {
                    for (childId in tree.childrenOf(parent)) {
                        allNodeIds.add(childId)
                        collectChildren(childId)
                    }
                }
                collectChildren(ReplicatedTree.ROOT_ID)

                for (nodeId in allNodeIds) {
                    val kind = tree.getKind(nodeId)
                    val meta = tree.getMetadata(nodeId)
                    if (meta != null) {
                        when (kind) {
                            is LavaNodeKind.DocRef -> {
                                docMetaMap[kind.docId] =
                                    ProjectedDocMeta(
                                        rootId = rootId,
                                        title = meta.name,
                                        docTypeId = kind.docTypeId,
                                    )
                            }
                            is LavaNodeKind.DocAlias -> {
                                if (!docMetaMap.containsKey(kind.docId)) {
                                    docMetaMap[kind.docId] =
                                        ProjectedDocMeta(
                                            rootId = rootId,
                                            title = meta.name,
                                            docTypeId = kind.docTypeId,
                                        )
                                }
                            }
                            is LavaNodeKind.Folder,
                            null -> {}
                        }
                    }
                }
            }
        }

        // 4. Rebuild Document projections (documents table, FTS5 index, Quad Store)
        val allDocIds = docMetaMap.keys

        val ftsDocuments = mutableListOf<DocumentContent>()
        val quadDocuments = mutableListOf<DocumentQuads>()

        for (docId in allDocIds) {
            val meta = docMetaMap[docId]
            val rootId = meta?.rootId ?: RootId("")
            val title = meta?.title ?: docId.value
            val docTypeId = meta?.docTypeId ?: DocTypeIds.MarkdownLd

            var primarySubject: String? = null
            var primaryType: String? = null
            var primaryLabel: String? = null
            var primaryComment: String? = null
            var ftsText = ""
            val quads = mutableListOf<io.github.ptitjes.lava.core.format.mdld.Quad>()
            var lamport = 0L

            if (docTypeId == DocTypeIds.MarkdownLd) {
                val richText =
                    loadMdLdDocument(
                        store = store,
                        docId = docId,
                        replicaId = peerId,
                    )
                if (richText != null) {
                    lamport = richText.lamportClock
                    val rope = richText.currentView
                    val primary = extractPrimaryMetadata(rope)
                    primarySubject = primary[0]
                    primaryType = primary[1]
                    primaryLabel = primary[2]
                    primaryComment = primary[3]
                    ftsText = rope.text()
                    quads.addAll(QuadExtractor.extractQuads(rope, docId.value))
                } else {
                    val rawText = store.read(DurableStoreKeys.docText(docId)) ?: ""
                    if (rawText.isNotEmpty()) {
                        val parsed = MDLDCodec.parse(peerId.value, rawText)
                        val rope = parsed.currentView
                        val primary = extractPrimaryMetadata(rope)
                        primarySubject = primary[0]
                        primaryType = primary[1]
                        primaryLabel = primary[2]
                        primaryComment = primary[3]
                        ftsText = rope.text()
                        quads.addAll(QuadExtractor.extractQuads(rope, docId.value))
                    }
                }
            } else {
                val textDoc =
                    loadTextDocument(
                        store = store,
                        docId = docId,
                        replicaId = peerId,
                    )
                if (textDoc != null) {
                    lamport = textDoc.lamportClock
                    ftsText = textDoc.currentView.text()
                } else {
                    ftsText = store.read(DurableStoreKeys.docText(docId)) ?: ""
                }
            }

            val treeProj =
                TreeProjection(
                    database = database,
                    rootId = rootId,
                    userId = userId,
                    sqliteDispatcher = sqliteDispatcher,
                )
            treeProj.upsertDocument(
                docId = docId,
                docTypeId = docTypeId,
                title = title,
                primarySubject = primarySubject,
                primaryType = primaryType,
                primaryLabel = primaryLabel,
                primaryComment = primaryComment,
                versionLamport = lamport,
                updatedAt = 0L,
            )

            val docStateHash =
                "doc:${docId.value}:$title:${ftsText.hashCode()}:${quads.hashCode()}"
                    .hashCode()
                    .toString()
            treeProj.upsertWatermark(
                entityId = docId.value,
                lamportTimestamp = lamport,
                stateHash = docStateHash,
            )

            ftsDocuments.add(
                DocumentContent(
                    docId = docId,
                    rootId = rootId,
                    title = title,
                    content = ftsText,
                ),
            )

            if (quads.isNotEmpty()) {
                quadDocuments.add(
                    DocumentQuads(
                        docId = docId,
                        quads = quads,
                    ),
                )
            }
        }

        // 5. Rebuild FTS5 and QuadStore indices
        val ftsProj =
            FTS5SearchProjection(
                database = database,
                sqliteDispatcher = sqliteDispatcher,
            )
        ftsProj.rebuildFromDocuments(ftsDocuments)

        val quadStore =
            QuadStoreProjection(
                database = database,
                sqliteDispatcher = sqliteDispatcher,
            )
        quadStore.rebuildFromDocuments(quadDocuments)
    }

    /** Clear all rows from all projection tables. */
    public suspend fun clearAllTables(): Unit =
        withContext(sqliteDispatcher) {
            database.withConnection { connection ->
                clearAllTablesOnConnection(connection)
            }
        }

    internal suspend fun clearAllTablesOnConnection(connection: SQLiteConnection) {
        val tables =
            listOf(
                "tree_nodes",
                "documents",
                "projection_watermarks",
                "tree_expansion_states",
                "ld_quads",
            )
        for (table in tables) {
            try {
                connection.execSQL("DELETE FROM $table")
            } catch (_: Exception) {}
        }
        try {
            connection.execSQL("DELETE FROM fts_documents")
        } catch (_: Exception) {}
    }
}
