package io.github.ptitjes.lava.ui.tree

import io.github.ptitjes.lava.core.tree.RootItemState
import io.github.ptitjes.lava.core.tree.TreeNodeItemState
import io.github.ptitjes.lava.ui.contracts.TreeDropPosition
import io.github.ptitjes.lava.ui.contracts.TreeDropTarget
import io.github.ptitjes.lava.ui.contracts.TreeItemRow

internal fun projectLinearizedTree(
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

internal fun calculateDropPosition(yRatio: Float, isFolderOrRoot: Boolean): TreeDropPosition {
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

internal fun isAncestorOf(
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

internal fun isAncestorOfRow(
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

internal fun validateTreeDrop(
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

internal data class RevealedTreeNode(
    val rootId: String,
    val nodeId: String,
    val ancestorIdsToExpand: Set<String>,
)

internal fun findTopMostDocumentNode(
    roots: List<RootItemState>,
    nodesByRoot: Map<String, List<TreeNodeItemState>>,
    docId: String,
    preferredRootId: String? = null,
): RevealedTreeNode? {
    for (root in orderRoots(roots, preferredRootId)) {
        val rootId = root.rootId.value
        val nodes = nodesByRoot[rootId] ?: continue
        val match =
            findMatchingNodeInParent(
                childrenByParent = nodes.groupBy { it.parentId },
                parentId = null,
                docId = docId,
                visited = mutableSetOf(),
            ) ?: continue

        return RevealedTreeNode(
            rootId = rootId,
            nodeId = match.nodeId,
            ancestorIdsToExpand =
                collectAncestorIds(rootId, match, nodes.associateBy { it.nodeId }),
        )
    }

    return null
}

private fun orderRoots(roots: List<RootItemState>, preferredRootId: String?): List<RootItemState> {
    if (preferredRootId == null) return roots
    val (preferred, others) = roots.partition { it.rootId.value == preferredRootId }
    return preferred + others
}

private fun findMatchingNodeInParent(
    childrenByParent: Map<String?, List<TreeNodeItemState>>,
    parentId: String?,
    docId: String,
    visited: MutableSet<String>,
): TreeNodeItemState? {
    val children =
        childrenByParent[parentId].orEmpty().sortedWith(compareBy({ it.sortOrder }, { it.name }))
    for (child in children) {
        if (!visited.add(child.nodeId)) continue
        when {
            child is TreeNodeItemState.Folder -> {
                findMatchingNodeInParent(childrenByParent, child.nodeId, docId, visited)?.let {
                    return it
                }
            }
            child.matchesDocumentId(docId) -> return child
        }
    }
    return null
}

private fun TreeNodeItemState.matchesDocumentId(targetDocId: String): Boolean =
    when (this) {
        is TreeNodeItemState.DocRef -> docId.value == targetDocId
        is TreeNodeItemState.DocAlias -> docId.value == targetDocId
        is TreeNodeItemState.Folder -> false
    }

private fun collectAncestorIds(
    rootId: String,
    node: TreeNodeItemState,
    nodesById: Map<String, TreeNodeItemState>,
): Set<String> {
    val ancestors = mutableSetOf(rootId)
    var currentParentId = node.parentId
    val visited = mutableSetOf<String>()
    while (currentParentId != null && visited.add(currentParentId)) {
        ancestors.add(currentParentId)
        currentParentId = nodesById[currentParentId]?.parentId
    }
    return ancestors
}
