package io.github.ptitjes.lava.core.repository

import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.CanonicalUrlResolution
import io.github.ptitjes.lava.core.LavaNodeKind
import io.github.ptitjes.lava.core.LavaNodeMetadata
import io.github.ptitjes.lava.core.LavaRoot
import io.github.ptitjes.lava.core.LavaTreeNode
import io.github.ptitjes.lava.core.PathAliasResolution
import io.github.ptitjes.lava.core.RootManifest
import io.github.ptitjes.lava.core.TreeProjection
import io.github.ptitjes.lava.core.util.defaultSqliteDispatcher
import io.github.ptitjes.lava.core.util.runSuspendCatching
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.ext.access.AccessRole
import us.tractat.kuilt.ext.tree.DurableStore
import us.tractat.kuilt.ext.tree.DurableStoreKeys
import us.tractat.kuilt.ext.tree.ReplicatedTree
import us.tractat.kuilt.ext.tree.StoreKey
import us.tractat.kuilt.ext.tree.TreeState
import kotlin.random.Random

/**
 * Reactive domain event emitted on structural tree or root manifest changes.
 */
public sealed interface TreeChangeEvent {
    public val rootId: String

    public data class RootOpened(
        override val rootId: String,
        val manifest: RootManifest,
        val nodes: List<LavaTreeNode>,
    ) : TreeChangeEvent

    public data class RootRenamed(
        override val rootId: String,
        val newName: String,
    ) : TreeChangeEvent

    public data class NodeMutated(
        override val rootId: String,
        val nodeId: String,
        val docId: String?,
        val title: String?,
        val causalWatermark: Int,
        val isLocal: Boolean,
    ) : TreeChangeEvent

    public data class DocRefCreated(
        override val rootId: String,
        val nodeId: String,
        val docId: String,
        val title: String,
    ) : TreeChangeEvent

    public data class PinChanged(
        override val rootId: String,
        val nodeId: String,
        val pinned: Boolean,
    ) : TreeChangeEvent
}

public interface TreeRepository : AutoCloseable {
    public val roots: StateFlow<List<RootItemState>>
    public val treeEvents: Flow<TreeChangeEvent>
    public val expansionStorage: TreeExpansionStorage

    override fun close() {}

    public suspend fun refreshRoots()
    public fun observeTree(rootId: String): StateFlow<List<TreeNodeItemState>>
    public suspend fun createRoot(name: String, rootId: String? = null): RootItemState
    public suspend fun renameRoot(rootId: String, newName: String): Boolean
    public suspend fun createFolder(rootId: String, name: String, parentFolderId: String? = null, sortOrder: Double = 0.0): TreeNodeItemState.Folder
    public suspend fun createNode(rootId: String, name: String, parentFolderId: String? = null, sortOrder: Double = 0.0): TreeNodeItemState.Folder =
        createFolder(rootId, name, parentFolderId, sortOrder)
    public suspend fun createDocRef(rootId: String, docId: String, name: String, docTypeId: String = "lava:type:markdown-ld", parentFolderId: String? = null, sortOrder: Double = 0.0): TreeNodeItemState.DocRef
    public suspend fun createDocAlias(rootId: String, docId: String, name: String, docTypeId: String = "lava:type:markdown-ld", parentFolderId: String? = null, sortOrder: Double = 0.0): TreeNodeItemState.DocAlias
    public suspend fun moveNode(rootId: String, nodeId: String, newParentId: String, sortOrder: Double = 0.0): Boolean
    public suspend fun moveNodeAcrossRoots(sourceRootId: String, nodeId: String, targetRootId: String, targetParentId: String?, sortOrder: Double = 0.0): Boolean
    public suspend fun createCrossRootAlias(sourceRootId: String, nodeId: String, targetRootId: String, targetParentId: String?, sortOrder: Double = 0.0): TreeNodeItemState.DocAlias?
    public suspend fun relinkAlias(rootId: String, nodeId: String, newDocId: String, newDocTypeId: String = "lava:type:markdown-ld", newName: String? = null): Boolean
    public suspend fun renameNode(rootId: String, nodeId: String, newName: String): Boolean
    public suspend fun deleteNode(rootId: String, nodeId: String): Boolean
    public suspend fun setPinned(rootId: String, nodeId: String, pinned: Boolean)
    public suspend fun isPinned(rootId: String, nodeId: String): Boolean
    public suspend fun togglePin(rootId: String, nodeId: String): Boolean {
        val next = !isPinned(rootId, nodeId)
        setPinned(rootId, nodeId, next)
        return next
    }
    public suspend fun getExpandedNodes(rootId: String): Set<String>
    public suspend fun setNodeExpanded(rootId: String, nodeId: String, isExpanded: Boolean)
    public suspend fun saveExpandedNodes(rootId: String, expandedNodeIds: Set<String>)
    public suspend fun setRootShared(rootId: String, isShared: Boolean) {}

    // High-level query and URL resolution methods
    public suspend fun docIdsForRoot(rootId: String): Set<String>
    public suspend fun getEagerDocIds(rootId: String): Set<String>
    public suspend fun findDocTitle(docId: String): String?
    public suspend fun resolveCanonicalUrl(docId: String): CanonicalUrlResolution?
    public suspend fun resolvePathAlias(pathSegments: List<String>): PathAliasResolution?
    public suspend fun resolvePathAlias(url: String): PathAliasResolution?

