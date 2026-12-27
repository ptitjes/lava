package io.github.ptitjes.lava.ui.tree

import io.github.ptitjes.lava.core.foundation.toDocId
import io.github.ptitjes.lava.core.foundation.toRootId
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.ui.contracts.TreeDropPosition
import io.github.ptitjes.lava.ui.contracts.TreeDropTarget
import io.github.ptitjes.lava.ui.contracts.TreeItemRow
import io.github.ptitjes.lava.ui.contracts.name

internal suspend fun executeTreeDrop(
    treeStore: TreeStore,
    linearizedItems: List<TreeItemRow>,
    draggedNodeId: String,
    target: TreeDropTarget,
    isAltPressed: Boolean = false,
) {
    if (!target.isValid) return
    val draggedRow = linearizedItems.firstOrNull { it.id == draggedNodeId } ?: return
    val targetRow = linearizedItems.firstOrNull { it.id == target.targetNodeId } ?: return

    val targetParentId =
        when (target.position) {
            TreeDropPosition.Into -> targetRow.id
            TreeDropPosition.Above,
            TreeDropPosition.Below ->
                when (targetRow) {
                    is TreeItemRow.FolderRow -> targetRow.parentId
                    is TreeItemRow.DocRefRow -> targetRow.parentId
                    is TreeItemRow.DocAliasRow -> targetRow.parentId
                    is TreeItemRow.RootRow -> null
                }
        }

    if (target.isAliasCreation || isAltPressed) {
        if (draggedRow.rootId != targetRow.rootId) {
            treeStore.createCrossRootAlias(
                sourceRootId = draggedRow.rootId.toRootId(),
                nodeId = draggedNodeId,
                targetRootId = targetRow.rootId.toRootId(),
                targetParentId = targetParentId,
            )
        } else {
            val docId =
                when (draggedRow) {
                    is TreeItemRow.DocRefRow -> draggedRow.docId
                    is TreeItemRow.DocAliasRow -> draggedRow.docId
                    else -> draggedNodeId
                }
            treeStore.createDocAlias(
                rootId = targetRow.rootId.toRootId(),
                docId = docId.toDocId(),
                name = draggedRow.name,
                parentFolderId = targetParentId,
            )
        }
    } else {
        if (draggedRow.rootId != targetRow.rootId) {
            treeStore.moveNodeAcrossRoots(
                sourceRootId = draggedRow.rootId.toRootId(),
                nodeId = draggedNodeId,
                targetRootId = targetRow.rootId.toRootId(),
                targetParentId = targetParentId,
            )
        } else {
            treeStore.moveNode(
                rootId = targetRow.rootId.toRootId(),
                nodeId = draggedNodeId,
                newParentId = targetParentId ?: targetRow.rootId,
            )
        }
    }
}
