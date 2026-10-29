package io.github.ptitjes.lava.core

import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.session.DocumentSessionManager
import io.github.ptitjes.lava.core.util.lavaSynchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.ext.access.RootAccessPolicy
import us.tractat.kuilt.ext.tree.DurableStore
import us.tractat.kuilt.ext.tree.DurableStoreKeys
import us.tractat.kuilt.ext.tree.ReplicatedTree
import us.tractat.kuilt.ext.tree.StoreKey
import us.tractat.kuilt.quilter.CutFrontier
import us.tractat.kuilt.session.Room

@Serializable
public data class RootManifest(
    public val rootId: String,
    public val name: String,
    public val createdAt: Long = 0L,
    public val isShared: Boolean = false,
)

@SingleIn(AppScope::class)
@Inject
public class LavaEngine(
    public val store: DurableStore,
    public val peerId: String = "peer-default",
    public val userId: String = peerId,
    public val projectionDriver: SqlDriver? = null,
) : AutoCloseable {
    internal val openRoots = mutableMapOf<String, LavaRoot>()
    private val json = Json { ignoreUnknownKeys = true }

    // Active tree replicators keyed by rootId
    private val replicators = mutableMapOf<String, MutableList<TreeReplicator<LavaNodeKind, LavaNodeMetadata>>>()
    private val activeRootRooms = mutableMapOf<String, MutableList<Room>>()
    private val treeChangeListeners = mutableMapOf<String, MutableList<suspend () -> Unit>>()
    private val rootManifestListeners = mutableListOf<suspend () -> Unit>()
    private val closeListeners = mutableListOf<() -> Unit>()

    public var localRendezvousEndpoint: String? = null

    public fun addRootManifestListener(listener: suspend () -> Unit) {
        rootManifestListeners.add(listener)
    }

    public fun addCloseListener(listener: () -> Unit) {
        closeListeners.add(listener)
    }

    private val globalTreeChangeListeners = mutableListOf<suspend (String) -> Unit>()
    private val titleListeners = mutableListOf<(docId: String, rootId: String, newTitle: String) -> Unit>()

    public fun registerTreeChangeListener(rootId: String, listener: suspend () -> Unit) {
        treeChangeListeners.getOrPut(rootId) { mutableListOf() }.add(listener)
    }

    public fun addGlobalTreeChangeListener(listener: suspend (String) -> Unit) {
        globalTreeChangeListeners.add(listener)
    }

    public suspend fun notifyTreeChanged(rootId: String) {
        treeChangeListeners[rootId]?.forEach { it.invoke() }
        globalTreeChangeListeners.toList().forEach { it.invoke(rootId) }
    }

    public fun addTitleListener(listener: (docId: String, rootId: String, newTitle: String) -> Unit): AutoCloseable {
        lavaSynchronized(titleListeners) {
            titleListeners.add(listener)
        }
        return AutoCloseable {
            lavaSynchronized(titleListeners) {
                titleListeners.remove(listener)
            }
        }
    }

    public fun removeTitleListener(listener: (docId: String, rootId: String, newTitle: String) -> Unit) {
        titleListeners.remove(listener)
    }

    public fun notifyTitleChanged(docId: String, rootId: String, newTitle: String) {
        titleListeners.toList().forEach { it(docId, rootId, newTitle) }
    }

    // Active document replicators keyed by docId
    private val docReplicators = mutableMapOf<String, MutableList<DocumentReplicator>>()

    // Active presence channels keyed by docId
    private val presenceChannels = mutableMapOf<String, MutableList<PresenceChannel>>()
    private val docPresenceFlows = mutableMapOf<String, MutableStateFlow<List<PresenceChannel>>>()

    // Open document sequences keyed by docId
    internal val openDocuments = mutableMapOf<String, DocumentSequence>()
    internal val docRootIds = mutableMapOf<String, String>()

    internal fun getOrCreateOpenDocumentSequence(docId: String): DocumentSequence {
        return lavaSynchronized(openDocuments) {
            openDocuments.getOrPut(docId) { DocumentSequence(replicaId = peerId) }
        }
    }

    internal suspend fun getOrLoadDocumentSequence(docId: String): DocumentSequence {
        lavaSynchronized(openDocuments) {
            openDocuments[docId]?.let { return it }
        }
        val loaded = DocumentSequence.load(store, docId, peerId)
        return lavaSynchronized(openDocuments) {
            val existing = openDocuments[docId]
            if (existing != null) {
                if (loaded != null) {
                    existing.piece(loaded.state)
                }
                existing
            } else {
                val created = loaded ?: DocumentSequence(replicaId = peerId)
                openDocuments[docId] = created
                created
            }
        }
    }

    // Pinned nodes: maps (rootId, nodeId) to pinned state.
    // A pinned node is a Folder or Root that should have all enclosed documents
    // eagerly replicated for offline availability.
    private val pinnedNodes = mutableSetOf<Pair<String, String>>()

    // Track which documents have been explicitly opened (on-demand content sync)
    private val openedDocIds = mutableSetOf<String>()

    private val engineScope = CoroutineScope(SupervisorJob())

    // FTS5 search projection, shared across all roots
    private val ftsProjection: FTS5SearchProjection? = projectionDriver?.let { driver ->
        FTS5SearchProjection(driver = driver, scope = engineScope)
    }

    // Quad Store projection for Linked Data semantic graph queries
    private val quadStore: QuadStoreProjection? = projectionDriver?.let { driver ->
        QuadStoreProjection(driver = driver, scope = engineScope)
    }

    // Projection manager for self-healing and index reconstruction
    public val projectionManager: ProjectionManager? = projectionDriver?.let { driver ->
        ProjectionManager(store = store, driver = driver, userId = userId, peerId = peerId)
    }

    internal var _treeRepository: io.github.ptitjes.lava.core.repository.TreeRepository? = null
    public val treeRepository: io.github.ptitjes.lava.core.repository.TreeRepository
        get() = _treeRepository ?: io.github.ptitjes.lava.core.repository.LavaTreeRepository(this).also { _treeRepository = it }

    internal var _identityRepository: io.github.ptitjes.lava.core.repository.IdentityRepository? = null
    public val identityRepository: io.github.ptitjes.lava.core.repository.IdentityRepository
        get() = _identityRepository ?: io.github.ptitjes.lava.core.repository.LavaIdentityRepository(this).also { _identityRepository = it }

    internal var _accessRepository: io.github.ptitjes.lava.core.repository.AccessRepository? = null
    public val accessRepository: io.github.ptitjes.lava.core.repository.AccessRepository
        get() = _accessRepository ?: io.github.ptitjes.lava.core.repository.LavaAccessRepository(this).also { _accessRepository = it }

    internal var _documentRepository: io.github.ptitjes.lava.core.repository.DocumentRepository? = null
    public val documentRepository: io.github.ptitjes.lava.core.repository.DocumentRepository
        get() = _documentRepository ?: io.github.ptitjes.lava.core.repository.LavaDocumentRepository(this).also { _documentRepository = it }

    public val projectionPipeline: io.github.ptitjes.lava.core.repository.ProjectionPipeline? by lazy {
        projectionDriver?.let { driver ->
            io.github.ptitjes.lava.core.repository.ProjectionPipeline(
                store = store,
                treeRepository = treeRepository,
                documentRepository = documentRepository,
                projectionDriver = driver,
                peerId = peerId,
                userId = userId,
                scope = engineScope,
            )
        }
    }

    // Centralized reference-counted DocumentSessionManager
    public var sessionManager: DocumentSessionManager = DocumentSessionManager(this, scope = engineScope)
    public var syncRepository: io.github.ptitjes.lava.core.repository.SyncRepository? = null

    init {
        val closeable = io.github.ptitjes.lava.core.repository.LavaTreeRepository.addTitleListener { docId, rootId, newTitle ->
            notifyTitleChanged(docId, rootId, newTitle)
        }
        addCloseListener {
            closeable.close()
        }
        projectionDriver?.let { driver ->
            TreeProjection.createTables(driver)
            FTS5SearchProjection.createTables(driver)
            QuadStoreProjection.createTables(driver)
            projectionPipeline
        }
    }

    /**
     * Establish a peer connection via a [Room] and start replicating the specified Root's
     * tree hierarchy over the dedicated channel `"lava:root:<rootId>:tree"`.
     *
     * The [Room] must already be connected and admitted.  The replicator broadcasts
     * the full local state immediately so that late joiners converge.
     *
     * @param room the admitted Room instance for peer communication
     * @param rootId the Root to replicate
     * @return the [TreeReplicator] for the specified root, or null if the root is not open
     */
    public fun connectTreeChannel(
        room: Room,
        rootId: String,
        onTreeUpdated: (suspend () -> Unit)? = null,
    ): TreeReplicator<LavaNodeKind, LavaNodeMetadata>? {
        val syncRepo = syncRepository
        if (syncRepo != null) {
            return syncRepo.connectTreeChannel(room, rootId, onTreeUpdated)
        }
        val root = openRoots[rootId] ?: return null
        val roomsForRoot = activeRootRooms.getOrPut(rootId) { mutableListOf() }
        lavaSynchronized(roomsForRoot) {
            if (room !in roomsForRoot) {
                roomsForRoot.add(room)
            }
        }
        root.onDocRefCreated = { docId: String ->
            engineScope.launch {
                openDocument(docId, rootId)
                val rooms = activeRootRooms[rootId]?.let { lavaSynchronized(it) { it.toList() } }.orEmpty()
                for (activeRoom in rooms) {
                    connectDocumentChannel(activeRoom, docId)
                }
            }
        }
        // Eagerly attach DocumentReplicator for all existing DocRefs in this root
        engineScope.launch {
            for (nodeId in root.tree.allNodes()) {
                val kind = root.tree.getKind(nodeId)
                if (kind is LavaNodeKind.DocRef) {
                    openDocument(kind.docId, rootId)
                    connectDocumentChannel(room, kind.docId)
                }
            }
        }
        val repList = replicators.getOrPut(rootId) { mutableListOf() }
        val existingRep = lavaSynchronized(repList) { repList.firstOrNull { it.room === room } }
        if (existingRep != null) return existingRep

        val replicator = TreeReplicator(
            replicatedTree = root.tree,
            room = room,
            rootId = rootId,
            kindSerializer = LavaNodeKind.serializer(),
            metadataSerializer = LavaNodeMetadata.serializer(),
            scope = engineScope,
            config = us.tractat.kuilt.quilter.QuilterConfig(antiEntropyInterval = 50.milliseconds, resendRetryInterval = 50.milliseconds),
            onTreeUpdated = {
                root.onRemoteStateMerged()
                for (nodeId in root.tree.allNodes()) {
                    val kind = root.tree.getKind(nodeId)
                    val meta = root.tree.getMetadata(nodeId)
                    if (kind is LavaNodeKind.DocRef && meta != null) {
                        notifyTitleChanged(kind.docId, rootId, meta.name)
                        openDocument(kind.docId, rootId)
                        val rooms = activeRootRooms[rootId]?.let { lavaSynchronized(it) { it.toList() } }.orEmpty()
                        for (activeRoom in rooms) {
                            connectDocumentChannel(activeRoom, kind.docId)
                        }
                        getDocumentReplicators(kind.docId).forEach { it.broadcast() }
                    }
                }
                notifyTreeChanged(rootId)
                onTreeUpdated?.invoke()
            },
        )
        lavaSynchronized(repList) {
            val secondCheck = repList.firstOrNull { it.room === room }
            if (secondCheck != null) return secondCheck
            repList.add(replicator)
        }
        root.addReplicator(replicator)
        engineScope.launch {
            replicator.broadcastFullState()
        }
        return replicator
    }

    /**
     * Get all active rooms connected for a root.
     */
    public fun getActiveRootRooms(rootId: String): List<Room> {
        val syncRepo = syncRepository
        if (syncRepo != null) {
            return syncRepo.getActiveRootRooms(rootId)
        }
        return activeRootRooms[rootId]?.let { lavaSynchronized(it) { it.toList() } } ?: emptyList()
    }

    /**
     * Get all active tree replicators for a root.
     */
    public fun getTreeReplicators(rootId: String): List<TreeReplicator<LavaNodeKind, LavaNodeMetadata>> {
        val syncRepo = syncRepository
        if (syncRepo != null) {
            return syncRepo.getTreeReplicators(rootId)
        }
        return replicators[rootId]?.let { lavaSynchronized(it) { it.toList() } } ?: emptyList()
    }

    /**
     * Disconnect the tree replication channel for the specified root.
     */
    public fun disconnectTreeChannel(rootId: String) {
        val syncRepo = syncRepository
        if (syncRepo != null) {
            syncRepo.disconnectTreeChannel(rootId)
            return
        }
        val reps = replicators.remove(rootId)?.let { lavaSynchronized(it) { it.toList() } }
        reps?.forEach { it.close() }
        openRoots[rootId]?.clearReplicator()
        activeRootRooms.remove(rootId)
    }

    /**
     * Rename an existing Root manifest.
     */
    public suspend fun renameRoot(rootId: String, newName: String): Boolean {
        val existingBytes = store.read(DurableStoreKeys.rootManifest(rootId))
        val existingManifest = existingBytes?.let {
            runCatching { json.decodeFromString(RootManifest.serializer(), it.decodeToString()) }.getOrNull()
        }
        val manifest = RootManifest(
            rootId = rootId,
            name = newName,
            createdAt = existingManifest?.createdAt ?: 0L,
            isShared = existingManifest?.isShared ?: false,
        )
        store.writeAtomically(
            DurableStoreKeys.rootManifest(rootId),
            json.encodeToString(RootManifest.serializer(), manifest).encodeToByteArray(),
        )
        val openRoot = openRoots[rootId]
        if (openRoot != null) {
            openRoot.renameRoot(newName)
        }
        return true
    }

    /**
     * Resolve the human-readable display title for a document in a root.
     */
    public suspend fun getDocumentTitle(rootId: String, docId: String): String {
        val root = openRoots[rootId] ?: openRoot(rootId)
        return root?.findDocNode(docId)?.name ?: docId
    }

    /**
     * Synchronously peek the human-readable display title for a document if the root is already open.
     */
    public fun peekDocumentTitle(rootId: String, docId: String): String {
        return openRoots[rootId]?.findDocNode(docId)?.name ?: docId
    }

    /**
     * Open or create a document and return its [DocumentSequence].
     *
     * Opening a document triggers on-demand content replication for that document,
     * even if it is not enclosed by a pinned node.
     *
     * @param docId the immutable document identifier
     * @param rootId the Root that owns this document
     * @return the [DocumentSequence] for editing the document content
     */
    public suspend fun openDocument(docId: String, rootId: String): DocumentSequence {
        if (rootId.isNotBlank()) {
            docRootIds[docId] = rootId
        }
        lavaSynchronized(openDocuments) {
            openDocuments[docId]?.let { return it }
        }

        val docSeq = getOrLoadDocumentSequence(docId)
        openedDocIds.add(docId)

        val title = getDocumentTitle(rootId, docId)
        // Project initial document content to FTS5 index
        ftsProjection?.queueUpdate(
            docId = docId,
            rootId = rootId,
            title = title,
            content = docSeq.text(),
        )

        // If the owning root has active rooms, eagerly attach DocumentReplicator for this document
        if (rootId.isNotBlank()) {
            val rooms = activeRootRooms[rootId]?.let { lavaSynchronized(it) { it.toList() } }.orEmpty()
            for (room in rooms) {
                connectDocumentChannel(room, docId)
            }
        }

        return docSeq
    }

    /**
     * Mark a Folder or Root as a Pinned Node for eager, continuous offline replication.
     *
     * When a node is pinned, all enclosed documents (DocRefs and DocAliases) are
     * eagerly replicated in the background, guaranteeing offline availability.
     *
     * @param nodeId the node identifier (Folder or Root). Pass [ReplicatedTree.ROOT_ID] to pin the entire Root.
     * @param rootId the Root that contains this node
     */
    public fun pinNode(nodeId: String, rootId: String) {
        pinnedNodes.add(rootId to nodeId)
    }

    /**
     * Remove a Pinned Node designation, returning its enclosed documents to lazy on-demand replication.
     *
     * @param nodeId the node identifier to unpin
     * @param rootId the Root that contains this node
     */
    public fun unpinNode(nodeId: String, rootId: String) {
        pinnedNodes.remove(rootId to nodeId)
    }

    /**
     * Check whether a node is currently pinned for eager replication.
     *
     * @param nodeId the node identifier to check
     * @param rootId the Root that contains this node
     * @return true if the node is pinned
     */
    public fun isPinned(nodeId: String, rootId: String): Boolean {
        return pinnedNodes.contains(rootId to nodeId)
    }

    /**
     * Collect all document IDs enclosed by a set of pinned nodes within a Root.
     * This includes all DocRefs and DocAliases under pinned folders, as well as
     * documents at the root level if the Root itself is pinned.
     *
     * @param rootId the Root to collect documents from
     * @return set of docIds that should be eagerly replicated
     */
    public fun collectPinnedDocIds(rootId: String): Set<String> {
        val root = openRoots[rootId] ?: return emptySet()
        val docIds = mutableSetOf<String>()

        for ((_, pinnedNodeId) in pinnedNodes.filter { it.first == rootId }) {
            // If the root itself is pinned, collect all docs
            if (pinnedNodeId == ReplicatedTree.ROOT_ID) {
                collectDocIdsFromTree(root, ReplicatedTree.ROOT_ID, docIds)
            } else {
                collectDocIdsFromTree(root, pinnedNodeId, docIds)
            }
        }
        return docIds
    }

    /**
     * Get the set of document IDs that should have their content channels open.
     * This includes explicitly opened documents and documents enclosed by pinned nodes.
     *
     * @param rootId the Root to check
     * @return set of docIds whose content should be eagerly replicated
     */
    public fun getEagerDocIds(rootId: String): Set<String> {
        return openedDocIds + collectPinnedDocIds(rootId)
    }

    /**
     * Recursively collect all DocRef and DocAlias docIds under a given node.
     */
    private fun collectDocIdsFromTree(root: LavaRoot, nodeId: String, result: MutableSet<String>) {
        val children = root.listChildren(nodeId)
        for (child in children) {
            when (child) {
                is LavaTreeNode.Folder -> {
                    collectDocIdsFromTree(root, child.nodeId, result)
                }
                is LavaTreeNode.DocRefNode -> {
                    result.add(child.docId)
                }
                is LavaTreeNode.DocAliasNode -> {
                    result.add(child.docId)
                }
            }
        }
    }

    /**
     * Update the FTS5 search index for a document's text content.
     * This should be called after document edits to queue the update
     * for debounced indexing.
     *
     * @param docId the immutable document identifier
     * @param rootId the Root that owns this document
     * @param title the document title for search indexing
     */
    public fun indexDocumentText(docId: String, rootId: String, title: String) {
        val docSeq = openDocuments[docId] ?: return
        ftsProjection?.queueUpdate(
            docId = docId,
            rootId = rootId,
            title = title,
            content = docSeq.text(),
        )
        indexDocumentQuads(docId)
    }

    /**
     * Search across all indexed documents using FTS5 full-text query syntax.
     *
     * Returns matching documents ranked by relevance, with context snippets.
     *
     * @param query the FTS5 query string (e.g., "hello", "hello AND world")
     * @return list of search results ranked by relevance, or empty list if no projection is available
     */
    public fun searchDocuments(query: String): List<SearchResult> {
        return ftsProjection?.search(query) ?: emptyList()
    }

    /**
     * Flush pending FTS5 updates immediately.
     * Useful for testing or explicit synchronization.
     */
    public fun flushSearchIndex() {
        ftsProjection?.flush()
    }

    /**
     * Flush pending Quad Store updates immediately.
     * Useful for testing or explicit synchronization.
     */
    public fun flushQuadStore() {
        quadStore?.flush()
    }

    /**
     * Project semantic annotations from a document into the Quad Store.
     *
     * Extracts RDF quads from the document's MD-LD entity spans and queues
     * them for debounced projection. If the text carrier inside an entity span
     * is deleted, the projection emits zero RDF quads to prevent phantom assertions.
     *
     * @param docId the immutable document identifier
     */
    public fun indexDocumentQuads(docId: String) {
        val docSeq = openDocuments[docId] ?: return
        // Use the MDLDSerializer to extract quads from the document's rich text
        val serializer = MDLDSerializer()
        // The DocumentSequence uses Fugue<Char>, so we need to parse the text as MD-LD
        // and extract quads from the resulting RichText
        val parser = MDLDParser()
        val richText = parser.parse(peerId, docSeq.text())
        val quads = serializer.extractQuads(richText, docId)
        quadStore?.queueQuads(docId, quads)
    }

    /**
     * Query forward connections from a given subject IRI.
     *
     * Returns all quads where the subject matches, showing what this entity
     * points to or asserts about itself.
     *
     * @param subject the subject IRI to query
     * @return list of quads where the subject matches
     */
    public fun forwardConnections(subject: String): List<Quad> {
        return quadStore?.forwardConnections(subject) ?: emptyList()
    }

    /**
     * Query backlinks to a given object IRI.
     *
     * Returns all quads where the object matches, showing what entities
     * reference or link to this target.
     *
     * @param object the object IRI or literal to query
     * @return list of quads where the object matches
     */
    public fun backlinks(`object`: String): List<Quad> {
        return quadStore?.backlinks(`object`) ?: emptyList()
    }

    /**
     * Query typed relationships for a given subject IRI.
     *
     * Returns all rdf:type quads for the subject, showing what types
     * or classes the entity belongs to.
     *
     * @param subject the subject IRI to query
     * @return list of type quads for the subject
     */
    public fun typedRelationships(subject: String): List<Quad> {
        return quadStore?.typedRelationships(subject) ?: emptyList()
    }

    /**
     * Query all quads across all documents.
     *
     * @return all stored quads
     */
    public fun allQuads(): List<Quad> {
        return quadStore?.allQuads() ?: emptyList()
    }

    /**
     * Query all quads for a specific document.
     *
     * @param docId the document identifier
     * @return list of quads for the document
     */
    public fun quadsForDocument(docId: String): List<Quad> {
        return quadStore?.quadsForDocument(docId) ?: emptyList()
    }

    /**
     * Resolve a fragment identifier within a document.
     *
     * Fragment URLs (`<docId>#<fragment>`) resolve deterministically in priority order:
     * 1. Linked Data entity IRIs/anchors
     * 2. CommonMark heading slugs
     * 3. CRDT span identifiers
     *
     * @param docId the document identifier
     * @param fragment the fragment identifier to resolve
     * @return the resolved fragment target, or null if not found
     */
    public fun resolveFragment(docId: String, fragment: String): FragmentResolution? {
        val docSeq = openDocuments[docId] ?: return null
        val parser = MDLDParser()
        val richText = parser.parse(peerId, docSeq.text())
        return FragmentResolver.resolve(richText, fragment)
    }

    /**
     * Establish a peer connection via a [Room] and start replicating the specified
     * document's content over the dedicated channel `"lava:doc:<docId>:content"`.
     *
     * @param room the admitted Room instance for peer communication
     * @param docId the Document to replicate
     * @return the [DocumentReplicator] for the specified document, or null if the document is not open
     */
    public fun connectDocumentChannel(room: Room, docId: String): DocumentReplicator? {
        val syncRepo = syncRepository
        if (syncRepo != null) {
            return syncRepo.connectDocumentChannel(room, docId)
        }
        val docSeq = openDocuments[docId]
            ?: sessionManager.getSession(docId)?.documentSequence
            ?: return null
        val list = docReplicators.getOrPut(docId) { mutableListOf() }
        val existingForRoom = lavaSynchronized(list) { list.firstOrNull { it.room === room } }
        if (existingForRoom != null) return existingForRoom

        val replicator = DocumentReplicator(
            docId = docId,
            documentSequence = docSeq,
            room = room,
            scope = engineScope,
            config = us.tractat.kuilt.quilter.QuilterConfig(antiEntropyInterval = 250.milliseconds),
            onRemoteMerged = {
                docSeq.save(store, docId)
                val rootId = docRootIds[docId] ?: sessionManager.getSession(docId)?.rootId ?: ""
                val title = if (rootId.isNotBlank()) getDocumentTitle(rootId, docId) else docId
                indexDocumentText(docId, rootId, title)
                indexDocumentQuads(docId)
                projectionPipeline?.projectDocument(
                    docId = docId,
                    rootId = rootId,
                    title = title,
                    text = docSeq.text(),
                    lamport = docSeq.lamportClock,
                )
                sessionManager.getSession(docId)?.updateContentState()
            },
        )
        lavaSynchronized(list) {
            val secondCheck = list.firstOrNull { it.room === room }
            if (secondCheck != null) return secondCheck
            list.add(replicator)
        }
        engineScope.launch {
            replicator.broadcast()
        }
        return replicator
    }

    /**
     * Get all active document replicators for a document.
     */
    public fun getDocumentReplicators(docId: String): List<DocumentReplicator> {
        val syncRepo = syncRepository
        if (syncRepo != null) {
            return syncRepo.getDocumentReplicators(docId)
        }
        return docReplicators[docId]?.let { lavaSynchronized(it) { it.toList() } } ?: emptyList()
    }

    /**
     * Disconnect the document replication channel for the specified document.
     */
    public fun disconnectDocumentChannel(docId: String) {
        val syncRepo = syncRepository
        if (syncRepo != null) {
            syncRepo.disconnectDocumentChannel(docId)
            return
        }
        val reps = docReplicators.remove(docId)?.let { lavaSynchronized(it) { it.toList() } }
        reps?.forEach { it.close() }
    }

    /**
     * Establish an ephemeral presence channel for a document via a [Room].
     *
     * The presence channel streams volatile collaborator awareness (cursor positions,
     * selection ranges) over the dedicated channel `"lava:doc:<docId>:presence"`.
     * Presence data is **never** written to durable storage.
     *
     * @param room the admitted Room instance for peer communication
     * @param docId the Document to establish presence for
     * @return the [PresenceChannel] for the specified document, or null if the document is not open
     */
    public fun connectPresenceChannel(room: Room, docId: String): PresenceChannel? {
        val syncRepo = syncRepository
        if (syncRepo != null) {
            return syncRepo.connectPresenceChannel(room, docId)
        }
        val list = presenceChannels.getOrPut(docId) { mutableListOf() }
        val existingForRoom = lavaSynchronized(list) { list.firstOrNull { it.room === room } }
        if (existingForRoom != null) return existingForRoom

        val channel = PresenceChannel(
            docId = docId,
            localPeerId = peerId,
            room = room,
            scope = engineScope,
        )
        val snapshot = lavaSynchronized(list) {
            val secondCheck = list.firstOrNull { it.room === room }
            if (secondCheck != null) return secondCheck
            list.add(channel)
            list.toList()
        }
        docPresenceFlows.getOrPut(docId) { MutableStateFlow(emptyList()) }.value = snapshot
        return channel
    }

    /**
     * Disconnect the presence channel for the specified document.
     */
    public fun disconnectPresenceChannel(docId: String) {
        val syncRepo = syncRepository
        if (syncRepo != null) {
            syncRepo.disconnectPresenceChannel(docId)
            return
        }
        val channels = presenceChannels.remove(docId)?.let { lavaSynchronized(it) { it.toList() } }
        channels?.forEach { it.close() }
        docPresenceFlows[docId]?.value = emptyList()
    }

    /**
     * Get the presence channel for a document, if one is connected.
     *
     * @param docId the document identifier
     * @return the active [PresenceChannel], or null if not connected
     */
    public fun getPresenceChannel(docId: String): PresenceChannel? {
        val syncRepo = syncRepository
        if (syncRepo != null) {
            return syncRepo.getPresenceChannels(docId).lastOrNull()
        }
        return presenceChannels[docId]?.let { lavaSynchronized(it) { it.lastOrNull() } }
    }

    /**
     * Get all active presence channels for a document.
     */
    public fun getPresenceChannels(docId: String): List<PresenceChannel> {
        val syncRepo = syncRepository
        if (syncRepo != null) {
            return syncRepo.getPresenceChannels(docId)
        }
        return presenceChannels[docId]?.let { lavaSynchronized(it) { it.toList() } } ?: emptyList()
    }

    /**
     * Observe the active presence channels for a document reactively.
     */
    public fun observePresenceChannels(docId: String): StateFlow<List<PresenceChannel>> {
        val syncRepo = syncRepository
        if (syncRepo != null) {
            return syncRepo.observePresenceChannels(docId)
        }
        val initial = presenceChannels[docId]?.let { lavaSynchronized(it) { it.toList() } } ?: emptyList()
        return docPresenceFlows.getOrPut(docId) {
            MutableStateFlow(initial)
        }.asStateFlow()
    }

    internal suspend fun createRoot(name: String, rootId: String = generateRootId(name)): LavaRoot {
        openRoots[rootId]?.let { return it }

        val existingManifestBytes = store.read(DurableStoreKeys.rootManifest(rootId))
            ?: store.read(StoreKey("roots/$rootId/manifest.json"))
        val existingManifest = existingManifestBytes?.let {
            try {
                json.decodeFromString(RootManifest.serializer(), it.decodeToString())
            } catch (_: Exception) {
                null
            }
        }
        val effectiveName = if (existingManifest != null && (name == "Joined Root" || name.isBlank())) {
            existingManifest.name
        } else {
            name
        }
        val manifest = RootManifest(
            rootId = rootId,
            name = effectiveName,
            createdAt = existingManifest?.createdAt ?: 0L,
            isShared = existingManifest?.isShared ?: false,
        )
        store.writeAtomically(
            DurableStoreKeys.rootManifest(rootId),
            json.encodeToString(RootManifest.serializer(), manifest).encodeToByteArray(),
        )

        val existingTree = ReplicatedTree.load(
            store = store,
            keyPrefix = "roots/$rootId",
            replicaId = peerId,
            kindSerializer = LavaNodeKind.serializer(),
            metadataSerializer = LavaNodeMetadata.serializer(),
        )
        val tree = existingTree ?: ReplicatedTree(
            replicaId = peerId,
            kindSerializer = LavaNodeKind.serializer(),
            metadataSerializer = LavaNodeMetadata.serializer(),
        )
        if (existingTree == null) {
            tree.save(store, "roots/$rootId")
        }

        val projection = projectionDriver?.let { driver ->
            // Ensure all projection tables are created
            TreeProjection.createTables(driver)
            val proj = TreeProjection(driver = driver, rootId = rootId, userId = userId)
            proj.rebuildFromTree(tree)
            proj
        }

        val root = LavaRoot(
            rootId = rootId,
            name = effectiveName,
            tree = tree,
            store = store,
        )
        root.projection = projection
        openRoots[rootId] = root
        return root
    }

    internal suspend fun openRoot(rootId: String): LavaRoot? {
        openRoots[rootId]?.let { return it }

        val manifestBytes = store.read(DurableStoreKeys.rootManifest(rootId))
            ?: store.read(StoreKey("roots/$rootId/manifest.json"))
            ?: return null
        val manifest = json.decodeFromString(RootManifest.serializer(), manifestBytes.decodeToString())

        val tree = ReplicatedTree.load(
            store = store,
            keyPrefix = "roots/$rootId",
            replicaId = peerId,
            kindSerializer = LavaNodeKind.serializer(),
            metadataSerializer = LavaNodeMetadata.serializer(),
        ) ?: ReplicatedTree(
            replicaId = peerId,
            kindSerializer = LavaNodeKind.serializer(),
            metadataSerializer = LavaNodeMetadata.serializer(),
        )

        val projection = projectionDriver?.let { driver ->
            val proj = TreeProjection(driver = driver, rootId = rootId, userId = userId)
            // Rebuild projection from authoritative CRDT state on open
            proj.rebuildFromTree(tree)
            proj
        }

        val root = LavaRoot(
            rootId = rootId,
            name = manifest.name,
            tree = tree,
            store = store,
        )
        root.projection = projection
        openRoots[rootId] = root
        return root
    }

    public suspend fun compactRoot(
        rootId: String,
        stableCut: VersionVector,
        frontierMax: VersionVector,
        delivered: VersionVector,
    ): Boolean {
        val root = openRoots[rootId] ?: openRoot(rootId) ?: return false
        return root.compact(stableCut, frontierMax, delivered)
    }

    public suspend fun compactDocument(
        docId: String,
        stableCut: VersionVector,
        frontierMax: VersionVector,
        delivered: VersionVector,
    ): Boolean {
        val doc = openDocuments[docId] ?: return false
        val compacted = doc.compact(stableCut, frontierMax, delivered)
        if (compacted) {
            doc.save(store, docId)
        }
        return compacted
    }

    public suspend fun compactDocument(
        docId: String,
        cut: CutFrontier,
        delivered: VersionVector,
    ): Boolean = compactDocument(docId, cut.stableCut, cut.frontierMax, delivered)

    public suspend fun listRoots(): List<RootManifest> {
        val keys = store.list("roots/")
        val manifests = mutableListOf<RootManifest>()
        for (key in keys) {
            if (key.path.endsWith("/manifest.json")) {
                val bytes = store.read(key) ?: continue
                try {
                    val manifest = json.decodeFromString(RootManifest.serializer(), bytes.decodeToString())
                    manifests.add(manifest)
                } catch (_: Exception) {}
            }
        }
        return manifests.sortedBy { it.name }
    }

    /**
     * Persist `isShared` status in the root's manifest in [DurableStore].
     */
    public suspend fun setRootShared(rootId: String, isShared: Boolean) {
        val existingBytes = store.read(DurableStoreKeys.rootManifest(rootId))
        val existingManifest = existingBytes?.let {
            runCatching { json.decodeFromString(RootManifest.serializer(), it.decodeToString()) }.getOrNull()
        }
        val name = openRoots[rootId]?.name ?: existingManifest?.name ?: rootId
        val updated = RootManifest(
            rootId = rootId,
            name = name,
            createdAt = existingManifest?.createdAt ?: 0L,
            isShared = isShared,
        )
        store.writeAtomically(
            DurableStoreKeys.rootManifest(rootId),
            json.encodeToString(RootManifest.serializer(), updated).encodeToByteArray(),
        )
        rootManifestListeners.toList().forEach { it.invoke() }
    }

    /**
     * Check whether a root is marked `isShared` in [DurableStore].
     */
    public suspend fun isRootShared(rootId: String): Boolean {
        val bytes = store.read(DurableStoreKeys.rootManifest(rootId)) ?: return false
        val manifest = runCatching { json.decodeFromString(RootManifest.serializer(), bytes.decodeToString()) }.getOrNull()
        return manifest?.isShared ?: false
    }

    /**
     * Persist an updated 32-byte root content key for [rootId].
     */
    public suspend fun setRootContentKey(rootId: String, key: ByteArray) {
        val storeKey = DurableStoreKeys.rootContentKey(rootId)
        store.writeAtomically(storeKey, key)
    }

    /**
     * Get or generate a persistent non-zero 32-byte root content key for [rootId].
     */
    public suspend fun getOrCreateRootContentKey(rootId: String): ByteArray {
        val key = DurableStoreKeys.rootContentKey(rootId)
        val existing = store.read(key)
        if (existing != null && existing.size == 32 && existing.any { it != 0.toByte() }) {
            return existing
        }
        val generated = Random.Default.nextBytes(32)
        if (generated.all { it == 0.toByte() }) {
            generated[0] = 1
        }
        store.writeAtomically(key, generated)
        return generated
    }

    /**
     * Completely rebuild all SQLite projection tables, full-text search indices,
     * and graph quads from authoritative CRDT snapshots in [store].
     */
    public suspend fun rebuildAllProjections() {
        projectionManager?.rebuildAll()
    }

    override fun close() {
        closeListeners.toList().forEach { runCatching { it() } }
        closeListeners.clear()
        engineScope.cancel()
        sessionManager.close()
        replicators.values.flatten().forEach { it.close() }
        replicators.clear()
        activeRootRooms.clear()
        docReplicators.values.flatten().forEach { it.close() }
        docReplicators.clear()
        presenceChannels.values.flatten().forEach { it.close() }
        presenceChannels.clear()
        docPresenceFlows.clear()
        ftsProjection?.close()
        quadStore?.close()
        openRoots.clear()
        openDocuments.clear()
        docRootIds.clear()
        pinnedNodes.clear()
        openedDocIds.clear()
        store.close()
    }

    private fun generateRootId(name: String): String {
        val clean = name.lowercase().replace(Regex("[^a-z0-9]"), "-").trim('-')
        val suffix = (1..6).map { ('a'..'z').random() }.joinToString("")
        return if (clean.isNotBlank()) "$clean-$suffix" else "root-$suffix"
    }

    public companion object {
        public fun createInMemory(
            peerId: String = "peer-desktop-1",
            userId: String = peerId,
            projectionDriver: SqlDriver? = null,
        ): LavaEngine {
            return LavaEngine(
                store = us.tractat.kuilt.ext.tree.InMemoryDurableStore(),
                peerId = peerId,
                userId = userId,
                projectionDriver = projectionDriver,
            )
        }
    }
}
