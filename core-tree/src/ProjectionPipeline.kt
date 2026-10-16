@file:Suppress(
    "TooManyFunctions",
    "LongMethod",
    "CyclomaticComplexMethod",
    "LargeClass",
    "DestructuringDeclarationWithTooManyEntries",
)

package io.github.ptitjes.lava.core.tree

import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.document.DocumentChangeEvent
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.document.DocumentTypeHandler
import io.github.ptitjes.lava.core.document.DocumentTypeRegistry
import io.github.ptitjes.lava.core.document.loadDocumentByType
import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.format.mdld.QuadExtractor
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.di.CoreConfig
import io.github.ptitjes.lava.core.foundation.di.CoreLifecycle
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.storage.DurableStore
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.foundation.toDocId
import io.github.ptitjes.lava.core.foundation.toDocTypeId
import io.github.ptitjes.lava.core.foundation.toRootId
import io.github.ptitjes.lava.core.foundation.util.defaultSqliteDispatcher
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.text.Document
import io.github.ptitjes.lava.core.text.TextRope
import io.github.ptitjes.lava.core.tree.projection.DocumentContent
import io.github.ptitjes.lava.core.tree.projection.DocumentQuads
import io.github.ptitjes.lava.core.tree.projection.FTS5SearchProjection
import io.github.ptitjes.lava.core.tree.projection.QuadStoreProjection
import io.github.ptitjes.lava.core.tree.projection.SearchResult
import io.github.ptitjes.lava.core.tree.projection.TreeProjection
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlin.jvm.JvmName
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.ReplicaId

/**
 * Reactive unified projection pipeline that processes [TreeChangeEvent] and [DocumentChangeEvent]
 * streams, updating SQLite projection watermarks, the FTS5 full-text index, and the Quad Store.
 *
 * Incremental event projection and [rebuildAll] share the exact same projection code paths.
 */
