package io.github.ptitjes.lava.core.repository

import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.DocumentContent
import io.github.ptitjes.lava.core.DocumentQuads
import io.github.ptitjes.lava.core.DocumentSequence
import io.github.ptitjes.lava.core.FTS5SearchProjection
import io.github.ptitjes.lava.core.LavaNodeKind
import io.github.ptitjes.lava.core.LavaNodeMetadata
import io.github.ptitjes.lava.core.LavaTreeNode
import io.github.ptitjes.lava.core.MDLDParser
import io.github.ptitjes.lava.core.MDLDSerializer
import io.github.ptitjes.lava.core.Quad
import io.github.ptitjes.lava.core.QuadStoreProjection
import io.github.ptitjes.lava.core.RootManifest
import io.github.ptitjes.lava.core.SearchResult
import io.github.ptitjes.lava.core.TreeProjection
import io.github.ptitjes.lava.core.util.lavaSynchronized
import io.github.ptitjes.lava.core.util.runSuspendCatching
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import us.tractat.kuilt.ext.tree.DurableStore
import us.tractat.kuilt.ext.tree.ReplicatedTree

/**
 * Reactive unified projection pipeline that processes [TreeChangeEvent] and [DocumentChangeEvent]
 * streams, updating SQLite projection watermarks, the FTS5 full-text index, and the Quad Store.
 *
 * Incremental event projection and [rebuildAll] share the exact same projection code paths.
 */
