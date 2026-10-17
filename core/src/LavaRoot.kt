package io.github.ptitjes.lava.core

import us.tractat.kuilt.ext.tree.DurableStore
import us.tractat.kuilt.ext.tree.ReplicatedTree

public class LavaRoot internal constructor(
    public val rootId: String,
    public val name: String,
    internal val tree: ReplicatedTree<LavaNodeKind, LavaNodeMetadata>,
    private val store: DurableStore,
) {
    public suspend fun createFolder(
        name: String,
        parentFolderId: String? = null,
        sortOrder: Double = 0.0,
    ): LavaTreeNode.Folder {
        val parent = parentFolderId ?: ReplicatedTree.ROOT_ID
        val meta = LavaNodeMetadata(name = name, sortOrder = sortOrder)
        val nodeId = tree.addNode(parent = parent, kind = LavaNodeKind.Folder, metadata = meta)
        persist()
        return LavaTreeNode.Folder(
            nodeId = nodeId,
            name = name,
            sortOrder = sortOrder,
            parentId = parentFolderId,
        )
    }

    public suspend fun createDocRef(
        name: String,
        docId: String,
        docTypeId: String,
        parentFolderId: String? = null,
        sortOrder: Double = 0.0,
    ): LavaTreeNode.DocRefNode {
        val parent = parentFolderId ?: ReplicatedTree.ROOT_ID
        val meta = LavaNodeMetadata(name = name, sortOrder = sortOrder)
        val kind = LavaNodeKind.DocRef(docId = docId, docTypeId = docTypeId)
        val nodeId = tree.addNode(parent = parent, kind = kind, metadata = meta)
        persist()
        return LavaTreeNode.DocRefNode(
            nodeId = nodeId,
            name = name,
            docId = docId,
            docTypeId = docTypeId,
            sortOrder = sortOrder,
            parentId = parentFolderId,
        )
    }

    public fun listChildren(folderId: String? = null): List<LavaTreeNode> {
        val parent = folderId ?: ReplicatedTree.ROOT_ID
        val childIds = tree.childrenOf(parent)
        val result = mutableListOf<LavaTreeNode>()
        for (childId in childIds) {
            val kind = tree.getKind(childId) ?: continue
            val meta = tree.getMetadata(childId) ?: LavaNodeMetadata(name = childId)
            val parentOfChild = tree.parentOf(childId)?.takeIf { it != ReplicatedTree.ROOT_ID }
            val node = when (kind) {
                is LavaNodeKind.Folder -> LavaTreeNode.Folder(
                    nodeId = childId,
                    name = meta.name,
                    sortOrder = meta.sortOrder,
                    parentId = parentOfChild,
                )
                is LavaNodeKind.DocRef -> LavaTreeNode.DocRefNode(
                    nodeId = childId,
                    name = meta.name,
                    docId = kind.docId,
                    docTypeId = kind.docTypeId,
                    sortOrder = meta.sortOrder,
                    parentId = parentOfChild,
                )
                is LavaNodeKind.DocAlias -> LavaTreeNode.DocAliasNode(
                    nodeId = childId,
                    name = meta.name,
                    docId = kind.docId,
                    docTypeId = kind.docTypeId,
                    sortOrder = meta.sortOrder,
                    parentId = parentOfChild,
                )
            }
            result.add(node)
        }
        return result.sortedWith(
            compareBy<LavaTreeNode> { it.sortOrder }
                .thenBy { it.name }
                .thenBy { it.nodeId }
        )
    }

    public suspend fun move(nodeId: String, newParentFolderId: String? = null): Boolean {
        val targetParent = newParentFolderId ?: ReplicatedTree.ROOT_ID
        val success = tree.move(nodeId = nodeId, newParent = targetParent)
        if (success) {
            persist()
        }
        return success
    }

    public suspend fun rename(nodeId: String, newName: String) {
        val current = tree.getMetadata(nodeId) ?: LavaNodeMetadata(name = newName)
        tree.updateMetadata(nodeId, current.copy(name = newName))
        persist()
    }

    internal suspend fun persist() {
        tree.save(store, "roots/$rootId")
    }
}
