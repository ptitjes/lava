package io.github.ptitjes.lava.ui.tree

import io.github.ptitjes.lava.core.tree.RootItemState
import io.github.ptitjes.lava.core.tree.TreeNodeItemState
import io.github.ptitjes.lava.ui.contracts.TreeDropPosition
import io.github.ptitjes.lava.ui.contracts.TreeDropTarget
import io.github.ptitjes.lava.ui.contracts.TreeItemRow

public fun projectLinearizedTree(
    roots: List<RootItemState>,
    nodesByRoot: Map<String, List<TreeNodeItemState>>,
    expandedNodeIds: Set<String>,
): List<TreeItemRow> {
    val result = mutableListOf<TreeItemRow>()

    val docPaths = mutableMapOf<String, String>()
    val existingDocIds = mutableSetOf<String>()

    for (root in roots) {
        val nodes = nodesByRoot[root.rootId.value] ?: emptyList()
        val nodesById = nodes.associateBy { it.nodeId }

        for (node in nodes) {
            if (node is TreeNodeItemState.DocRef) {
                existingDocIds.add(node.docId.value)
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
                docPaths[node.docId.value] = "/" + pathSegments.joinToString("/")
            }
        }
    }

    roots.forEachIndexed { rootIdx, root ->
        val isRootLast = (rootIdx == roots.size - 1)
        val isRootExpanded = expandedNodeIds.contains(root.rootId.value)
        val isRootPinned = root.isPinned

        result.add(
            TreeItemRow.RootRow(
                id = root.rootId.value,
                rootId = root.rootId.value,
                name = root.name,
                isExpanded = isRootExpanded,
                isShared = root.isShared,
                role = root.role,
                depth = 0,
                isPinned = isRootPinned,
                isInheritedPin = false,
                activeGuidelineDepths = emptySet(),
                isLastSibling = isRootLast,
            ),
        )

        if (isRootExpanded) {
            val nodes = nodesByRoot[root.rootId.value] ?: emptyList()
            val childrenByParent = nodes.groupBy { it.parentId }

            fun traverseChildren(
                parentId: String?,
                currentDepth: Int,
                activeGuidelines: Set<Int>,
                isAncestorPinned: Boolean,
            ) {
                val children =
                    (childrenByParent[parentId] ?: emptyList()).sortedWith(
                        compareBy({ it.sortOrder }, { it.name }),
                    )

                children.forEachIndexed { childIdx, child ->
                    val isLastChild = (childIdx == children.size - 1)
                    val nextGuidelines =
                        if (isLastChild) {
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
                                    rootId = child.rootId.value,
                                    parentId = child.parentId,
                                    name = child.name,
                                    isExpanded = isFolderExpanded,
                                    childCount = child.childCount,
                                    depth = currentDepth,
                                    isPinned = isExplicitlyPinned,
                                    isInheritedPin = isInheritedPin,
                                    activeGuidelineDepths = activeGuidelines,
                                    isLastSibling = isLastChild,
                                ),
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
                                    rootId = child.rootId.value,
                                    parentId = child.parentId,
                                    name = child.name,
                                    docId = child.docId.value,
                                    docTypeId = child.docTypeId.value,
                                    depth = currentDepth,
                                    isPinned = isExplicitlyPinned,
                                    isInheritedPin = isInheritedPin,
                                    activeGuidelineDepths = activeGuidelines,
                                    isLastSibling = isLastChild,
                                ),
                            )
                        }
                        is TreeNodeItemState.DocAlias -> {
                            val isExplicitlyPinned = child.isPinned
                            val isInheritedPin = !isExplicitlyPinned && isAncestorPinned
                            val targetPath = child.targetPath ?: docPaths[child.docId.value]
                            val isBroken =
                                child.isBroken ||
                                    (child.targetPath == null &&
                                        !existingDocIds.contains(child.docId.value) &&
                                        existingDocIds.isNotEmpty())
                            result.add(
                                TreeItemRow.DocAliasRow(
                                    id = child.nodeId,
                                    rootId = child.rootId.value,
                                    parentId = child.parentId,
                                    name = child.name,
                                    docId = child.docId.value,
                                    docTypeId = child.docTypeId.value,
                                    isBroken = isBroken,
                                    targetPath = targetPath,
                                    depth = currentDepth,
                                    isPinned = isExplicitlyPinned,
                                    isInheritedPin = isInheritedPin,
                                    activeGuidelineDepths = activeGuidelines,
                                    isLastSibling = isLastChild,
                                ),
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

public fun isAncestorOfRow(
    linearizedItems: List<TreeItemRow>,
    ancestorId: String,
    candidateDescendantId: String,
): Boolean {
    if (ancestorId == candidateDescendantId) return true
    val itemsById = linearizedItems.associateBy { it.id }
    var current = itemsById[candidateDescendantId]
    while (current != null) {
        val parentId =
            when (current) {
                is TreeItemRow.FolderRow -> current.parentId
                is TreeItemRow.DocRefRow -> current.parentId
                is TreeItemRow.DocAliasRow -> current.parentId
                is TreeItemRow.RootRow -> null
            }
        if (parentId == ancestorId) return true
        current = if (parentId != null) itemsById[parentId] else null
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
        val isCycle =
            isAncestorOf(nodes, ancestorId = draggedNodeId, candidateDescendantId = targetNodeId)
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
