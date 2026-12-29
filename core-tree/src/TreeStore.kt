@file:Suppress(
    "TooManyFunctions",
    "LongMethod",
    "CyclomaticComplexMethod",
    "LargeClass",
    "DestructuringDeclarationWithTooManyEntries",
)

package io.github.ptitjes.lava.core.tree

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.document.DocumentMetadata
import io.github.ptitjes.lava.core.document.docMeta
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.LavaCbor
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.di.CoreLifecycle
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.foundation.storage.TypedStoreKey
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.foundation.storage.write
import io.github.ptitjes.lava.core.foundation.sync.CausalWatermark
import io.github.ptitjes.lava.core.foundation.toRootId
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlin.jvm.JvmName
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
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
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.store.DurableStore

public interface TreeStore : AutoCloseable {
    public val roots: StateFlow<List<RootItemState>>
    public val treeEvents: Flow<TreeChangeEvent>

    override fun close() {}

    public suspend fun refreshRoots()

    public fun observeTree(rootId: RootId): StateFlow<List<TreeNodeItemState>>

    public suspend fun createRoot(name: String, rootId: RootId? = null): RootItemState

    public suspend fun renameRoot(rootId: RootId, newName: String): Boolean

    public suspend fun createFolder(
        rootId: RootId,
        name: String,
        parentFolderId: String? = null,
        sortOrder: Double = 0.0,
    ): TreeNodeItemState.Folder

    public suspend fun createDocRef(
        rootId: RootId,
        docId: DocId,
        name: String,
        docTypeId: DocTypeId = DocTypeIds.MarkdownLd,
        parentFolderId: String? = null,
        sortOrder: Double = 0.0,
    ): TreeNodeItemState.DocRef

    public suspend fun createDocAlias(
        rootId: RootId,
        docId: DocId,
        name: String,
        docTypeId: DocTypeId = DocTypeIds.MarkdownLd,
        parentFolderId: String? = null,
        sortOrder: Double = 0.0,
    ): TreeNodeItemState.DocAlias

    public suspend fun moveNode(
        rootId: RootId,
        nodeId: String,
        newParentId: String,
        sortOrder: Double = 0.0,
    ): Boolean

    public suspend fun moveNodeAcrossRoots(
        sourceRootId: RootId,
        nodeId: String,
        targetRootId: RootId,
        targetParentId: String?,
        sortOrder: Double = 0.0,
    ): Boolean

    public suspend fun createCrossRootAlias(
        sourceRootId: RootId,
        nodeId: String,
        targetRootId: RootId,
        targetParentId: String?,
        sortOrder: Double = 0.0,
    ): TreeNodeItemState.DocAlias?

    public suspend fun relinkAlias(
        rootId: RootId,
        nodeId: String,
        newDocId: DocId,
        newDocTypeId: DocTypeId = DocTypeIds.MarkdownLd,
        newName: String? = null,
    ): Boolean

    public suspend fun renameNode(rootId: RootId, nodeId: String, newName: String): Boolean

    public suspend fun deleteNode(rootId: RootId, nodeId: String): Boolean

    public suspend fun setPinned(rootId: RootId, nodeId: String, pinned: Boolean)

    public suspend fun isPinned(rootId: RootId, nodeId: String): Boolean

    public suspend fun togglePin(rootId: RootId, nodeId: String): Boolean {
        val next = !isPinned(rootId, nodeId)
        setPinned(rootId, nodeId, next)
        return next
    }

    public suspend fun setRootShared(rootId: RootId, isShared: Boolean)

    public suspend fun docIdsForRoot(rootId: RootId): Set<DocId>

    public suspend fun docIdsIncludingTrash(rootId: RootId): Set<DocId>

    public suspend fun docIdsIncludingTrashForRoot(rootId: RootId): Set<DocId> =
        docIdsIncludingTrash(rootId)

    public suspend fun getEagerDocIds(rootId: RootId): Set<DocId>

    public suspend fun findDocTitle(docId: DocId): String?

    public suspend fun encodeTreeState(rootId: RootId): ByteArray?

