package io.github.ptitjes.lava.core.repository

import io.github.ptitjes.lava.core.LavaEngine
import io.github.ptitjes.lava.core.LavaTreeNode
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
    public suspend fun renameNode(rootId: String, nodeId: String, newName: String): Boolean
    public suspend fun deleteNode(rootId: String, nodeId: String): Boolean
    public suspend fun setPinned(rootId: String, nodeId: String, pinned: Boolean)
    public suspend fun isPinned(rootId: String, nodeId: String): Boolean
    public suspend fun getExpandedNodes(rootId: String): Set<String>
    public suspend fun setNodeExpanded(rootId: String, nodeId: String, isExpanded: Boolean)
    public suspend fun saveExpandedNodes(rootId: String, expandedNodeIds: Set<String>)
}

public class LavaTreeRepository(
    private val engine: LavaEngine,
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
                isShared = false,
                role = AccessRole.Owner,
            )
        }
    }

    override fun observeTree(rootId: String): StateFlow<List<TreeNodeItemState>> {
        return treeFlows.getOrPut(rootId) {
            val flow = MutableStateFlow<List<TreeNodeItemState>>(emptyList())
            scope.launch(dispatcher) {
                updateTreeFlow(rootId, flow)
            }
            flow
        }.asStateFlow()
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
        RootItemState(
            rootId = created.rootId,
            name = created.name,
            createdAt = 0L,
            isShared = false,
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
        val success = root.move(nodeId = nodeId, newParentFolderId = newParentId)
        if (success) {
            val flow = treeFlows.getOrPut(rootId) { MutableStateFlow(emptyList()) }
            updateTreeFlow(rootId, flow)
        }
        success
    }

    override suspend fun renameNode(rootId: String, nodeId: String, newName: String): Boolean = withContext(dispatcher) {
        val root = engine.openRoot(rootId) ?: return@withContext false
        root.rename(nodeId = nodeId, newName = newName)
        val flow = treeFlows.getOrPut(rootId) { MutableStateFlow(emptyList()) }
        updateTreeFlow(rootId, flow)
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