    // Replication and causal compaction hooks
    public suspend fun encodeTreeState(rootId: String): ByteArray?
    public suspend fun mergeRemoteTreeState(rootId: String, remoteBytes: ByteArray): Boolean
    public suspend fun compactRoot(rootId: String, maxOpsThreshold: Int = 100): Boolean
}

@OptIn(ExperimentalAtomicApi::class)
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
public class LavaTreeRepository(
    public val store: DurableStore,
    public val peerId: String = "peer-default",
    public val userId: String = peerId,
    public val projectionDriver: SqlDriver? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val sqliteDispatcher: CoroutineDispatcher = defaultSqliteDispatcher,
) : TreeRepository {

    @Inject
    public constructor(
        store: DurableStore,
        peerId: String,
        projectionDriver: SqlDriver?,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = store,
        peerId = peerId,
        userId = peerId,
        projectionDriver = projectionDriver,
        dispatcher = dispatcher,
        sqliteDispatcher = defaultSqliteDispatcher,
    )

    public fun peekDocumentTitle(rootId: String, docId: String): String {
        return getInternalRootForTesting(rootId)?.findDocNode(docId)?.name ?: docId
    }

    public suspend fun compactRoot(
        rootId: String,
        moveCut: us.tractat.kuilt.crdt.VersionVector,
        metaCut: us.tractat.kuilt.crdt.VersionVector,
        clockCut: us.tractat.kuilt.crdt.VersionVector,
    ): Boolean = withContext(dispatcher) {
        val root = getOrOpenRoot(rootId) ?: return@withContext false
        root.compact(moveCut, metaCut, clockCut)
        true
    }

    internal val openRootsRef = AtomicReference<Map<String, LavaRoot>>(emptyMap())
    internal val openRoots: Map<String, LavaRoot>
        get() = openRootsRef.load()

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    override val expansionStorage: TreeExpansionStorage = projectionDriver?.let { driver ->
        scope.launch(sqliteDispatcher) {
            runSuspendCatching {
                TreeProjection.createTablesOnDispatcher(driver)
            }
        }
        SqliteTreeExpansionStorage(driver, sqliteDispatcher)
    } ?: InMemoryTreeExpansionStorage()
    private val rootsMutex = Mutex()
    private val pinnedNodes = AtomicReference<Set<Pair<String, String>>>(emptySet())
    private val json = Json { ignoreUnknownKeys = true }

    private val _roots = MutableStateFlow<List<RootItemState>>(emptyList())
    override val roots: StateFlow<List<RootItemState>> = _roots.asStateFlow()

    private val _treeEvents = MutableSharedFlow<TreeChangeEvent>(replay = 16, extraBufferCapacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val treeEvents: Flow<TreeChangeEvent> = _treeEvents.asSharedFlow()

    private val treeFlows = AtomicReference<Map<String, MutableStateFlow<List<TreeNodeItemState>>>>(emptyMap())
    internal val titleListeners = AtomicReference<List<(docId: String, rootId: String, newTitle: String) -> Unit>>(emptyList())

    private fun getOrCreateTreeFlow(
        rootId: String,
        initialFactory: () -> List<TreeNodeItemState> = { emptyList() },
    ): Pair<MutableStateFlow<List<TreeNodeItemState>>, Boolean> {
        treeFlows.load()[rootId]?.let { return it to false }
        val candidate = MutableStateFlow(initialFactory())
        while (true) {
            val current = treeFlows.load()
            current[rootId]?.let { return it to false }
            if (treeFlows.compareAndSet(current, current + (rootId to candidate))) {
                return candidate to true
            }
        }
    }

    public fun addTitleListener(listener: (docId: String, rootId: String, newTitle: String) -> Unit): AutoCloseable {
        titleListeners.update { it + listener }
        return AutoCloseable {
            titleListeners.update { it - listener }
        }
    }

    internal fun notifyTitleListeners(docId: String, rootId: String, newTitle: String) {
        for (listener in titleListeners.load()) {
            listener(docId, rootId, newTitle)
        }
    }

    init {
        scope.launch(dispatcher) {
            refreshRoots()
        }
    }

    override fun close() {
        scope.cancel()
    }

    internal fun getInternalRootForTesting(rootId: String): LavaRoot? {
        return openRootsRef.load()[rootId]
    }

    public fun handleRemoteTreeChange(rootId: String) {
        scope.launch(dispatcher) {
            val root = getOrOpenRoot(rootId) ?: getInternalRootForTesting(rootId) ?: return@launch
            val (flow, _) = getOrCreateTreeFlow(rootId) {
                buildTreeNodesFromRoot(root)
            }
            updateTreeFlow(rootId, flow)
            refreshRoots()
            val nodes = root.listNodes()
            _treeEvents.emit(TreeChangeEvent.RootOpened(rootId, root.manifest, nodes))
            for (nodeId in root.tree.allNodes()) {
                val kind = root.tree.getKind(nodeId)
                val meta = root.tree.getMetadata(nodeId)
                val docId = when (kind) {
                    is LavaNodeKind.DocRef -> kind.docId
                    is LavaNodeKind.DocAlias -> kind.docId
                    else -> null
                }
                if (docId != null && meta != null) {
                    notifyTitleListeners(docId, rootId, meta.name)
                }
                _treeEvents.emit(
                    TreeChangeEvent.NodeMutated(
                        rootId = rootId,
                        nodeId = nodeId,
                        docId = docId,
                        title = meta?.name,
                        causalWatermark = root.tree.lamportClock.toInt(),
                        isLocal = false,
                    )
                )
            }
        }
    }

    internal suspend fun getOrOpenRoot(rootId: String): LavaRoot? = rootsMutex.withLock {
        openRootsRef.load()[rootId]?.let { return it }

        val manifestBytes = store.read(DurableStoreKeys.rootManifest(rootId)) ?: return null
        val manifest = runCatching {
            json.decodeFromString(RootManifest.serializer(), manifestBytes.decodeToString())
        }.getOrElse {
            RootManifest(rootId = rootId, name = rootId)
        }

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

        loadPinnedNodesForRoot(rootId)

        val root = LavaRoot(
            rootId = rootId,
            initialManifest = manifest,
            tree = tree,
            store = store,
        )
        projectionDriver?.let { driver ->
            root.projection = TreeProjection(driver = driver, rootId = rootId, userId = userId, sqliteDispatcher = sqliteDispatcher)
        }
        openRootsRef.update { it + (rootId to root) }
        _treeEvents.tryEmit(TreeChangeEvent.RootOpened(rootId, manifest, root.listNodes()))
        root
    }

    private suspend fun loadPinnedNodesForRoot(rootId: String) {
        val pinnedBytes = store.read(StoreKey("roots/$rootId/pinned.json")) ?: return
        val pinnedList = runCatching {
            json.decodeFromString(ListSerializer(String.serializer()), pinnedBytes.decodeToString())
        }.getOrNull().orEmpty()

        val pairs = pinnedList.map { nodeId -> rootId to nodeId }.toSet()
        if (pairs.isNotEmpty()) {
            pinnedNodes.update { it + pairs }
        }
    }

    private suspend fun persistPinnedNodesForRoot(rootId: String) {
        val nodesForRoot = pinnedNodes.load().filter { it.first == rootId }.map { it.second }
        val bytes = json.encodeToString(ListSerializer(String.serializer()), nodesForRoot).encodeToByteArray()
        store.writeAtomically(StoreKey("roots/$rootId/pinned.json"), bytes)
    }

    override suspend fun refreshRoots(): Unit = withContext(dispatcher) {
        val rootKeys = store.list("roots/")
        val manifestKeys = rootKeys.filter { it.path.endsWith("/manifest.json") }
        val manifests = mutableListOf<RootManifest>()

        for (key in manifestKeys) {
            val rootId = key.path.removePrefix("roots/").removeSuffix("/manifest.json")
            val openRoot = openRootsRef.load()[rootId]
            if (openRoot != null) {
                manifests.add(openRoot.manifest)
            } else {
                val bytes = store.read(key)
                if (bytes != null) {
                    val manifest = runCatching {
                        json.decodeFromString(RootManifest.serializer(), bytes.decodeToString())
                    }.getOrNull()
                    if (manifest != null) {
                        manifests.add(manifest)
                    }
                }
            }
        }

        manifests.sortBy { it.createdAt }

        val pinnedSnapshot = pinnedNodes.load()
        val updatedRoots = manifests.map { manifest ->
            RootItemState(
                rootId = manifest.rootId,
                name = manifest.name,
                createdAt = manifest.createdAt,
                isShared = manifest.isShared,
                role = AccessRole.Owner,
                isPinned = pinnedSnapshot.contains(manifest.rootId to manifest.rootId),
            )
        }
        _roots.update { updatedRoots }
    }

    override suspend fun setRootShared(rootId: String, isShared: Boolean): Unit = withContext(dispatcher) {
        val root = getOrOpenRoot(rootId)
        root?.setShared(isShared)
        refreshRoots()
    }

    override fun observeTree(rootId: String): StateFlow<List<TreeNodeItemState>> {
        val (flow, created) = getOrCreateTreeFlow(rootId) {
            openRootsRef.load()[rootId]?.let { buildTreeNodesFromRoot(it) } ?: emptyList()
        }
        if (created) {
            scope.launch(dispatcher) {
                updateTreeFlow(rootId, flow)
            }
        }
        return flow.asStateFlow()
    }

    private fun buildTreeNodesFromRoot(root: LavaRoot): List<TreeNodeItemState> {
        val rootId = root.rootId
        val pinnedSnapshot = pinnedNodes.load()
        val allNodes = mutableListOf<TreeNodeItemState>()
        fun collect(parentId: String?) {
            val children = root.listChildren(parentId)
            for (child in children) {
                val isNodePinned = pinnedSnapshot.contains(rootId to child.nodeId)
                when (child) {
                    is LavaTreeNode.Folder -> {
                        val subChildren = root.listChildren(child.nodeId)
                        allNodes.add(
                            TreeNodeItemState.Folder(
                                nodeId = child.nodeId,
                                rootId = rootId,
                                parentId = child.parentId,
                                name = child.name,
                                sortOrder = child.sortOrder,
                                isPinned = isNodePinned,
                                childCount = subChildren.size,
                            )
                        )
                        collect(child.nodeId)
                    }
                    is LavaTreeNode.DocRefNode -> {
                        allNodes.add(
                            TreeNodeItemState.DocRef(
                                nodeId = child.nodeId,
                                rootId = rootId,
                                parentId = child.parentId,
                                name = child.name,
                                sortOrder = child.sortOrder,
                                isPinned = isNodePinned,
                                docId = child.docId,
                                docTypeId = child.docTypeId,
                            )
                        )
                    }
                    is LavaTreeNode.DocAliasNode -> {
                        allNodes.add(
                            TreeNodeItemState.DocAlias(
                                nodeId = child.nodeId,
                                rootId = rootId,
                                parentId = child.parentId,
                                name = child.name,
                                sortOrder = child.sortOrder,
                                isPinned = isNodePinned,
                                docId = child.docId,
                                docTypeId = child.docTypeId,
                            )
                        )
                    }
                }
            }
        }
        collect(null)
        return allNodes
    }

    private suspend fun updateTreeFlow(rootId: String, flow: MutableStateFlow<List<TreeNodeItemState>>) = withContext(dispatcher) {
        val root = getOrOpenRoot(rootId) ?: return@withContext
        val nodes = buildTreeNodesFromRoot(root)
        flow.update { nodes }
    }

    override suspend fun createRoot(name: String, rootId: String?): RootItemState = scope.async {
        val effectiveRootId = rootId ?: generateRootId(name)
        val existingManifestBytes = store.read(DurableStoreKeys.rootManifest(effectiveRootId))
        val existingManifest = existingManifestBytes?.let {
            runCatching { json.decodeFromString(RootManifest.serializer(), it.decodeToString()) }.getOrNull()
        }
        val effectiveName = if (existingManifest != null && (name == "Joined Root" || name.isBlank())) {
            existingManifest.name
        } else {
            name
        }
        val manifest = RootManifest(
            rootId = effectiveRootId,
            name = effectiveName,
            createdAt = existingManifest?.createdAt ?: 0L,
            isShared = existingManifest?.isShared ?: false,
        )
        val existingTree = ReplicatedTree.load(
            store = store,
            keyPrefix = "roots/$effectiveRootId",
            replicaId = peerId,
            kindSerializer = LavaNodeKind.serializer(),
            metadataSerializer = LavaNodeMetadata.serializer(),
        )
        val tree = existingTree ?: ReplicatedTree(
            replicaId = peerId,
            kindSerializer = LavaNodeKind.serializer(),
            metadataSerializer = LavaNodeMetadata.serializer(),
        )
        loadPinnedNodesForRoot(effectiveRootId)
        val root = LavaRoot(
            rootId = effectiveRootId,
            initialManifest = manifest,
            tree = tree,
            store = store,
        )
        projectionDriver?.let { driver ->
            root.projection = TreeProjection(driver = driver, rootId = effectiveRootId, userId = userId, sqliteDispatcher = sqliteDispatcher)
        }
        root.persist()
        openRootsRef.update { it + (effectiveRootId to root) }
        refreshRoots()
        val (flow, _) = getOrCreateTreeFlow(effectiveRootId)
        updateTreeFlow(effectiveRootId, flow)
        _treeEvents.emit(TreeChangeEvent.RootOpened(effectiveRootId, manifest, root.listNodes()))

        RootItemState(
            rootId = effectiveRootId,
            name = effectiveName,
            createdAt = manifest.createdAt,
            isShared = manifest.isShared,
            role = AccessRole.Owner,
            isPinned = isPinned(effectiveRootId, effectiveRootId),
        )
    }.await()

    override suspend fun renameRoot(rootId: String, newName: String): Boolean = scope.async {
        val root = getOrOpenRoot(rootId) ?: return@async false
        val success = root.renameRoot(newName)
        if (success) {
            refreshRoots()
            _treeEvents.emit(TreeChangeEvent.RootRenamed(rootId, newName))
        }
        success
    }.await()

    override suspend fun createFolder(
        rootId: String,
        name: String,
        parentFolderId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.Folder = scope.async {
        val root = getOrOpenRoot(rootId) ?: error("Root $rootId not found")
        val folder = root.createFolder(name = name, parentFolderId = parentFolderId, sortOrder = sortOrder)
        val (flow, _) = getOrCreateTreeFlow(rootId)
        updateTreeFlow(rootId, flow)

        _treeEvents.emit(
            TreeChangeEvent.NodeMutated(
                rootId = rootId,
                nodeId = folder.nodeId,
                docId = null,
                title = name,
                causalWatermark = root.tree.lamportClock.toInt(),
                isLocal = true,
            )
        )

        TreeNodeItemState.Folder(
            nodeId = folder.nodeId,
            rootId = rootId,
            parentId = folder.parentId,
            name = folder.name,
            sortOrder = folder.sortOrder,
            isPinned = isPinned(rootId, folder.nodeId),
            childCount = 0,
        )
    }.await()

    override suspend fun createDocRef(
        rootId: String,
        docId: String,
        name: String,
        docTypeId: String,
        parentFolderId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.DocRef = scope.async {
        val root = getOrOpenRoot(rootId) ?: error("Root $rootId not found")
        val docRef = root.createDocRef(name = name, docId = docId, docTypeId = docTypeId, parentFolderId = parentFolderId, sortOrder = sortOrder)
        notifyTitleListeners(docId, rootId, name)
        val (flow, _) = getOrCreateTreeFlow(rootId)
        updateTreeFlow(rootId, flow)

        _treeEvents.emit(
            TreeChangeEvent.DocRefCreated(
                rootId = rootId,
                nodeId = docRef.nodeId,
                docId = docId,
                title = name,
            )
        )
        _treeEvents.emit(
            TreeChangeEvent.NodeMutated(
                rootId = rootId,
                nodeId = docRef.nodeId,
                docId = docId,
                title = name,
                causalWatermark = root.tree.lamportClock.toInt(),
                isLocal = true,
            )
        )

        TreeNodeItemState.DocRef(
            nodeId = docRef.nodeId,
            rootId = rootId,
            parentId = docRef.parentId,
            name = docRef.name,
            sortOrder = docRef.sortOrder,
            isPinned = isPinned(rootId, docRef.nodeId),
            docId = docRef.docId,
            docTypeId = docRef.docTypeId,
        )
    }.await()

    override suspend fun createDocAlias(
        rootId: String,
        docId: String,
        name: String,
        docTypeId: String,
        parentFolderId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.DocAlias = scope.async {
        val root = getOrOpenRoot(rootId) ?: error("Root $rootId not found")
        val docAlias = root.createDocAlias(name = name, docId = docId, docTypeId = docTypeId, parentFolderId = parentFolderId, sortOrder = sortOrder)
        val (flow, _) = getOrCreateTreeFlow(rootId)
        updateTreeFlow(rootId, flow)

        _treeEvents.emit(
            TreeChangeEvent.NodeMutated(
                rootId = rootId,
                nodeId = docAlias.nodeId,
                docId = docId,
                title = name,
                causalWatermark = root.tree.lamportClock.toInt(),
                isLocal = true,
            )
        )

        TreeNodeItemState.DocAlias(
            nodeId = docAlias.nodeId,
            rootId = rootId,
            parentId = docAlias.parentId,
            name = docAlias.name,
            sortOrder = docAlias.sortOrder,
            isPinned = isPinned(rootId, docAlias.nodeId),
            docId = docAlias.docId,
            docTypeId = docAlias.docTypeId,
        )
    }.await()

    override suspend fun moveNode(rootId: String, nodeId: String, newParentId: String, sortOrder: Double): Boolean = scope.async {
        val root = getOrOpenRoot(rootId) ?: return@async false
        val parentFolderId = if (newParentId.isEmpty() || newParentId == rootId) null else newParentId
        val success = root.move(nodeId = nodeId, newParentFolderId = parentFolderId, sortOrder = sortOrder)
        if (success) {
            val (flow, _) = getOrCreateTreeFlow(rootId)
            updateTreeFlow(rootId, flow)
            val meta = root.tree.getMetadata(nodeId)
            val kind = root.tree.getKind(nodeId)
            val docId = when (kind) {
                is LavaNodeKind.DocRef -> kind.docId
                is LavaNodeKind.DocAlias -> kind.docId
                else -> null
            }
            _treeEvents.emit(
                TreeChangeEvent.NodeMutated(
                    rootId = rootId,
                    nodeId = nodeId,
                    docId = docId,
                    title = meta?.name,
                    causalWatermark = root.tree.lamportClock.toInt(),
                    isLocal = true,
                )
            )
        }
        success
    }.await()

    override suspend fun moveNodeAcrossRoots(
        sourceRootId: String,
        nodeId: String,
        targetRootId: String,
        targetParentId: String?,
        sortOrder: Double,
    ): Boolean = scope.async {
        val sourceRoot = getOrOpenRoot(sourceRootId) ?: return@async false
        val targetRoot = getOrOpenRoot(targetRootId) ?: return@async false

        fun findNode(parentId: String?): LavaTreeNode? {
            for (child in sourceRoot.listChildren(parentId)) {
                if (child.nodeId == nodeId) return child
                if (child is LavaTreeNode.Folder) {
                    val found = findNode(child.nodeId)
                    if (found != null) return found
                }
            }
            return null
        }

        val sourceNode = findNode(null) ?: return@async false

        when (sourceNode) {
            is LavaTreeNode.DocRefNode -> {
                val created = targetRoot.createDocRef(
                    name = sourceNode.name,
                    docId = sourceNode.docId,
                    docTypeId = sourceNode.docTypeId,
                    parentFolderId = targetParentId,
                    sortOrder = sortOrder,
                )
                sourceRoot.deleteNode(nodeId)
                _treeEvents.emit(
                    TreeChangeEvent.DocRefCreated(
                        rootId = targetRootId,
                        nodeId = created.nodeId,
                        docId = sourceNode.docId,
                        title = sourceNode.name,
                    )
                )
                _treeEvents.emit(
                    TreeChangeEvent.NodeMutated(
                        rootId = targetRootId,
                        nodeId = created.nodeId,
                        docId = sourceNode.docId,
                        title = sourceNode.name,
                        causalWatermark = targetRoot.tree.lamportClock.toInt(),
                        isLocal = true,
                    )
                )
                _treeEvents.emit(
                    TreeChangeEvent.NodeMutated(
                        rootId = sourceRootId,
                        nodeId = nodeId,
                        docId = sourceNode.docId,
                        title = sourceNode.name,
                        causalWatermark = sourceRoot.tree.lamportClock.toInt(),
                        isLocal = true,
                    )
                )
            }
            is LavaTreeNode.DocAliasNode -> {
                val created = targetRoot.createDocAlias(
                    name = sourceNode.name,
                    docId = sourceNode.docId,
                    docTypeId = sourceNode.docTypeId,
                    parentFolderId = targetParentId,
                    sortOrder = sortOrder,
                )
                sourceRoot.deleteNode(nodeId)
                _treeEvents.emit(
                    TreeChangeEvent.NodeMutated(
                        rootId = targetRootId,
                        nodeId = created.nodeId,
                        docId = sourceNode.docId,
                        title = sourceNode.name,
                        causalWatermark = targetRoot.tree.lamportClock.toInt(),
                        isLocal = true,
                    )
                )
                _treeEvents.emit(
                    TreeChangeEvent.NodeMutated(
                        rootId = sourceRootId,
                        nodeId = nodeId,
                        docId = sourceNode.docId,
                        title = sourceNode.name,
                        causalWatermark = sourceRoot.tree.lamportClock.toInt(),
                        isLocal = true,
                    )
                )
            }
            is LavaTreeNode.Folder -> {
                val createdFolder = targetRoot.createFolder(
                    name = sourceNode.name,
                    parentFolderId = targetParentId,
                    sortOrder = sortOrder,
                )
                suspend fun copyChildren(srcParent: String, dstParent: String) {
                    for (c in sourceRoot.listChildren(srcParent)) {
                        when (c) {
                            is LavaTreeNode.DocRefNode -> {
                                targetRoot.createDocRef(c.name, c.docId, c.docTypeId, dstParent, c.sortOrder)
                            }
                            is LavaTreeNode.DocAliasNode -> {
                                targetRoot.createDocAlias(c.name, c.docId, c.docTypeId, dstParent, c.sortOrder)
                            }
                            is LavaTreeNode.Folder -> {
                                val subFolder = targetRoot.createFolder(c.name, dstParent, c.sortOrder)
                                copyChildren(c.nodeId, subFolder.nodeId)
                            }
                        }
                    }
                }
                copyChildren(sourceNode.nodeId, createdFolder.nodeId)
                sourceRoot.deleteNode(nodeId)
                _treeEvents.emit(
                    TreeChangeEvent.NodeMutated(
                        rootId = targetRootId,
                        nodeId = createdFolder.nodeId,
                        docId = null,
                        title = sourceNode.name,
                        causalWatermark = targetRoot.tree.lamportClock.toInt(),
                        isLocal = true,
                    )
                )
                _treeEvents.emit(
                    TreeChangeEvent.NodeMutated(
                        rootId = sourceRootId,
                        nodeId = nodeId,
                        docId = null,
                        title = sourceNode.name,
                        causalWatermark = sourceRoot.tree.lamportClock.toInt(),
                        isLocal = true,
                    )
                )
            }
        }

        val (sourceFlow, _) = getOrCreateTreeFlow(sourceRootId)
        updateTreeFlow(sourceRootId, sourceFlow)
        val (targetFlow, _) = getOrCreateTreeFlow(targetRootId)
        updateTreeFlow(targetRootId, targetFlow)
        true
    }.await()

    override suspend fun createCrossRootAlias(
        sourceRootId: String,
        nodeId: String,
        targetRootId: String,
        targetParentId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.DocAlias? = scope.async {
        val sourceRoot = getOrOpenRoot(sourceRootId) ?: return@async null
        val targetRoot = getOrOpenRoot(targetRootId) ?: return@async null

        fun findNode(parentId: String?): LavaTreeNode? {
            for (child in sourceRoot.listChildren(parentId)) {
                if (child.nodeId == nodeId) return child
                if (child is LavaTreeNode.Folder) {
                    val found = findNode(child.nodeId)
                    if (found != null) return found
                }
            }
            return null
        }

        val sourceNode = findNode(null) ?: return@async null
        val (docId, docTypeId) = when (sourceNode) {
            is LavaTreeNode.DocRefNode -> sourceNode.docId to sourceNode.docTypeId
            is LavaTreeNode.DocAliasNode -> sourceNode.docId to sourceNode.docTypeId
            is LavaTreeNode.Folder -> return@async null
        }

        val alias = targetRoot.createDocAlias(
            name = sourceNode.name,
            docId = docId,
            docTypeId = docTypeId,
            parentFolderId = targetParentId,
            sortOrder = sortOrder,
        )
        val (targetFlow, _) = getOrCreateTreeFlow(targetRootId)
        updateTreeFlow(targetRootId, targetFlow)

        _treeEvents.emit(
            TreeChangeEvent.NodeMutated(
                rootId = targetRootId,
                nodeId = alias.nodeId,
                docId = docId,
                title = sourceNode.name,
                causalWatermark = targetRoot.tree.lamportClock.toInt(),
                isLocal = true,
            )
        )

        TreeNodeItemState.DocAlias(
            nodeId = alias.nodeId,
            rootId = targetRootId,
            parentId = alias.parentId,
            name = alias.name,
            sortOrder = alias.sortOrder,
            isPinned = isPinned(targetRootId, alias.nodeId),
            docId = alias.docId,
            docTypeId = alias.docTypeId,
        )
    }.await()

    override suspend fun relinkAlias(
        rootId: String,
        nodeId: String,
        newDocId: String,
        newDocTypeId: String,
        newName: String?,
    ): Boolean = scope.async {
        val root = getOrOpenRoot(rootId) ?: return@async false
        val success = root.relinkAlias(nodeId = nodeId, newDocId = newDocId, newDocTypeId = newDocTypeId, newName = newName)
        if (success) {
            val (flow, _) = getOrCreateTreeFlow(rootId)
            updateTreeFlow(rootId, flow)
            val meta = root.tree.getMetadata(nodeId)
            _treeEvents.emit(
                TreeChangeEvent.NodeMutated(
                    rootId = rootId,
                    nodeId = nodeId,
                    docId = newDocId,
                    title = meta?.name ?: newName,
                    causalWatermark = root.tree.lamportClock.toInt(),
                    isLocal = true,
                )
            )
        }
        success
    }.await()

    override suspend fun renameNode(rootId: String, nodeId: String, newName: String): Boolean = scope.async {
        if (nodeId == rootId) {
            return@async renameRoot(rootId, newName)
        }
        val root = getOrOpenRoot(rootId) ?: return@async false
        val success = root.rename(nodeId = nodeId, newName = newName)
        if (success) {
            val (flow, _) = getOrCreateTreeFlow(rootId)
            updateTreeFlow(rootId, flow)
            val kind = root.tree.getKind(nodeId)
            val docId = when (kind) {
                is LavaNodeKind.DocRef -> kind.docId
                is LavaNodeKind.DocAlias -> kind.docId
                else -> null
            }
            if (docId != null) {
                notifyTitleListeners(docId, rootId, newName)
            }
            _treeEvents.emit(
                TreeChangeEvent.NodeMutated(
                    rootId = rootId,
                    nodeId = nodeId,
                    docId = docId,
                    title = newName,
                    causalWatermark = root.tree.lamportClock.toInt(),
                    isLocal = true,
                )
            )
        }
        success
    }.await()

    override suspend fun deleteNode(rootId: String, nodeId: String): Boolean = scope.async {
        val root = getOrOpenRoot(rootId) ?: return@async false
        val meta = root.tree.getMetadata(nodeId)
        val kind = root.tree.getKind(nodeId)
        val docId = when (kind) {
            is LavaNodeKind.DocRef -> kind.docId
            is LavaNodeKind.DocAlias -> kind.docId
            else -> null
        }
        val title = meta?.name

        val success = root.deleteNode(nodeId)
        if (success) {
            val (flow, _) = getOrCreateTreeFlow(rootId)
            updateTreeFlow(rootId, flow)
            _treeEvents.emit(
                TreeChangeEvent.NodeMutated(
                    rootId = rootId,
                    nodeId = nodeId,
                    docId = docId,
                    title = title,
                    causalWatermark = root.tree.lamportClock.toInt(),
                    isLocal = true,
                )
            )
        }
        success
    }.await()

    override suspend fun setPinned(rootId: String, nodeId: String, pinned: Boolean): Unit = scope.async {
        val key = rootId to nodeId
        pinnedNodes.update { if (pinned) it + key else it - key }
        persistPinnedNodesForRoot(rootId)
        val (flow, _) = getOrCreateTreeFlow(rootId)
        updateTreeFlow(rootId, flow)
        if (nodeId == rootId) {
            refreshRoots()
        }
        _treeEvents.emit(TreeChangeEvent.PinChanged(rootId = rootId, nodeId = nodeId, pinned = pinned))
    }.await()

    override suspend fun togglePin(rootId: String, nodeId: String): Boolean = scope.async {
        val key = rootId to nodeId
        var next = false
        pinnedNodes.update { current ->
            next = !current.contains(key)
            if (next) current + key else current - key
        }
        persistPinnedNodesForRoot(rootId)
        val (flow, _) = getOrCreateTreeFlow(rootId)
        updateTreeFlow(rootId, flow)
        if (nodeId == rootId) {
            refreshRoots()
        }
        _treeEvents.emit(TreeChangeEvent.PinChanged(rootId = rootId, nodeId = nodeId, pinned = next))
        next
    }.await()

    override suspend fun isPinned(rootId: String, nodeId: String): Boolean = withContext(dispatcher) {
        pinnedNodes.load().contains(rootId to nodeId)
    }

    override suspend fun getExpandedNodes(rootId: String): Set<String> = withContext(dispatcher) {
        expansionStorage.loadExpandedNodes(rootId)
    }

    override suspend fun setNodeExpanded(rootId: String, nodeId: String, isExpanded: Boolean): Unit = withContext(dispatcher) {
        expansionStorage.setNodeExpanded(rootId, nodeId, isExpanded)
    }

    override suspend fun saveExpandedNodes(rootId: String, expandedNodeIds: Set<String>): Unit = withContext(dispatcher) {
        expansionStorage.saveExpandedNodes(rootId, expandedNodeIds)
    }

    internal fun docIdsForRootSync(rootId: String): Set<String> {
        val root = getInternalRootForTesting(rootId) ?: return emptySet()
        return root.docIds()
    }

    override suspend fun docIdsForRoot(rootId: String): Set<String> = withContext(dispatcher) {
        val root = getOrOpenRoot(rootId) ?: return@withContext emptySet()
        root.docIds()
    }

    internal fun getEagerDocIdsSync(rootId: String): Set<String> {
        val root = getInternalRootForTesting(rootId) ?: return emptySet()
        val result = mutableSetOf<String>()
        for ((_, pinnedNodeId) in pinnedNodes.load().filter { it.first == rootId }) {
            if (pinnedNodeId == rootId || pinnedNodeId == ReplicatedTree.ROOT_ID) {
                result.addAll(root.docIds())
            } else {
                collectDocIdsUnder(root, pinnedNodeId, result)
            }
        }
        return result
    }

    override suspend fun getEagerDocIds(rootId: String): Set<String> = withContext(dispatcher) {
        val root = getOrOpenRoot(rootId) ?: return@withContext emptySet()
        val result = mutableSetOf<String>()

        for ((_, pinnedNodeId) in pinnedNodes.load().filter { it.first == rootId }) {
            if (pinnedNodeId == rootId || pinnedNodeId == ReplicatedTree.ROOT_ID) {
                result.addAll(root.docIds())
            } else {
                collectDocIdsUnder(root, pinnedNodeId, result)
            }
        }
        result
    }

    private fun collectDocIdsUnder(root: LavaRoot, nodeId: String, result: MutableSet<String>) {
        when (val kind = root.tree.getKind(nodeId)) {
            is LavaNodeKind.DocRef -> result.add(kind.docId)
            is LavaNodeKind.DocAlias -> result.add(kind.docId)
            else -> {}
        }
        for (childId in root.tree.childrenOf(nodeId)) {
            collectDocIdsUnder(root, childId, result)
        }
    }

    override suspend fun findDocTitle(docId: String): String? = withContext(dispatcher) {
        refreshRoots()
        val manifestList = _roots.value
        for (manifest in manifestList) {
            val root = getOrOpenRoot(manifest.rootId) ?: continue
            for (nodeId in root.tree.allNodes()) {
                val kind = root.tree.getKind(nodeId)
                if ((kind is LavaNodeKind.DocRef && kind.docId == docId) || (kind is LavaNodeKind.DocAlias && kind.docId == docId)) {
                    val meta = root.tree.getMetadata(nodeId)
                    if (meta != null) return@withContext meta.name
                }
            }
        }
        null
    }

    override suspend fun resolveCanonicalUrl(docId: String): CanonicalUrlResolution? = withContext(dispatcher) {
        refreshRoots()
        val manifestList = _roots.value
        for (manifest in manifestList) {
            val root = getOrOpenRoot(manifest.rootId) ?: continue
            val resolution = root.resolveCanonicalUrl(docId)
            if (resolution != null) return@withContext resolution
        }
        null
    }

    override suspend fun resolvePathAlias(pathSegments: List<String>): PathAliasResolution? = withContext(dispatcher) {
        if (pathSegments.isEmpty()) return@withContext null
        refreshRoots()
        val manifestList = _roots.value

        // Try exact rootId match if first segment is a rootId
        val firstSegment = pathSegments[0]
        val matchingRoot = manifestList.firstOrNull { it.rootId == firstSegment }
        if (matchingRoot != null) {
            val root = getOrOpenRoot(matchingRoot.rootId)
            val res = root?.resolvePathAlias(pathSegments.drop(1))
            if (res != null) return@withContext res
        }

        // Otherwise try resolving against all roots
        for (manifest in manifestList) {
            val root = getOrOpenRoot(manifest.rootId) ?: continue
            val resolution = root.resolvePathAlias(pathSegments)
            if (resolution != null) return@withContext resolution
        }
        null
    }

    override suspend fun resolvePathAlias(url: String): PathAliasResolution? = withContext(dispatcher) {
        val stripped = url.removePrefix("lava:")
        val segments = stripped.split("/").filter { it.isNotBlank() }
        if (segments.isEmpty()) return@withContext null

        refreshRoots()
        val manifestList = _roots.value

        // Format lava:<userId>/<rootId>/<path...>
        if (segments.size >= 3) {
            val rootId = segments[1]
            val root = getOrOpenRoot(rootId)
            if (root != null) {
                val pathSegments = segments.drop(2)
                val res = root.resolvePathAlias(pathSegments)
                if (res != null) return@withContext res
            }
        }

        // Format lava:<rootId>/<path...>
        if (segments.size >= 2) {
            val rootId = segments[0]
            val root = getOrOpenRoot(rootId)
            if (root != null) {
                val pathSegments = segments.drop(1)
                val res = root.resolvePathAlias(pathSegments)
                if (res != null) return@withContext res
            }
        }

        resolvePathAlias(segments)
    }

    override suspend fun encodeTreeState(rootId: String): ByteArray? = withContext(dispatcher) {
        val root = getOrOpenRoot(rootId) ?: return@withContext null
        val treeStateSerializer = TreeState.serializer(LavaNodeKind.serializer(), LavaNodeMetadata.serializer())
        json.encodeToString(treeStateSerializer, root.tree.state).encodeToByteArray()
    }

    override suspend fun mergeRemoteTreeState(rootId: String, remoteBytes: ByteArray): Boolean = withContext(dispatcher) {
        val root = getOrOpenRoot(rootId) ?: return@withContext false
        val treeStateSerializer = TreeState.serializer(LavaNodeKind.serializer(), LavaNodeMetadata.serializer())
        val remoteState = runCatching {
            json.decodeFromString(treeStateSerializer, remoteBytes.decodeToString())
        }.getOrNull() ?: return@withContext false

        val changed = root.tree.piece(remoteState)
        if (changed) {
            root.onRemoteStateMerged()
            refreshRoots()
            val (flow, _) = getOrCreateTreeFlow(rootId)
            updateTreeFlow(rootId, flow)

            for (nodeId in root.tree.allNodes()) {
                val kind = root.tree.getKind(nodeId)
                val meta = root.tree.getMetadata(nodeId)
                val docId = when (kind) {
                    is LavaNodeKind.DocRef -> kind.docId
                    is LavaNodeKind.DocAlias -> kind.docId
                    else -> null
                }
                if (docId != null && meta != null) {
                    notifyTitleListeners(docId, rootId, meta.name)
                }
                _treeEvents.emit(
                    TreeChangeEvent.NodeMutated(
                        rootId = rootId,
                        nodeId = nodeId,
                        docId = docId,
                        title = meta?.name,
                        causalWatermark = root.tree.lamportClock.toInt(),
                        isLocal = false,
                    )
                )
            }
        }
        changed
    }

    override suspend fun compactRoot(rootId: String, maxOpsThreshold: Int): Boolean = withContext(dispatcher) {
        val root = getOrOpenRoot(rootId) ?: return@withContext false
        val cut = VersionVector(mapOf(ReplicaId(peerId) to root.tree.lamportClock))
        val compacted = root.compact(cut, cut, cut)
        if (compacted) {
            val (flow, _) = getOrCreateTreeFlow(rootId)
            updateTreeFlow(rootId, flow)
        }
        compacted
    }

    private fun generateRootId(name: String): String {
        val sanitized = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
        val suffix = Random.nextInt(1000, 9999)
        return if (sanitized.isNotBlank()) "$sanitized-$suffix" else "root-$suffix"
    }
}
