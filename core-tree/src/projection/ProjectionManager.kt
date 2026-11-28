@file:Suppress(
    "TooManyFunctions",
    "LongMethod",
    "CyclomaticComplexMethod",
    "LargeClass",
    "DestructuringDeclarationWithTooManyEntries",
)

package io.github.ptitjes.lava.core.tree.projection

import app.cash.sqldelight.db.SqlDriver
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
import io.github.ptitjes.lava.core.foundation.toDocId
import io.github.ptitjes.lava.core.foundation.util.defaultSqliteDispatcher
import io.github.ptitjes.lava.core.text.MdLdRichTextRope
import io.github.ptitjes.lava.core.text.mdld.MdLdPayload
import io.github.ptitjes.lava.core.text.mdld.MdLdSpan
import io.github.ptitjes.lava.core.tree.LavaNodeKind
import io.github.ptitjes.lava.core.tree.LavaNodeMetadata
import io.github.ptitjes.lava.core.tree.ReplicatedTree
import io.github.ptitjes.lava.core.tree.RootManifest
import io.github.ptitjes.lava.core.tree.rootManifest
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
    public val driver: SqlDriver,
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
        TreeProjection.createTables(driver, sqliteDispatcher)

        // 2. Clear all projection tables
        clearAllTables()

        // 3. Scan all roots and rebuild tree hierarchies
        val rootManifests = listRoots()
        val docMetaMap = mutableMapOf<DocId, ProjectedDocMeta>()

        for (manifest in rootManifests) {
            val rootId = manifest.rootId
            val tree =
                ReplicatedTree.load(
                    store = store,
                    keyPrefix = "roots/${rootId.value}",
                    replicaId = peerId,
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                ) ?: continue

            val treeProj =
                TreeProjection(
                    driver = driver,
                    rootId = rootId,
                    userId = userId,
                    sqliteDispatcher = sqliteDispatcher,
                )
            treeProj.rebuildFromTree(tree)

            collectDocMetaFromTree(rootId, tree, docMetaMap)
        }

        // 4. Scan all documents in store and trees
        val allDocIds = scanAllDocIds(docMetaMap.keys)

        val ftsDocuments = mutableListOf<DocumentContent>()
        val quadDocuments = mutableListOf<DocumentQuads>()

        for (docId in allDocIds) {
            val mdldDoc =
                loadMdLdDocument(store, docId, peerId)
                    ?: loadTextDocument(store, docId, peerId)?.let { textDoc ->
                        MDLDCodec.parse(
                            replicaId = peerId,
                            mdldText = textDoc.currentView.text(),
                        )
                    }
                    ?: continue
            val rope = mdldDoc.currentView
            val text = MDLDCodec.serialize(rope)
            val meta = docMetaMap[docId]
            val rootId = meta?.rootId ?: RootId("")
            val title = meta?.title ?: docId.value
            val docTypeId = meta?.docTypeId ?: DocTypeIds.MarkdownLd

            val quads = QuadExtractor.extractQuads(rope, docId.value)
            val (primarySubject, primaryType, primaryLabel, primaryComment) =
                extractPrimaryMetadata(rope)

            // 1. Documents table upsert
            val treeProj =
                TreeProjection(
                    driver = driver,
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
                versionLamport = mdldDoc.lamportClock,
                updatedAt = 0L,
            )

            // 2. FTS5 document content
            ftsDocuments.add(
                DocumentContent(
                    docId = docId,
                    rootId = rootId,
                    title = title,
                    content = text,
                ),
            )

            // 3. Quad store document quads
            if (quads.isNotEmpty()) {
                quadDocuments.add(DocumentQuads(docId = docId, quads = quads))
            }

            // 4. Record watermark for document
            val docStateHash = "doc:${docId.value}:$title:${text.hashCode()}".hashCode().toString()
            treeProj.upsertWatermark(
                entityId = docId.value,
                lamportTimestamp = mdldDoc.lamportClock,
                stateHash = docStateHash,
            )
        }

        // 5. Rebuild FTS5 virtual table
        val fts = FTS5SearchProjection(driver = driver, sqliteDispatcher = sqliteDispatcher)
        fts.rebuildFromDocuments(ftsDocuments)
        fts.close()

        // 6. Rebuild Quad Store
        val quadStore = QuadStoreProjection(driver = driver, sqliteDispatcher = sqliteDispatcher)
        quadStore.rebuildFromDocuments(quadDocuments)
        quadStore.close()
    }

    /**
     * Incrementally catch up derived SQLite tables from authoritative CRDT snapshots in [store],
     * projecting any unprojected or updated roots, trees, and documents.
     */
    public suspend fun catchUp() {
        TreeProjection.createTables(driver, sqliteDispatcher)

        val rootManifests = listRoots()
        val docMetaMap = mutableMapOf<DocId, ProjectedDocMeta>()

        for (manifest in rootManifests) {
            val rootId = manifest.rootId
            val tree =
                ReplicatedTree.load(
                    store = store,
                    keyPrefix = "roots/${rootId.value}",
                    replicaId = peerId,
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                ) ?: continue

            val treeProj =
                TreeProjection(
                    driver = driver,
                    rootId = rootId,
                    userId = userId,
                    sqliteDispatcher = sqliteDispatcher,
                )
            treeProj.rebuildFromTree(tree)
            collectDocMetaFromTree(rootId, tree, docMetaMap)
        }

        val allDocIds = scanAllDocIds(docMetaMap.keys)
        val fts = FTS5SearchProjection(driver = driver, sqliteDispatcher = sqliteDispatcher)
        val quadStore = QuadStoreProjection(driver = driver, sqliteDispatcher = sqliteDispatcher)

        for (docId in allDocIds) {
            val mdldDoc =
                loadMdLdDocument(store, docId, peerId)
                    ?: loadTextDocument(store, docId, peerId)?.let { textDoc ->
                        MDLDCodec.parse(
                            replicaId = peerId,
                            mdldText = textDoc.currentView.text(),
                        )
                    }
                    ?: continue
            val meta = docMetaMap[docId]
            val rootId = meta?.rootId ?: RootId("")
            val title = meta?.title ?: docId.value
            val docTypeId = meta?.docTypeId ?: DocTypeIds.MarkdownLd

            val treeProj =
                TreeProjection(
                    driver = driver,
                    rootId = rootId,
                    userId = userId,
                    sqliteDispatcher = sqliteDispatcher,
                )
            if (treeProj.isAlreadyProjected(docId.value, mdldDoc.lamportClock)) {
                continue
            }

            val rope = mdldDoc.currentView
            val text = MDLDCodec.serialize(rope)
            val quads = QuadExtractor.extractQuads(rope, docId.value)
            val (primarySubject, primaryType, primaryLabel, primaryComment) =
                extractPrimaryMetadata(rope)

            treeProj.upsertDocument(
                docId = docId,
                docTypeId = docTypeId,
                title = title,
                primarySubject = primarySubject,
                primaryType = primaryType,
                primaryLabel = primaryLabel,
                primaryComment = primaryComment,
                versionLamport = mdldDoc.lamportClock,
                updatedAt = 0L,
            )

            fts.upsertDocument(
                docId = docId,
                rootId = rootId,
                title = title,
                content = text,
            )

            quadStore.upsertDocumentQuads(
                docId = docId,
                quads = quads,
            )

            val docStateHash = "doc:${docId.value}:$title:${text.hashCode()}".hashCode().toString()
            treeProj.upsertWatermark(
                entityId = docId.value,
                lamportTimestamp = mdldDoc.lamportClock,
                stateHash = docStateHash,
            )
        }
        fts.close()
        quadStore.close()
    }

    /** Clear all rows from projection tables. */
    public suspend fun clearAllTables(): Unit =
        withContext(sqliteDispatcher) {
            driver.execute(identifier = 0, sql = "DELETE FROM tree_nodes", parameters = 0)
            driver.execute(identifier = 0, sql = "DELETE FROM documents", parameters = 0)
            driver.execute(
                identifier = 0,
                sql = "DELETE FROM projection_watermarks",
                parameters = 0,
            )
            driver.execute(identifier = 0, sql = "DELETE FROM fts_documents", parameters = 0)
            driver.execute(identifier = 0, sql = "DELETE FROM ld_quads", parameters = 0)
        }

    private suspend fun listRoots(): List<RootManifest> {
        val keys = store.list("roots/")
        val manifests = mutableListOf<RootManifest>()
        for (path in keys) {
            if (path.endsWith("/manifest.json")) {
                val rootId = RootId(path.removePrefix("roots/").removeSuffix("/manifest.json"))
                try {
                    val manifest =
                        store.read(
                            DurableStoreKeys.rootManifest(
                                rootId,
                            ),
                        ) ?: continue
                    manifests.add(manifest)
                } catch (_: Exception) {}
            }
        }
        return manifests.sortedBy { it.name }
    }

    private fun collectDocMetaFromTree(
        rootId: RootId,
        tree: ReplicatedTree<LavaNodeKind, LavaNodeMetadata>,
        result: MutableMap<DocId, ProjectedDocMeta>,
    ) {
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
            when (kind) {
                is LavaNodeKind.DocRef -> {
                    result[kind.docId] =
                        ProjectedDocMeta(
                            rootId = rootId,
                            title = meta.name,
                            docTypeId = kind.docTypeId,
                        )
                }
                is LavaNodeKind.DocAlias -> {
                    if (!result.containsKey(kind.docId)) {
                        result[kind.docId] =
                            ProjectedDocMeta(
                                rootId = rootId,
                                title = meta.name,
                                docTypeId = kind.docTypeId,
                            )
                    }
                }
                is LavaNodeKind.Folder -> {}
            }
        }
    }

    private suspend fun scanAllDocIds(knownDocIds: Set<DocId>): Set<DocId> {
        val result = knownDocIds.toMutableSet()
        val docKeys = store.list("docs/")
        for (path in docKeys) {
            // key path format: "docs/<docId>/..."
            val parts = path.split("/")
            if (parts.size >= 2 && parts[0] == "docs" && parts[1].isNotBlank()) {
                result.add(parts[1].toDocId())
            }
        }
        return result
    }
}
