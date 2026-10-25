package io.github.ptitjes.lava.core.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.LavaEngine
import io.github.ptitjes.lava.core.LavaTreeNode
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.tractat.kuilt.ext.access.AccessRole

public interface TreeRepository {
    public val roots: StateFlow<List<RootItemState>>
    public val expansionStorage: TreeExpansionStorage
    public suspend fun refreshRoots()
    public fun observeTree(rootId: String): StateFlow<List<TreeNodeItemState>>
    public suspend fun createRoot(name: String, rootId: String? = null): RootItemState
    public suspend fun createFolder(rootId: String, name: String, parentFolderId: String? = null, sortOrder: Double = 0.0): TreeNodeItemState.Folder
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
    public suspend fun getExpandedNodes(rootId: String): Set<String>
    public suspend fun setNodeExpanded(rootId: String, nodeId: String, isExpanded: Boolean)
    public suspend fun saveExpandedNodes(rootId: String, expandedNodeIds: Set<String>)
    public suspend fun setRootShared(rootId: String, isShared: Boolean) {}
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
public class LavaTreeRepository(
    public val engine: LavaEngine,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : TreeRepository {

    override val expansionStorage: TreeExpansionStorage = engine.projectionDriver?.let {
        SqliteTreeExpansionStorage(it, dispatcher)
    } ?: InMemoryTreeExpansionStorage()

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val _roots = MutableStateFlow<List<RootItemState>>(emptyList())
    override val roots: StateFlow<List<RootItemState>> = _roots.asStateFlow()

    private val treeFlows = mutableMapOf<String, MutableStateFlow<List<TreeNodeItemState>>>()

    init {
        engine.addCloseListener {
            scope.cancel()
        }
        engine.addRootManifestListener {
            refreshRoots()
        }
        scope.launch(dispatcher) {
            refreshRoots()
        }
    }

    override suspend fun refreshRoots(): Unit = withContext(dispatcher) {
        val manifests = engine.listRoots()
        _roots.value = manifests.map { manifest ->
            RootItemState(
                rootId = manifest.rootId,
                name = manifest.name,
                createdAt = manifest.createdAt,
                isShared = manifest.isShared,
                role = AccessRole.Owner,
                isPinned = engine.isPinned(manifest.rootId, manifest.rootId),
            )
        }
    }

    override suspend fun setRootShared(rootId: String, isShared: Boolean): Unit = withContext(dispatcher) {
        engine.setRootShared(rootId, isShared)
        refreshRoots()
    }

    private val treeListenersRegistered = mutableSetOf<String>()

    override fun observeTree(rootId: String): StateFlow<List<TreeNodeItemState>> {
        val flow = treeFlows.getOrPut(rootId) {
            MutableStateFlow<List<TreeNodeItemState>>(emptyList())
        }
        if (treeListenersRegistered.add(rootId)) {
            engine.registerTreeChangeListener(rootId) {
                updateTreeFlow(rootId, flow)
            }
        }
        scope.launch(dispatcher) {
            updateTreeFlow(rootId, flow)
        }
        return flow.asStateFlow()
    }

    private suspend fun updateTreeFlow(rootId: String, flow: MutableStateFlow<List<TreeNodeItemState>>) = withContext(dispatcher) {
        val root = engine.openRoot(rootId) ?: return@withContext
        val allNodes = mutableListOf<TreeNodeItemState>()
        fun collect(parentId: String?) {
            val children = root.listChildren(parentId)
            for (child in children) {
                val isNodePinned = engine.isPinned(child.nodeId, rootId)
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
        flow.value = allNodes
    }

    override suspend fun createRoot(name: String, rootId: String?): RootItemState = withContext(dispatcher) {
        val created = if (rootId != null) engine.createRoot(name, rootId) else engine.createRoot(name)
        refreshRoots()
        val flow = treeFlows.getOrPut(created.rootId) { MutableStateFlow(emptyList()) }
        updateTreeFlow(created.rootId, flow)
        val isShared = engine.isRootShared(created.rootId)
        RootItemState(
            rootId = created.rootId,
            name = created.name,
            createdAt = 0L,
            isShared = isShared,
            role = AccessRole.Owner,
        )
    }

    override suspend fun createFolder(
        rootId: String,
        name: String,
        parentFolderId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.Folder = withContext(dispatcher) {
        val root = engine.openRoot(rootId) ?: error("Root $rootId not found")
        val folder = root.createFolder(name = name, parentFolderId = parentFolderId, sortOrder = sortOrder)
        val flow = treeFlows.getOrPut(rootId) { MutableStateFlow(emptyList()) }
        updateTreeFlow(rootId, flow)
        TreeNodeItemState.Folder(
            nodeId = folder.nodeId,
            rootId = rootId,
            parentId = folder.parentId,
            name = folder.name,
            sortOrder = folder.sortOrder,
            isPinned = engine.isPinned(folder.nodeId, rootId),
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
    ): TreeNodeItemState.DocRef = withContext(dispatcher) {
        val root = engine.openRoot(rootId) ?: error("Root $rootId not found")
        val docRef = root.createDocRef(name = name, docId = docId, docTypeId = docTypeId, parentFolderId = parentFolderId, sortOrder = sortOrder)
        val flow = treeFlows.getOrPut(rootId) { MutableStateFlow(emptyList()) }
        updateTreeFlow(rootId, flow)
        TreeNodeItemState.DocRef(
            nodeId = docRef.nodeId,
            rootId = rootId,
            parentId = docRef.parentId,
            name = docRef.name,
            sortOrder = docRef.sortOrder,
            isPinned = engine.isPinned(docRef.nodeId, rootId),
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
    ): TreeNodeItemState.DocAlias = withContext(dispatcher) {
        val root = engine.openRoot(rootId) ?: error("Root $rootId not found")
        val docAlias = root.createDocAlias(name = name, docId = docId, docTypeId = docTypeId, parentFolderId = parentFolderId, sortOrder = sortOrder)
        val flow = treeFlows.getOrPut(rootId) { MutableStateFlow(emptyList()) }
        updateTreeFlow(rootId, flow)
        TreeNodeItemState.DocAlias(
            nodeId = docAlias.nodeId,
            rootId = rootId,
            parentId = docAlias.parentId,
            name = docAlias.name,
            sortOrder = docAlias.sortOrder,
            isPinned = engine.isPinned(docAlias.nodeId, rootId),
            docId = docAlias.docId,
            docTypeId = docAlias.docTypeId,
        )
    }

    override suspend fun moveNode(rootId: String, nodeId: String, newParentId: String, sortOrder: Double): Boolean = withContext(dispatcher) {
        val root = engine.openRoot(rootId) ?: return@withContext false
        val parentFolderId = if (newParentId.isEmpty() || newParentId == rootId) null else newParentId
        val success = root.move(nodeId = nodeId, newParentFolderId = parentFolderId)
        if (success) {
            val flow = treeFlows.getOrPut(rootId) { MutableStateFlow(emptyList()) }
            updateTreeFlow(rootId, flow)
        }
        success
    }

    override suspend fun moveNodeAcrossRoots(
        sourceRootId: String,
        nodeId: String,
        targetRootId: String,
        targetParentId: String?,
        sortOrder: Double,
    ): Boolean = withContext(dispatcher) {
        val sourceRoot = engine.openRoot(sourceRootId) ?: return@withContext false
        val targetRoot = engine.openRoot(targetRootId) ?: return@withContext false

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

        val sourceNode = findNode(null) ?: return@withContext false

        when (sourceNode) {
            is LavaTreeNode.DocRefNode -> {
                targetRoot.createDocRef(
                    name = sourceNode.name,
                    docId = sourceNode.docId,
                    docTypeId = sourceNode.docTypeId,
                    parentFolderId = targetParentId,
                    sortOrder = sortOrder,
                )
                sourceRoot.deleteNode(nodeId)
            }
            is LavaTreeNode.DocAliasNode -> {
                targetRoot.createDocAlias(
                    name = sourceNode.name,
                    docId = sourceNode.docId,
                    docTypeId = sourceNode.docTypeId,
                    parentFolderId = targetParentId,
                    sortOrder = sortOrder,
                )
                sourceRoot.deleteNode(nodeId)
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
            }
        }

        val sourceFlow = treeFlows.getOrPut(sourceRootId) { MutableStateFlow(emptyList()) }
        updateTreeFlow(sourceRootId, sourceFlow)
        val targetFlow = treeFlows.getOrPut(targetRootId) { MutableStateFlow(emptyList()) }
        updateTreeFlow(targetRootId, targetFlow)
        true
    }

    override suspend fun createCrossRootAlias(
        sourceRootId: String,
        nodeId: String,
        targetRootId: String,
        targetParentId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.DocAlias? = withContext(dispatcher) {
        val sourceRoot = engine.openRoot(sourceRootId) ?: return@withContext null
        val targetRoot = engine.openRoot(targetRootId) ?: return@withContext null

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

        val sourceNode = findNode(null) ?: return@withContext null
        val (docId, docTypeId) = when (sourceNode) {
            is LavaTreeNode.DocRefNode -> sourceNode.docId to sourceNode.docTypeId
            is LavaTreeNode.DocAliasNode -> sourceNode.docId to sourceNode.docTypeId
            is LavaTreeNode.Folder -> return@withContext null
        }

        val alias = targetRoot.createDocAlias(
            name = sourceNode.name,
            docId = docId,
            docTypeId = docTypeId,
            parentFolderId = targetParentId,
            sortOrder = sortOrder,
        )
        val targetFlow = treeFlows.getOrPut(targetRootId) { MutableStateFlow(emptyList()) }
        updateTreeFlow(targetRootId, targetFlow)
        TreeNodeItemState.DocAlias(
            nodeId = alias.nodeId,
            rootId = targetRootId,
            parentId = alias.parentId,
            name = alias.name,
            sortOrder = alias.sortOrder,
            isPinned = engine.isPinned(alias.nodeId, targetRootId),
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
    ): Boolean = withContext(dispatcher) {
        val root = engine.openRoot(rootId) ?: return@withContext false
        val success = root.relinkAlias(nodeId = nodeId, newDocId = newDocId, newDocTypeId = newDocTypeId, newName = newName)
        if (success) {
            val flow = treeFlows.getOrPut(rootId) { MutableStateFlow(emptyList()) }
            updateTreeFlow(rootId, flow)
        }
        success
    }

    override suspend fun renameNode(rootId: String, nodeId: String, newName: String): Boolean = withContext(dispatcher) {
        if (nodeId == rootId) {
            val success = engine.renameRoot(rootId, newName)
            if (success) {
                refreshRoots()
            }
            return@withContext success
        }
        val root = engine.openRoot(rootId) ?: return@withContext false
        root.rename(nodeId = nodeId, newName = newName)
        val flow = treeFlows.getOrPut(rootId) { MutableStateFlow(emptyList()) }
        updateTreeFlow(rootId, flow)

        val node = root.findNode(nodeId)
        val docId = when (node) {
            is LavaTreeNode.DocRefNode -> node.docId
            is LavaTreeNode.DocAliasNode -> node.docId
            else -> null
        }
        if (docId != null) {
            engine.indexDocumentText(docId, rootId, newName)
            engine.notifyTitleChanged(docId, rootId, newName)
        }
        true
    }

    override suspend fun deleteNode(rootId: String, nodeId: String): Boolean = withContext(dispatcher) {
        val root = engine.openRoot(rootId) ?: return@withContext false
        val success = root.deleteNode(nodeId)
        if (success) {
            val flow = treeFlows.getOrPut(rootId) { MutableStateFlow(emptyList()) }
            updateTreeFlow(rootId, flow)
        }
        success
    }

    override suspend fun setPinned(rootId: String, nodeId: String, pinned: Boolean): Unit = withContext(dispatcher) {
        if (pinned) {
            engine.pinNode(nodeId, rootId)
        } else {
            engine.unpinNode(nodeId, rootId)
        }
        val flow = treeFlows.getOrPut(rootId) { MutableStateFlow(emptyList()) }
        updateTreeFlow(rootId, flow)
    }

    override suspend fun isPinned(rootId: String, nodeId: String): Boolean = withContext(dispatcher) {
        engine.isPinned(nodeId, rootId)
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
}
