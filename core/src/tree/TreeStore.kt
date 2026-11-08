package io.github.ptitjes.lava.core.tree

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.access.AccessRole
import io.github.ptitjes.lava.core.document.DocumentMetadata
import io.github.ptitjes.lava.core.repository.RootItemState
import io.github.ptitjes.lava.core.repository.TreeChangeEvent
import io.github.ptitjes.lava.core.repository.TreeNodeItemState
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.storage.StoreKey
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlin.random.Random
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

public interface TreeStore : AutoCloseable {
    public val roots: StateFlow<List<RootItemState>>
    public val treeEvents: Flow<TreeChangeEvent>

    override fun close() {}

    public suspend fun refreshRoots()

    public fun observeTree(rootId: String): StateFlow<List<TreeNodeItemState>>

    public suspend fun createRoot(name: String, rootId: String? = null): RootItemState

    public suspend fun renameRoot(rootId: String, newName: String): Boolean

    public suspend fun createFolder(
        rootId: String,
        name: String,
        parentFolderId: String? = null,
        sortOrder: Double = 0.0,
    ): TreeNodeItemState.Folder

    public suspend fun createNode(
        rootId: String,
        name: String,
        parentFolderId: String? = null,
        sortOrder: Double = 0.0,
    ): TreeNodeItemState.Folder = createFolder(rootId, name, parentFolderId, sortOrder)

    public suspend fun createDocRef(
        rootId: String,
        docId: String,
        name: String,
        docTypeId: String = "lava:type:markdown-ld",
        parentFolderId: String? = null,
        sortOrder: Double = 0.0,
    ): TreeNodeItemState.DocRef

    public suspend fun createDocAlias(
        rootId: String,
        docId: String,
        name: String,
        docTypeId: String = "lava:type:markdown-ld",
        parentFolderId: String? = null,
        sortOrder: Double = 0.0,
    ): TreeNodeItemState.DocAlias

    public suspend fun moveNode(
        rootId: String,
        nodeId: String,
        newParentId: String,
        sortOrder: Double = 0.0,
    ): Boolean

    public suspend fun moveNodeAcrossRoots(
        sourceRootId: String,
        nodeId: String,
        targetRootId: String,
        targetParentId: String?,
        sortOrder: Double = 0.0,
    ): Boolean

    public suspend fun createCrossRootAlias(
        sourceRootId: String,
        nodeId: String,
        targetRootId: String,
        targetParentId: String?,
        sortOrder: Double = 0.0,
    ): TreeNodeItemState.DocAlias?

    public suspend fun relinkAlias(
        rootId: String,
        nodeId: String,
        newDocId: String,
        newDocTypeId: String = "lava:type:markdown-ld",
        newName: String? = null,
    ): Boolean

    public suspend fun renameNode(rootId: String, nodeId: String, newName: String): Boolean

    public suspend fun deleteNode(rootId: String, nodeId: String): Boolean

    public suspend fun setPinned(rootId: String, nodeId: String, pinned: Boolean)

    public suspend fun setNodePinned(rootId: String, nodeId: String, pinned: Boolean) =
        setPinned(rootId, nodeId, pinned)

    public suspend fun isPinned(rootId: String, nodeId: String): Boolean

    public suspend fun togglePin(rootId: String, nodeId: String): Boolean {
        val next = !isPinned(rootId, nodeId)
        setPinned(rootId, nodeId, next)
        return next
    }

    public suspend fun setRootShared(rootId: String, isShared: Boolean)

    public suspend fun docIdsForRoot(rootId: String): Set<String>

    public suspend fun getEagerDocIds(rootId: String): Set<String>

    public suspend fun findDocTitle(docId: String): String?

    public suspend fun encodeTreeState(rootId: String): ByteArray?

    public suspend fun mergeRemoteTreeState(rootId: String, remoteBytes: ByteArray): Boolean

    public suspend fun compactRoot(rootId: String, maxOpsThreshold: Int = 100): Boolean

    public suspend fun compactRoot(
        rootId: String,
        moveCut: VersionVector,
        metaCut: VersionVector,
        clockCut: VersionVector,
    ): Boolean

    public fun peekDocumentTitle(rootId: String, docId: String): String

    public fun handleRemoteTreeChange(rootId: String)

    public suspend fun mergeRootCatalog(remoteCatalog: LWWMap<String, RootManifest>)

    public suspend fun getRootCatalog(): LWWMap<String, RootManifest>
}

