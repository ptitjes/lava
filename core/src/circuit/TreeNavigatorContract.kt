package io.github.ptitjes.lava.core.circuit

import io.github.ptitjes.lava.core.repository.RootItemState
import io.github.ptitjes.lava.core.repository.TreeNodeItemState
import io.github.ptitjes.lava.core.repository.TreeRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import us.tractat.kuilt.ext.access.AccessRole

@Serializable
public data class TreeNavigatorScreen(
    val initialRootId: String? = null,
) : CircuitScreen

@Serializable
public sealed class TreeItemRow {
    public abstract val id: String
    public abstract val rootId: String
    public abstract val depth: Int
    public abstract val isPinned: Boolean
    public abstract val activeGuidelineDepths: Set<Int>
    public abstract val isLastSibling: Boolean

    @Serializable
    public data class RootRow(
        override val id: String,
        override val rootId: String,
        val name: String,
        val isExpanded: Boolean,
        val isShared: Boolean = false,
        val role: AccessRole = AccessRole.Owner,
        override val depth: Int = 0,
        override val isPinned: Boolean = false,
        override val activeGuidelineDepths: Set<Int> = emptySet(),
        override val isLastSibling: Boolean = false,
    ) : TreeItemRow()

    @Serializable
    public data class FolderRow(
        override val id: String,
        override val rootId: String,
        val parentId: String?,
        val name: String,
        val isExpanded: Boolean,
        val childCount: Int,
        override val depth: Int,
        override val isPinned: Boolean = false,
        override val activeGuidelineDepths: Set<Int> = emptySet(),
        override val isLastSibling: Boolean = false,
    ) : TreeItemRow()

    @Serializable
    public data class DocRefRow(
        override val id: String,
        override val rootId: String,
        val parentId: String?,
        val name: String,
        val docId: String,
        val docTypeId: String,
        override val depth: Int,
        override val isPinned: Boolean = false,
        override val activeGuidelineDepths: Set<Int> = emptySet(),
        override val isLastSibling: Boolean = false,
    ) : TreeItemRow()

    @Serializable
    public data class DocAliasRow(
        override val id: String,
        override val rootId: String,
        val parentId: String?,
        val name: String,
        val docId: String,
        val docTypeId: String,
        val isBroken: Boolean = false,
        val targetPath: String? = null,
        override val depth: Int,
        override val isPinned: Boolean = false,
        override val activeGuidelineDepths: Set<Int> = emptySet(),
        override val isLastSibling: Boolean = false,
    ) : TreeItemRow()
}

