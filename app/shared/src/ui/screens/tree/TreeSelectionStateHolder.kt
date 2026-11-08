package io.github.ptitjes.lava.ui.screens.tree

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

public class TreeSelectionStateHolder(
    initialSelectedNodeId: String? = null,
) {
    public var selectedNodeId: String? by mutableStateOf(initialSelectedNodeId)
        private set

    public var selectedNodeIds: Set<String> by
        mutableStateOf(
            initialSelectedNodeId?.let { setOf(it) } ?: emptySet(),
        )
        private set

    public var renaming: TreeNavigatorScreen.RenamingState? by mutableStateOf(null)
        private set

    public fun selectNode(nodeId: String) {
        selectedNodeId = nodeId
        selectedNodeIds = setOf(nodeId)
    }

    public fun toggleSelectNode(nodeId: String) {
        val current = selectedNodeIds.toMutableSet()
        if (current.contains(nodeId)) {
            current.remove(nodeId)
            selectedNodeIds = current
            selectedNodeId = current.lastOrNull()
        } else {
            current.add(nodeId)
            selectedNodeIds = current
            selectedNodeId = nodeId
        }
    }

    public fun clearSelection() {
        selectedNodeId = null
        selectedNodeIds = emptySet()
    }

    public fun navigateDown(linearizedItems: List<TreeItemRow>, extendSelection: Boolean = false) {
        val currentIndex = linearizedItems.indexOfFirst { it.id == selectedNodeId }
        if (currentIndex < linearizedItems.size - 1) {
            val nextRow = linearizedItems[currentIndex + 1]
            selectedNodeId = nextRow.id
            selectedNodeIds =
                if (extendSelection) {
                    selectedNodeIds + nextRow.id
                } else {
                    setOf(nextRow.id)
                }
        }
    }

    public fun navigateUp(linearizedItems: List<TreeItemRow>, extendSelection: Boolean = false) {
        val currentIndex = linearizedItems.indexOfFirst { it.id == selectedNodeId }
        if (currentIndex > 0) {
            val prevRow = linearizedItems[currentIndex - 1]
            selectedNodeId = prevRow.id
            selectedNodeIds =
                if (extendSelection) {
                    selectedNodeIds + prevRow.id
                } else {
                    setOf(prevRow.id)
                }
        }
    }

    public fun navigateRight(
        linearizedItems: List<TreeItemRow>,
        onExpand: (rootId: String, nodeId: String) -> Unit,
    ) {
        val row = linearizedItems.firstOrNull { it.id == selectedNodeId }
        when (row) {
            is TreeItemRow.RootRow -> {
                if (!row.isExpanded) {
                    onExpand(row.rootId, row.id)
                } else {
                    val idx = linearizedItems.indexOfFirst { it.id == row.id }
                    if (
                        idx + 1 < linearizedItems.size && linearizedItems[idx + 1].depth > row.depth
                    ) {
                        val firstChild = linearizedItems[idx + 1]
                        selectedNodeId = firstChild.id
                        selectedNodeIds = setOf(firstChild.id)
                    }
                }
            }
            is TreeItemRow.FolderRow -> {
                if (!row.isExpanded) {
                    onExpand(row.rootId, row.id)
                } else {
                    val idx = linearizedItems.indexOfFirst { it.id == row.id }
                    if (
                        idx + 1 < linearizedItems.size && linearizedItems[idx + 1].depth > row.depth
                    ) {
                        val firstChild = linearizedItems[idx + 1]
                        selectedNodeId = firstChild.id
                        selectedNodeIds = setOf(firstChild.id)
                    }
                }
            }
            else -> {}
        }
    }

    public fun navigateLeft(
        linearizedItems: List<TreeItemRow>,
        onCollapse: (rootId: String, nodeId: String) -> Unit,
    ) {
        val row = linearizedItems.firstOrNull { it.id == selectedNodeId }
        when (row) {
            is TreeItemRow.RootRow -> {
                if (row.isExpanded) {
                    onCollapse(row.rootId, row.id)
                }
            }
            is TreeItemRow.FolderRow -> {
                if (row.isExpanded) {
                    onCollapse(row.rootId, row.id)
                } else {
                    val parentId = row.parentId ?: row.rootId
                    selectedNodeId = parentId
                    selectedNodeIds = setOf(parentId)
                }
            }
            is TreeItemRow.DocRefRow -> {
                val parentId = row.parentId ?: row.rootId
                selectedNodeId = parentId
                selectedNodeIds = setOf(parentId)
            }
            is TreeItemRow.DocAliasRow -> {
                val parentId = row.parentId ?: row.rootId
                selectedNodeId = parentId
                selectedNodeIds = setOf(parentId)
            }
            null -> {}
        }
    }

    public fun startRenaming(linearizedItems: List<TreeItemRow>, nodeId: String) {
        val row = linearizedItems.firstOrNull { it.id == nodeId }
        if (row != null) {
            val (start, end) = calculateBaseNameSelection(row.name)
            renaming =
                TreeNavigatorScreen.RenamingState(
                    nodeId = nodeId,
                    initialText = row.name,
                    selectionStart = start,
                    selectionEnd = end,
                )
        }
    }

    public fun finishRenaming() {
        renaming = null
    }

    public fun cancelRenaming() {
        renaming = null
    }
}
