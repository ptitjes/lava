package io.github.ptitjes.lava.core.repository

import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.document.Document
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.document.DocumentTypeHandler
import io.github.ptitjes.lava.core.document.DocumentTypeRegistry
import io.github.ptitjes.lava.core.document.text.TextRope
import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.format.mdld.QuadExtractor
import io.github.ptitjes.lava.core.projection.DocumentContent
import io.github.ptitjes.lava.core.projection.DocumentQuads
import io.github.ptitjes.lava.core.projection.FTS5SearchProjection
import io.github.ptitjes.lava.core.projection.QuadStoreProjection
import io.github.ptitjes.lava.core.projection.SearchResult
import io.github.ptitjes.lava.core.projection.TreeProjection
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.storage.loadDocumentByType
import io.github.ptitjes.lava.core.tree.LavaNodeKind
import io.github.ptitjes.lava.core.tree.LavaNodeMetadata
import io.github.ptitjes.lava.core.tree.LavaTreeStore
import io.github.ptitjes.lava.core.tree.ReplicatedTree
import io.github.ptitjes.lava.core.tree.RootManifest
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.core.util.defaultSqliteDispatcher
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
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update

/**
 * Reactive unified projection pipeline that processes [TreeChangeEvent] and [DocumentChangeEvent]
 * streams, updating SQLite projection watermarks, the FTS5 full-text index, and the Quad Store.
 *
 * Incremental event projection and [rebuildAll] share the exact same projection code paths.
 */
