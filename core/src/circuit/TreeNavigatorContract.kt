package io.github.ptitjes.lava.core.circuit

import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.repository.RootItemState
import io.github.ptitjes.lava.core.repository.TreeNodeItemState
import io.github.ptitjes.lava.core.repository.TreeRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
    public abstract val isInheritedPin: Boolean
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
        override val isInheritedPin: Boolean = false,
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
        override val isInheritedPin: Boolean = false,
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
        override val isInheritedPin: Boolean = false,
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
        override val isInheritedPin: Boolean = false,
        override val activeGuidelineDepths: Set<Int> = emptySet(),
        override val isLastSibling: Boolean = false,
    ) : TreeItemRow()
}

public fun calculateBaseNameSelection(name: String): Pair<Int, Int> {
    val lastDot = name.lastIndexOf('.')
    return if (lastDot > 0) {
        0 to lastDot
    } else {
        0 to name.length
    }
}

public fun projectLinearizedTree(
    roots: List<RootItemState>,
    nodesByRoot: Map<String, List<TreeNodeItemState>>,
    expandedNodeIds: Set<String>,
): List<TreeItemRow> {
    val result = mutableListOf<TreeItemRow>()

    val docPaths = mutableMapOf<String, String>()
    val existingDocIds = mutableSetOf<String>()

    for (root in roots) {
        val nodes = nodesByRoot[root.rootId] ?: emptyList()
        val nodesById = nodes.associateBy { it.nodeId }

        for (node in nodes) {
            if (node is TreeNodeItemState.DocRef) {
                existingDocIds.add(node.docId)
                val pathSegments = mutableListOf<String>()
                pathSegments.add(node.name)
                var currParentId = node.parentId
                while (currParentId != null) {
                    val p = nodesById[currParentId]
                    if (p != null) {
                        pathSegments.add(p.name)
                        currParentId = p.parentId
                    } else {
                        break
                    }
                }
                pathSegments.add(root.name)
                pathSegments.reverse()
                docPaths[node.docId] = "/" + pathSegments.joinToString("/")
            }
        }
    }

    roots.forEachIndexed { rootIdx, root ->
        val isRootLast = (rootIdx == roots.size - 1)
        val isRootExpanded = expandedNodeIds.contains(root.rootId)
        val isRootPinned = root.isPinned

        result.add(
            TreeItemRow.RootRow(
                id = root.rootId,
                rootId = root.rootId,
                name = root.name,
                isExpanded = isRootExpanded,
                isShared = root.isShared,
                role = root.role,
                depth = 0,
                isPinned = isRootPinned,
                isInheritedPin = false,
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
                isAncestorPinned: Boolean,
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
                            val isExplicitlyPinned = child.isPinned
                            val isInheritedPin = !isExplicitlyPinned && isAncestorPinned
                            val effectivePinnedForChildren = isExplicitlyPinned || isAncestorPinned

                            result.add(
                                TreeItemRow.FolderRow(
                                    id = child.nodeId,
                                    rootId = child.rootId,
                                    parentId = child.parentId,
                                    name = child.name,
                                    isExpanded = isFolderExpanded,
                                    childCount = child.childCount,
                                    depth = currentDepth,
                                    isPinned = isExplicitlyPinned,
                                    isInheritedPin = isInheritedPin,
                                    activeGuidelineDepths = activeGuidelines,
                                    isLastSibling = isLastChild,
                                )
                            )
                            if (isFolderExpanded) {
                                traverseChildren(
                                    parentId = child.nodeId,
                                    currentDepth = currentDepth + 1,
                                    activeGuidelines = nextGuidelines,
                                    isAncestorPinned = effectivePinnedForChildren,
                                )
                            }
                        }
                        is TreeNodeItemState.DocRef -> {
                            val isExplicitlyPinned = child.isPinned
                            val isInheritedPin = !isExplicitlyPinned && isAncestorPinned
                            result.add(
                                TreeItemRow.DocRefRow(
                                    id = child.nodeId,
                                    rootId = child.rootId,
                                    parentId = child.parentId,
                                    name = child.name,
                                    docId = child.docId,
                                    docTypeId = child.docTypeId,
                                    depth = currentDepth,
                                    isPinned = isExplicitlyPinned,
                                    isInheritedPin = isInheritedPin,
                                    activeGuidelineDepths = activeGuidelines,
                                    isLastSibling = isLastChild,
                                )
                            )
                        }
                        is TreeNodeItemState.DocAlias -> {
                            val isExplicitlyPinned = child.isPinned
                            val isInheritedPin = !isExplicitlyPinned && isAncestorPinned
                            val targetPath = child.targetPath ?: docPaths[child.docId]
                            val isBroken = child.isBroken || (child.targetPath == null && !existingDocIds.contains(child.docId) && existingDocIds.isNotEmpty())
                            result.add(
                                TreeItemRow.DocAliasRow(
                                    id = child.nodeId,
                                    rootId = child.rootId,
                                    parentId = child.parentId,
                                    name = child.name,
                                    docId = child.docId,
                                    docTypeId = child.docTypeId,
                                    isBroken = isBroken,
                                    targetPath = targetPath,
                                    depth = currentDepth,
                                    isPinned = isExplicitlyPinned,
                                    isInheritedPin = isInheritedPin,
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
                isAncestorPinned = isRootPinned,
            )
        }
    }

    return result
}

@Serializable
public enum class TreeDropPosition {
    Above,
    Into,
    Below,
}

@Serializable
public data class TreeDropTarget(
    val targetRootId: String,
    val targetNodeId: String,
    val position: TreeDropPosition,
    val isValid: Boolean = true,
    val errorMessage: String? = null,
    val isCrossRoot: Boolean = false,
    val isAliasCreation: Boolean = false,
)

public fun calculateDropPosition(yRatio: Float, isFolderOrRoot: Boolean): TreeDropPosition {
    return if (isFolderOrRoot) {
        when {
            yRatio < 0.25f -> TreeDropPosition.Above
            yRatio <= 0.75f -> TreeDropPosition.Into
            else -> TreeDropPosition.Below
        }
    } else {
        if (yRatio <= 0.5f) TreeDropPosition.Above else TreeDropPosition.Below
    }
}

public fun isAncestorOf(
    nodes: List<TreeNodeItemState>,
    ancestorId: String,
    candidateDescendantId: String,
): Boolean {
    if (ancestorId == candidateDescendantId) return true
    val nodesById = nodes.associateBy { it.nodeId }
    var current = nodesById[candidateDescendantId]
    while (current != null) {
        val parentId = current.parentId
        if (parentId == ancestorId) return true
        current = if (parentId != null) nodesById[parentId] else null
    }
    return false
}

public fun validateTreeDrop(
    sourceRootId: String,
    draggedNodeId: String,
    targetRootId: String,
    targetNodeId: String,
    position: TreeDropPosition,
    isAltPressed: Boolean = false,
    nodesByRoot: Map<String, List<TreeNodeItemState>> = emptyMap(),
): TreeDropTarget {
    val isCrossRoot = sourceRootId != targetRootId
    val isAliasCreation = isCrossRoot && isAltPressed

    if (!isCrossRoot) {
        val nodes = nodesByRoot[sourceRootId] ?: emptyList()
        val isCycle = isAncestorOf(nodes, ancestorId = draggedNodeId, candidateDescendantId = targetNodeId)
        if (isCycle) {
            return TreeDropTarget(
                targetRootId = targetRootId,
                targetNodeId = targetNodeId,
                position = position,
                isValid = false,
                errorMessage = "Cannot move folder into its own subfolder",
                isCrossRoot = false,
                isAliasCreation = false,
            )
        }
    }

    return TreeDropTarget(
        targetRootId = targetRootId,
        targetNodeId = targetNodeId,
        position = position,
        isValid = true,
        errorMessage = null,
        isCrossRoot = isCrossRoot,
        isAliasCreation = isAliasCreation,
    )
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
    public data class StartDrag(val rootId: String, val nodeId: String) : TreeNavigatorUiEvent
    public data class DragHover(val targetRootId: String, val targetNodeId: String, val yRatio: Float, val isAltPressed: Boolean = false) : TreeNavigatorUiEvent
    public data class Drop(val targetRootId: String, val targetNodeId: String, val yRatio: Float, val isAltPressed: Boolean = false) : TreeNavigatorUiEvent
    public data object CancelDrag : TreeNavigatorUiEvent
    public data class AutoExpandNode(val nodeId: String) : TreeNavigatorUiEvent
    public data class MoveNodeAcrossRoots(val sourceRootId: String, val nodeId: String, val targetRootId: String, val targetParentId: String?, val sortOrder: Double = 0.0) : TreeNavigatorUiEvent
    public data class CreateCrossRootAlias(val sourceRootId: String, val nodeId: String, val targetRootId: String, val targetParentId: String?, val sortOrder: Double = 0.0) : TreeNavigatorUiEvent
    public data class StartRenaming(val nodeId: String) : TreeNavigatorUiEvent
    public data class SubmitRenaming(val rootId: String, val nodeId: String, val newName: String) : TreeNavigatorUiEvent
    public data object CancelRenaming : TreeNavigatorUiEvent
    public data class RelinkAlias(val rootId: String, val nodeId: String, val newTargetDocId: String, val newName: String? = null) : TreeNavigatorUiEvent
    public data class RemoveBrokenAlias(val rootId: String, val nodeId: String) : TreeNavigatorUiEvent
    public data class OpenShareRoot(val rootId: String) : TreeNavigatorUiEvent
    public data object DismissShareRoot : TreeNavigatorUiEvent
    public data object OpenJoinRootDialog : TreeNavigatorUiEvent
    public data object DismissJoinRootDialog : TreeNavigatorUiEvent
    public data class UpdateJoinRootUriInput(val input: String) : TreeNavigatorUiEvent
    public data class SubmitJoinRoot(val inviteUri: String) : TreeNavigatorUiEvent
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
    val draggedRootId: String? = null,
    val draggedNodeId: String? = null,
    val dropTarget: TreeDropTarget? = null,
    val isDragging: Boolean = draggedNodeId != null,
    val renamingNodeId: String? = null,
    val renamingInitialText: String? = null,
    val renamingSelectionStart: Int = 0,
    val renamingSelectionEnd: Int = 0,
    val sharingRootId: String? = null,
    val isJoinRootDialogOpen: Boolean = false,
    val joinRootUriInput: String = "",
    val joinRootErrorMessage: String? = null,
    val isJoiningRoot: Boolean = false,
    val eventSink: (TreeNavigatorUiEvent) -> Unit,
) : CircuitUiState

private data class RenamingState(
    val nodeId: String,
    val initialText: String,
    val selectionStart: Int,
    val selectionEnd: Int,
)

public class TreeNavigatorPresenter @AssistedInject constructor(
    private val repository: TreeRepository,
    @Assisted private val screen: TreeNavigatorScreen,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : Presenter<TreeNavigatorUiState> {

    public constructor(
        repository: TreeRepository,
        screen: TreeNavigatorScreen,
    ) : this(repository, screen, Dispatchers.Default)

    @AssistedFactory
    public fun interface Factory {
        public fun create(screen: TreeNavigatorScreen): TreeNavigatorPresenter
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun present(scope: CoroutineScope): StateFlow<TreeNavigatorUiState> {
        val activeRootFlow = MutableStateFlow(screen.initialRootId)
        val expandedNodesFlow = MutableStateFlow<Set<String>>(emptySet())
        val selectedNodeFlow = MutableStateFlow<String?>(null)
        val selectedNodesFlow = MutableStateFlow<Set<String>>(emptySet())
        val previewDocFlow = MutableStateFlow<String?>(null)
        val activeDocFlow = MutableStateFlow<String?>(null)
        val nodesByRootFlow = MutableStateFlow<Map<String, List<TreeNodeItemState>>>(emptyMap())
        val draggedRootFlow = MutableStateFlow<String?>(null)
        val draggedNodeFlow = MutableStateFlow<String?>(null)
        val dropTargetFlow = MutableStateFlow<TreeDropTarget?>(null)
        val renamingStateFlow = MutableStateFlow<RenamingState?>(null)
        val sharingRootIdFlow = MutableStateFlow<String?>(null)
        val isJoinRootDialogOpenFlow = MutableStateFlow(false)
        val joinRootUriInputFlow = MutableStateFlow("")
        val joinRootErrorFlow = MutableStateFlow<String?>(null)
        val isJoiningRootFlow = MutableStateFlow(false)
        var autoExpandJob: Job? = null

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
                        val items = currentLinearized()
                        val row = items.find { it.id == event.nodeId }
                        if (row is TreeItemRow.DocRefRow) {
                            activeDocFlow.value = row.docId
                        } else if (row is TreeItemRow.DocAliasRow) {
                            activeDocFlow.value = row.docId
                        }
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
                        val created = repository.createFolder(event.rootId, event.name, event.parentFolderId)
                        selectedNodeFlow.value = created.nodeId
                        selectedNodesFlow.value = setOf(created.nodeId)
                        val expandSet = expandedNodesFlow.value.toMutableSet()
                        expandSet.add(event.rootId)
                        if (event.parentFolderId != null) {
                            expandSet.add(event.parentFolderId)
                        }
                        expandedNodesFlow.value = expandSet
                    }
                    is TreeNavigatorUiEvent.CreateDoc -> {
                        val docId = "doc-${event.name.lowercase().replace(" ", "-")}-${kotlin.random.Random.nextInt(1000, 9999)}"
                        val created = repository.createDocRef(event.rootId, docId, event.name, event.docTypeId, event.parentFolderId)
                        selectedNodeFlow.value = created.nodeId
                        selectedNodesFlow.value = setOf(created.nodeId)
                        activeDocFlow.value = docId
                        val expandSet = expandedNodesFlow.value.toMutableSet()
                        expandSet.add(event.rootId)
                        if (event.parentFolderId != null) {
                            expandSet.add(event.parentFolderId)
                        }
                        expandedNodesFlow.value = expandSet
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
                    is TreeNavigatorUiEvent.StartDrag -> {
                        draggedRootFlow.value = event.rootId
                        draggedNodeFlow.value = event.nodeId
                        dropTargetFlow.value = null
                    }
                    is TreeNavigatorUiEvent.DragHover -> {
                        val srcRoot = draggedRootFlow.value ?: return@launch
                        val srcNode = draggedNodeFlow.value ?: return@launch
                        val items = currentLinearized()
                        val targetItem = items.find { it.id == event.targetNodeId }
                        val isFolderOrRoot = targetItem is TreeItemRow.FolderRow || targetItem is TreeItemRow.RootRow
                        val pos = calculateDropPosition(event.yRatio, isFolderOrRoot)
                        val validated = validateTreeDrop(
                            sourceRootId = srcRoot,
                            draggedNodeId = srcNode,
                            targetRootId = event.targetRootId,
                            targetNodeId = event.targetNodeId,
                            position = pos,
                            isAltPressed = event.isAltPressed,
                            nodesByRoot = nodesByRootFlow.value,
                        )
                        dropTargetFlow.value = validated

                        if (validated.isValid && pos == TreeDropPosition.Into && (targetItem is TreeItemRow.FolderRow || targetItem is TreeItemRow.RootRow)) {
                            if (!expandedNodesFlow.value.contains(event.targetNodeId)) {
                                autoExpandJob?.cancel()
                                autoExpandJob = scope.launch(dispatcher) {
                                    delay(500)
                                    if (!expandedNodesFlow.value.contains(event.targetNodeId)) {
                                        expandedNodesFlow.value = expandedNodesFlow.value + event.targetNodeId
                                        persistExpansionChange(event.targetNodeId, true)
                                    }
                                }
                            } else {
                                autoExpandJob?.cancel()
                            }
                        } else {
                            autoExpandJob?.cancel()
                        }
                    }
                    is TreeNavigatorUiEvent.Drop -> {
                        autoExpandJob?.cancel()
                        val srcRoot = draggedRootFlow.value
                        val srcNode = draggedNodeFlow.value
                        if (srcRoot == null || srcNode == null) return@launch
                        val items = currentLinearized()
                        val targetItem = items.find { it.id == event.targetNodeId }
                        val isFolderOrRoot = targetItem is TreeItemRow.FolderRow || targetItem is TreeItemRow.RootRow
                        val pos = calculateDropPosition(event.yRatio, isFolderOrRoot)
                        val validated = validateTreeDrop(
                            sourceRootId = srcRoot,
                            draggedNodeId = srcNode,
                            targetRootId = event.targetRootId,
                            targetNodeId = event.targetNodeId,
                            position = pos,
                            isAltPressed = event.isAltPressed,
                            nodesByRoot = nodesByRootFlow.value,
                        )
                        if (!validated.isValid) {
                            draggedRootFlow.value = null
                            draggedNodeFlow.value = null
                            dropTargetFlow.value = null
                            return@launch
                        }

                        val targetNodes = nodesByRootFlow.value[event.targetRootId] ?: emptyList()
                        val targetNode = targetNodes.find { it.nodeId == event.targetNodeId }

                        val targetParentId: String?
                        val targetSortOrder: Double

                        when (targetItem) {
                            is TreeItemRow.RootRow -> {
                                targetParentId = null
                                targetSortOrder = 0.0
                            }
                            is TreeItemRow.FolderRow -> {
                                if (pos == TreeDropPosition.Into) {
                                    targetParentId = targetItem.id
                                    targetSortOrder = 0.0
                                } else {
                                    targetParentId = targetItem.parentId
                                    val currentOrder = targetNode?.sortOrder ?: 0.0
                                    targetSortOrder = if (pos == TreeDropPosition.Above) currentOrder - 1.0 else currentOrder + 1.0
                                }
                            }
                            is TreeItemRow.DocRefRow -> {
                                targetParentId = targetItem.parentId
                                val currentOrder = targetNode?.sortOrder ?: 0.0
                                targetSortOrder = if (pos == TreeDropPosition.Above) currentOrder - 1.0 else currentOrder + 1.0
                            }
                            is TreeItemRow.DocAliasRow -> {
                                targetParentId = targetItem.parentId
                                val currentOrder = targetNode?.sortOrder ?: 0.0
                                targetSortOrder = if (pos == TreeDropPosition.Above) currentOrder - 1.0 else currentOrder + 1.0
                            }
                            null -> {
                                targetParentId = null
                                targetSortOrder = 0.0
                            }
                        }

                        if (validated.isCrossRoot) {
                            if (validated.isAliasCreation) {
                                repository.createCrossRootAlias(
                                    sourceRootId = srcRoot,
                                    nodeId = srcNode,
                                    targetRootId = event.targetRootId,
                                    targetParentId = targetParentId,
                                    sortOrder = targetSortOrder,
                                )
                            } else {
                                repository.moveNodeAcrossRoots(
                                    sourceRootId = srcRoot,
                                    nodeId = srcNode,
                                    targetRootId = event.targetRootId,
                                    targetParentId = targetParentId,
                                    sortOrder = targetSortOrder,
                                )
                            }
                        } else {
                            repository.moveNode(
                                rootId = event.targetRootId,
                                nodeId = srcNode,
                                newParentId = targetParentId ?: "",
                                sortOrder = targetSortOrder,
                            )
                        }

                        draggedRootFlow.value = null
                        draggedNodeFlow.value = null
                        dropTargetFlow.value = null
                    }
                    is TreeNavigatorUiEvent.CancelDrag -> {
                        autoExpandJob?.cancel()
                        draggedRootFlow.value = null
                        draggedNodeFlow.value = null
                        dropTargetFlow.value = null
                    }
                    is TreeNavigatorUiEvent.AutoExpandNode -> {
                        if (!expandedNodesFlow.value.contains(event.nodeId)) {
                            expandedNodesFlow.value = expandedNodesFlow.value + event.nodeId
                            persistExpansionChange(event.nodeId, true)
                        }
                    }
                    is TreeNavigatorUiEvent.MoveNodeAcrossRoots -> {
                        repository.moveNodeAcrossRoots(
                            sourceRootId = event.sourceRootId,
                            nodeId = event.nodeId,
                            targetRootId = event.targetRootId,
                            targetParentId = event.targetParentId,
                            sortOrder = event.sortOrder,
                        )
                    }
                    is TreeNavigatorUiEvent.CreateCrossRootAlias -> {
                        repository.createCrossRootAlias(
                            sourceRootId = event.sourceRootId,
                            nodeId = event.nodeId,
                            targetRootId = event.targetRootId,
                            targetParentId = event.targetParentId,
                            sortOrder = event.sortOrder,
                        )
                    }
                    is TreeNavigatorUiEvent.StartRenaming -> {
                        val items = currentLinearized()
                        val target = items.find { it.id == event.nodeId }
                        val currentName = when (target) {
                            is TreeItemRow.RootRow -> target.name
                            is TreeItemRow.FolderRow -> target.name
                            is TreeItemRow.DocRefRow -> target.name
                            is TreeItemRow.DocAliasRow -> target.name
                            null -> null
                        }
                        if (currentName != null) {
                            val (start, end) = calculateBaseNameSelection(currentName)
                            renamingStateFlow.value = RenamingState(
                                nodeId = event.nodeId,
                                initialText = currentName,
                                selectionStart = start,
                                selectionEnd = end,
                            )
                        }
                    }
                    is TreeNavigatorUiEvent.SubmitRenaming -> {
                        if (event.newName.isNotBlank()) {
                            repository.renameNode(event.rootId, event.nodeId, event.newName)
                        }
                        renamingStateFlow.value = null
                    }
                    is TreeNavigatorUiEvent.CancelRenaming -> {
                        renamingStateFlow.value = null
                    }
                    is TreeNavigatorUiEvent.RelinkAlias -> {
                        repository.relinkAlias(
                            rootId = event.rootId,
                            nodeId = event.nodeId,
                            newDocId = event.newTargetDocId,
                            newName = event.newName,
                        )
                    }
                    is TreeNavigatorUiEvent.RemoveBrokenAlias -> {
                        repository.deleteNode(event.rootId, event.nodeId)
                    }
                    is TreeNavigatorUiEvent.OpenShareRoot -> {
                        sharingRootIdFlow.value = event.rootId
                    }
                    is TreeNavigatorUiEvent.DismissShareRoot -> {
                        sharingRootIdFlow.value = null
                    }
                    is TreeNavigatorUiEvent.OpenJoinRootDialog -> {
                        joinRootUriInputFlow.value = ""
                        joinRootErrorFlow.value = null
                        isJoinRootDialogOpenFlow.value = true
                    }
                    is TreeNavigatorUiEvent.DismissJoinRootDialog -> {
                        isJoinRootDialogOpenFlow.value = false
                        joinRootErrorFlow.value = null
                    }
                    is TreeNavigatorUiEvent.UpdateJoinRootUriInput -> {
                        joinRootUriInputFlow.value = event.input
                        joinRootErrorFlow.value = null
                    }
                    is TreeNavigatorUiEvent.SubmitJoinRoot -> {
                        val parsed = io.github.ptitjes.lava.core.net.LavaRendezvous.parseRootInviteUri(event.inviteUri)
                        if (parsed != null) {
                            isJoiningRootFlow.value = true
                            try {
                                repository.createRoot(parsed.name, parsed.rootId)
                                activeRootFlow.value = parsed.rootId
                                isJoinRootDialogOpenFlow.value = false
                                joinRootUriInputFlow.value = ""
                                joinRootErrorFlow.value = null
                            } finally {
                                isJoiningRootFlow.value = false
                            }
                        } else {
                            joinRootErrorFlow.value = "Invalid shared root invite URI."
                        }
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

        data class DragTuple(
            val draggedRoot: String?,
            val draggedNode: String?,
            val dropTarget: TreeDropTarget?,
        )

        val dragFlow = combine(
            draggedRootFlow,
            draggedNodeFlow,
            dropTargetFlow,
        ) { draggedRoot, draggedNode, dropTarget ->
            DragTuple(draggedRoot, draggedNode, dropTarget)
        }

        data class TreeStructureTuple(
            val roots: List<RootItemState>,
            val activeRootId: String?,
            val nodesMap: Map<String, List<TreeNodeItemState>>,
            val expanded: Set<String>,
        )

        val treeStructureFlow = combine(
            repository.roots,
            activeRootFlow,
            nodesByRootFlow,
            expandedNodesFlow,
        ) { roots, activeRootId, nodesMap, expanded ->
            TreeStructureTuple(roots, activeRootId, nodesMap, expanded)
        }

        data class ShareJoinTuple(
            val sharingRootId: String?,
            val isJoinOpen: Boolean,
            val joinUri: String,
            val joinError: String?,
            val isJoining: Boolean,
        )

        val shareJoinFlow = combine(
            sharingRootIdFlow,
            isJoinRootDialogOpenFlow,
            joinRootUriInputFlow,
            joinRootErrorFlow,
            isJoiningRootFlow,
        ) { sharingRootId, isJoinOpen, joinUri, joinError, isJoining ->
            ShareJoinTuple(sharingRootId, isJoinOpen, joinUri, joinError, isJoining)
        }

        scope.launch(dispatcher) {
            combine(
                treeStructureFlow,
                selectionFlow,
                dragFlow,
                renamingStateFlow,
                shareJoinFlow,
            ) { tree, sel, drag, rename, shareJoin ->
                val resolvedRootId = tree.activeRootId ?: tree.roots.firstOrNull()?.rootId
                val singleRootNodes = if (resolvedRootId != null) tree.nodesMap[resolvedRootId] ?: emptyList() else emptyList()
                val linearized = projectLinearizedTree(
                    roots = tree.roots,
                    nodesByRoot = tree.nodesMap,
                    expandedNodeIds = tree.expanded,
                )
                TreeNavigatorUiState(
                    roots = tree.roots,
                    activeRootId = resolvedRootId,
                    treeNodes = singleRootNodes,
                    linearizedItems = linearized,
                    expandedNodeIds = tree.expanded,
                    selectedNodeId = sel.selected,
                    selectedNodeIds = sel.selectedSet,
                    previewDocId = sel.previewDoc,
                    activeDocId = sel.activeDoc,
                    draggedRootId = drag.draggedRoot,
                    draggedNodeId = drag.draggedNode,
                    dropTarget = drag.dropTarget,
                    isDragging = drag.draggedNode != null,
                    renamingNodeId = rename?.nodeId,
                    renamingInitialText = rename?.initialText,
                    renamingSelectionStart = rename?.selectionStart ?: 0,
                    renamingSelectionEnd = rename?.selectionEnd ?: 0,
                    sharingRootId = shareJoin.sharingRootId,
                    isJoinRootDialogOpen = shareJoin.isJoinOpen,
                    joinRootUriInput = shareJoin.joinUri,
                    joinRootErrorMessage = shareJoin.joinError,
                    isJoiningRoot = shareJoin.isJoining,
                    eventSink = eventSink,
                )
            }.collect { state ->
                stateFlow.value = state
            }
        }

        return stateFlow.asStateFlow()
    }
}