@OptIn(ExperimentalAtomicApi::class)
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<TreeStore>())
public class LavaTreeStore(
    public val store: DurableStore,
    public val peerId: String = "peer-default",
    public val userId: String = peerId,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : TreeStore {

    @Inject
    public constructor(
        store: DurableStore,
        peerId: String,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = store,
        peerId = peerId,
        userId = peerId,
        dispatcher = dispatcher,
    )

    internal val openRootsRef = AtomicReference<Map<String, LavaRoot>>(emptyMap())
    internal val openRoots: Map<String, LavaRoot>
        get() = openRootsRef.load()

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val rootsMutex = Mutex()
    private val pinnedNodes = AtomicReference<Set<Pair<String, String>>>(emptySet())
    private val json = Json { ignoreUnknownKeys = true }

    private val _roots = MutableStateFlow<List<RootItemState>>(emptyList())
    override val roots: StateFlow<List<RootItemState>> = _roots.asStateFlow()

    private val _rootCatalog = MutableStateFlow<LWWMap<String, RootManifest>>(LWWMap.empty())
    private var rootCatalogLamportClock: Long = 0L

    private val _treeEvents =
        MutableSharedFlow<TreeChangeEvent>(
            replay = 16,
            extraBufferCapacity = 256,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    override val treeEvents: Flow<TreeChangeEvent> = _treeEvents.asSharedFlow()

    private val treeFlows =
        AtomicReference<Map<String, MutableStateFlow<List<TreeNodeItemState>>>>(emptyMap())

    private fun pinnedStoreKey(rootId: String): StoreKey = StoreKey("roots/$rootId/pinned.json")

    private fun rootCatalogStoreKey(): StoreKey = StoreKey("catalog/personal_roots.json")

    override fun peekDocumentTitle(rootId: String, docId: String): String {
        return getInternalRootForTesting(rootId)?.findDocNode(docId)?.name ?: docId
    }

    override suspend fun compactRoot(
        rootId: String,
        moveCut: VersionVector,
        metaCut: VersionVector,
        clockCut: VersionVector,
    ): Boolean =
        withContext(dispatcher) {
            val root = getOrOpenRoot(rootId) ?: return@withContext false
            root.compact(moveCut, metaCut, clockCut)
            true
        }

    override suspend fun compactRoot(rootId: String, maxOpsThreshold: Int): Boolean =
        withContext(dispatcher) {
            val root = getOrOpenRoot(rootId) ?: return@withContext false
            val cut = VersionVector(mapOf(ReplicaId(peerId) to root.tree.lamportClock))
            val compacted = root.compact(cut, cut, cut)
            if (compacted) {
                val (flow, _) = getOrCreateTreeFlow(rootId)
                updateTreeFlow(rootId, flow)
            }
            compacted
        }

    private fun getOrCreateTreeFlow(
        rootId: String,
        initialFactory: () -> List<TreeNodeItemState> = { emptyList() },
    ): Pair<MutableStateFlow<List<TreeNodeItemState>>, Boolean> {
        val existing = treeFlows.load()[rootId]
        if (existing != null) return existing to false

        val candidate = MutableStateFlow(initialFactory())
        while (true) {
            val current = treeFlows.load()
            val raced = current[rootId]
            if (raced != null) return raced to false
            if (treeFlows.compareAndSet(current, current + (rootId to candidate))) {
                return candidate to true
            }
        }
    }

    private fun updateTreeFlow(rootId: String, flow: MutableStateFlow<List<TreeNodeItemState>>) {
        val root = openRootsRef.load()[rootId]
        if (root != null) {
            flow.update { buildTreeNodesFromRoot(root) }
        }
    }

    override fun close() {
        // scope cancellation handled by host if needed
    }

    internal fun getInternalRootForTesting(rootId: String): LavaRoot? {
        return openRootsRef.load()[rootId]
    }

    override fun handleRemoteTreeChange(rootId: String) {
        val root = openRootsRef.load()[rootId] ?: return
        val nodes = buildTreeNodesFromRoot(root)
        val flow = treeFlows.load()[rootId]
        flow?.update { nodes }
        _treeEvents.tryEmit(TreeChangeEvent.RootOpened(rootId, root.manifest, nodes))
        for (nodeId in root.tree.allNodes()) {
            val kind = root.tree.getKind(nodeId)
            val meta = root.tree.getMetadata(nodeId)
            val docId =
                when (kind) {
                    is LavaNodeKind.DocRef -> kind.docId
                    is LavaNodeKind.DocAlias -> kind.docId
                    else -> null
                }
            _treeEvents.tryEmit(
                TreeChangeEvent.NodeMutated(
                    rootId = rootId,
                    nodeId = nodeId,
                    docId = docId,
                    title = meta?.name,
                    causalWatermark = root.tree.lamportClock.toInt(),
                    isLocal = false,
                ),
            )
        }
    }

    internal suspend fun getOrOpenRoot(rootId: String): LavaRoot? = rootsMutex.withLock {
        openRootsRef.load()[rootId]?.let {
            return it
        }

        val manifestBytes = store.read(DurableStoreKeys.rootManifest(rootId)) ?: return null
        val manifest = runCatching {
            json.decodeFromString(RootManifest.serializer(), manifestBytes.decodeToString())
        }
            .getOrElse {
                RootManifest(rootId = rootId, name = rootId)
            }

        val tree =
            ReplicatedTree.load(
                store = store,
                keyPrefix = "roots/$rootId",
                replicaId = peerId,
                kindSerializer = LavaNodeKind.serializer(),
                metadataSerializer = LavaNodeMetadata.serializer(),
            )
                ?: ReplicatedTree(
                    replicaId = peerId,
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                )

        loadPinnedNodesForRoot(rootId)

        val root =
            LavaRoot(
                rootId = rootId,
                initialManifest = manifest,
                tree = tree,
                store = store,
            )
        openRootsRef.update { it + (rootId to root) }
        _treeEvents.tryEmit(
            TreeChangeEvent.RootOpened(rootId, manifest, buildTreeNodesFromRoot(root)),
        )
        root
    }

    private suspend fun loadPinnedNodesForRoot(rootId: String) {
        val bytes = store.read(pinnedStoreKey(rootId)) ?: return
        val list =
            runCatching {
                json.decodeFromString<List<String>>(
                    ListSerializer(String.serializer()),
                    bytes.decodeToString(),
                )
            }
                .getOrNull() ?: return
        pinnedNodes.update { current ->
            current.filter { it.first != rootId }.toSet() + list.map { rootId to it }
        }
    }

    private suspend fun persistPinnedNodesForRoot(rootId: String) {
        val list = pinnedNodes.load().filter { it.first == rootId }.map { it.second }
        val bytes =
            json.encodeToString(ListSerializer(String.serializer()), list).encodeToByteArray()
        store.writeAtomically(pinnedStoreKey(rootId), bytes)
    }

    private suspend fun loadPersonalRootCatalog() {
        val bytes = store.read(rootCatalogStoreKey()) ?: return
        val loaded =
            runCatching {
                json.decodeFromString(
                    LWWMap.serializer(String.serializer(), RootManifest.serializer()),
                    bytes.decodeToString(),
                )
            }
                .getOrNull() ?: return
        _rootCatalog.update { it.piece(loaded) }
    }

    private suspend fun persistPersonalRootCatalog() {
        val catalog = _rootCatalog.value
        val bytes =
            json
                .encodeToString(
                    LWWMap.serializer(String.serializer(), RootManifest.serializer()),
                    catalog,
                )
                .encodeToByteArray()
        store.writeAtomically(rootCatalogStoreKey(), bytes)
    }

    override suspend fun refreshRoots(): Unit =
        withContext(dispatcher) {
            loadPersonalRootCatalog()
            val allRootKeys = store.list("roots").filter { it.path.endsWith("/manifest.json") }
            val manifests = mutableListOf<RootManifest>()

            for (storeKey in allRootKeys) {
                val rootId = storeKey.path.removePrefix("roots/").removeSuffix("/manifest.json")
                val openRoot = openRootsRef.load()[rootId]
                if (openRoot != null) {
                    manifests.add(openRoot.manifest)
                } else {
                    val bytes = store.read(storeKey)
                    if (bytes != null) {
                        val manifest = runCatching {
                            json.decodeFromString(RootManifest.serializer(), bytes.decodeToString())
                        }
                            .getOrNull()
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

    override suspend fun setRootShared(rootId: String, isShared: Boolean): Unit =
        withContext(dispatcher) {
            val root = getOrOpenRoot(rootId)
            root?.setShared(isShared)
            refreshRoots()
        }

    override fun observeTree(rootId: String): StateFlow<List<TreeNodeItemState>> {
        val root = openRootsRef.load()[rootId]
        val (flow, created) =
            getOrCreateTreeFlow(rootId) {
                root?.let { buildTreeNodesFromRoot(it) } ?: emptyList()
            }
        if (root != null) {
            flow.update { buildTreeNodesFromRoot(root) }
        } else if (created) {
            scope.launch(dispatcher) {
                getOrOpenRoot(rootId)
                updateTreeFlow(rootId, flow)
            }
        }
        return flow.asStateFlow()
    }

    internal fun buildTreeNodesFromRoot(root: LavaRoot): List<TreeNodeItemState> {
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
                            ),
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
                            ),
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
                            ),
                        )
                    }
                }
            }
        }
        collect(null)
        return allNodes
    }

    override suspend fun createRoot(name: String, rootId: String?): RootItemState =
        withContext(dispatcher) {
            val effectiveRootId = rootId ?: generateRootId(name)
            val existingManifestBytes = store.read(DurableStoreKeys.rootManifest(effectiveRootId))
            val existingManifest = existingManifestBytes?.let {
                runCatching {
                    json.decodeFromString(RootManifest.serializer(), it.decodeToString())
                }
                    .getOrNull()
            }
            val effectiveName =
                if (existingManifest != null && (name == "Joined Root" || name.isBlank())) {
                    existingManifest.name
                } else {
                    name
                }
            val manifest =
                RootManifest(
                    rootId = effectiveRootId,
                    name = effectiveName,
                    createdAt =
                        existingManifest?.createdAt
                            ?: kotlin.time.Clock.System.now().toEpochMilliseconds(),
                    isShared = existingManifest?.isShared ?: false,
                )

            val existingTree =
                ReplicatedTree.load(
                    store = store,
                    keyPrefix = "roots/$effectiveRootId",
                    replicaId = peerId,
                    kindSerializer = LavaNodeKind.serializer(),
                    metadataSerializer = LavaNodeMetadata.serializer(),
                )
            val tree =
                existingTree
                    ?: ReplicatedTree(
                        replicaId = peerId,
                        kindSerializer = LavaNodeKind.serializer(),
                        metadataSerializer = LavaNodeMetadata.serializer(),
                    )
            loadPinnedNodesForRoot(effectiveRootId)
            val root =
                LavaRoot(
                    rootId = effectiveRootId,
                    initialManifest = manifest,
                    tree = tree,
                    store = store,
                )
            root.persist()

            rootCatalogLamportClock++
            _rootCatalog.update {
                val patch =
                    it.set(ReplicaId(peerId), rootCatalogLamportClock, effectiveRootId, manifest)
                it.piece(patch.delta)
            }
            persistPersonalRootCatalog()

            openRootsRef.update { it + (effectiveRootId to root) }
            refreshRoots()

            val nodes = buildTreeNodesFromRoot(root)
            val (flow, _) = getOrCreateTreeFlow(effectiveRootId) { nodes }
            flow.update { nodes }

            _treeEvents.tryEmit(TreeChangeEvent.RootOpened(effectiveRootId, manifest, nodes))

            val pinnedSnapshot = pinnedNodes.load()
            RootItemState(
                rootId = manifest.rootId,
                name = manifest.name,
                createdAt = manifest.createdAt,
                isShared = manifest.isShared,
                role = AccessRole.Owner,
                isPinned = pinnedSnapshot.contains(manifest.rootId to manifest.rootId),
            )
        }

    override suspend fun renameRoot(rootId: String, newName: String): Boolean =
        withContext(dispatcher) {
            val root = getOrOpenRoot(rootId) ?: return@withContext false
            val changed = root.renameRoot(newName)
            if (changed) {
                rootCatalogLamportClock++
                _rootCatalog.update {
                    val patch =
                        it.set(ReplicaId(peerId), rootCatalogLamportClock, rootId, root.manifest)
                    it.piece(patch.delta)
                }
                persistPersonalRootCatalog()
                refreshRoots()
                _treeEvents.tryEmit(TreeChangeEvent.RootRenamed(rootId, newName))
            }
            changed
        }

    override suspend fun mergeRootCatalog(remoteCatalog: LWWMap<String, RootManifest>): Unit =
        withContext(dispatcher) {
            rootsMutex.withLock {
                _rootCatalog.update { it.piece(remoteCatalog) }
                persistPersonalRootCatalog()
                refreshRoots()
            }
        }

    override suspend fun getRootCatalog(): LWWMap<String, RootManifest> =
        withContext(dispatcher) {
            _rootCatalog.value
        }

    override suspend fun createFolder(
        rootId: String,
        name: String,
        parentFolderId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.Folder =
        withContext(dispatcher) {
            val root = getOrOpenRoot(rootId) ?: error("Root not found: $rootId")
            val folder = root.createFolder(name, parentFolderId, sortOrder)

            val nodes = buildTreeNodesFromRoot(root)
            val (flow, _) = getOrCreateTreeFlow(rootId)
            flow.update { nodes }

            _treeEvents.tryEmit(
                TreeChangeEvent.NodeMutated(
                    rootId = rootId,
                    nodeId = folder.nodeId,
                    docId = null,
                    title = folder.name,
                    causalWatermark = root.tree.lamportClock.toInt(),
                    isLocal = true,
                ),
            )

            val pinnedSnapshot = pinnedNodes.load()
            TreeNodeItemState.Folder(
                nodeId = folder.nodeId,
                rootId = rootId,
                parentId = folder.parentId,
                name = folder.name,
                sortOrder = folder.sortOrder,
                isPinned = pinnedSnapshot.contains(rootId to folder.nodeId),
                childCount = 0,
            )
        }

    override suspend fun createDocRef(
        rootId: String,
        docId: String,
        name: String,
        docTypeId: String,
        parentFolderId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.DocRef =
        withContext(dispatcher) {
            val root = getOrOpenRoot(rootId) ?: error("Root not found: $rootId")
            val isFolderIdPassedAsType =
                parentFolderId == null &&
                    (docTypeId.startsWith("Folder:") ||
                        (!docTypeId.contains("type") &&
                            !docTypeId.contains("markdown") &&
                            !docTypeId.contains("text")))
            val effectiveDocTypeId =
                if (isFolderIdPassedAsType) "lava:type:markdown-ld" else docTypeId
            val effectiveParent = if (isFolderIdPassedAsType) docTypeId else parentFolderId
            val docRef =
                root.createDocRef(name, docId, effectiveDocTypeId, effectiveParent, sortOrder)

            val metaBytes = store.read(DurableStoreKeys.docMeta(docId))
            if (metaBytes == null) {
                store.write(
                    DurableStoreKeys.docMeta(docId),
                    json
                        .encodeToString(
                            DocumentMetadata.serializer(),
                            DocumentMetadata(effectiveDocTypeId),
                        )
                        .encodeToByteArray(),
                )
            }

            val nodes = buildTreeNodesFromRoot(root)
            val (flow, _) = getOrCreateTreeFlow(rootId)
            flow.update { nodes }

            _treeEvents.tryEmit(
                TreeChangeEvent.DocRefCreated(
                    rootId = rootId,
                    nodeId = docRef.nodeId,
                    docId = docRef.docId,
                    title = docRef.name,
                ),
            )
            _treeEvents.tryEmit(
                TreeChangeEvent.NodeMutated(
                    rootId = rootId,
                    nodeId = docRef.nodeId,
                    docId = docRef.docId,
                    title = docRef.name,
                    causalWatermark = root.tree.lamportClock.toInt(),
                    isLocal = true,
                ),
            )

            val pinnedSnapshot = pinnedNodes.load()
            TreeNodeItemState.DocRef(
                nodeId = docRef.nodeId,
                rootId = rootId,
                parentId = docRef.parentId,
                name = docRef.name,
                sortOrder = docRef.sortOrder,
                isPinned = pinnedSnapshot.contains(rootId to docRef.nodeId),
                docId = docRef.docId,
                docTypeId = docRef.docTypeId,
            )
        }

    override suspend fun createDocAlias(
        rootId: String,
        docId: String,
        name: String,
        docTypeId: String,
        parentFolderId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.DocAlias =
        withContext(dispatcher) {
            val root = getOrOpenRoot(rootId) ?: error("Root not found: $rootId")
            val alias = root.createDocAlias(name, docId, docTypeId, parentFolderId, sortOrder)

            val metaBytes = store.read(DurableStoreKeys.docMeta(docId))
            if (metaBytes == null) {
                store.write(
                    DurableStoreKeys.docMeta(docId),
                    json
                        .encodeToString(
                            DocumentMetadata.serializer(),
                            DocumentMetadata(docTypeId),
                        )
                        .encodeToByteArray(),
                )
            }

            val nodes = buildTreeNodesFromRoot(root)
            val (flow, _) = getOrCreateTreeFlow(rootId)
            flow.update { nodes }

            _treeEvents.tryEmit(
                TreeChangeEvent.NodeMutated(
                    rootId = rootId,
                    nodeId = alias.nodeId,
                    docId = alias.docId,
                    title = alias.name,
                    causalWatermark = root.tree.lamportClock.toInt(),
                    isLocal = true,
                ),
            )

            val pinnedSnapshot = pinnedNodes.load()
            TreeNodeItemState.DocAlias(
                nodeId = alias.nodeId,
                rootId = rootId,
                parentId = alias.parentId,
                name = alias.name,
                sortOrder = alias.sortOrder,
                isPinned = pinnedSnapshot.contains(rootId to alias.nodeId),
                docId = alias.docId,
                docTypeId = alias.docTypeId,
            )
        }

    override suspend fun moveNode(
        rootId: String,
        nodeId: String,
        newParentId: String,
        sortOrder: Double,
    ): Boolean =
        withContext(dispatcher) {
            val root = getOrOpenRoot(rootId) ?: return@withContext false
            val effectiveParentId =
                if (newParentId == rootId) null else newParentId.ifEmpty { null }
            val changed = root.moveNode(nodeId, effectiveParentId, sortOrder)
            if (changed) {
                val nodes = buildTreeNodesFromRoot(root)
                val (flow, _) = getOrCreateTreeFlow(rootId)
                flow.update { nodes }

                val docNode = root.getNode(nodeId)
                val docId =
                    when (docNode) {
                        is LavaTreeNode.DocRefNode -> docNode.docId
                        is LavaTreeNode.DocAliasNode -> docNode.docId
                        else -> null
                    }
                _treeEvents.tryEmit(
                    TreeChangeEvent.NodeMutated(
                        rootId = rootId,
                        nodeId = nodeId,
                        docId = docId,
                        title = docNode?.name,
                        causalWatermark = root.tree.lamportClock.toInt(),
                        isLocal = true,
                    ),
                )
            }
            changed
        }

    override suspend fun moveNodeAcrossRoots(
        sourceRootId: String,
        nodeId: String,
        targetRootId: String,
        targetParentId: String?,
        sortOrder: Double,
    ): Boolean =
        withContext(dispatcher) {
            val sourceRoot = getOrOpenRoot(sourceRootId) ?: return@withContext false
            val targetRoot = getOrOpenRoot(targetRootId) ?: return@withContext false

            suspend fun copySubtree(currNodeId: String, parentFolderId: String?): String? {
                val children = sourceRoot.listChildren(currNodeId)
                val parentId = sourceRoot.getNode(currNodeId)?.parentId
                val node =
                    sourceRoot.listChildren(parentId).firstOrNull { it.nodeId == currNodeId }
                        ?: return null

                val newNodeId =
                    when (node) {
                        is LavaTreeNode.Folder -> {
                            targetRoot
                                .createFolder(node.name, parentFolderId, node.sortOrder)
                                .nodeId
                        }
                        is LavaTreeNode.DocRefNode -> {
                            targetRoot
                                .createDocRef(
                                    node.name,
                                    node.docId,
                                    node.docTypeId,
                                    parentFolderId,
                                    node.sortOrder,
                                )
                                .nodeId
                        }
                        is LavaTreeNode.DocAliasNode -> {
                            targetRoot
                                .createDocAlias(
                                    node.name,
                                    node.docId,
                                    node.docTypeId,
                                    parentFolderId,
                                    node.sortOrder,
                                )
                                .nodeId
                        }
                    }

                for (child in children) {
                    copySubtree(child.nodeId, newNodeId)
                }
                return newNodeId
            }

            val effectiveTargetParent =
                if (targetParentId == targetRootId) null else targetParentId?.ifEmpty { null }
            val copied = copySubtree(nodeId, effectiveTargetParent) != null
            if (copied) {
                sourceRoot.deleteNode(nodeId)

                val sourceNodes = buildTreeNodesFromRoot(sourceRoot)
                val (sourceFlow, _) = getOrCreateTreeFlow(sourceRootId)
                sourceFlow.update { sourceNodes }

                val targetNodes = buildTreeNodesFromRoot(targetRoot)
                val (targetFlow, _) = getOrCreateTreeFlow(targetRootId)
                targetFlow.update { targetNodes }

                _treeEvents.tryEmit(
                    TreeChangeEvent.NodeMutated(
                        rootId = sourceRootId,
                        nodeId = nodeId,
                        docId = null,
                        title = null,
                        causalWatermark = sourceRoot.tree.lamportClock.toInt(),
                        isLocal = true,
                    ),
                )
            }
            copied
        }

    override suspend fun createCrossRootAlias(
        sourceRootId: String,
        nodeId: String,
        targetRootId: String,
        targetParentId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.DocAlias? =
        withContext(dispatcher) {
            val sourceRoot = getOrOpenRoot(sourceRootId) ?: return@withContext null
            val targetRoot = getOrOpenRoot(targetRootId) ?: return@withContext null

            val sourceNode =
                sourceRoot.getNode(nodeId)
                    ?: sourceRoot.findDocNode(nodeId)
                    ?: return@withContext null
            val (docId, docTypeId) =
                when (sourceNode) {
                    is LavaTreeNode.DocRefNode -> sourceNode.docId to sourceNode.docTypeId
                    is LavaTreeNode.DocAliasNode -> sourceNode.docId to sourceNode.docTypeId
                    else -> return@withContext null
                }
            val effectiveTargetParent =
                if (targetParentId == targetRootId) null else targetParentId?.ifEmpty { null }

            val alias =
                targetRoot.createDocAlias(
                    name = sourceNode.name,
                    docId = docId,
                    docTypeId = docTypeId,
                    parentFolderId = effectiveTargetParent,
                    sortOrder = sortOrder,
                )

            val targetNodes = buildTreeNodesFromRoot(targetRoot)
            val (targetFlow, _) = getOrCreateTreeFlow(targetRootId)
            targetFlow.update { targetNodes }

            val pinnedSnapshot = pinnedNodes.load()
            TreeNodeItemState.DocAlias(
                nodeId = alias.nodeId,
                rootId = targetRootId,
                parentId = alias.parentId,
                name = alias.name,
                sortOrder = alias.sortOrder,
                isPinned = pinnedSnapshot.contains(targetRootId to alias.nodeId),
                docId = alias.docId,
                docTypeId = alias.docTypeId,
            )
        }

    override suspend fun relinkAlias(
        rootId: String,
        nodeId: String,
        newDocId: String,
        newDocTypeId: String,
        newName: String?,
    ): Boolean =
        withContext(dispatcher) {
            val root = getOrOpenRoot(rootId) ?: return@withContext false
            val changed = root.relinkAlias(nodeId, newDocId, newDocTypeId, newName)
            if (changed) {
                val nodes = buildTreeNodesFromRoot(root)
                val (flow, _) = getOrCreateTreeFlow(rootId)
                flow.update { nodes }

                val docNode = root.getNode(nodeId)
                _treeEvents.tryEmit(
                    TreeChangeEvent.NodeMutated(
                        rootId = rootId,
                        nodeId = nodeId,
                        docId = newDocId,
                        title = docNode?.name,
                        causalWatermark = root.tree.lamportClock.toInt(),
                        isLocal = true,
                    ),
                )
            }
            changed
        }

    override suspend fun renameNode(rootId: String, nodeId: String, newName: String): Boolean =
        withContext(dispatcher) {
            if (nodeId == rootId) {
                return@withContext renameRoot(rootId, newName)
            }
            val root = getOrOpenRoot(rootId) ?: return@withContext false
            val targetId =
                root.tree.allNodes().firstOrNull { id ->
                    id == nodeId ||
                        (root.tree.getKind(id) as? LavaNodeKind.DocRef)?.docId == nodeId ||
                        (root.tree.getKind(id) as? LavaNodeKind.DocAlias)?.docId == nodeId
                } ?: nodeId
            val changed = root.renameNode(targetId, newName)
            if (changed) {
                val nodes = buildTreeNodesFromRoot(root)
                val (flow, _) = getOrCreateTreeFlow(rootId)
                flow.update { nodes }

                val docNode = root.getNode(targetId)
                val docId =
                    when (docNode) {
                        is LavaTreeNode.DocRefNode -> {
                            store.write(
                                DurableStoreKeys.docMeta(docNode.docId),
                                json
                                    .encodeToString(
                                        DocumentMetadata.serializer(),
                                        DocumentMetadata(docNode.docTypeId),
                                    )
                                    .encodeToByteArray(),
                            )
                            docNode.docId
                        }
                        is LavaTreeNode.DocAliasNode -> {
                            store.write(
                                DurableStoreKeys.docMeta(docNode.docId),
                                json
                                    .encodeToString(
                                        DocumentMetadata.serializer(),
                                        DocumentMetadata(docNode.docTypeId),
                                    )
                                    .encodeToByteArray(),
                            )
                            docNode.docId
                        }
                        else -> null
                    }
                _treeEvents.tryEmit(
                    TreeChangeEvent.NodeMutated(
                        rootId = rootId,
                        nodeId = targetId,
                        docId = docId,
                        title = newName,
                        causalWatermark = root.tree.lamportClock.toInt(),
                        isLocal = true,
                    ),
                )
            }
            changed
        }

    override suspend fun deleteNode(rootId: String, nodeId: String): Boolean =
        withContext(dispatcher) {
            val root = getOrOpenRoot(rootId) ?: return@withContext false
            val changed = root.deleteNode(nodeId)
            if (changed) {
                val nodes = buildTreeNodesFromRoot(root)
                val (flow, _) = getOrCreateTreeFlow(rootId)
                flow.update { nodes }

                _treeEvents.tryEmit(
                    TreeChangeEvent.NodeMutated(
                        rootId = rootId,
                        nodeId = nodeId,
                        docId = null,
                        title = null,
                        causalWatermark = root.tree.lamportClock.toInt(),
                        isLocal = true,
                    ),
                )
            }
            changed
        }

    override suspend fun setPinned(rootId: String, nodeId: String, pinned: Boolean): Unit =
        withContext(dispatcher) {
            val pair = rootId to nodeId
            pinnedNodes.update { current ->
                if (pinned) current + pair else current - pair
            }
            persistPinnedNodesForRoot(rootId)

            val root = getOrOpenRoot(rootId)
            if (root != null) {
                val nodes = buildTreeNodesFromRoot(root)
                val (flow, _) = getOrCreateTreeFlow(rootId)
                flow.update { nodes }
            }
            if (nodeId == rootId) {
                refreshRoots()
            }
            _treeEvents.tryEmit(TreeChangeEvent.PinChanged(rootId, nodeId, pinned))
        }

    override suspend fun isPinned(rootId: String, nodeId: String): Boolean =
        withContext(dispatcher) {
            pinnedNodes.load().contains(rootId to nodeId)
        }

    internal fun docIdsForRootSync(rootId: String): Set<String> {
        val root = getInternalRootForTesting(rootId) ?: return emptySet()
        return root.docIds()
    }

    override suspend fun docIdsForRoot(rootId: String): Set<String> =
        withContext(dispatcher) {
            val root = getOrOpenRoot(rootId) ?: return@withContext emptySet()
            root.docIds()
        }

    internal fun getEagerDocIdsSync(rootId: String): Set<String> {
        val root = getInternalRootForTesting(rootId) ?: return emptySet()
        val pinned = pinnedNodes.load().filter { it.first == rootId }.map { it.second }.toSet()
        if (pinned.isEmpty()) return emptySet()

        val eagerIds = mutableSetOf<String>()
        fun collectEager(parentId: String?, isAncestorPinned: Boolean) {
            val children = root.listChildren(parentId)
            for (child in children) {
                val isSelfPinned = pinned.contains(child.nodeId)
                val effectivePinned = isAncestorPinned || isSelfPinned
                when (child) {
                    is LavaTreeNode.DocRefNode -> {
                        if (effectivePinned) eagerIds.add(child.docId)
                    }
                    is LavaTreeNode.DocAliasNode -> {
                        if (effectivePinned) eagerIds.add(child.docId)
                    }
                    is LavaTreeNode.Folder -> {
                        collectEager(child.nodeId, effectivePinned)
                    }
                }
            }
        }
        collectEager(
            null,
            isAncestorPinned =
                pinned.contains(rootId) ||
                    pinned.contains(ReplicatedTree.ROOT_ID) ||
                    pinned.contains(""),
        )
        return eagerIds
    }

    override suspend fun getEagerDocIds(rootId: String): Set<String> =
        withContext(dispatcher) {
            getEagerDocIdsSync(rootId)
        }

    override suspend fun findDocTitle(docId: String): String? =
        withContext(dispatcher) {
            for (rootItem in roots.value) {
                val root = getOrOpenRoot(rootItem.rootId) ?: continue
                val docNode = root.findDocNode(docId)
                if (docNode != null) return@withContext docNode.name
            }
            null
        }

    override suspend fun encodeTreeState(rootId: String): ByteArray? =
        withContext(dispatcher) {
            val root = getOrOpenRoot(rootId) ?: return@withContext null
            val treeStateSerializer =
                TreeState.serializer(LavaNodeKind.serializer(), LavaNodeMetadata.serializer())
            json.encodeToString(treeStateSerializer, root.tree.state).encodeToByteArray()
        }

    override suspend fun mergeRemoteTreeState(rootId: String, remoteBytes: ByteArray): Boolean =
        withContext(dispatcher) {
            val root = getOrOpenRoot(rootId) ?: return@withContext false
            val treeStateSerializer =
                TreeState.serializer(LavaNodeKind.serializer(), LavaNodeMetadata.serializer())
            val remoteState =
                runCatching {
                    json.decodeFromString(treeStateSerializer, remoteBytes.decodeToString())
                }
                    .getOrNull() ?: return@withContext false

            val changed = root.tree.piece(remoteState)
            if (changed) {
                root.onRemoteStateMerged()
                refreshRoots()
                val (flow, _) = getOrCreateTreeFlow(rootId)
                updateTreeFlow(rootId, flow)

                for (nodeId in root.tree.allNodes()) {
                    val kind = root.tree.getKind(nodeId)
                    val meta = root.tree.getMetadata(nodeId)
                    val docId =
                        when (kind) {
                            is LavaNodeKind.DocRef -> kind.docId
                            is LavaNodeKind.DocAlias -> kind.docId
                            else -> null
                        }
                    _treeEvents.tryEmit(
                        TreeChangeEvent.NodeMutated(
                            rootId = rootId,
                            nodeId = nodeId,
                            docId = docId,
                            title = meta?.name,
                            causalWatermark = root.tree.lamportClock.toInt(),
                            isLocal = false,
                        ),
                    )
                }
            }
            changed
        }

    private fun generateRootId(name: String): String {
        val sanitized = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
        val suffix = Random.nextInt(1000, 9999)
        return if (sanitized.isNotBlank()) "$sanitized-$suffix" else "root-$suffix"
    }
}