@OptIn(ExperimentalAtomicApi::class)
@SingleIn(AppScope::class)
public class ProjectionPipeline(
    public val store: DurableStore,
    public val treeStore: TreeStore,
    public val documentStore: DocumentStore,
    public val projectionDriver: SqlDriver? = null,
    public val peerId: String = "peer-default",
    public val userId: String = peerId,
    private val typeRegistry: io.github.ptitjes.lava.core.document.DocumentTypeRegistry =
        DocumentTypeRegistry.INSTANCE,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val sqliteDispatcher: CoroutineDispatcher = defaultSqliteDispatcher,
    public val scope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher),
) : AutoCloseable {

    @Inject
    public constructor(
        store: DurableStore,
        treeStore: TreeStore,
        documentStore: DocumentStore,
        projectionDriver: SqlDriver?,
        peerId: String,
        typeRegistry: io.github.ptitjes.lava.core.document.DocumentTypeRegistry,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = store,
        treeStore = treeStore,
        documentStore = documentStore,
        projectionDriver = projectionDriver,
        peerId = peerId,
        userId = peerId,
        typeRegistry = typeRegistry,
        dispatcher = dispatcher,
        sqliteDispatcher = defaultSqliteDispatcher,
    )

    public constructor(
        store: DurableStore,
        treeStore: TreeStore,
        documentStore: DocumentStore,
        projectionDriver: SqlDriver?,
        peerId: String,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = store,
        treeStore = treeStore,
        documentStore = documentStore,
        projectionDriver = projectionDriver,
        peerId = peerId,
        userId = peerId,
        typeRegistry = DocumentTypeRegistry.INSTANCE,
        dispatcher = dispatcher,
        sqliteDispatcher = defaultSqliteDispatcher,
    )

    private val json = Json { ignoreUnknownKeys = true }

    init {
        projectionDriver?.let { driver ->
            scope.launch(sqliteDispatcher) {
                runSuspendCatching {
                    TreeProjection.createTablesOnDispatcher(driver)
                }
            }
        }
    }

    public val ftsProjection: FTS5SearchProjection? = projectionDriver?.let { driver ->
        FTS5SearchProjection(driver = driver, scope = scope, sqliteDispatcher = sqliteDispatcher)
    }

    public val quadStore: QuadStoreProjection? = projectionDriver?.let { driver ->
        QuadStoreProjection(driver = driver, scope = scope, sqliteDispatcher = sqliteDispatcher)
    }

    private val inMemoryDocs = AtomicReference<Map<String, DocumentContent>>(emptyMap())
    private val inMemoryQuads = AtomicReference<Map<String, List<Quad>>>(emptyMap())

    private fun updateInMemoryTitle(docId: String, title: String) {
        inMemoryDocs.update { current ->
            val existing = current[docId]
            if (existing != null) {
                current + (docId to existing.copy(title = title))
            } else {
                current +
                    (docId to
                        DocumentContent(docId = docId, rootId = "", title = title, content = ""))
            }
        }
    }

    private fun searchInMemory(query: String): List<SearchResult> {
        val terms = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (terms.isEmpty()) return emptyList()
        val results = mutableListOf<SearchResult>()
        for (doc in inMemoryDocs.load().values) {
            val matchesAll = terms.all { term ->
                doc.content.contains(term, ignoreCase = true) ||
                    doc.title.contains(term, ignoreCase = true)
            }
            if (matchesAll) {
                val firstTerm = terms.first()
                val snippetSource =
                    if (doc.content.contains(firstTerm, ignoreCase = true)) doc.content
                    else doc.title
                val highlighted =
                    snippetSource.replace(
                        Regex("(?i)(${Regex.escape(firstTerm)})"),
                        "[HIGHLIGHT]$1[/HIGHLIGHT]",
                    )
                results.add(
                    SearchResult(
                        docId = doc.docId,
                        rootId = doc.rootId.ifEmpty { null },
                        title = doc.title,
                        rank = -1.0,
                        snippet = highlighted,
                    ),
                )
            }
        }
        return results
    }

    private var treeEventsJob: Job? = null
    private var docEventsJob: Job? = null
    @kotlin.concurrent.Volatile private var isClosed: Boolean = false

    init {
        // Subscribe reactively to TreeStore.treeEvents with CoroutineStart.UNDISPATCHED
        treeEventsJob =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                treeStore.treeEvents.collect { event ->
                    if (!isClosed) {
                        runSuspendCatching { handleTreeEvent(event) }
                    }
                }
            }

        // Subscribe reactively to DocumentStore.documentEvents with CoroutineStart.UNDISPATCHED
        docEventsJob =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                documentStore.documentEvents.collect { event ->
                    if (!isClosed) {
                        runSuspendCatching { handleDocumentEvent(event) }
                    }
                }
            }
    }

    /** Handle an incoming [TreeChangeEvent] reactively. */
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
            is TreeChangeEvent.NodeDeleted -> {
                // Node deletion
            }
            is TreeChangeEvent.RootsChanged -> {
                // Roots changed
            }
        }
    }

    /** Handle an incoming [DocumentChangeEvent] reactively. */
    public suspend fun handleDocumentEvent(event: DocumentChangeEvent) {
        when (event) {
            is DocumentChangeEvent.ContentChanged -> {
                queueDocumentProjectionFromEvent(event)
            }
            is DocumentChangeEvent.TitleChanged -> {
                val liveText =
                    documentStore.peekDocument(event.docId)?.currentRope?.text()
                        ?: event.markdownText
                if (liveText.isNotEmpty()) {
                    queueDocumentProjection(
                        docId = event.docId,
                        rootId = event.rootId ?: "",
                        title = event.newTitle,
                        text = liveText,
                        lamport = 0L,
                    )
                } else {
                    updateInMemoryTitle(event.docId, event.newTitle)
                    ftsProjection?.queueTitleUpdate(event.docId, event.newTitle)
                }
            }
        }
    }

    /** Project a tree node into SQLite `tree_nodes` and `projection_watermarks`. */
    public suspend fun projectNode(
        rootId: String,
        node: TreeNodeItemState,
        causalWatermark: Long = 1L,
    ): Unit =
        withContext(sqliteDispatcher) {
            if (isClosed) return@withContext
            val driver = projectionDriver ?: return@withContext
            val treeProj =
                TreeProjection(
                    driver = driver,
                    rootId = rootId,
                    userId = userId,
                    sqliteDispatcher = sqliteDispatcher,
                )
            when (node) {
                is TreeNodeItemState.Folder -> {
                    treeProj.upsertNodeOnDispatcher(
                        nodeId = node.nodeId,
                        parentNodeId = node.parentId,
                        name = node.name,
                        type = "folder",
                        targetDocId = null,
                        docTypeId = null,
                        sortOrder = node.sortOrder,
                        updatedAt = 0L,
                    )
                    treeProj.upsertWatermarkOnDispatcher(
                        entityId = node.nodeId,
                        lamportTimestamp = causalWatermark,
                        stateHash = "node:${node.nodeId}:${node.name}".hashCode().toString(),
                    )
                }
                is TreeNodeItemState.DocRef -> {
                    treeProj.upsertNodeOnDispatcher(
                        nodeId = node.nodeId,
                        parentNodeId = node.parentId,
                        name = node.name,
                        type = "doc_ref",
                        targetDocId = node.docId,
                        docTypeId = node.docTypeId,
                        sortOrder = node.sortOrder,
                        updatedAt = 0L,
                    )
                    treeProj.upsertWatermarkOnDispatcher(
                        entityId = node.nodeId,
                        lamportTimestamp = causalWatermark,
                        stateHash = "node:${node.nodeId}:${node.name}".hashCode().toString(),
                    )
                }
                is TreeNodeItemState.DocAlias -> {
                    treeProj.upsertNodeOnDispatcher(
                        nodeId = node.nodeId,
                        parentNodeId = node.parentId,
                        name = node.name,
                        type = "doc_alias",
                        targetDocId = node.docId,
                        docTypeId = node.docTypeId,
                        sortOrder = node.sortOrder,
                        updatedAt = 0L,
                    )
                    treeProj.upsertWatermarkOnDispatcher(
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
            val lavaTree = treeStore as? LavaTreeStore
            val root = lavaTree?.getInternalRootForTesting(rootId)
            val liveNode = root?.let {
                lavaTree.buildTreeNodesFromRoot(it).firstOrNull { n -> n.nodeId == nodeId }
            }
            if (liveNode != null) {
                projectNode(rootId, liveNode, causalWatermark.toLong())
            } else {
                withContext(sqliteDispatcher) {
                    val treeProj =
                        TreeProjection(
                            driver = driver,
                            rootId = rootId,
                            userId = userId,
                            sqliteDispatcher = sqliteDispatcher,
                        )
                    val typeStr = if (docId != null) "doc_ref" else "folder"
                    treeProj.upsertNodeOnDispatcher(
                        nodeId = nodeId,
                        parentNodeId = null,
                        name = name,
                        type = typeStr,
                        targetDocId = docId,
                        docTypeId = if (docId != null) "lava:type:markdown-ld" else null,
                        sortOrder = 0.0,
                        updatedAt = 0L,
                    )
                    treeProj.upsertWatermarkOnDispatcher(
                        entityId = nodeId,
                        lamportTimestamp = causalWatermark.toLong(),
                        stateHash = "node:$nodeId:$name".hashCode().toString(),
                    )
                }
            }
        }

        if (docId != null && title != null) {
            val loadedText =
                documentStore.peekDocument(docId)?.currentRope?.text()
                    ?: runSuspendCatching { documentStore.readDocumentText(docId) }.getOrDefault("")
            val text = documentStore.peekDocument(docId)?.currentRope?.text() ?: loadedText
            if (text.isNotEmpty()) {
                projectDocument(
                    docId = docId,
                    rootId = rootId,
                    title = title,
                    text = text,
                    lamport = causalWatermark.toLong(),
                )
            } else {
                updateInMemoryTitle(docId, title)
            }
        }
    }

    /** Project a newly created DocRef node. */
    public suspend fun projectDocRefCreated(
        rootId: String,
        nodeId: String,
        docId: String,
        title: String,
    ) {
        val driver = projectionDriver
        if (driver != null) {
            val lavaTree = treeStore as? LavaTreeStore
            val root = lavaTree?.getInternalRootForTesting(rootId)
            val liveNode = root?.let {
                lavaTree.buildTreeNodesFromRoot(it).firstOrNull { n -> n.nodeId == nodeId }
            }
            if (liveNode != null) {
                projectNode(rootId, liveNode, 1L)
            } else {
                withContext(sqliteDispatcher) {
                    val treeProj =
                        TreeProjection(
                            driver = driver,
                            rootId = rootId,
                            userId = userId,
                            sqliteDispatcher = sqliteDispatcher,
                        )
                    treeProj.upsertNodeOnDispatcher(
                        nodeId = nodeId,
                        parentNodeId = null,
                        name = title,
                        type = "doc_ref",
                        targetDocId = docId,
                        docTypeId = "lava:type:markdown-ld",
                        sortOrder = 0.0,
                        updatedAt = 0L,
                    )
                    treeProj.upsertWatermarkOnDispatcher(
                        entityId = nodeId,
                        lamportTimestamp = 1L,
                        stateHash = "node:$nodeId:$title".hashCode().toString(),
                    )
                }
            }
        }

        val loadedText =
            documentStore.peekDocument(docId)?.currentRope?.text()
                ?: runSuspendCatching { documentStore.readDocumentText(docId) }.getOrDefault("")
        val text = documentStore.peekDocument(docId)?.currentRope?.text() ?: loadedText
        if (text.isNotEmpty()) {
            projectDocument(
                docId = docId,
                rootId = rootId,
                title = title,
                text = text,
                lamport = 1L,
            )
        } else {
            updateInMemoryTitle(docId, title)
            projectionDriver?.let { drv ->
                withContext(sqliteDispatcher) {
                    if (isClosed) return@withContext
                    val treeProj =
                        TreeProjection(
                            driver = drv,
                            rootId = rootId,
                            userId = userId,
                            sqliteDispatcher = sqliteDispatcher,
                        )
                    treeProj.upsertDocumentOnDispatcher(
                        docId = docId,
                        docTypeId = "lava:type:markdown-ld",
                        title = title,
                        versionLamport = 1L,
                        updatedAt = 0L,
                    )
                }
            }
        }
    }

    private data class ExtractedPrimaryMetadata(
        val primarySubject: String?,
        val primaryType: String?,
        val primaryLabel: String?,
        val primaryComment: String?,
    )

    /**
     * Queue hot-path document projection directly from [DocumentChangeEvent.ContentChanged] using
     * pre-extracted `plainText` and `quads` from the live rope when available.
     */
    private fun queueDocumentProjectionFromEvent(event: DocumentChangeEvent.ContentChanged) {
        if (isClosed) return
        val docId = event.docId
        val rootId = event.rootId ?: ""
        val title = event.title
        val lamport = event.causalWatermark.toLong()
        val docTypeId = event.docTypeId

        val liveDoc = documentStore.peekDocument(docId)
        @Suppress("UNCHECKED_CAST")
        val handler =
            typeRegistry.handlerFor(docTypeId)
                    as
                    DocumentTypeHandler<
                            Document<
                                    *,
                                    out TextRope<*>,
                                    *,
                                    >,
                            >
        val projData =
            if (liveDoc != null) {
                handler.extractProjection(docId, liveDoc, event.quads)
            } else {
                handler.extractProjectionFromText(
                    docId,
                    event.markdownText.ifBlank { event.plainText },
                    event.quads,
                    peerId,
                )
            }

        val inMem = inMemoryDocs.load()[docId]
        val resolvedRootId = if (rootId.isNotBlank()) rootId else inMem?.rootId ?: ""
        val resolvedTitle =
            if (title.isNotBlank() && title != docId) title else inMem?.title ?: title

        applyQueuedProjection(
            docId = docId,
            rootId = resolvedRootId,
            title = resolvedTitle,
            ftsContent = projData.ftsContent,
            quads = projData.quads,
            meta =
                ExtractedPrimaryMetadata(
                    primarySubject = projData.primarySubject,
                    primaryType = projData.primaryType,
                    primaryLabel = projData.primaryLabel,
                    primaryComment = projData.primaryComment,
                ),
            lamport = lamport,
            docTypeId = docTypeId,
        )
    }

    /**
     * Synchronously queues FTS5 and QuadStore updates in memory and schedules SQLite document
     * metadata upsert on [sqliteDispatcher].
     */
    private fun queueDocumentProjection(
        docId: String,
        rootId: String,
        title: String,
        text: String,
        lamport: Long,
        docTypeId: String = DocTypeIds.MARKDOWN_LD,
    ) {
        if (isClosed) return
        val liveDoc = documentStore.peekDocument(docId)
        @Suppress("UNCHECKED_CAST")
        val handler =
            typeRegistry.handlerFor(docTypeId)
                    as
                    DocumentTypeHandler<
                            Document<
                                    *,
                                    out TextRope<*>,
                                    *,
                                    >,
                            >
        val projData =
            if (liveDoc != null) {
                handler.extractProjection(docId, liveDoc)
            } else {
                handler.extractProjectionFromText(docId, text, emptyList(), peerId)
            }

        val inMem = inMemoryDocs.load()[docId]
        val resolvedRootId = if (rootId.isNotBlank()) rootId else inMem?.rootId ?: ""
        val resolvedTitle =
            if (title.isNotBlank() && title != docId) title else inMem?.title ?: title

        applyQueuedProjection(
            docId = docId,
            rootId = resolvedRootId,
            title = resolvedTitle,
            ftsContent = projData.ftsContent,
            quads = projData.quads,
            meta =
                ExtractedPrimaryMetadata(
                    primarySubject = projData.primarySubject,
                    primaryType = projData.primaryType,
                    primaryLabel = projData.primaryLabel,
                    primaryComment = projData.primaryComment,
                ),
            lamport = lamport,
            docTypeId = docTypeId,
        )
    }

    private fun applyQueuedProjection(
        docId: String,
        rootId: String,
        title: String,
        ftsContent: String,
        quads: List<Quad>,
        meta: ExtractedPrimaryMetadata,
        lamport: Long,
        docTypeId: String,
    ) {
        inMemoryDocs.update { current ->
            current +
                (docId to
                    DocumentContent(
                        docId = docId,
                        rootId = rootId,
                        title = title,
                        content = ftsContent,
                    ))
        }
        inMemoryQuads.update { current ->
            current + (docId to quads)
        }

        ftsProjection?.queueUpdate(
            docId = docId,
            rootId = rootId,
            title = title,
            content = ftsContent,
        )

        quadStore?.queueQuads(
            docId = docId,
            quads = quads,
        )

        projectionDriver?.let { driver ->
            scope.launch(sqliteDispatcher) {
                if (isClosed) return@launch
                runSuspendCatching {
                    val treeProj =
                        TreeProjection(
                            driver = driver,
                            rootId = rootId,
                            userId = userId,
                            sqliteDispatcher = sqliteDispatcher,
                        )
                    treeProj.upsertDocumentOnDispatcher(
                        docId = docId,
                        docTypeId = docTypeId,
                        title = title,
                        primarySubject = meta.primarySubject,
                        primaryType = meta.primaryType,
                        primaryLabel = meta.primaryLabel,
                        primaryComment = meta.primaryComment,
                        versionLamport = lamport,
                        updatedAt = 0L,
                    )

                    val docStateHash =
                        "doc:$docId:$title:${ftsContent.hashCode()}:${quads.hashCode()}"
                            .hashCode()
                            .toString()
                    treeProj.upsertWatermarkOnDispatcher(
                        entityId = docId,
                        lamportTimestamp = lamport,
                        stateHash = docStateHash,
                    )
                }
            }
        }
    }

    /**
     * Unified document projection implementation used for both incremental updates and rebuilds.
     */
    public suspend fun projectDocument(
        docId: String,
        rootId: String,
        title: String,
        text: String,
        lamport: Long,
        docTypeId: String = DocTypeIds.MARKDOWN_LD,
    ) {
        if (isClosed) return
        val liveDoc = documentStore.peekDocument(docId)
        @Suppress("UNCHECKED_CAST")
        val handler =
            typeRegistry.handlerFor(docTypeId)
                    as
                    DocumentTypeHandler<
                            Document<
                                    *,
                                    out TextRope<*>,
                                    *,
                                    >,
                            >
        val projData =
            if (liveDoc != null) {
                handler.extractProjection(docId, liveDoc)
            } else {
                val rawText =
                    runSuspendCatching { documentStore.readDocumentText(docId) }
                        .getOrNull()
                        ?.ifEmpty { null } ?: text
                handler.extractProjectionFromText(docId, rawText, emptyList(), peerId)
            }
        val ftsContent = projData.ftsContent
        val quads = projData.quads
        val meta =
            ExtractedPrimaryMetadata(
                primarySubject = projData.primarySubject,
                primaryType = projData.primaryType,
                primaryLabel = projData.primaryLabel,
                primaryComment = projData.primaryComment,
            )

        inMemoryDocs.update { current ->
            current +
                (docId to
                    DocumentContent(
                        docId = docId,
                        rootId = rootId,
                        title = title,
                        content = ftsContent,
                    ))
        }
        inMemoryQuads.update { current ->
            current + (docId to quads)
        }

        ftsProjection?.queueUpdate(
            docId = docId,
            rootId = rootId,
            title = title,
            content = ftsContent,
        )

        quadStore?.queueQuads(
            docId = docId,
            quads = quads,
        )

        projectionDriver?.let { driver ->
            withContext(sqliteDispatcher) {
                if (isClosed) return@withContext
                val treeProj =
                    TreeProjection(
                        driver = driver,
                        rootId = rootId,
                        userId = userId,
                        sqliteDispatcher = sqliteDispatcher,
                    )
                treeProj.upsertDocumentOnDispatcher(
                    docId = docId,
                    docTypeId = docTypeId,
                    title = title,
                    primarySubject = meta.primarySubject,
                    primaryType = meta.primaryType,
                    primaryLabel = meta.primaryLabel,
                    primaryComment = meta.primaryComment,
                    versionLamport = lamport,
                    updatedAt = 0L,
                )

                val docStateHash =
                    "doc:$docId:$title:${ftsContent.hashCode()}:${quads.hashCode()}"
                        .hashCode()
                        .toString()
                treeProj.upsertWatermarkOnDispatcher(
                    entityId = docId,
                    lamportTimestamp = lamport,
                    stateHash = docStateHash,
                )
            }
        }
    }

    /**
     * Flush all pending projection batches (FTS5 debounced queue and Quad Store debounced queue).
     */
    public suspend fun flush() {
        documentStore.flush()
        ftsProjection?.flush()
        quadStore?.flush()
    }

    /** Full index reconstruction sharing the exact same projection paths. */
    public suspend fun rebuildAll(): Unit =
        withContext(dispatcher) {
            flush()
            val driver = projectionDriver

            val docMetaMap = mutableMapOf<String, ProjectedDocMeta>()

            // 1. Rebuild Tree Projections from roots
            val roots =
                treeStore.roots.value
                    .map { RootInfo(it.rootId, it.name) }
                    .ifEmpty {
                        listRootsFromStore()
                    }

            val loadedTrees = mutableMapOf<String, ReplicatedTree<LavaNodeKind, LavaNodeMetadata>>()
            for (root in roots) {
                val rootId = root.rootId
                val tree =
                    (treeStore as? LavaTreeStore)?.getInternalRootForTesting(rootId)?.tree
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
            val ftsDocuments = mutableListOf<DocumentContent>()
            val quadDocuments = mutableListOf<DocumentQuads>()
            val docUpserts = mutableListOf<suspend () -> Unit>()

            for (docId in allDocIds) {
                val meta = docMetaMap[docId]
                val rootId = meta?.rootId ?: ""
                val title = meta?.title ?: docId
                val docTypeId = meta?.docTypeId ?: DocTypeIds.MARKDOWN_LD
                val loadedDoc = loadDocumentByType(store, docId, docTypeId, peerId)
                val lamport = loadedDoc?.lamportClock ?: 0L

                val liveDoc = documentStore.peekDocument(docId)
                @Suppress("UNCHECKED_CAST")
                val handler =
                    typeRegistry.handlerFor(docTypeId)
                            as
                            DocumentTypeHandler<
                                    Document<
                                            *,
                                            out TextRope<*>,
                                            *,
                                            >,
                                    >
                val projData =
                    if (liveDoc != null) {
                        handler.extractProjection(docId, liveDoc)
                    } else if (loadedDoc != null) {
                        handler.extractProjection(docId, loadedDoc)
                    } else {
                        val rawText =
                            store.read(DurableStoreKeys.docText(docId))?.decodeToString()
                                ?: documentStore.readDocumentText(docId)
                        handler.extractProjectionFromText(docId, rawText, emptyList(), peerId)
                    }
                val ftsText = projData.ftsContent
                val quads = projData.quads
                val primaryMeta =
                    ExtractedPrimaryMetadata(
                        primarySubject = projData.primarySubject,
                        primaryType = projData.primaryType,
                        primaryLabel = projData.primaryLabel,
                        primaryComment = projData.primaryComment,
                    )

                if (driver != null) {
                    val docStateHash =
                        "doc:$docId:$title:${ftsText.hashCode()}:${quads.hashCode()}"
                            .hashCode()
                            .toString()
                    docUpserts.add {
                        val treeProj =
                            TreeProjection(
                                driver = driver,
                                rootId = rootId,
                                userId = userId,
                                sqliteDispatcher = sqliteDispatcher,
                            )
                        treeProj.upsertDocumentOnDispatcher(
                            docId = docId,
                            docTypeId = docTypeId,
                            title = title,
                            primarySubject = primaryMeta.primarySubject,
                            primaryType = primaryMeta.primaryType,
                            primaryLabel = primaryMeta.primaryLabel,
                            primaryComment = primaryMeta.primaryComment,
                            versionLamport = lamport,
                            updatedAt = 0L,
                        )
                        treeProj.upsertWatermarkOnDispatcher(
                            entityId = docId,
                            lamportTimestamp = lamport,
                            stateHash = docStateHash,
                        )
                    }
                }

                ftsDocuments.add(
                    DocumentContent(
                        docId = docId,
                        rootId = rootId,
                        title = title,
                        content = ftsText,
                    ),
                )
                if (quads.isNotEmpty()) {
                    quadDocuments.add(DocumentQuads(docId = docId, quads = quads))
                }
            }

            inMemoryDocs.store(ftsDocuments.associateBy { it.docId })
            inMemoryQuads.store(quadDocuments.associate { it.docId to it.quads })

            if (driver != null) {
                withContext(sqliteDispatcher) {
                    TreeProjection.createTablesOnDispatcher(driver)
                    clearAllTablesOnDispatcher(driver)

                    for ((rootId, tree) in loadedTrees) {
                        val treeProj =
                            TreeProjection(
                                driver = driver,
                                rootId = rootId,
                                userId = userId,
                                sqliteDispatcher = sqliteDispatcher,
                            )
                        treeProj.rebuildFromTreeOnDispatcher(tree)
                    }

                    for (upsert in docUpserts) {
                        upsert()
                    }

                    ftsProjection?.rebuildFromDocumentsOnDispatcher(ftsDocuments)
                    quadStore?.rebuildFromDocumentsOnDispatcher(quadDocuments)
                }
            }
        }

    /**
     * Incrementally catch up derived SQLite tables from authoritative CRDT snapshots in [store].
     */
    public suspend fun catchUp(): Unit =
        withContext(dispatcher) {
            val driver = projectionDriver
            if (driver != null) {
                TreeProjection.createTables(driver, sqliteDispatcher)
            }

            val docMetaMap = mutableMapOf<String, ProjectedDocMeta>()
            val roots =
                treeStore.roots.value
                    .map { RootInfo(it.rootId, it.name) }
                    .ifEmpty {
                        listRootsFromStore()
                    }

            for (root in roots) {
                val rootId = root.rootId
                val tree =
                    (treeStore as? LavaTreeStore)?.getInternalRootForTesting(rootId)?.tree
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

                if (driver != null) {
                    val treeProj =
                        TreeProjection(
                            driver = driver,
                            rootId = rootId,
                            userId = userId,
                            sqliteDispatcher = sqliteDispatcher,
                        )
                    treeProj.rebuildFromTree(tree)
                }
                collectDocMetaFromTree(rootId, tree, docMetaMap)
            }

            val allDocIds = scanAllDocIds(docMetaMap.keys)
            for (docId in allDocIds) {
                val meta = docMetaMap[docId]
                val rootId = meta?.rootId ?: ""
                val title = meta?.title ?: docId
                val docTypeId = meta?.docTypeId ?: DocTypeIds.MARKDOWN_LD
                val doc = loadDocumentByType(store, docId, docTypeId, peerId) ?: continue

                if (driver != null) {
                    val treeProj =
                        TreeProjection(
                            driver = driver,
                            rootId = rootId,
                            userId = userId,
                            sqliteDispatcher = sqliteDispatcher,
                        )
                    val alreadyProjected = treeProj.isAlreadyProjected(docId, doc.lamportClock)
                    if (alreadyProjected) {
                        continue
                    }
                }

                @Suppress("UNCHECKED_CAST")
                val handler =
                    typeRegistry.handlerFor(docTypeId)
                            as
                            DocumentTypeHandler<
                                    Document<
                                            *,
                                            out TextRope<*>,
                                            *,
                                            >,
                                    >
                val text = handler.serializeToText(doc)
                projectDocument(
                    docId = docId,
                    rootId = rootId,
                    title = title,
                    text = text,
                    lamport = doc.lamportClock,
                    docTypeId = docTypeId,
                )
            }
            flush()
        }

    /** Clear all projection tables in SQLite. */
    public suspend fun clearAllTables(driver: SqlDriver): Unit =
        withContext(sqliteDispatcher) {
            clearAllTablesOnDispatcher(driver)
        }

    private fun clearAllTablesOnDispatcher(driver: SqlDriver) {
        val tables =
            listOf("tree_nodes", "documents", "projection_watermarks", "fts_documents", "ld_quads")
        for (table in tables) {
            try {
                driver.execute(identifier = null, sql = "DELETE FROM $table", parameters = 0)
            } catch (_: Exception) {}
        }
    }

    // --- Graph and Search Query Methods ---

    public suspend fun search(query: String): List<SearchResult> {
        flush()
        return ftsProjection?.search(query) ?: searchInMemory(query)
    }

    public suspend fun forwardConnections(subject: String): List<Quad> {
        flush()
        val quads = quadStore?.forwardConnections(subject)
        val expanded = QuadExtractor.expandCurieOrIri(subject, QuadExtractor.BUILT_IN_PREFIXES, "")
        val inMem =
            inMemoryQuads.load().values.flatten().filter {
                it.subject == subject || it.subject == expanded
            }
        return if (quads.isNullOrEmpty()) inMem else quads
    }

    public suspend fun backlinks(`object`: String): List<Quad> {
        flush()
        val quads = quadStore?.backlinks(`object`)
        val expanded = QuadExtractor.expandCurieOrIri(`object`, QuadExtractor.BUILT_IN_PREFIXES, "")
        val inMem =
            inMemoryQuads.load().values.flatten().filter {
                it.obj == `object` || it.obj == expanded
            }
        return if (quads.isNullOrEmpty()) inMem else quads
    }

    public suspend fun typedRelationships(subject: String): List<Quad> {
        flush()
        return quadStore?.typedRelationships(subject)
            ?: inMemoryQuads.load().values.flatten().filter {
                it.subject == subject &&
                    it.predicate == "http://www.w3.org/1999/02/22-rdf-syntax-ns#type"
            }
    }

    public suspend fun allQuads(): List<Quad> {
        flush()
        return quadStore?.allQuads() ?: inMemoryQuads.load().values.flatten()
    }

    public suspend fun quadsForDocument(docId: String): List<Quad> {
        flush()
        return quadStore?.quadsForDocument(docId) ?: inMemoryQuads.load()[docId].orEmpty()
    }

    public suspend fun queryQuads(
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

    override fun close() {
        if (isClosed) return
        isClosed = true
        treeEventsJob?.cancel()
        treeEventsJob = null
        docEventsJob?.cancel()
        docEventsJob = null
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
                    val manifest =
                        json.decodeFromString(RootManifest.serializer(), bytes.decodeToString())
                    manifests.add(RootInfo(manifest.rootId, manifest.name))
                } catch (_: Exception) {}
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
                    metaMap[kind.docId] =
                        ProjectedDocMeta(
                            docId = kind.docId,
                            rootId = rootId,
                            title = meta.name,
                            docTypeId = kind.docTypeId,
                        )
                }
                is LavaNodeKind.DocAlias -> {
                    if (!metaMap.containsKey(kind.docId)) {
                        metaMap[kind.docId] =
                            ProjectedDocMeta(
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
