package io.github.ptitjes.lava.core.repository

import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.projection.CanonicalUrlResolution
import io.github.ptitjes.lava.core.projection.PathAliasResolution
import io.github.ptitjes.lava.core.projection.SearchQueryService
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.tree.LavaRoot
import io.github.ptitjes.lava.core.tree.LavaTreeStore
import io.github.ptitjes.lava.core.tree.LavaTreeViewStateStore
import io.github.ptitjes.lava.core.tree.RootManifest
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.core.tree.TreeViewStateStore
import io.github.ptitjes.lava.core.util.defaultSqliteDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.crdt.VersionVector
import kotlin.concurrent.atomics.ExperimentalAtomicApi

public sealed interface TreeChangeEvent {
    public val rootId: String

    public data class RootOpened(
        override val rootId: String,
        val manifest: RootManifest,
        val nodes: List<TreeNodeItemState>,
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
    public suspend fun setNodePinned(rootId: String, nodeId: String, pinned: Boolean) = setPinned(rootId, nodeId, pinned)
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

    public suspend fun docIdsForRoot(rootId: String): Set<String>
    public suspend fun getEagerDocIds(rootId: String): Set<String>
    public suspend fun findDocTitle(docId: String): String?
    public suspend fun resolveCanonicalUrl(docId: String): CanonicalUrlResolution?
    public suspend fun resolvePathAlias(pathSegments: List<String>): PathAliasResolution?
    public suspend fun resolvePathAlias(url: String): PathAliasResolution?

    public suspend fun encodeTreeState(rootId: String): ByteArray?
    public suspend fun mergeRemoteTreeState(rootId: String, remoteBytes: ByteArray): Boolean
    public suspend fun compactRoot(rootId: String, maxOpsThreshold: Int = 100): Boolean
    public suspend fun mergeRootCatalog(remoteCatalog: LWWMap<String, RootManifest>) {}
    public suspend fun getRootCatalog(): LWWMap<String, RootManifest> = LWWMap.empty()
}

@OptIn(ExperimentalAtomicApi::class)
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
public class LavaTreeRepository(
    public val treeStore: TreeStore,
    public val treeViewStateStore: TreeViewStateStore,
    public val searchQueryService: SearchQueryService? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : TreeRepository {

    public constructor(
        store: DurableStore,
        peerId: String = "peer-default",
        userId: String = peerId,
        projectionDriver: SqlDriver? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        sqliteDispatcher: CoroutineDispatcher = defaultSqliteDispatcher,
    ) : this(
        treeStore = LavaTreeStore(store, peerId, userId, dispatcher),
        treeViewStateStore = LavaTreeViewStateStore(projectionDriver, sqliteDispatcher),
        searchQueryService = null,
        dispatcher = dispatcher,
    )

    override val roots: StateFlow<List<RootItemState>>
        get() = treeStore.roots

    override val treeEvents: Flow<TreeChangeEvent>
        get() = treeStore.treeEvents

    override val expansionStorage: TreeExpansionStorage
        get() = treeViewStateStore.expansionStorage

    override fun close() {
        treeStore.close()
        treeViewStateStore.close()
    }

    override suspend fun refreshRoots(): Unit =
        treeStore.refreshRoots()

    override fun observeTree(rootId: String): StateFlow<List<TreeNodeItemState>> =
        treeStore.observeTree(rootId)

    override suspend fun createRoot(name: String, rootId: String?): RootItemState =
        treeStore.createRoot(name, rootId)

    override suspend fun renameRoot(rootId: String, newName: String): Boolean =
        treeStore.renameRoot(rootId, newName)

    override suspend fun createFolder(
        rootId: String,
        name: String,
        parentFolderId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.Folder =
        treeStore.createFolder(rootId, name, parentFolderId, sortOrder)

    override suspend fun createDocRef(
        rootId: String,
        docId: String,
        name: String,
        docTypeId: String,
        parentFolderId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.DocRef =
        treeStore.createDocRef(rootId, docId, name, docTypeId, parentFolderId, sortOrder)

    override suspend fun createDocAlias(
        rootId: String,
        docId: String,
        name: String,
        docTypeId: String,
        parentFolderId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.DocAlias =
        treeStore.createDocAlias(rootId, docId, name, docTypeId, parentFolderId, sortOrder)

    override suspend fun moveNode(rootId: String, nodeId: String, newParentId: String, sortOrder: Double): Boolean =
        treeStore.moveNode(rootId, nodeId, newParentId, sortOrder)

    override suspend fun moveNodeAcrossRoots(
        sourceRootId: String,
        nodeId: String,
        targetRootId: String,
        targetParentId: String?,
        sortOrder: Double,
    ): Boolean =
        treeStore.moveNodeAcrossRoots(sourceRootId, nodeId, targetRootId, targetParentId, sortOrder)

    override suspend fun createCrossRootAlias(
        sourceRootId: String,
        nodeId: String,
        targetRootId: String,
        targetParentId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.DocAlias? =
        treeStore.createCrossRootAlias(sourceRootId, nodeId, targetRootId, targetParentId, sortOrder)

    override suspend fun relinkAlias(
        rootId: String,
        nodeId: String,
        newDocId: String,
        newDocTypeId: String,
        newName: String?,
    ): Boolean =
        treeStore.relinkAlias(rootId, nodeId, newDocId, newDocTypeId, newName)

    override suspend fun renameNode(rootId: String, nodeId: String, newName: String): Boolean =
        treeStore.renameNode(rootId, nodeId, newName)

    override suspend fun deleteNode(rootId: String, nodeId: String): Boolean =
        treeStore.deleteNode(rootId, nodeId)

    override suspend fun setPinned(rootId: String, nodeId: String, pinned: Boolean): Unit =
        treeStore.setPinned(rootId, nodeId, pinned)

    override suspend fun isPinned(rootId: String, nodeId: String): Boolean =
        treeStore.isPinned(rootId, nodeId)

    override suspend fun getExpandedNodes(rootId: String): Set<String> =
        treeViewStateStore.getExpandedNodes(rootId)

    override suspend fun setNodeExpanded(rootId: String, nodeId: String, isExpanded: Boolean): Unit =
        treeViewStateStore.setNodeExpanded(rootId, nodeId, isExpanded)

    override suspend fun saveExpandedNodes(rootId: String, expandedNodeIds: Set<String>): Unit =
        treeViewStateStore.saveExpandedNodes(rootId, expandedNodeIds)

    override suspend fun setRootShared(rootId: String, isShared: Boolean): Unit =
        treeStore.setRootShared(rootId, isShared)

    override suspend fun docIdsForRoot(rootId: String): Set<String> =
        treeStore.docIdsForRoot(rootId)

    override suspend fun getEagerDocIds(rootId: String): Set<String> =
        treeStore.getEagerDocIds(rootId)

    override suspend fun findDocTitle(docId: String): String? =
        treeStore.findDocTitle(docId)

    internal fun getInternalRootForTesting(rootId: String): LavaRoot? =
        (treeStore as? LavaTreeStore)?.getInternalRootForTesting(rootId)

    internal fun buildTreeNodesFromRoot(root: LavaRoot): List<TreeNodeItemState> =
        (treeStore as? LavaTreeStore)?.buildTreeNodesFromRoot(root) ?: emptyList()

    internal suspend fun getOrOpenRoot(rootId: String): LavaRoot? =
        (treeStore as? LavaTreeStore)?.getOrOpenRoot(rootId)

    internal fun docIdsForRootSync(rootId: String): Set<String> =
        (treeStore as? LavaTreeStore)?.docIdsForRootSync(rootId) ?: emptySet()

    internal fun getEagerDocIdsSync(rootId: String): Set<String> =
        (treeStore as? LavaTreeStore)?.getEagerDocIdsSync(rootId) ?: emptySet()

    public fun peekDocumentTitle(rootId: String, docId: String): String =
        treeStore.peekDocumentTitle(rootId, docId)

    public suspend fun compactRoot(
        rootId: String,
        moveCut: VersionVector,
        metaCut: VersionVector,
        clockCut: VersionVector,
    ): Boolean =
        treeStore.compactRoot(rootId, moveCut, metaCut, clockCut)

    public fun handleRemoteTreeChange(rootId: String): Unit =
        treeStore.handleRemoteTreeChange(rootId)

    override suspend fun resolveCanonicalUrl(docId: String): CanonicalUrlResolution? = withContext(dispatcher) {
        val fromSearch = searchQueryService?.resolveCanonicalUrl(docId)
        if (fromSearch != null) return@withContext fromSearch

        treeStore.refreshRoots()
        for (rootItem in treeStore.roots.value) {
            val root = getInternalRootForTesting(rootItem.rootId) ?: continue
            val res = root.resolveCanonicalUrl(docId)
            if (res != null) return@withContext res
        }
        null
    }

    override suspend fun resolvePathAlias(pathSegments: List<String>): PathAliasResolution? = withContext(dispatcher) {
        val fromSearch = searchQueryService?.resolvePathAlias(pathSegments)
        if (fromSearch != null) return@withContext fromSearch

        if (pathSegments.isEmpty()) return@withContext null
        treeStore.refreshRoots()
        val manifestList = treeStore.roots.value

        val firstSegment = pathSegments[0]
        val matchingRoot = manifestList.firstOrNull { it.rootId == firstSegment }
        if (matchingRoot != null) {
            val root = getInternalRootForTesting(matchingRoot.rootId)
            val res = root?.resolvePathAlias(pathSegments.drop(1))
            if (res != null) return@withContext res
        }

        for (manifest in manifestList) {
            val root = getInternalRootForTesting(manifest.rootId) ?: continue
            val resolution = root.resolvePathAlias(pathSegments)
            if (resolution != null) return@withContext resolution
        }
        null
    }

    override suspend fun resolvePathAlias(url: String): PathAliasResolution? = withContext(dispatcher) {
        val fromSearch = searchQueryService?.resolvePathAlias(url)
        if (fromSearch != null) return@withContext fromSearch

        val stripped = url.removePrefix("lava:")
        val segments = stripped.split("/").filter { it.isNotBlank() }
        if (segments.isEmpty()) return@withContext null

        treeStore.refreshRoots()
        val manifestList = treeStore.roots.value

        // Format lava:<userId>/<rootId>/<path...>
        if (segments.size >= 3) {
            val rootId = segments[1]
            val root = getInternalRootForTesting(rootId)
            if (root != null) {
                val pathSegments = segments.drop(2)
                val res = root.resolvePathAlias(pathSegments)
                if (res != null) return@withContext res
            }
        }

        // Format lava:<rootId>/<path...>
        if (segments.size >= 2) {
            val rootId = segments[0]
            val root = getInternalRootForTesting(rootId)
            if (root != null) {
                val pathSegments = segments.drop(1)
                val res = root.resolvePathAlias(pathSegments)
                if (res != null) return@withContext res
            }
        }

        resolvePathAlias(segments)
    }

    override suspend fun encodeTreeState(rootId: String): ByteArray? =
        treeStore.encodeTreeState(rootId)

    override suspend fun mergeRemoteTreeState(rootId: String, remoteBytes: ByteArray): Boolean =
        treeStore.mergeRemoteTreeState(rootId, remoteBytes)

    override suspend fun compactRoot(rootId: String, maxOpsThreshold: Int): Boolean =
        treeStore.compactRoot(rootId, maxOpsThreshold)

    override suspend fun mergeRootCatalog(remoteCatalog: LWWMap<String, RootManifest>): Unit =
        treeStore.mergeRootCatalog(remoteCatalog)

    override suspend fun getRootCatalog(): LWWMap<String, RootManifest> =
        treeStore.getRootCatalog()
}