public fun projectLinearizedTree(
    roots: List<RootItemState>,
    nodesByRoot: Map<String, List<TreeNodeItemState>>,
    expandedNodeIds: Set<String>,
): List<TreeItemRow> {
    val result = mutableListOf<TreeItemRow>()

    roots.forEachIndexed { rootIdx, root ->
        val isRootLast = (rootIdx == roots.size - 1)
        val isRootExpanded = expandedNodeIds.contains(root.rootId)

        result.add(
            TreeItemRow.RootRow(
                id = root.rootId,
                rootId = root.rootId,
                name = root.name,
                isExpanded = isRootExpanded,
                isShared = root.isShared,
                role = root.role,
                depth = 0,
                isPinned = false,
                activeGuidelineDepths = emptySet(),
                isLastSibling = isRootLast,
            )
        )

        if (isRootExpanded) {
            val nodes = nodesByRoot[root.rootId] ?: emptyList()
            val childrenByParent = nodes.groupBy { it.parentId }

            fun traverseChildren(
                parentId: String?,
                currentDepth: Int,
                activeGuidelines: Set<Int>,
            ) {
                val children = (childrenByParent[parentId] ?: emptyList())
                    .sortedWith(compareBy({ it.sortOrder }, { it.name }))

                children.forEachIndexed { childIdx, child ->
                    val isLastChild = (childIdx == children.size - 1)
                    val nextGuidelines = if (isLastChild) {
                        activeGuidelines
                    } else {
                        activeGuidelines + currentDepth
                    }

                    when (child) {
                        is TreeNodeItemState.Folder -> {
                            val isFolderExpanded = expandedNodeIds.contains(child.nodeId)
                            result.add(
                                TreeItemRow.FolderRow(
                                    id = child.nodeId,
                                    rootId = child.rootId,
                                    parentId = child.parentId,
                                    name = child.name,
                                    isExpanded = isFolderExpanded,
                                    childCount = child.childCount,
                                    depth = currentDepth,
                                    isPinned = child.isPinned,
                                    activeGuidelineDepths = activeGuidelines,
                                    isLastSibling = isLastChild,
                                )
                            )
                            if (isFolderExpanded) {
                                traverseChildren(
                                    parentId = child.nodeId,
                                    currentDepth = currentDepth + 1,
                                    activeGuidelines = nextGuidelines,
                                )
                            }
                        }
                        is TreeNodeItemState.DocRef -> {
                            result.add(
                                TreeItemRow.DocRefRow(
                                    id = child.nodeId,
                                    rootId = child.rootId,
                                    parentId = child.parentId,
                                    name = child.name,
                                    docId = child.docId,
                                    docTypeId = child.docTypeId,
                                    depth = currentDepth,
                                    isPinned = child.isPinned,
                                    activeGuidelineDepths = activeGuidelines,
                                    isLastSibling = isLastChild,
                                )
                            )
                        }
                        is TreeNodeItemState.DocAlias -> {
                            result.add(
                                TreeItemRow.DocAliasRow(
                                    id = child.nodeId,
                                    rootId = child.rootId,
                                    parentId = child.parentId,
                                    name = child.name,
                                    docId = child.docId,
                                    docTypeId = child.docTypeId,
                                    isBroken = child.isBroken,
                                    targetPath = child.targetPath,
                                    depth = currentDepth,
                                    isPinned = child.isPinned,
                                    activeGuidelineDepths = activeGuidelines,
                                    isLastSibling = isLastChild,
                                )
                            )
                        }
                    }
                }
            }

            val initialGuidelines = if (isRootLast) emptySet() else setOf(0)
            traverseChildren(
                parentId = null,
                currentDepth = 1,
                activeGuidelines = initialGuidelines,
            )
        }
    }

    return result
}

public sealed interface TreeNavigatorUiEvent : CircuitUiEvent {
    public data class SelectRoot(val rootId: String) : TreeNavigatorUiEvent
    public data class SelectNode(val nodeId: String) : TreeNavigatorUiEvent
    public data class SelectRange(val targetNodeId: String) : TreeNavigatorUiEvent
    public data class ToggleExpand(val nodeId: String) : TreeNavigatorUiEvent
    public data class ExpandNode(val nodeId: String) : TreeNavigatorUiEvent
    public data class CollapseNode(val nodeId: String) : TreeNavigatorUiEvent
    public data class ExpandAll(val rootId: String? = null) : TreeNavigatorUiEvent
    public data class CollapseAll(val rootId: String? = null) : TreeNavigatorUiEvent
    public data class NavigateUp(val extendSelection: Boolean = false) : TreeNavigatorUiEvent
    public data class NavigateDown(val extendSelection: Boolean = false) : TreeNavigatorUiEvent
    public data object NavigateRight : TreeNavigatorUiEvent
    public data object NavigateLeft : TreeNavigatorUiEvent
    public data class QuickPreview(val nodeId: String? = null) : TreeNavigatorUiEvent
    public data object ActivateSelected : TreeNavigatorUiEvent
    public data class CreateFolder(val rootId: String, val name: String, val parentFolderId: String? = null) : TreeNavigatorUiEvent
    public data class CreateDoc(val rootId: String, val name: String, val docTypeId: String = "lava:type:markdown-ld", val parentFolderId: String? = null) : TreeNavigatorUiEvent
    public data class MoveNode(val rootId: String, val nodeId: String, val newParentId: String, val sortOrder: Double) : TreeNavigatorUiEvent
    public data class RenameNode(val rootId: String, val nodeId: String, val newName: String) : TreeNavigatorUiEvent
    public data class DeleteNode(val rootId: String, val nodeId: String) : TreeNavigatorUiEvent
    public data class TogglePin(val rootId: String, val nodeId: String) : TreeNavigatorUiEvent
}