    public suspend fun encodeTreeStateWithWatermark(
        rootId: RootId,
    ): Pair<ByteArray, CausalWatermark>? {
        val bytes = encodeTreeState(rootId) ?: return null
        val wm = causalWatermark(rootId) ?: CausalWatermark()
        return bytes to wm
    }

    public suspend fun causalWatermark(rootId: RootId): CausalWatermark? = null

    public suspend fun causalFloor(rootId: RootId): VersionVector? = null

    public suspend fun mergeRemoteTreeState(rootId: RootId, remoteBytes: ByteArray): Boolean

    public suspend fun mergeRemoteTreeStateWithWatermark(
        rootId: RootId,
        remoteBytes: ByteArray,
    ): Pair<Boolean, CausalWatermark> {
        val changed = mergeRemoteTreeState(rootId, remoteBytes)
        return changed to (causalWatermark(rootId) ?: CausalWatermark())
    }

    public suspend fun compactRoot(rootId: RootId, maxOpsThreshold: Int = 100): Boolean

    public suspend fun compactRoot(
        rootId: RootId,
        moveCut: VersionVector,
        metaCut: VersionVector,
        clockCut: VersionVector,
    ): Boolean

    public fun peekDocumentTitle(rootId: RootId, docId: DocId): String

    public fun peekDocumentTypeId(rootId: RootId, docId: DocId): DocTypeId? = null

    public fun handleRemoteTreeChange(rootId: RootId)

    public suspend fun mergeRootCatalog(remoteCatalog: LWWMap<String, RootManifest>)

    public suspend fun getRootCatalog(): LWWMap<String, RootManifest>
}