@SingleIn(AppScope::class)
public class ProjectionPipeline(
    public val store: DurableStore,
    public val treeRepository: TreeRepository,
    public val documentRepository: DocumentRepository,
    public val projectionDriver: SqlDriver? = null,
    public val peerId: String = "peer-default",
    public val userId: String = peerId,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    public val scope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher),
) : AutoCloseable {

    @Inject
    public constructor(
        store: DurableStore,
        treeRepository: TreeRepository,
        documentRepository: DocumentRepository,
        projectionDriver: SqlDriver?,
        peerId: String,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = store,
        treeRepository = treeRepository,
        documentRepository = documentRepository,
        projectionDriver = projectionDriver,
        peerId = peerId,
        userId = peerId,
        dispatcher = dispatcher,
    )

    private val parser = MDLDParser()
    private val serializer = MDLDSerializer()
    private val json = Json { ignoreUnknownKeys = true }
    private val driverLock: Any = projectionDriver ?: Any()

    init {
        projectionDriver?.let { driver ->
            lavaSynchronized(driverLock) {
                TreeProjection.createTables(driver)
                FTS5SearchProjection.createTables(driver)
                QuadStoreProjection.createTables(driver)
            }
        }
    }

    public val ftsProjection: FTS5SearchProjection? = projectionDriver?.let { driver ->
        FTS5SearchProjection(driver = driver, scope = scope)
    }

    public val quadStore: QuadStoreProjection? = projectionDriver?.let { driver ->
        QuadStoreProjection(driver = driver, scope = scope)
    }

    private var treeEventsJob: Job? = null
    private var docEventsJob: Job? = null
    private var docEventListenerCloseable: AutoCloseable? = null
    @kotlin.concurrent.Volatile
    private var isClosed: Boolean = false

    init {

        // Subscribe reactively to TreeRepository.treeEvents with CoroutineStart.UNDISPATCHED
        treeEventsJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            treeRepository.treeEvents.collect { event ->
                if (!isClosed) {
                    runSuspendCatching { handleTreeEvent(event) }
                }
            }
        }

        // Subscribe reactively to DocumentRepository.documentEvents with CoroutineStart.UNDISPATCHED
        docEventsJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            documentRepository.documentEvents.collect { event ->
                if (!isClosed) {
                    runSuspendCatching { handleDocumentEvent(event) }
                }
            }
        }

        docEventListenerCloseable = (documentRepository as? LavaDocumentRepository)?.addDocumentEventListener { event ->
            if (isClosed) return@addDocumentEventListener
            runCatching {
                when (event) {
                    is DocumentChangeEvent.ContentChanged -> {
                        projectDocument(
                            docId = event.docId,
                            rootId = event.rootId ?: "",
                            title = event.title,
                            text = event.markdownText,
                            lamport = event.causalWatermark.toLong(),
                        )
                    }
                    is DocumentChangeEvent.TitleChanged -> {
                        val liveText = (documentRepository as? LavaDocumentRepository)?.peekDocumentText(event.docId)
                            ?: event.markdownText
                        if (liveText.isNotEmpty()) {
                            projectDocument(
                                docId = event.docId,
                                rootId = event.rootId ?: "",
                                title = event.newTitle,
                                text = liveText,
                                lamport = 0L,
                            )
                        } else {
                            ftsProjection?.queueTitleUpdate(event.docId, event.newTitle)
                        }
                    }
                }
            }
        }
    }

    /**
     * Handle an incoming [TreeChangeEvent] reactively.
     */
    public suspend fun handleTreeEvent(event: TreeChangeEvent) {
        when (event) {
            is TreeChangeEvent.RootOpened -> {
                val rootId = event.rootId
                for (node in event.nodes) {
                    projectNode(rootId, node)
                }
            }
            is TreeChangeEvent.RootRenamed -> {
                // Root name update
            }
            is TreeChangeEvent.NodeMutated -> {
                projectNodeMutation(
                    rootId = event.rootId,
                    nodeId = event.nodeId,
                    docId = event.docId,
                    title = event.title,
                    causalWatermark = event.causalWatermark,
                )
            }
            is TreeChangeEvent.DocRefCreated -> {
                projectDocRefCreated(
                    rootId = event.rootId,
                    nodeId = event.nodeId,
                    docId = event.docId,
                    title = event.title,
                )
            }
            is TreeChangeEvent.PinChanged -> {
                // Pin state changed
            }
        }
    }

    /**
     * Handle an incoming [DocumentChangeEvent] reactively.
     */
    public suspend fun handleDocumentEvent(event: DocumentChangeEvent) {
        when (event) {
            is DocumentChangeEvent.ContentChanged -> {
                projectDocument(
                    docId = event.docId,
                    rootId = event.rootId ?: "",
                    title = event.title,
                    text = event.markdownText,
                    lamport = event.causalWatermark.toLong(),
                )
            }
            is DocumentChangeEvent.TitleChanged -> {
                val text = (documentRepository as? LavaDocumentRepository)?.peekDocumentText(event.docId)
                    ?: event.markdownText.ifEmpty {
                        runSuspendCatching { documentRepository.readDocumentText(event.docId, event.rootId ?: "") }.getOrDefault("")
                    }
                val finalText = (documentRepository as? LavaDocumentRepository)?.peekDocumentText(event.docId) ?: text
                if (finalText.isNotEmpty()) {
                    projectDocument(
                        docId = event.docId,
                        rootId = event.rootId ?: "",
                        title = event.newTitle,
                        text = finalText,
                        lamport = 0L,
                    )
                } else {
                    ftsProjection?.queueTitleUpdate(event.docId, event.newTitle)
                }
            }
        }
    }

    /**
     * Project a tree node into SQLite `tree_nodes` and `projection_watermarks`.
     */
    public fun projectNode(rootId: String, node: LavaTreeNode, causalWatermark: Long = 1L) = lavaSynchronized(driverLock) {
        if (isClosed) return@lavaSynchronized
        val driver = projectionDriver ?: return@lavaSynchronized
        val treeProj = TreeProjection(driver = driver, rootId = rootId, userId = userId)
        when (node) {
            is LavaTreeNode.Folder -> {
                treeProj.upsertNode(
                    nodeId = node.nodeId,
                    parentNodeId = node.parentId,
                    name = node.name,
                    type = "folder",
                    targetDocId = null,
                    docTypeId = null,
                    sortOrder = node.sortOrder,
                    updatedAt = 0L,
                )
                treeProj.upsertWatermark(
                    entityId = node.nodeId,
                    lamportTimestamp = causalWatermark,
                    stateHash = "node:${node.nodeId}:${node.name}".hashCode().toString(),
                )
            }
            is LavaTreeNode.DocRefNode -> {
                treeProj.upsertNode(
                    nodeId = node.nodeId,
                    parentNodeId = node.parentId,
                    name = node.name,
                    type = "doc_ref",
                    targetDocId = node.docId,
                    docTypeId = node.docTypeId,
                    sortOrder = node.sortOrder,
                    updatedAt = 0L,
                )
                treeProj.upsertWatermark(
                    entityId = node.nodeId,
                    lamportTimestamp = causalWatermark,
                    stateHash = "node:${node.nodeId}:${node.name}".hashCode().toString(),
                )
            }
            is LavaTreeNode.DocAliasNode -> {
                treeProj.upsertNode(
                    nodeId = node.nodeId,
                    parentNodeId = node.parentId,
                    name = node.name,
                    type = "doc_alias",
                    targetDocId = node.docId,
                    docTypeId = node.docTypeId,
                    sortOrder = node.sortOrder,
                    updatedAt = 0L,
                )
                treeProj.upsertWatermark(
                    entityId = node.nodeId,
                    lamportTimestamp = causalWatermark,
                    stateHash = "node:${node.nodeId}:${node.name}".hashCode().toString(),
                )
            }
        }
    }

    /**
     * Project a node mutation into SQLite `tree_nodes`, `projection_watermarks`, and FTS / Quads.
     */
    public suspend fun projectNodeMutation(
        rootId: String,
        nodeId: String,
        docId: String?,
        title: String?,
        causalWatermark: Int,
    ) {
        val driver = projectionDriver
        val name = title ?: ""
        if (driver != null) {
            val liveNode = (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)
                ?.listNodes()?.firstOrNull { it.nodeId == nodeId }
            if (liveNode != null) {
                projectNode(rootId, liveNode, causalWatermark.toLong())
            } else {
                lavaSynchronized(driverLock) {
                    val treeProj = TreeProjection(driver = driver, rootId = rootId, userId = userId)
                    val typeStr = if (docId != null) "doc_ref" else "folder"
                    treeProj.upsertNode(
                        nodeId = nodeId,
                        parentNodeId = null,
                        name = name,
                        type = typeStr,
                        targetDocId = docId,
                        docTypeId = if (docId != null) "lava:type:markdown-ld" else null,
                        sortOrder = 0.0,
                        updatedAt = 0L,
                    )
                    treeProj.upsertWatermark(
                        entityId = nodeId,
                        lamportTimestamp = causalWatermark.toLong(),
                        stateHash = "node:$nodeId:$name".hashCode().toString(),
                    )
                }
            }
        }

        if (docId != null && title != null) {
            val loadedText = (documentRepository as? LavaDocumentRepository)?.peekDocumentText(docId)
                ?: runSuspendCatching { documentRepository.readDocumentText(docId, rootId) }.getOrDefault("")
            val text = (documentRepository as? LavaDocumentRepository)?.peekDocumentText(docId) ?: loadedText
            projectDocument(
                docId = docId,
                rootId = rootId,
                title = title,
                text = text,
                lamport = causalWatermark.toLong(),
            )
        }
    }

    /**
     * Project a newly created DocRef node.
     */
    public suspend fun projectDocRefCreated(
        rootId: String,
        nodeId: String,
        docId: String,
        title: String,
    ) {
        val driver = projectionDriver
        if (driver != null) {
            val liveNode = (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)
                ?.listNodes()?.firstOrNull { it.nodeId == nodeId }
            if (liveNode != null) {
                projectNode(rootId, liveNode, 1L)
            } else {
                lavaSynchronized(driverLock) {
                    val treeProj = TreeProjection(driver = driver, rootId = rootId, userId = userId)
                    treeProj.upsertNode(
                        nodeId = nodeId,
                        parentNodeId = null,
                        name = title,
                        type = "doc_ref",
                        targetDocId = docId,
                        docTypeId = "lava:type:markdown-ld",
                        sortOrder = 0.0,
                        updatedAt = 0L,
                    )
                    treeProj.upsertWatermark(
                        entityId = nodeId,
                        lamportTimestamp = 1L,
                        stateHash = "node:$nodeId:$title".hashCode().toString(),
                    )
                }
            }
        }

        val loadedText = (documentRepository as? LavaDocumentRepository)?.peekDocumentText(docId)
            ?: runSuspendCatching { documentRepository.readDocumentText(docId, rootId) }.getOrDefault("")
        val text = (documentRepository as? LavaDocumentRepository)?.peekDocumentText(docId) ?: loadedText
        projectDocument(
            docId = docId,
            rootId = rootId,
            title = title,
            text = text,
            lamport = 1L,
        )
    }

    /**
     * Unified document projection implementation used for both incremental updates and rebuilds.
     */
    public fun projectDocument(
        docId: String,
        rootId: String,
        title: String,
        text: String,
        lamport: Long,
        docTypeId: String = "lava:type:markdown-ld",
    ) = lavaSynchronized(driverLock) {
        if (isClosed) return@lavaSynchronized
        val richText = parser.parse(peerId, text)
        val quads = serializer.extractQuads(richText, docId)

        var primarySubject: String? = null
        var primaryType: String? = null
        var primaryLabel: String? = null
        var primaryComment: String? = null

        for (span in richText.spans()) {
            val payload = span.payload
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

        projectionDriver?.let { driver ->
            val treeProj = TreeProjection(driver = driver, rootId = rootId, userId = userId)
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

            val docStateHash = "doc:$docId:$title:${text.hashCode()}".hashCode().toString()
            treeProj.upsertWatermark(
                entityId = docId,
                lamportTimestamp = lamport,
                stateHash = docStateHash,
            )
        }

        ftsProjection?.queueUpdate(
            docId = docId,
            rootId = rootId,
            title = title,
            content = text,
        )

        quadStore?.queueQuads(
            docId = docId,
            quads = quads,
        )
    }

    /**
     * Flush all pending projection batches (FTS5 debounced queue and Quad Store debounced queue).
     */
    public fun flush() = lavaSynchronized(driverLock) {
        ftsProjection?.flush()
        quadStore?.flush()
    }

    /**
     * Full index reconstruction sharing the exact same projection paths.
     */
    public suspend fun rebuildAll(): Unit = withContext(dispatcher) {
        val driver = projectionDriver ?: return@withContext

        val docMetaMap = mutableMapOf<String, ProjectedDocMeta>()

        // 1. Rebuild Tree Projections from roots
        val roots = treeRepository.roots.value.map { RootInfo(it.rootId, it.name) }.ifEmpty {
            listRootsFromStore()
        }

        val loadedTrees = mutableMapOf<String, ReplicatedTree<LavaNodeKind, LavaNodeMetadata>>()
        for (root in roots) {
            val rootId = root.rootId
            val tree = (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)?.tree
                ?: ReplicatedTree.load(
                    store = store,
                    keyPrefix = "roots/$rootId",
                    replicaId = peerId,
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                )
                ?: ReplicatedTree.load(
                    store = store,
                    keyPrefix = "roots/$rootId/tree",
                    replicaId = peerId,
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                )
            if (tree != null) {
                loadedTrees[rootId] = tree
                collectDocMetaFromTree(rootId, tree, docMetaMap)
            }
        }

        // 2. Rebuild Document projections
        val allDocIds = scanAllDocIds(docMetaMap.keys)
        val docTexts = mutableMapOf<String, Pair<String, Long>>()
        for (docId in allDocIds) {
            val meta = docMetaMap[docId]
            val rootId = meta?.rootId ?: ""
            val docSeq = DocumentSequence.load(store, docId, peerId)
            val text = documentRepository.readDocumentText(docId, rootId).ifEmpty {
                docSeq?.text() ?: ""
            }
            val lamport = docSeq?.lamportClock ?: 0L
            docTexts[docId] = text to lamport
        }

        lavaSynchronized(driverLock) {
            TreeProjection.createTables(driver)
            FTS5SearchProjection.createTables(driver)
            QuadStoreProjection.createTables(driver)

            clearAllTables(driver)

            for ((rootId, tree) in loadedTrees) {
                val treeProj = TreeProjection(driver = driver, rootId = rootId, userId = userId)
                treeProj.rebuildFromTree(tree)
            }

            val ftsDocuments = mutableListOf<DocumentContent>()
            val quadDocuments = mutableListOf<DocumentQuads>()

            for (docId in allDocIds) {
                val meta = docMetaMap[docId]
                val rootId = meta?.rootId ?: ""
                val title = meta?.title ?: docId
                val docTypeId = meta?.docTypeId ?: "lava:type:markdown-ld"
                val (text, lamport) = docTexts[docId] ?: ("" to 0L)

                val richText = parser.parse(peerId, text)
                val quads = serializer.extractQuads(richText, docId)

                var primarySubject: String? = null
                var primaryType: String? = null
                var primaryLabel: String? = null
                var primaryComment: String? = null

                for (span in richText.spans()) {
                    val payload = span.payload
                    if (primarySubject == null && payload.iri.isNotBlank()) primarySubject = payload.iri
                    if (primaryType == null && payload.classes.isNotEmpty()) primaryType = payload.classes.first()
                    if (primaryLabel == null && payload.label.isNotBlank()) primaryLabel = payload.label
                    if (primaryComment == null && payload.comment.isNotBlank()) primaryComment = payload.comment
                }

                val treeProj = TreeProjection(driver = driver, rootId = rootId, userId = userId)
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

                val docStateHash = "doc:$docId:$title:${text.hashCode()}".hashCode().toString()
                treeProj.upsertWatermark(
                    entityId = docId,
                    lamportTimestamp = lamport,
                    stateHash = docStateHash,
                )

                ftsDocuments.add(DocumentContent(docId = docId, rootId = rootId, title = title, content = text))
                if (quads.isNotEmpty()) {
                    quadDocuments.add(DocumentQuads(docId = docId, quads = quads))
                }
            }

            ftsProjection?.rebuildFromDocuments(ftsDocuments)
            quadStore?.rebuildFromDocuments(quadDocuments)
        }
    }

    /**
     * Incrementally catch up derived SQLite tables from authoritative CRDT snapshots in [store].
     */
    public suspend fun catchUp(): Unit = withContext(dispatcher) {
        val driver = projectionDriver ?: return@withContext
        lavaSynchronized(driverLock) {
            TreeProjection.createTables(driver)
            FTS5SearchProjection.createTables(driver)
            QuadStoreProjection.createTables(driver)
        }

        val docMetaMap = mutableMapOf<String, ProjectedDocMeta>()
        val roots = treeRepository.roots.value.map { RootInfo(it.rootId, it.name) }.ifEmpty {
            listRootsFromStore()
        }

        for (root in roots) {
            val rootId = root.rootId
            val tree = (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)?.tree
                ?: ReplicatedTree.load(
                    store = store,
                    keyPrefix = "roots/$rootId",
                    replicaId = peerId,
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                )
                ?: ReplicatedTree.load(
                    store = store,
                    keyPrefix = "roots/$rootId/tree",
                    replicaId = peerId,
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                )
                ?: continue

            lavaSynchronized(driverLock) {
                val treeProj = TreeProjection(driver = driver, rootId = rootId, userId = userId)
                treeProj.rebuildFromTree(tree)
            }
            collectDocMetaFromTree(rootId, tree, docMetaMap)
        }

        val allDocIds = scanAllDocIds(docMetaMap.keys)
        for (docId in allDocIds) {
            val docSeq = DocumentSequence.load(store, docId, peerId) ?: continue
            val meta = docMetaMap[docId]
            val rootId = meta?.rootId ?: ""
            val title = meta?.title ?: docId
            val docTypeId = meta?.docTypeId ?: "lava:type:markdown-ld"

            val alreadyProjected = lavaSynchronized(driverLock) {
                val treeProj = TreeProjection(driver = driver, rootId = rootId, userId = userId)
                treeProj.isAlreadyProjected(docId, docSeq.lamportClock)
            }
            if (alreadyProjected) {
                continue
            }

            val text = docSeq.text()
            projectDocument(
                docId = docId,
                rootId = rootId,
                title = title,
                text = text,
                lamport = docSeq.lamportClock,
                docTypeId = docTypeId,
            )
        }
        flush()
    }

    /**
     * Clear all projection tables in SQLite.
     */
    public fun clearAllTables(driver: SqlDriver) {
        val tables = listOf("tree_nodes", "documents", "projection_watermarks", "fts_documents", "ld_quads")
        for (table in tables) {
            try {
                driver.execute(identifier = null, sql = "DELETE FROM $table", parameters = 0)
            } catch (_: Exception) {
            }
        }
    }

    // --- Graph and Search Query Methods ---

    public fun search(query: String): List<SearchResult> {
        flush()
        return ftsProjection?.search(query) ?: emptyList()
    }

    public fun forwardConnections(subject: String): List<Quad> {
        flush()
        return quadStore?.forwardConnections(subject) ?: emptyList()
    }

    public fun backlinks(`object`: String): List<Quad> {
        flush()
        return quadStore?.backlinks(`object`) ?: emptyList()
    }

    public fun typedRelationships(subject: String): List<Quad> {
        flush()
        return quadStore?.typedRelationships(subject) ?: emptyList()
    }

    public fun allQuads(): List<Quad> {
        flush()
        return quadStore?.allQuads() ?: emptyList()
    }

    public fun quadsForDocument(docId: String): List<Quad> {
        flush()
        return quadStore?.quadsForDocument(docId) ?: emptyList()
    }

    public fun queryQuads(
        subject: String? = null,
        predicate: String? = null,
        `object`: String? = null,
        graph: String? = null,
        docId: String? = null,
    ): List<Quad> {
        flush()
        val all = if (docId != null) quadsForDocument(docId) else allQuads()
        return all.filter { quad ->
            (subject == null || quad.subject == subject) &&
                (predicate == null || quad.predicate == predicate) &&
                (`object` == null || quad.obj == `object`) &&
                (graph == null || quad.graph == graph)
        }
    }

    override fun close() = lavaSynchronized(driverLock) {
        isClosed = true
        docEventListenerCloseable?.close()
        treeEventsJob?.cancel()
        docEventsJob?.cancel()
        ftsProjection?.close()
        quadStore?.close()
        scope.cancel()
    }

    private suspend fun listRootsFromStore(): List<RootInfo> {
        val keys = store.list("roots/")
        val manifests = mutableListOf<RootInfo>()
        for (key in keys) {
            if (key.path.endsWith("/manifest.json")) {
                val bytes = store.read(key) ?: continue
                try {
                    val manifest = json.decodeFromString(RootManifest.serializer(), bytes.decodeToString())
                    manifests.add(RootInfo(manifest.rootId, manifest.name))
                } catch (_: Exception) {
                }
            }
        }
        return manifests.sortedBy { it.name }
    }

    private fun collectDocMetaFromTree(
        rootId: String,
        tree: ReplicatedTree<LavaNodeKind, LavaNodeMetadata>,
        metaMap: MutableMap<String, ProjectedDocMeta>,
    ) {
        for (nodeId in tree.allNodes()) {
            val kind = tree.getKind(nodeId) ?: continue
            val meta = tree.getMetadata(nodeId) ?: continue
            when (kind) {
                is LavaNodeKind.DocRef -> {
                    metaMap[kind.docId] = ProjectedDocMeta(
                        docId = kind.docId,
                        rootId = rootId,
                        title = meta.name,
                        docTypeId = kind.docTypeId,
                    )
                }
                is LavaNodeKind.DocAlias -> {
                    if (!metaMap.containsKey(kind.docId)) {
                        metaMap[kind.docId] = ProjectedDocMeta(
                            docId = kind.docId,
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

    private suspend fun scanAllDocIds(knownDocIds: Set<String>): Set<String> {
        val docIds = knownDocIds.toMutableSet()
        val docKeys = store.list("docs/")
        for (key in docKeys) {
            val parts = key.path.split("/")
            if (parts.size >= 2 && parts[0] == "docs" && parts[1].isNotBlank()) {
                docIds.add(parts[1])
            }
        }
        return docIds
    }

    public data class RootInfo(
        public val rootId: String,
        public val name: String,
    )

    private data class ProjectedDocMeta(
        val docId: String,
        val rootId: String,
        val title: String,
        val docTypeId: String,
    )
}