public data class TreeNavigatorUiState(
    val roots: List<RootItemState> = emptyList(),
    val activeRootId: String? = null,
    val treeNodes: List<TreeNodeItemState> = emptyList(),
    val linearizedItems: List<TreeItemRow> = emptyList(),
    val expandedNodeIds: Set<String> = emptySet(),
    val selectedNodeId: String? = null,
    val selectedNodeIds: Set<String> = emptySet(),
    val previewDocId: String? = null,
    val activeDocId: String? = null,
    val eventSink: (TreeNavigatorUiEvent) -> Unit,
) : CircuitUiState

public class TreeNavigatorPresenter(
    private val repository: TreeRepository,
    private val screen: TreeNavigatorScreen,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : Presenter<TreeNavigatorUiState> {

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun present(scope: CoroutineScope): StateFlow<TreeNavigatorUiState> {
        val activeRootFlow = MutableStateFlow(screen.initialRootId)
        val expandedNodesFlow = MutableStateFlow<Set<String>>(emptySet())
        val selectedNodeFlow = MutableStateFlow<String?>(null)
        val selectedNodesFlow = MutableStateFlow<Set<String>>(emptySet())
        val previewDocFlow = MutableStateFlow<String?>(null)
        val activeDocFlow = MutableStateFlow<String?>(null)
        val nodesByRootFlow = MutableStateFlow<Map<String, List<TreeNodeItemState>>>(emptyMap())

        // Load initial expansion states and observe roots
        scope.launch(dispatcher) {
            repository.roots.collect { rootsList ->
                val allExpanded = expandedNodesFlow.value.toMutableSet()
                for (r in rootsList) {
                    val persisted = repository.getExpandedNodes(r.rootId)
                    allExpanded.add(r.rootId)
                    if (persisted.isNotEmpty()) {
                        allExpanded.addAll(persisted)
                    }
                }
                expandedNodesFlow.value = allExpanded
            }
        }

        // Observe nodes for all active roots
        scope.launch(dispatcher) {
            repository.roots.flatMapLatest { rootsList ->
                if (rootsList.isEmpty()) {
                    flowOf(emptyMap())
                } else {
                    val flows = rootsList.map { root ->
                        repository.observeTree(root.rootId)
                    }
                    combine(flows) { arrays ->
                        rootsList.mapIndexed { idx, root ->
                            root.rootId to arrays[idx]
                        }.toMap()
                    }
                }
            }.collect { map ->
                nodesByRootFlow.value = map
            }
        }

        suspend fun persistExpansionChange(nodeId: String, isExpanded: Boolean) {
            val rootsList = repository.roots.value
            val root = rootsList.find { it.rootId == nodeId }
                ?: rootsList.find { r ->
                    val nodes = nodesByRootFlow.value[r.rootId] ?: emptyList()
                    nodes.any { it.nodeId == nodeId }
                }
                ?: activeRootFlow.value?.let { activeId -> rootsList.find { it.rootId == activeId } }
                ?: rootsList.firstOrNull()

            if (root != null) {
                repository.setNodeExpanded(root.rootId, nodeId, isExpanded)
            }
        }

        fun currentLinearized(): List<TreeItemRow> {
            return projectLinearizedTree(
                roots = repository.roots.value,
                nodesByRoot = nodesByRootFlow.value,
                expandedNodeIds = expandedNodesFlow.value,
            )
        }

        val eventSink: (TreeNavigatorUiEvent) -> Unit = { event ->
            scope.launch(dispatcher) {
                when (event) {
                    is TreeNavigatorUiEvent.SelectRoot -> {
                        activeRootFlow.value = event.rootId
                        selectedNodeFlow.value = event.rootId
                        selectedNodesFlow.value = setOf(event.rootId)
                    }
                    is TreeNavigatorUiEvent.SelectNode -> {
                        selectedNodeFlow.value = event.nodeId
                        selectedNodesFlow.value = setOf(event.nodeId)
                    }
                    is TreeNavigatorUiEvent.SelectRange -> {
                        val items = currentLinearized()
                        val currentAnchor = selectedNodeFlow.value ?: items.firstOrNull()?.id
                        if (currentAnchor != null) {
                            val startIdx = items.indexOfFirst { it.id == currentAnchor }
                            val endIdx = items.indexOfFirst { it.id == event.targetNodeId }
                            if (startIdx != -1 && endIdx != -1) {
                                val min = minOf(startIdx, endIdx)
                                val max = maxOf(startIdx, endIdx)
                                val rangeIds = items.subList(min, max + 1).map { it.id }.toSet()
                                selectedNodesFlow.value = rangeIds
                                selectedNodeFlow.value = event.targetNodeId
                            }
                        }
                    }
                    is TreeNavigatorUiEvent.ToggleExpand -> {
                        val current = expandedNodesFlow.value
                        val isExpanded = current.contains(event.nodeId)
                        val newSet = if (isExpanded) {
                            current - event.nodeId
                        } else {
                            current + event.nodeId
                        }
                        expandedNodesFlow.value = newSet
                        persistExpansionChange(event.nodeId, !isExpanded)
                    }
                    is TreeNavigatorUiEvent.ExpandNode -> {
                        val current = expandedNodesFlow.value
                        if (!current.contains(event.nodeId)) {
                            expandedNodesFlow.value = current + event.nodeId
                            persistExpansionChange(event.nodeId, true)
                        }
                    }
                    is TreeNavigatorUiEvent.CollapseNode -> {
                        val current = expandedNodesFlow.value
                        if (current.contains(event.nodeId)) {
                            expandedNodesFlow.value = current - event.nodeId
                            persistExpansionChange(event.nodeId, false)
                        }
                    }
                    is TreeNavigatorUiEvent.ExpandAll -> {
                        val rootsList = repository.roots.value
                        val nodesMap = nodesByRootFlow.value
                        val targetRoots = if (event.rootId != null) rootsList.filter { it.rootId == event.rootId } else rootsList
                        val newExpanded = expandedNodesFlow.value.toMutableSet()
                        for (r in targetRoots) {
                            newExpanded.add(r.rootId)
                            val nodes = nodesMap[r.rootId] ?: emptyList()
                            for (n in nodes) {
                                if (n is TreeNodeItemState.Folder) {
                                    newExpanded.add(n.nodeId)
                                }
                            }
                            repository.saveExpandedNodes(r.rootId, newExpanded)
                        }
                        expandedNodesFlow.value = newExpanded
                    }
                    is TreeNavigatorUiEvent.CollapseAll -> {
                        val rootsList = repository.roots.value
                        val targetRoots = if (event.rootId != null) rootsList.filter { it.rootId == event.rootId } else rootsList
                        val newExpanded = expandedNodesFlow.value.toMutableSet()
                        for (r in targetRoots) {
                            newExpanded.remove(r.rootId)
                            val nodes = nodesByRootFlow.value[r.rootId] ?: emptyList()
                            for (n in nodes) {
                                newExpanded.remove(n.nodeId)
                            }
                            repository.saveExpandedNodes(r.rootId, emptySet())
                        }
                        expandedNodesFlow.value = newExpanded
                    }
                    is TreeNavigatorUiEvent.NavigateDown -> {
                        val items = currentLinearized()
                        if (items.isNotEmpty()) {
                            val currentId = selectedNodeFlow.value
                            val currentIdx = if (currentId != null) items.indexOfFirst { it.id == currentId } else -1
                            val nextIdx = if (currentIdx == -1) 0 else minOf(currentIdx + 1, items.size - 1)
                            val target = items[nextIdx]
                            selectedNodeFlow.value = target.id
                            if (event.extendSelection) {
                                selectedNodesFlow.value = selectedNodesFlow.value + target.id
                            } else {
                                selectedNodesFlow.value = setOf(target.id)
                            }
                        }
                    }
                    is TreeNavigatorUiEvent.NavigateUp -> {
                        val items = currentLinearized()
                        if (items.isNotEmpty()) {
                            val currentId = selectedNodeFlow.value
                            val currentIdx = if (currentId != null) items.indexOfFirst { it.id == currentId } else -1
                            val nextIdx = if (currentIdx == -1) items.size - 1 else maxOf(currentIdx - 1, 0)
                            val target = items[nextIdx]
                            selectedNodeFlow.value = target.id
                            if (event.extendSelection) {
                                selectedNodesFlow.value = selectedNodesFlow.value + target.id
                            } else {
                                selectedNodesFlow.value = setOf(target.id)
                            }
                        }
                    }
                    is TreeNavigatorUiEvent.NavigateRight -> {
                        val items = currentLinearized()
                        val currentId = selectedNodeFlow.value
                        val row = items.find { it.id == currentId }
                        if (row is TreeItemRow.RootRow) {
                            if (!row.isExpanded) {
                                expandedNodesFlow.value = expandedNodesFlow.value + row.id
                                persistExpansionChange(row.id, true)
                            } else {
                                val currentIdx = items.indexOfFirst { it.id == row.id }
                                if (currentIdx != -1 && currentIdx < items.size - 1) {
                                    val nextRow = items[currentIdx + 1]
                                    if (nextRow.depth > row.depth) {
                                        selectedNodeFlow.value = nextRow.id
                                        selectedNodesFlow.value = setOf(nextRow.id)
                                    }
                                }
                            }
                        } else if (row is TreeItemRow.FolderRow) {
                            if (!row.isExpanded) {
                                expandedNodesFlow.value = expandedNodesFlow.value + row.id
                                persistExpansionChange(row.id, true)
                            } else {
                                val currentIdx = items.indexOfFirst { it.id == row.id }
                                if (currentIdx != -1 && currentIdx < items.size - 1) {
                                    val nextRow = items[currentIdx + 1]
                                    if (nextRow.depth > row.depth) {
                                        selectedNodeFlow.value = nextRow.id
                                        selectedNodesFlow.value = setOf(nextRow.id)
                                    }
                                }
                            }
                        }
                    }
                    is TreeNavigatorUiEvent.NavigateLeft -> {
                        val items = currentLinearized()
                        val currentId = selectedNodeFlow.value
                        val row = items.find { it.id == currentId }
                        if (row is TreeItemRow.RootRow && row.isExpanded) {
                            expandedNodesFlow.value = expandedNodesFlow.value - row.id
                            persistExpansionChange(row.id, false)
                        } else if (row is TreeItemRow.FolderRow && row.isExpanded) {
                            expandedNodesFlow.value = expandedNodesFlow.value - row.id
                            persistExpansionChange(row.id, false)
                        } else if (row != null) {
                            val parentId = when (row) {
                                is TreeItemRow.FolderRow -> row.parentId ?: row.rootId
                                is TreeItemRow.DocRefRow -> row.parentId ?: row.rootId
                                is TreeItemRow.DocAliasRow -> row.parentId ?: row.rootId
                                is TreeItemRow.RootRow -> null
                            }
                            if (parentId != null) {
                                selectedNodeFlow.value = parentId
                                selectedNodesFlow.value = setOf(parentId)
                            }
                        }
                    }
                    is TreeNavigatorUiEvent.QuickPreview -> {
                        val targetId = event.nodeId ?: selectedNodeFlow.value
                        val items = currentLinearized()
                        val row = items.find { it.id == targetId }
                        val docId = when (row) {
                            is TreeItemRow.DocRefRow -> row.docId
                            is TreeItemRow.DocAliasRow -> row.docId
                            else -> null
                        }
                        previewDocFlow.value = docId
                    }
                    is TreeNavigatorUiEvent.ActivateSelected -> {
                        val items = currentLinearized()
                        val row = items.find { it.id == selectedNodeFlow.value }
                        when (row) {
                            is TreeItemRow.DocRefRow -> activeDocFlow.value = row.docId
                            is TreeItemRow.DocAliasRow -> activeDocFlow.value = row.docId
                            is TreeItemRow.FolderRow -> {
                                val isExp = expandedNodesFlow.value.contains(row.id)
                                val newSet = if (isExp) expandedNodesFlow.value - row.id else expandedNodesFlow.value + row.id
                                expandedNodesFlow.value = newSet
                                persistExpansionChange(row.id, !isExp)
                            }
                            is TreeItemRow.RootRow -> {
                                val isExp = expandedNodesFlow.value.contains(row.id)
                                val newSet = if (isExp) expandedNodesFlow.value - row.id else expandedNodesFlow.value + row.id
                                expandedNodesFlow.value = newSet
                                persistExpansionChange(row.id, !isExp)
                            }
                            null -> {}
                        }
                    }
                    is TreeNavigatorUiEvent.CreateFolder -> {
                        repository.createFolder(event.rootId, event.name, event.parentFolderId)
                    }
                    is TreeNavigatorUiEvent.CreateDoc -> {
                        val docId = "doc-${event.name.lowercase().replace(" ", "-")}-${kotlin.random.Random.nextInt(1000, 9999)}"
                        repository.createDocRef(event.rootId, docId, event.name, event.docTypeId, event.parentFolderId)
                    }
                    is TreeNavigatorUiEvent.MoveNode -> {
                        repository.moveNode(event.rootId, event.nodeId, event.newParentId, event.sortOrder)
                    }
                    is TreeNavigatorUiEvent.RenameNode -> {
                        repository.renameNode(event.rootId, event.nodeId, event.newName)
                    }
                    is TreeNavigatorUiEvent.DeleteNode -> {
                        repository.deleteNode(event.rootId, event.nodeId)
                    }
                    is TreeNavigatorUiEvent.TogglePin -> {
                        val isPinned = repository.isPinned(event.rootId, event.nodeId)
                        repository.setPinned(event.rootId, event.nodeId, !isPinned)
                    }
                }
            }
        }

        val stateFlow = MutableStateFlow(
            TreeNavigatorUiState(
                activeRootId = screen.initialRootId,
                eventSink = eventSink,
            )
        )

        data class SelectionTuple(
            val selected: String?,
            val selectedSet: Set<String>,
            val previewDoc: String?,
            val activeDoc: String?,
        )

        val selectionFlow = combine(
            selectedNodeFlow,
            selectedNodesFlow,
            previewDocFlow,
            activeDocFlow,
        ) { selected, selectedSet, previewDoc, activeDoc ->
            SelectionTuple(selected, selectedSet, previewDoc, activeDoc)
        }

        scope.launch(dispatcher) {
            combine(
                repository.roots,
                activeRootFlow,
                nodesByRootFlow,
                expandedNodesFlow,
                selectionFlow,
            ) { roots, activeRootId, nodesMap, expanded, sel ->
                val resolvedRootId = activeRootId ?: roots.firstOrNull()?.rootId
                val singleRootNodes = if (resolvedRootId != null) nodesMap[resolvedRootId] ?: emptyList() else emptyList()
                val linearized = projectLinearizedTree(
                    roots = roots,
                    nodesByRoot = nodesMap,
                    expandedNodeIds = expanded,
                )
                TreeNavigatorUiState(
                    roots = roots,
                    activeRootId = resolvedRootId,
                    treeNodes = singleRootNodes,
                    linearizedItems = linearized,
                    expandedNodeIds = expanded,
                    selectedNodeId = sel.selected,
                    selectedNodeIds = sel.selectedSet,
                    previewDocId = sel.previewDoc,
                    activeDocId = sel.activeDoc,
                    eventSink = eventSink,
                )
            }.collect { state ->
                stateFlow.value = state
            }
        }

        return stateFlow.asStateFlow()
    }
}