@OptIn(ExperimentalAtomicApi::class)
@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<ProjectionService>())
public class ProjectionPipeline(
    public val store: DurableStore,
    public val treeStore: TreeStore,
    override val documentStore: DocumentStore,
    override val projectionDriver: SqlDriver? = null,
    public val peerId: ReplicaId = ReplicaId("peer-default"),
    public val userId: String = peerId.value,
    private val typeRegistry: io.github.ptitjes.lava.core.document.DocumentTypeRegistry =
        DocumentTypeRegistry.INSTANCE,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val sqliteDispatcher: CoroutineDispatcher = defaultSqliteDispatcher,
    public val scope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher),
    lifecycle: CoreLifecycle = CoreLifecycle(),
) : ProjectionService, AutoCloseable {

    @Inject
    public constructor(
        store: DurableStore,
        treeStore: TreeStore,
        documentStore: DocumentStore,
        projectionDriver: SqlDriver?,
        peerId: ReplicaId,
        typeRegistry: io.github.ptitjes.lava.core.document.DocumentTypeRegistry,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        config: CoreConfig = CoreConfig(),
        lifecycle: CoreLifecycle = CoreLifecycle(),
    ) : this(
        store = store,
        treeStore = treeStore,
        documentStore = documentStore,
        projectionDriver = projectionDriver,
        peerId = peerId,
        userId = config.userId ?: peerId.value,
        typeRegistry = typeRegistry,
        dispatcher = dispatcher,
        sqliteDispatcher = config.sqliteDispatcher,
        lifecycle = lifecycle,
    )

    public constructor(
        store: DurableStore,
        treeStore: TreeStore,
        documentStore: DocumentStore,
        projectionDriver: SqlDriver?,
        peerId: ReplicaId,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = store,
        treeStore = treeStore,
        documentStore = documentStore,
        projectionDriver = projectionDriver,
        peerId = peerId,
        userId = peerId.value,
        typeRegistry = DocumentTypeRegistry.INSTANCE,
        dispatcher = dispatcher,
        sqliteDispatcher = defaultSqliteDispatcher,
    )

    private val json = Json { ignoreUnknownKeys = true }

    init {
        lifecycle.registerCloseable { close() }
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

    private val inMemoryDocs = AtomicReference<Map<DocId, DocumentContent>>(emptyMap())
    private val inMemoryQuads = AtomicReference<Map<DocId, List<Quad>>>(emptyMap())

    private fun updateInMemoryTitle(docId: DocId, title: String) {
        inMemoryDocs.update { current ->
            val existing = current[docId]
            if (existing != null) {
                current + (docId to existing.copy(title = title))
            } else {
                current +
                    (docId to
                        DocumentContent(
                            docId = docId,
                            rootId = RootId(""),
                            title = title,
                            content = "",
                        ))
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
                        rootId = if (doc.rootId.value.isEmpty()) null else doc.rootId,
                        title = doc.title,
                        rank = -1.0,
                        snippet = highlighted,
                    ),
                )
            }
        }
        return results
    }

    private sealed interface PipelineCommand {
        data class Tree(val event: TreeChangeEvent) : PipelineCommand

        data class Doc(val event: DocumentChangeEvent) : PipelineCommand

        data class CatchUp(val ack: CompletableDeferred<Unit>) : PipelineCommand

        data class Flush(val ack: CompletableDeferred<Unit>) : PipelineCommand
    }

    private val commandChannel = Channel<PipelineCommand>(Channel.UNLIMITED)
    private var processorJob: Job? = null
    private var treeEventsJob: Job? = null
    private var docEventsJob: Job? = null
    @kotlin.concurrent.Volatile private var isClosed: Boolean = false

    init {
        processorJob =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                for (cmd in commandChannel) {
                    when (cmd) {
                        is PipelineCommand.Tree ->
                            if (!isClosed) {
                                runSuspendCatching { handleTreeEvent(cmd.event) }
                            }
                        is PipelineCommand.Doc ->
                            if (!isClosed) {
                                runSuspendCatching { handleDocumentEvent(cmd.event) }
                            }
                        is PipelineCommand.CatchUp -> {
                            try {
                                if (!isClosed) {
                                    runSuspendCatching { catchUpInternal() }
                                }
                            } finally {
                                cmd.ack.complete(Unit)
                            }
                        }
                        is PipelineCommand.Flush -> cmd.ack.complete(Unit)
                    }
                }
            }

        // Subscribe reactively to TreeStore.treeEvents with CoroutineStart.UNDISPATCHED
        treeEventsJob =
            scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                treeStore.treeEvents.collect { event ->
                    if (!isClosed) {
                        commandChannel.trySend(PipelineCommand.Tree(event))
                    }
                }
            }

        // Subscribe reactively to DocumentStore.documentEvents with CoroutineStart.UNDISPATCHED
        docEventsJob =
            scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                documentStore.documentEvents.collect { event ->
                    if (!isClosed) {
                        commandChannel.trySend(PipelineCommand.Doc(event))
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
                    (documentStore.peekDocument(event.docId)?.currentView as? TextRope<*>)?.text()
                        ?: event.markdownText
                if (liveText.isNotEmpty()) {
                    queueDocumentProjection(
                        docId = event.docId,
                        rootId = event.rootId ?: RootId(""),
                        title = event.newTitle,
                        text = liveText,
                        lamport = 0L,
                        docTypeId = event.docTypeId,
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
        rootId: RootId,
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

    @JvmName("projectNodeByString")
    public suspend fun projectNode(
        rootId: String,
        node: TreeNodeItemState,
        causalWatermark: Long = 1L,
    ): Unit = projectNode(rootId.toRootId(), node, causalWatermark)

    /**
     * Project a node mutation into SQLite `tree_nodes`, `projection_watermarks`, and FTS / Quads.
     */
    public suspend fun projectNodeMutation(
        rootId: RootId,
        nodeId: String,
        docId: DocId?,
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
                        docTypeId = if (docId != null) DocTypeIds.MarkdownLd else null,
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
            val liveText = (documentStore.peekDocument(docId)?.currentView as? TextRope<*>)?.text()
            val text =
                liveText
                    ?: runSuspendCatching { documentStore.readDocumentText(docId) }.getOrDefault("")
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

    @JvmName("projectNodeMutationByString")
    public suspend fun projectNodeMutation(
        rootId: String,
        nodeId: String,
        docId: String?,
        title: String?,
        causalWatermark: Int,
    ) =
        projectNodeMutation(
            rootId = rootId.toRootId(),
            nodeId = nodeId,
            docId = docId?.toDocId(),
            title = title,
            causalWatermark = causalWatermark,
        )

    /** Project a newly created DocRef node. */
    public suspend fun projectDocRefCreated(
        rootId: RootId,
        nodeId: String,
        docId: DocId,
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
                        docTypeId = DocTypeIds.MarkdownLd,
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

        val liveText = (documentStore.peekDocument(docId)?.currentView as? TextRope<*>)?.text()
        val text =
            liveText
                ?: runSuspendCatching { documentStore.readDocumentText(docId) }.getOrDefault("")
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
                        docTypeId = DocTypeIds.MarkdownLd,
                        title = title,
                        versionLamport = 1L,
                        updatedAt = 0L,
                    )
                }
            }
        }
    }

    @JvmName("projectDocRefCreatedByString")
    public suspend fun projectDocRefCreated(
        rootId: String,
        nodeId: String,
        docId: String,
        title: String,
    ) =
        projectDocRefCreated(
            rootId = rootId.toRootId(),
            nodeId = nodeId,
            docId = docId.toDocId(),
            title = title,
        )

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
        val rootId = event.rootId ?: RootId("")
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
                        *,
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
        val resolvedRootId = if (rootId.value.isNotBlank()) rootId else inMem?.rootId ?: RootId("")
        val resolvedTitle =
            if (title.isNotBlank() && title != docId.value) title else inMem?.title ?: title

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
        docId: DocId,
        rootId: RootId,
        title: String,
        text: String,
        lamport: Long,
        docTypeId: DocTypeId = DocTypeIds.MarkdownLd,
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
                        *,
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
        val resolvedRootId = if (rootId.value.isNotBlank()) rootId else inMem?.rootId ?: RootId("")
        val resolvedTitle =
            if (title.isNotBlank() && title != docId.value) title else inMem?.title ?: title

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
        docId: DocId,
        rootId: RootId,
        title: String,
        ftsContent: String,
        quads: List<Quad>,
        meta: ExtractedPrimaryMetadata,
        lamport: Long,
        docTypeId: DocTypeId,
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
                        "doc:${docId.value}:$title:${ftsContent.hashCode()}:${quads.hashCode()}"
                            .hashCode()
                            .toString()
                    treeProj.upsertWatermarkOnDispatcher(
                        entityId = docId.value,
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
        docId: DocId,
        rootId: RootId,
        title: String,
        text: String,
        lamport: Long,
        docTypeId: DocTypeId = DocTypeIds.MarkdownLd,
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
                        *,
                        *,
                    >,
                >
        val projData =
            if (liveDoc != null) {
                handler.extractProjection(docId, liveDoc)
            } else {
                val loadedDoc = runSuspendCatching {
                    loadDocumentByType(store, docId, docTypeId, peerId)
                }
                    .getOrNull()
                if (loadedDoc != null) {
                    handler.extractProjection(docId, loadedDoc)
                } else {
                    val rawText =
                        runSuspendCatching { documentStore.readDocumentText(docId) }
                            .getOrNull()
                            ?.ifEmpty { null } ?: text
                    handler.extractProjectionFromText(docId, rawText, emptyList(), peerId)
                }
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
                    "doc:${docId.value}:$title:${ftsContent.hashCode()}:${quads.hashCode()}"
                        .hashCode()
                        .toString()
                treeProj.upsertWatermarkOnDispatcher(
                    entityId = docId.value,
                    lamportTimestamp = lamport,
                    stateHash = docStateHash,
                )
            }
        }
    }

    @JvmName("projectDocumentByString")
    public suspend fun projectDocument(
        docId: String,
        rootId: String,
        title: String,
        text: String,
        lamport: Long,
        docTypeId: String = DocTypeIds.MARKDOWN_LD,
    ) =
        projectDocument(
            docId = docId.toDocId(),
            rootId = rootId.toRootId(),
            title = title,
            text = text,
            lamport = lamport,
            docTypeId = docTypeId.toDocTypeId(),
        )

    /**
     * Flush all pending projection batches (FTS5 debounced queue and Quad Store debounced queue).
     */
    public suspend fun flush() {
        documentStore.flush()
        if (!isClosed) {
            val ack = CompletableDeferred<Unit>()
            val handle = processorJob?.invokeOnCompletion { ack.complete(Unit) }
            try {
                if (commandChannel.trySend(PipelineCommand.Flush(ack)).isSuccess) {
                    ack.await()
                }
            } finally {
                handle?.dispose()
            }
        }
        ftsProjection?.flush()
        quadStore?.flush()
        if (projectionDriver != null && !isClosed) {
            withContext(sqliteDispatcher) {}
        }
    }

    /** Full index reconstruction sharing the exact same projection paths. */
    override suspend fun rebuildAll(): Unit =
        withContext(dispatcher) {
            flush()
            val driver = projectionDriver

            val docMetaMap = mutableMapOf<DocId, ProjectedDocMeta>()

            // 1. Rebuild Tree Projections from roots
            val roots =
                treeStore.roots.value
                    .map { RootInfo(it.rootId, it.name) }
                    .ifEmpty {
                        listRootsFromStore()
                    }

            val loadedTrees = mutableMapOf<RootId, ReplicatedTree<LavaNodeKind, LavaNodeMetadata>>()
            for (root in roots) {
                val rootId = root.rootId
                val tree =
                    (treeStore as? LavaTreeStore)?.getInternalRootForTesting(rootId.value)?.tree
                        ?: ReplicatedTree.load(
                            store = store,
                            keyPrefix = "roots/${rootId.value}",
                            replicaId = peerId,
                            kindSerializer = LavaNodeKind.serializer(),
                            metadataSerializer = LavaNodeMetadata.serializer(),
                        )
                        ?: ReplicatedTree.load(
                            store = store,
                            keyPrefix = "roots/${rootId.value}/tree",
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
                val rootId = meta?.rootId ?: RootId("")
                val title = meta?.title ?: docId.value
                val docTypeId = meta?.docTypeId ?: DocTypeIds.MarkdownLd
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
                                *,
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
                            store.read(DurableStoreKeys.docText(docId))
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
                        "doc:${docId.value}:$title:${ftsText.hashCode()}:${quads.hashCode()}"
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
                            entityId = docId.value,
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
            if (!isClosed) {
                val ack = CompletableDeferred<Unit>()
                val handle = processorJob?.invokeOnCompletion { ack.complete(Unit) }
                try {
                    if (commandChannel.trySend(PipelineCommand.CatchUp(ack)).isSuccess) {
                        ack.await()
                    }
                } finally {
                    handle?.dispose()
                }
            }
            flush()
        }

    private suspend fun catchUpInternal() {
        val driver = projectionDriver
        if (driver != null) {
            TreeProjection.createTables(driver, sqliteDispatcher)
        }
        val docMetaMap = catchUpRootTrees(driver)
        for (docId in scanAllDocIds(docMetaMap.keys)) {
            catchUpDocument(driver, docId, docMetaMap[docId])
        }
    }

    private suspend fun catchUpRootTrees(driver: SqlDriver?): Map<DocId, ProjectedDocMeta> {
        val docMetaMap = mutableMapOf<DocId, ProjectedDocMeta>()
        val roots =
            treeStore.roots.value
                .map { RootInfo(it.rootId, it.name) }
                .ifEmpty { listRootsFromStore() }

        for (root in roots) {
            val rootId = root.rootId
            val tree = loadTreeForCatchUp(rootId) ?: continue
            if (driver != null) {
                TreeProjection(
                        driver = driver,
                        rootId = rootId,
                        userId = userId,
                        sqliteDispatcher = sqliteDispatcher,
                    )
                    .rebuildFromTree(tree)
            }
            collectDocMetaFromTree(rootId, tree, docMetaMap)
        }
        return docMetaMap
    }

    private suspend fun loadTreeForCatchUp(
        rootId: RootId,
    ): ReplicatedTree<LavaNodeKind, LavaNodeMetadata>? =
        (treeStore as? LavaTreeStore)?.getInternalRootForTesting(rootId.value)?.tree
            ?: ReplicatedTree.load(
                store = store,
                keyPrefix = "roots/${rootId.value}",
                replicaId = peerId,
                kindSerializer = LavaNodeKind.serializer(),
                metadataSerializer = LavaNodeMetadata.serializer(),
            )
            ?: ReplicatedTree.load(
                store = store,
                keyPrefix = "roots/${rootId.value}/tree",
                replicaId = peerId,
                kindSerializer = LavaNodeKind.serializer(),
                metadataSerializer = LavaNodeMetadata.serializer(),
            )

    private suspend fun catchUpDocument(
        driver: SqlDriver?,
        docId: DocId,
        meta: ProjectedDocMeta?,
    ) {
        val rootId = meta?.rootId ?: RootId("")
        val title = meta?.title ?: docId.value
        val docTypeId = meta?.docTypeId ?: DocTypeIds.MarkdownLd
        val doc = loadDocumentByType(store, docId, docTypeId, peerId) ?: return

        if (driver != null) {
            val treeProj =
                TreeProjection(
                    driver = driver,
                    rootId = rootId,
                    userId = userId,
                    sqliteDispatcher = sqliteDispatcher,
                )
            if (treeProj.isAlreadyProjected(docId.value, doc.lamportClock)) {
                return
            }
        }

        @Suppress("UNCHECKED_CAST")
        val handler =
            typeRegistry.handlerFor(docTypeId)
                as
                DocumentTypeHandler<
                    Document<
                        *,
                        *,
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

    override suspend fun search(query: String): List<SearchResult> {
        flush()
        return ftsProjection?.search(query) ?: searchInMemory(query)
    }

    override suspend fun forwardConnections(subject: String): List<Quad> {
        flush()
        val quads = quadStore?.forwardConnections(subject)
        val expanded = QuadExtractor.expandCurieOrIri(subject, QuadExtractor.BUILT_IN_PREFIXES, "")
        val inMem =
            inMemoryQuads.load().values.flatten().filter {
                it.subject == subject || it.subject == expanded
            }
        return if (quads.isNullOrEmpty()) inMem else quads
    }

    override suspend fun backlinks(`object`: String): List<Quad> {
        flush()
        val quads = quadStore?.backlinks(`object`)
        val expanded = QuadExtractor.expandCurieOrIri(`object`, QuadExtractor.BUILT_IN_PREFIXES, "")
        val inMem =
            inMemoryQuads.load().values.flatten().filter {
                it.obj == `object` || it.obj == expanded
            }
        return if (quads.isNullOrEmpty()) inMem else quads
    }

    override suspend fun typedRelationships(subject: String): List<Quad> {
        flush()
        return quadStore?.typedRelationships(subject)
            ?: inMemoryQuads.load().values.flatten().filter {
                it.subject == subject &&
                    it.predicate == "http://www.w3.org/1999/02/22-rdf-syntax-ns#type"
            }
    }

    override suspend fun allQuads(): List<Quad> {
        flush()
        return quadStore?.allQuads() ?: inMemoryQuads.load().values.flatten()
    }

    public suspend fun quadsForDocument(docId: DocId): List<Quad> {
        flush()
        return quadStore?.quadsForDocument(docId) ?: inMemoryQuads.load()[docId].orEmpty()
    }

    @JvmName("quadsForDocumentByString")
    public suspend fun quadsForDocument(docId: String): List<Quad> =
        quadsForDocument(docId.toDocId())

    override suspend fun queryQuads(
        subject: String?,
        predicate: String?,
        `object`: String?,
        graph: String?,
        docId: DocId?,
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

    @JvmName("queryQuadsByString")
    public suspend fun queryQuads(
        subject: String? = null,
        predicate: String? = null,
        `object`: String? = null,
        graph: String? = null,
        docId: String? = null,
    ): List<Quad> = queryQuads(subject, predicate, `object`, graph, docId?.toDocId())

    override fun close() {
        if (isClosed) return
        isClosed = true
        treeEventsJob?.cancel()
        treeEventsJob = null
        docEventsJob?.cancel()
        docEventsJob = null
        commandChannel.close()
        while (true) {
            val cmd = commandChannel.tryReceive().getOrNull() ?: break
            when (cmd) {
                is PipelineCommand.CatchUp -> cmd.ack.complete(Unit)
                is PipelineCommand.Flush -> cmd.ack.complete(Unit)
                else -> {}
            }
        }
        processorJob?.cancel()
        processorJob = null
        ftsProjection?.close()
        quadStore?.close()
        scope.cancel()
    }

    private suspend fun listRootsFromStore(): List<RootInfo> {
        val keys = store.list("roots/")
        val manifests = mutableListOf<RootInfo>()
        for (path in keys) {
            if (path.endsWith("/manifest.json")) {
                val rootId = path.removePrefix("roots/").removeSuffix("/manifest.json").toRootId()
                try {
                    val manifest = store.read(DurableStoreKeys.rootManifest(rootId)) ?: continue
                    manifests.add(RootInfo(manifest.rootId, manifest.name))
                } catch (_: Exception) {}
            }
        }
        return manifests.sortedBy { it.name }
    }

    private fun collectDocMetaFromTree(
        rootId: RootId,
        tree: ReplicatedTree<LavaNodeKind, LavaNodeMetadata>,
        metaMap: MutableMap<DocId, ProjectedDocMeta>,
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

    private suspend fun scanAllDocIds(knownDocIds: Set<DocId>): Set<DocId> {
        val docIds = knownDocIds.toMutableSet()
        val docKeys = store.list("docs/")
        for (path in docKeys) {
            val parts = path.split("/")
            if (parts.size >= 2 && parts[0] == "docs" && parts[1].isNotBlank()) {
                docIds.add(parts[1].toDocId())
            }
        }
        return docIds
    }

    public data class RootInfo(
        public val rootId: RootId,
        public val name: String,
    )

    private data class ProjectedDocMeta(
        val docId: DocId,
        val rootId: RootId,
        val title: String,
        val docTypeId: DocTypeId,
    )
}