@OptIn(ExperimentalAtomicApi::class)
@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<TreeStore>())
public class LavaTreeStore(
    public val store: DurableStore,
    public val peerId: ReplicaId = ReplicaId("peer-default"),
    public val userId: String = peerId.value,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    lifecycle: CoreLifecycle = CoreLifecycle(),
) : TreeStore {

    init {
        lifecycle.registerCloseable { closeSuspending() }
    }

    @Inject
    public constructor(
        store: DurableStore,
        peerId: ReplicaId,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        lifecycle: CoreLifecycle = CoreLifecycle(),
    ) : this(
        store = store,
        peerId = peerId,
        userId = peerId.value,
        dispatcher = dispatcher,
        lifecycle = lifecycle,
    )

    internal val openRootsRef = AtomicReference<Map<RootId, LavaRoot>>(emptyMap())
    internal val openRoots: Map<RootId, LavaRoot>
        get() = openRootsRef.load()

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val rootsMutex = Mutex()
    private val pinnedNodes = AtomicReference<Set<Pair<RootId, String>>>(emptySet())
    private val json = Json { ignoreUnknownKeys = true }

    private val _roots = MutableStateFlow<List<RootItemState>>(emptyList())
    override val roots: StateFlow<List<RootItemState>> = _roots.asStateFlow()

    private val _rootCatalog = MutableStateFlow<LWWMap<String, RootManifest>>(LWWMap.empty())
    private var rootCatalogLamportClock: Long = 0L

    private object RootCatalogClockKey :
        TypedStoreKey<Long>(
            "tree/personal_root_catalog_clock.json",
            Long.serializer(),
        )

    private val _treeEvents =
        MutableSharedFlow<TreeChangeEvent>(
            replay = 16,
            extraBufferCapacity = 256,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    override val treeEvents: Flow<TreeChangeEvent> = _treeEvents.asSharedFlow()

    private val treeFlows =
        AtomicReference<Map<RootId, MutableStateFlow<List<TreeNodeItemState>>>>(emptyMap())

    private fun pinnedStoreKey(rootId: RootId): TypedStoreKey<List<String>> =
        TypedStoreKey("roots/${rootId.value}/pinned.json", ListSerializer(String.serializer()))

    override fun peekDocumentTitle(rootId: RootId, docId: DocId): String {
        return getInternalRootForTesting(rootId)?.findDocNode(docId)?.name ?: docId.value
    }

    override fun peekDocumentTypeId(rootId: RootId, docId: DocId): DocTypeId? {
        return when (val node = getInternalRootForTesting(rootId)?.findDocNode(docId)) {
            is LavaTreeNode.DocRefNode -> node.docTypeId
            is LavaTreeNode.DocAliasNode -> node.docTypeId
            else -> null
        }
    }

    override suspend fun compactRoot(
        rootId: RootId,
        moveCut: VersionVector,
        metaCut: VersionVector,
        clockCut: VersionVector,
    ): Boolean =
        scope
            .async {
                val root = getOrOpenRoot(rootId) ?: return@async false
                root.compact(moveCut, metaCut, clockCut)
                true
            }
            .await()

    override suspend fun compactRoot(rootId: RootId, maxOpsThreshold: Int): Boolean =
        scope
            .async {
                val root = getOrOpenRoot(rootId) ?: return@async false
                val cut = VersionVector(mapOf(peerId to root.tree.lamportClock))
                val compacted = root.compact(cut, cut, cut)
                if (compacted) {
                    val (flow, _) = getOrCreateTreeFlow(rootId)
                    updateTreeFlow(rootId, flow)
                }
                compacted
            }
            .await()

    private fun getOrCreateTreeFlow(
        rootId: RootId,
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

    private fun updateTreeFlow(rootId: RootId, flow: MutableStateFlow<List<TreeNodeItemState>>) {
        val root = openRootsRef.load()[rootId]
        if (root != null) {
            flow.update { buildTreeNodesFromRoot(root) }
        }
    }

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            runSuspendCatching {
                refreshRoots()
            }
        }
    }

    public suspend fun closeSuspending() {
        val job = scope.coroutineContext[Job]
        withContext(NonCancellable) {
            withTimeoutOrNull(1.seconds) {
                job?.cancelAndJoin()
            }
        }
        scope.cancel()
    }

    override fun close() {
        scope.cancel()
    }

    public fun getInternalRootForTesting(rootId: RootId): LavaRoot? {
        return openRootsRef.load()[rootId]
    }

    @JvmName("getInternalRootForTestingByString")
    public fun getInternalRootForTesting(rootId: String): LavaRoot? =
        getInternalRootForTesting(rootId.toRootId())

    override fun handleRemoteTreeChange(rootId: RootId) {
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

    public suspend fun getOrOpenRoot(rootId: RootId): LavaRoot? = rootsMutex.withLock {
        if (rootId.value.isBlank()) return@withLock null
        openRootsRef.load()[rootId]?.let {
            return it
        }

        val storedManifest = runSuspendCatching {
            store.read(DurableStoreKeys.rootManifest(rootId))
        }
            .getOrNull()
        val catalogManifest = _rootCatalog.value.get(rootId.value)
        val manifest =
            when {
                storedManifest == null && catalogManifest != null -> catalogManifest
                storedManifest != null &&
                    catalogManifest != null &&
                    storedManifest.name == rootId.value &&
                    catalogManifest.name != rootId.value ->
                    catalogManifest
                        .copy(isShared = storedManifest.isShared || catalogManifest.isShared)
                        .also { store.write(DurableStoreKeys.rootManifest(rootId), it) }
                storedManifest != null -> storedManifest
                else ->
                    RootManifest(
                            rootId = rootId,
                            name = rootId.value,
                            isShared = false,
                        )
                        .also { newManifest ->
                            store.write(DurableStoreKeys.rootManifest(rootId), newManifest)
                        }
            }

        val tree =
            ReplicatedTree.load(
                store = store,
                keyPrefix = "roots/${rootId.value}",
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
        val existingIndex =
            runSuspendCatching { store.read(DurableStoreKeys.localRootIndex()) }.getOrNull()
                ?: emptySet()
        if (!existingIndex.contains(rootId)) {
            store.write(DurableStoreKeys.localRootIndex(), existingIndex + rootId)
        }
        _treeEvents.tryEmit(
            TreeChangeEvent.RootOpened(rootId, manifest, buildTreeNodesFromRoot(root)),
        )
        root
    }

    @JvmName("getOrOpenRootByString")
    internal suspend fun getOrOpenRoot(rootId: String): LavaRoot? = getOrOpenRoot(rootId.toRootId())

    private suspend fun recordLocalRootId(rootId: RootId) {
        recordLocalRootIds(setOf(rootId))
    }

    private suspend fun recordLocalRootIds(newRootIds: Set<RootId>) = rootsMutex.withLock {
        val validRootIds = newRootIds.filter { it.value.isNotBlank() }.toSet()
        if (validRootIds.isEmpty()) return@withLock
        val existing =
            runSuspendCatching { store.read(DurableStoreKeys.localRootIndex()) }.getOrNull()
                ?: emptySet()
        val merged = (existing + validRootIds).filter { it.value.isNotBlank() }.toSet()
        if (merged != existing) {
            store.write(DurableStoreKeys.localRootIndex(), merged)
        }
    }

    private suspend fun loadPinnedNodesForRoot(rootId: RootId) {
        val list = runSuspendCatching { store.read(pinnedStoreKey(rootId)) }.getOrNull() ?: return
        pinnedNodes.update { current ->
            current.filter { it.first != rootId }.toSet() + list.map { rootId to it }
        }
    }

    private suspend fun persistPinnedNodesForRoot(rootId: RootId) {
        val list = pinnedNodes.load().filter { it.first == rootId }.map { it.second }
        store.write(pinnedStoreKey(rootId), list)
    }

    private suspend fun loadPersonalRootCatalog() {
        val loaded = runSuspendCatching { store.readPersonalRootCatalog() }.getOrNull()
        if (loaded != null) {
            _rootCatalog.update { it.piece(loaded) }
        }
        val restoredClock = runSuspendCatching { store.read(RootCatalogClockKey) }.getOrNull() ?: 0L
        rootCatalogLamportClock = maxOf(rootCatalogLamportClock, restoredClock)
    }

    private suspend fun persistPersonalRootCatalog() {
        val bytes =
            LavaCbor.encodeToByteArray(
                LWWMap.serializer(String.serializer(), RootManifest.serializer()),
                _rootCatalog.value,
            )
        store.write(DurableStoreKeys.personalRootCatalog(), bytes)
        store.write(RootCatalogClockKey, rootCatalogLamportClock)
    }

    override suspend fun refreshRoots(): Unit =
        withContext(dispatcher) {
            loadPersonalRootCatalog()
            val localIndex =
                runSuspendCatching { store.read(DurableStoreKeys.localRootIndex()) }.getOrNull()
                    ?: emptySet()
            val catalogRootIds = _rootCatalog.value.entries.values.map { it.rootId }.toSet()
            val openRootIds = openRootsRef.load().keys
            val allKnownRootIds =
                (localIndex + catalogRootIds + openRootIds).filter { it.value.isNotBlank() }.toSet()

            if (allKnownRootIds != localIndex) {
                rootsMutex.withLock {
                    val current =
                        runSuspendCatching { store.read(DurableStoreKeys.localRootIndex()) }
                            .getOrNull() ?: emptySet()
                    val merged =
                        (current + allKnownRootIds).filter { it.value.isNotBlank() }.toSet()
                    if (merged != current) {
                        store.write(DurableStoreKeys.localRootIndex(), merged)
                    }
                }
            }

            val manifests = mutableListOf<RootManifest>()
            for (rootId in allKnownRootIds) {
                val openRoot = openRootsRef.load()[rootId]
                if (openRoot != null) {
                    manifests.add(openRoot.manifest)
                } else {
                    val manifest =
                        runSuspendCatching {
                            store.read(DurableStoreKeys.rootManifest(rootId))
                        }
                            .getOrNull() ?: _rootCatalog.value.get(rootId.value)
                    if (manifest != null) {
                        manifests.add(manifest)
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
                    isPinned = pinnedSnapshot.contains(manifest.rootId to manifest.rootId.value),
                )
            }
            _roots.update { updatedRoots }
        }

    override suspend fun setRootShared(rootId: RootId, isShared: Boolean): Unit =
        scope
            .async {
                require(!(isShared && rootId == RootId.DEFAULT_PERSONAL)) {
                    "The base personal root (${RootId.DEFAULT_PERSONAL.value}) cannot be shared."
                }
                val root = getOrOpenRoot(rootId)
                if (root != null) {
                    root.setShared(isShared)
                    recordLocalRootId(rootId)
                }
                refreshRoots()
            }
            .await()

    override fun observeTree(rootId: RootId): StateFlow<List<TreeNodeItemState>> {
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

    override suspend fun createRoot(name: String, rootId: RootId?): RootItemState =
        scope
            .async {
                val effectiveRootId = rootId ?: RootId.random()
                require(effectiveRootId.value.isNotBlank()) { "Root ID must not be blank." }
                val existingManifest = runSuspendCatching {
                    store.read(DurableStoreKeys.rootManifest(effectiveRootId))
                }
                    .getOrNull()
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
                        keyPrefix = "roots/${effectiveRootId.value}",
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
                if (
                    tree.getMetadata(ReplicatedTree.ROOT_ID) == null && effectiveName.isNotBlank()
                ) {
                    tree.updateMetadata(
                        ReplicatedTree.ROOT_ID,
                        LavaNodeMetadata(name = effectiveName),
                    )
                }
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
                        it.set(
                            peerId,
                            rootCatalogLamportClock,
                            effectiveRootId.value,
                            manifest,
                        )
                    it.piece(patch.delta)
                }
                persistPersonalRootCatalog()
                recordLocalRootId(effectiveRootId)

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
                    isPinned = pinnedSnapshot.contains(manifest.rootId to manifest.rootId.value),
                )
            }
            .await()

    override suspend fun renameRoot(rootId: RootId, newName: String): Boolean =
        scope
            .async {
                val root = getOrOpenRoot(rootId) ?: return@async false
                val changed = root.renameRoot(newName)
                if (changed) {
                    rootCatalogLamportClock++
                    _rootCatalog.update {
                        val patch =
                            it.set(
                                peerId,
                                rootCatalogLamportClock,
                                rootId.value,
                                root.manifest,
                            )
                        it.piece(patch.delta)
                    }
                    persistPersonalRootCatalog()
                    recordLocalRootId(rootId)
                    refreshRoots()
                    _treeEvents.tryEmit(TreeChangeEvent.RootRenamed(rootId, newName))
                }
                changed
            }
            .await()

    override suspend fun mergeRootCatalog(remoteCatalog: LWWMap<String, RootManifest>): Unit =
        scope
            .async {
                rootsMutex.withLock {
                    _rootCatalog.update { it.piece(remoteCatalog) }
                    persistPersonalRootCatalog()
                    val manifestRootIds = mutableSetOf<RootId>()
                    for (manifest in _rootCatalog.value.entries.values) {
                        if (manifest.rootId.value.isBlank()) continue
                        val manifestKey = DurableStoreKeys.rootManifest(manifest.rootId)
                        val openRoot = openRootsRef.load()[manifest.rootId]
                        val existingManifest =
                            openRoot?.manifest
                                ?: runSuspendCatching { store.read(manifestKey) }.getOrNull()
                        if (existingManifest == null) {
                            store.write(manifestKey, manifest)
                        } else {
                            val isPlaceholder =
                                existingManifest.name == manifest.rootId.value &&
                                    manifest.name != manifest.rootId.value
                            val updatedManifest =
                                if (isPlaceholder) {
                                    manifest.copy(
                                        isShared = existingManifest.isShared || manifest.isShared,
                                    )
                                } else if (existingManifest.name != manifest.name) {
                                    existingManifest.copy(
                                        name = manifest.name,
                                        isShared = existingManifest.isShared || manifest.isShared,
                                    )
                                } else {
                                    null
                                }
                            if (updatedManifest != null) {
                                if (openRoot != null) {
                                    openRoot.applyManifest(updatedManifest)
                                } else {
                                    store.write(manifestKey, updatedManifest)
                                }
                            }
                        }
                        manifestRootIds.add(manifest.rootId)
                    }
                    val existing =
                        runSuspendCatching { store.read(DurableStoreKeys.localRootIndex()) }
                            .getOrNull() ?: emptySet()
                    val merged = existing + manifestRootIds
                    if (merged != existing) {
                        store.write(DurableStoreKeys.localRootIndex(), merged)
                    }
                }
                refreshRoots()
            }
            .await()

    override suspend fun getRootCatalog(): LWWMap<String, RootManifest> =
        withContext(dispatcher) {
            _rootCatalog.value
        }

    override suspend fun createFolder(
        rootId: RootId,
        name: String,
        parentFolderId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.Folder =
        scope
            .async {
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
            .await()

    override suspend fun createDocRef(
        rootId: RootId,
        docId: DocId,
        name: String,
        docTypeId: DocTypeId,
        parentFolderId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.DocRef =
        scope
            .async {
                val root = getOrOpenRoot(rootId) ?: error("Root not found: $rootId")
                val docRef = root.createDocRef(name, docId, docTypeId, parentFolderId, sortOrder)

                if (store.read(DurableStoreKeys.docMeta(docId)) == null) {
                    store.write(DurableStoreKeys.docMeta(docId), DocumentMetadata(docTypeId.value))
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
            .await()

    override suspend fun createDocAlias(
        rootId: RootId,
        docId: DocId,
        name: String,
        docTypeId: DocTypeId,
        parentFolderId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.DocAlias =
        scope
            .async {
                val root = getOrOpenRoot(rootId) ?: error("Root not found: $rootId")
                val alias = root.createDocAlias(name, docId, docTypeId, parentFolderId, sortOrder)

                if (store.read(DurableStoreKeys.docMeta(docId)) == null) {
                    store.write(DurableStoreKeys.docMeta(docId), DocumentMetadata(docTypeId.value))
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
            .await()

    override suspend fun moveNode(
        rootId: RootId,
        nodeId: String,
        newParentId: String,
        sortOrder: Double,
    ): Boolean =
        scope
            .async {
                val root = getOrOpenRoot(rootId) ?: return@async false
                val effectiveParentId =
                    if (newParentId == rootId.value) null else newParentId.ifEmpty { null }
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
            .await()

    override suspend fun moveNodeAcrossRoots(
        sourceRootId: RootId,
        nodeId: String,
        targetRootId: RootId,
        targetParentId: String?,
        sortOrder: Double,
    ): Boolean =
        scope
            .async {
                val sourceRoot = getOrOpenRoot(sourceRootId) ?: return@async false
                val targetRoot = getOrOpenRoot(targetRootId) ?: return@async false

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
                    if (targetParentId == targetRootId.value) null
                    else targetParentId?.ifEmpty { null }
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
            .await()

    override suspend fun createCrossRootAlias(
        sourceRootId: RootId,
        nodeId: String,
        targetRootId: RootId,
        targetParentId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.DocAlias? =
        scope
            .async {
                val sourceRoot = getOrOpenRoot(sourceRootId) ?: return@async null
                val targetRoot = getOrOpenRoot(targetRootId) ?: return@async null

                val sourceNode =
                    sourceRoot.getNode(nodeId)
                        ?: sourceRoot.findDocNode(DocId(nodeId))
                        ?: return@async null
                val (docId, docTypeId) =
                    when (sourceNode) {
                        is LavaTreeNode.DocRefNode -> sourceNode.docId to sourceNode.docTypeId
                        is LavaTreeNode.DocAliasNode -> sourceNode.docId to sourceNode.docTypeId
                        else -> return@async null
                    }
                val effectiveTargetParent =
                    if (targetParentId == targetRootId.value) null
                    else targetParentId?.ifEmpty { null }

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
            .await()

    override suspend fun relinkAlias(
        rootId: RootId,
        nodeId: String,
        newDocId: DocId,
        newDocTypeId: DocTypeId,
        newName: String?,
    ): Boolean =
        scope
            .async {
                val root = getOrOpenRoot(rootId) ?: return@async false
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
            .await()

    override suspend fun renameNode(rootId: RootId, nodeId: String, newName: String): Boolean =
        scope
            .async {
                if (nodeId == rootId.value) {
                    return@async renameRoot(rootId, newName)
                }
                val root = getOrOpenRoot(rootId) ?: return@async false
                val targetId =
                    root.tree.allNodes().firstOrNull { id ->
                        id == nodeId ||
                            (root.tree.getKind(id) as? LavaNodeKind.DocRef)?.docId?.value ==
                                nodeId ||
                            (root.tree.getKind(id) as? LavaNodeKind.DocAlias)?.docId?.value ==
                                nodeId
                    } ?: nodeId
                val changed = root.renameNode(targetId, newName)
                if (changed) {
                    val nodes = buildTreeNodesFromRoot(root)
                    val (flow, _) = getOrCreateTreeFlow(rootId)
                    flow.update { nodes }

                    val docNode = root.getNode(targetId)
                    val (docId, docTypeId) =
                        when (docNode) {
                            is LavaTreeNode.DocRefNode -> docNode.docId to docNode.docTypeId
                            is LavaTreeNode.DocAliasNode -> docNode.docId to docNode.docTypeId
                            else -> null to null
                        }
                    if (docId != null && docTypeId != null) {
                        store.write(
                            DurableStoreKeys.docMeta(docId),
                            DocumentMetadata(docTypeId.value),
                        )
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
            .await()

    override suspend fun deleteNode(rootId: RootId, nodeId: String): Boolean =
        scope
            .async {
                val root = getOrOpenRoot(rootId) ?: return@async false
                val existingNode = root.getNode(nodeId)
                val deletedSubtreeDocRefs =
                    if (existingNode is LavaTreeNode.Folder) {
                        collectSubtreeDocRefs(root, existingNode.nodeId)
                    } else {
                        emptyList()
                    }
                val changed = root.deleteNode(nodeId)
                if (changed) {
                    val nodes = buildTreeNodesFromRoot(root)
                    val (flow, _) = getOrCreateTreeFlow(rootId)
                    flow.update { nodes }

                    val remainingDocIds = root.docIds()
                    val docId =
                        when (existingNode) {
                            is LavaTreeNode.DocRefNode -> existingNode.docId
                            is LavaTreeNode.DocAliasNode ->
                                existingNode.docId.takeIf { it !in remainingDocIds }
                            else -> null
                        }
                    _treeEvents.tryEmit(
                        TreeChangeEvent.NodeDeleted(
                            rootId = rootId,
                            nodeId = nodeId,
                            parentId = existingNode?.parentId,
                            docId = docId,
                        ),
                    )
                    for (docRef in deletedSubtreeDocRefs) {
                        _treeEvents.tryEmit(
                            TreeChangeEvent.NodeDeleted(
                                rootId = rootId,
                                nodeId = docRef.nodeId,
                                parentId = docRef.parentId,
                                docId = docRef.docId,
                            ),
                        )
                    }
                }
                changed
            }
            .await()

    private fun collectSubtreeDocRefs(
        root: LavaRoot,
        folderId: String,
    ): List<LavaTreeNode.DocRefNode> {
        val docRefs = mutableListOf<LavaTreeNode.DocRefNode>()
        fun visit(parentId: String) {
            for (child in root.listChildren(parentId)) {
                when (child) {
                    is LavaTreeNode.DocRefNode -> docRefs.add(child)
                    is LavaTreeNode.Folder -> visit(child.nodeId)
                    is LavaTreeNode.DocAliasNode -> {}
                }
            }
        }
        visit(folderId)
        return docRefs
    }

    override suspend fun setPinned(rootId: RootId, nodeId: String, pinned: Boolean): Unit =
        scope
            .async {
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
                if (nodeId == rootId.value) {
                    refreshRoots()
                }
                _treeEvents.emit(TreeChangeEvent.PinChanged(rootId, nodeId, pinned))
            }
            .await()

    override suspend fun isPinned(rootId: RootId, nodeId: String): Boolean =
        withContext(dispatcher) {
            pinnedNodes.load().contains(rootId to nodeId)
        }

    internal fun docIdsForRootSync(rootId: RootId): Set<DocId> {
        val root = getInternalRootForTesting(rootId) ?: return emptySet()
        return root.docIds()
    }

    @JvmName("docIdsForRootSyncByString")
    internal fun docIdsForRootSync(rootId: String): Set<String> =
        docIdsForRootSync(rootId.toRootId()).map { it.value }.toSet()

    override suspend fun docIdsForRoot(rootId: RootId): Set<DocId> =
        withContext(dispatcher) {
            val root = getOrOpenRoot(rootId) ?: return@withContext emptySet()
            root.docIds()
        }

    internal fun docIdsIncludingTrashForRootSync(rootId: RootId): Set<DocId> {
        val root = getInternalRootForTesting(rootId) ?: return emptySet()
        return root.docIdsIncludingTrash()
    }

    @JvmName("docIdsIncludingTrashForRootSyncByString")
    internal fun docIdsIncludingTrashForRootSync(rootId: String): Set<String> =
        docIdsIncludingTrashForRootSync(rootId.toRootId()).map { it.value }.toSet()

    override suspend fun docIdsIncludingTrash(rootId: RootId): Set<DocId> =
        withContext(dispatcher) {
            val root = getOrOpenRoot(rootId) ?: return@withContext emptySet()
            root.docIdsIncludingTrash()
        }

    internal fun getEagerDocIdsSync(rootId: RootId): Set<DocId> {
        val root = getInternalRootForTesting(rootId) ?: return emptySet()
        val pinned = pinnedNodes.load().filter { it.first == rootId }.map { it.second }.toSet()
        if (pinned.isEmpty()) return emptySet()

        val eagerIds = mutableSetOf<DocId>()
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
                pinned.contains(rootId.value) ||
                    pinned.contains(ReplicatedTree.ROOT_ID) ||
                    pinned.contains(""),
        )
        return eagerIds
    }

    @JvmName("getEagerDocIdsSyncByString")
    internal fun getEagerDocIdsSync(rootId: String): Set<String> =
        getEagerDocIdsSync(rootId.toRootId()).map { it.value }.toSet()

    override suspend fun getEagerDocIds(rootId: RootId): Set<DocId> =
        withContext(dispatcher) {
            getEagerDocIdsSync(rootId)
        }

    override suspend fun findDocTitle(docId: DocId): String? =
        withContext(dispatcher) {
            for (rootItem in roots.value) {
                val root = getOrOpenRoot(rootItem.rootId) ?: continue
                val docNode = root.findDocNode(docId)
                if (docNode != null) return@withContext docNode.name
            }
            null
        }

    override suspend fun encodeTreeState(rootId: RootId): ByteArray? =
        encodeTreeStateWithWatermark(rootId)?.first

    override suspend fun encodeTreeStateWithWatermark(
        rootId: RootId,
    ): Pair<ByteArray, CausalWatermark>? =
        withContext(dispatcher) {
            val root = getOrOpenRoot(rootId) ?: return@withContext null
            val state = root.tree.state
            val treeStateSerializer =
                TreeState.serializer(LavaNodeKind.serializer(), LavaNodeMetadata.serializer())
            val bytes = json.encodeToString(treeStateSerializer, state).encodeToByteArray()
            bytes to state.causalWatermark()
        }

    override suspend fun causalWatermark(rootId: RootId): CausalWatermark? =
        withContext(dispatcher) {
            val root = getOrOpenRoot(rootId) ?: return@withContext null
            root.tree.state.causalWatermark()
        }

    override suspend fun causalFloor(rootId: RootId): VersionVector? =
        withContext(dispatcher) {
            val root = getOrOpenRoot(rootId) ?: return@withContext null
            root.tree.state.causalFloor()
        }

    override suspend fun mergeRemoteTreeState(rootId: RootId, remoteBytes: ByteArray): Boolean =
        mergeRemoteTreeStateWithWatermark(rootId, remoteBytes).first

    override suspend fun mergeRemoteTreeStateWithWatermark(
        rootId: RootId,
        remoteBytes: ByteArray,
    ): Pair<Boolean, CausalWatermark> =
        scope
            .async {
                val root = getOrOpenRoot(rootId) ?: return@async false to CausalWatermark()
                val treeStateSerializer =
                    TreeState.serializer(LavaNodeKind.serializer(), LavaNodeMetadata.serializer())
                val remoteState =
                    runCatching {
                        json.decodeFromString(treeStateSerializer, remoteBytes.decodeToString())
                    }
                        .getOrNull() ?: return@async false to root.tree.state.causalWatermark()

                val changed = root.tree.piece(remoteState)
                val wm = root.tree.state.causalWatermark()
                if (changed) {
                    for (nodeId in root.tree.allNodes()) {
                        val kind = root.tree.getKind(nodeId)
                        if (kind is LavaNodeKind.DocRef) {
                            val metaKey = DurableStoreKeys.docMeta(kind.docId)
                            if (store.read(metaKey) == null) {
                                store.write(metaKey, DocumentMetadata(kind.docTypeId.value))
                            }
                        }
                    }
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
                changed to wm
            }
            .await()
}
