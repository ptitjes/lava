package io.github.ptitjes.lava.core

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.ext.access.RootAccessPolicy
import us.tractat.kuilt.ext.tree.DurableStore
import us.tractat.kuilt.ext.tree.DurableStoreKeys
import us.tractat.kuilt.ext.tree.ReplicatedTree

public class LavaRoot internal constructor(
    public val rootId: String,
    public val name: String,
    internal val tree: ReplicatedTree<LavaNodeKind, LavaNodeMetadata>,
    internal val store: DurableStore,
    internal val projection: TreeProjection? = null,
    initialAccessPolicy: RootAccessPolicy? = null,
) {
    public var accessPolicy: RootAccessPolicy? = initialAccessPolicy
        private set
    private val replicators = mutableListOf<TreeReplicator<LavaNodeKind, LavaNodeMetadata>>()
    internal var onDocRefCreated: (suspend (String) -> Unit)? = null
    private val mutationMutex = Mutex()

    public suspend fun setAccessPolicy(policy: RootAccessPolicy) {
        mutationMutex.withLock {
            accessPolicy = policy
            persist()
        }
    }

    /**
     * Compact tree and access policy state when causally stable across active peers.
     */
    public suspend fun compact(
        stableCut: VersionVector,
        frontierMax: VersionVector,
        delivered: VersionVector,
    ): Boolean {
        mutationMutex.withLock {
            val treeCompacted = tree.compact(stableCut, frontierMax, delivered)
            val policyCompacted = accessPolicy?.compact(tree.lamportClock) ?: false
            if (treeCompacted || policyCompacted) {
                persist()
            }
            return treeCompacted || policyCompacted
        }
    }

    internal fun addReplicator(rep: TreeReplicator<LavaNodeKind, LavaNodeMetadata>) {
        synchronized(replicators) {
            if (rep !in replicators) {
                replicators.add(rep)
            }
        }
    }

    internal fun setReplicator(rep: TreeReplicator<LavaNodeKind, LavaNodeMetadata>) {
        synchronized(replicators) {
            if (rep !in replicators) {
                replicators.add(rep)
            }
        }
    }

    internal fun clearReplicator() {
        synchronized(replicators) {
            replicators.clear()
        }
    }

    private fun getActiveReplicators(): List<TreeReplicator<LavaNodeKind, LavaNodeMetadata>> =
        synchronized(replicators) { replicators.toList() }

    internal suspend fun onRemoteStateMerged() {
        mutationMutex.withLock {
            persist()
            projection?.rebuildFromTree(tree)
        }
    }

    public suspend fun createFolder(
        name: String,
        parentFolderId: String? = null,
        sortOrder: Double = 0.0,
    ): LavaTreeNode.Folder {
        mutationMutex.withLock {
            val parent = parentFolderId ?: ReplicatedTree.ROOT_ID
            val meta = LavaNodeMetadata(name = name, sortOrder = sortOrder)
            val nodeId = tree.addNode(parent = parent, kind = LavaNodeKind.Folder, metadata = meta)
            persist()
            projectNode(nodeId)
            getActiveReplicators().forEach { it.broadcastMutation() }
            return LavaTreeNode.Folder(
                nodeId = nodeId,
                name = name,
                sortOrder = sortOrder,
                parentId = parentFolderId,
            )
        }
    }

    public suspend fun createDocRef(
        name: String,
        docId: String,
        docTypeId: String,
        parentFolderId: String? = null,
        sortOrder: Double = 0.0,
    ): LavaTreeNode.DocRefNode {
        mutationMutex.withLock {
            val parent = parentFolderId ?: ReplicatedTree.ROOT_ID
            val meta = LavaNodeMetadata(name = name, sortOrder = sortOrder)
            val kind = LavaNodeKind.DocRef(docId = docId, docTypeId = docTypeId)
            val nodeId = tree.addNode(parent = parent, kind = kind, metadata = meta)
            persist()
            projectNode(nodeId)
            getActiveReplicators().forEach { it.broadcastMutation() }
            onDocRefCreated?.invoke(docId)
            return LavaTreeNode.DocRefNode(
                nodeId = nodeId,
                name = name,
                docId = docId,
                docTypeId = docTypeId,
                sortOrder = sortOrder,
                parentId = parentFolderId,
            )
        }
    }

    public suspend fun createDocAlias(
        name: String,
        docId: String,
        docTypeId: String = "lava:type:markdown-ld",
        parentFolderId: String? = null,
        sortOrder: Double = 0.0,
    ): LavaTreeNode.DocAliasNode {
        mutationMutex.withLock {
            val parent = parentFolderId ?: ReplicatedTree.ROOT_ID
            val meta = LavaNodeMetadata(name = name, sortOrder = sortOrder)
            val kind = LavaNodeKind.DocAlias(docId = docId, docTypeId = docTypeId)
            val nodeId = tree.addNode(parent = parent, kind = kind, metadata = meta)
            persist()
            projectNode(nodeId)
            getActiveReplicators().forEach { it.broadcastMutation() }
            return LavaTreeNode.DocAliasNode(
                nodeId = nodeId,
                name = name,
                docId = docId,
                docTypeId = docTypeId,
                sortOrder = sortOrder,
                parentId = parentFolderId,
            )
        }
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
        mutationMutex.withLock {
            val targetParent = newParentFolderId ?: ReplicatedTree.ROOT_ID
            val success = tree.move(nodeId = nodeId, newParent = targetParent)
            if (success) {
                persist()
                projectNode(nodeId)
                replicators.toList().forEach { it.broadcastMutation() }
            }
            return success
        }
    }

    public suspend fun rename(nodeId: String, newName: String) {
        mutationMutex.withLock {
            val current = tree.getMetadata(nodeId) ?: LavaNodeMetadata(name = newName)
            tree.updateMetadata(nodeId, current.copy(name = newName))
            persist()
            projectNode(nodeId)
            getActiveReplicators().forEach { it.broadcastMutation() }
        }
    }

    public fun findNode(nodeId: String): LavaTreeNode? {
        val kind = tree.getKind(nodeId) ?: return null
        val meta = tree.getMetadata(nodeId) ?: LavaNodeMetadata(name = nodeId)
        val parentOfChild = tree.parentOf(nodeId)?.takeIf { it != ReplicatedTree.ROOT_ID }
        return when (kind) {
            is LavaNodeKind.Folder -> LavaTreeNode.Folder(
                nodeId = nodeId,
                name = meta.name,
                sortOrder = meta.sortOrder,
                parentId = parentOfChild,
            )
            is LavaNodeKind.DocRef -> LavaTreeNode.DocRefNode(
                nodeId = nodeId,
                name = meta.name,
                docId = kind.docId,
                docTypeId = kind.docTypeId,
                sortOrder = meta.sortOrder,
                parentId = parentOfChild,
            )
            is LavaNodeKind.DocAlias -> LavaTreeNode.DocAliasNode(
                nodeId = nodeId,
                name = meta.name,
                docId = kind.docId,
                docTypeId = kind.docTypeId,
                sortOrder = meta.sortOrder,
                parentId = parentOfChild,
            )
        }
    }

    public fun findDocNode(docId: String): LavaTreeNode? {
        for (nodeId in tree.allNodes()) {
            val kind = tree.getKind(nodeId)
            if (kind is LavaNodeKind.DocRef && kind.docId == docId) {
                val meta = tree.getMetadata(nodeId) ?: LavaNodeMetadata(name = nodeId)
                val parentOfChild = tree.parentOf(nodeId)?.takeIf { it != ReplicatedTree.ROOT_ID }
                return LavaTreeNode.DocRefNode(
                    nodeId = nodeId,
                    name = meta.name,
                    docId = kind.docId,
                    docTypeId = kind.docTypeId,
                    sortOrder = meta.sortOrder,
                    parentId = parentOfChild,
                )
            }
        }
        for (nodeId in tree.allNodes()) {
            val kind = tree.getKind(nodeId)
            if (kind is LavaNodeKind.DocAlias && kind.docId == docId) {
                val meta = tree.getMetadata(nodeId) ?: LavaNodeMetadata(name = nodeId)
                val parentOfChild = tree.parentOf(nodeId)?.takeIf { it != ReplicatedTree.ROOT_ID }
                return LavaTreeNode.DocAliasNode(
                    nodeId = nodeId,
                    name = meta.name,
                    docId = kind.docId,
                    docTypeId = kind.docTypeId,
                    sortOrder = meta.sortOrder,
                    parentId = parentOfChild,
                )
            }
        }
        return null
    }

    public suspend fun renameDocument(docId: String, newName: String): Boolean {
        mutationMutex.withLock {
            val docNode = findDocNode(docId) ?: return false
            val current = tree.getMetadata(docNode.nodeId) ?: LavaNodeMetadata(name = newName)
            tree.updateMetadata(docNode.nodeId, current.copy(name = newName))
            persist()
            projectNode(docNode.nodeId)
            getActiveReplicators().forEach { it.broadcastMutation() }
            return true
        }
    }

    public suspend fun relinkAlias(
        nodeId: String,
        newDocId: String,
        newDocTypeId: String = "lava:type:markdown-ld",
        newName: String? = null,
    ): Boolean {
        mutationMutex.withLock {
            val currentKind = tree.getKind(nodeId)
            if (currentKind !is LavaNodeKind.DocAlias) return false
            tree.updateKind(nodeId, LavaNodeKind.DocAlias(docId = newDocId, docTypeId = newDocTypeId))
            if (newName != null) {
                val currentMeta = tree.getMetadata(nodeId) ?: LavaNodeMetadata(name = newName)
                tree.updateMetadata(nodeId, currentMeta.copy(name = newName))
            }
            persist()
            projectNode(nodeId)
            getActiveReplicators().forEach { it.broadcastMutation() }
            return true
        }
    }

    public suspend fun deleteNode(nodeId: String): Boolean {
        mutationMutex.withLock {
            val success = tree.move(nodeId, ReplicatedTree.ROOT_ID)
            if (success) {
                persist()
                replicators.toList().forEach { it.broadcastMutation() }
            }
            return success
        }
    }

    /**
     * Resolve a Canonical URL (`lava:doc:<docId>`) to the target document's tree location.
     * Returns null if no projection is available or the document is not found.
     */
    public fun resolveCanonicalUrl(docId: String): CanonicalUrlResolution? {
        return projection?.resolveCanonicalUrlFromTree(docId, tree)
    }

    /**
     * Resolve a Path Alias (`lava:<userId>/<root>/<path>`) to the target document.
     * The [pathSegments] is the list of path components after the root.
     */
    public fun resolvePathAlias(pathSegments: List<String>): PathAliasResolution? {
        return projection?.resolvePathAliasFromTree(pathSegments, tree)
    }

    /**
     * Resolve a Path Alias from a string URL.
     * Expects format: `lava:<userId>/<root>/<path>` or just `<path>` segments.
     */
    public fun resolvePathAlias(url: String): PathAliasResolution? {
        // Strip lava: prefix if present
        val stripped = url.removePrefix("lava:")
        val segments = stripped.split("/").filter { it.isNotBlank() }
        // First segment is userId, second is rootId, rest is path
        if (segments.size < 3) return null
        val pathSegments = segments.drop(2)
        return resolvePathAlias(pathSegments)
    }

    internal suspend fun persist() {
        tree.save(store, "roots/$rootId")
        accessPolicy?.let { policy ->
            val policyBytes = RootAccessPolicy.serialize(policy)
            store.writeAtomically(DurableStoreKeys.rootPolicy(rootId), policyBytes)
        }
    }

    private fun projectNode(nodeId: String) {
        projection ?: return
        val kind = tree.getKind(nodeId) ?: return
        val meta = tree.getMetadata(nodeId) ?: return
        val parent = tree.parentOf(nodeId)
        val parentForDb = if (parent == ReplicatedTree.ROOT_ID) null else parent

        // Compute state hash for watermark tracking
        val stateContent = "${parent}:${meta.name}:${meta.sortOrder}:${kind}"
        val stateHash = stateContent.hashCode().toString()
        val lamportTimestamp = tree.lamportClock

        // Skip projection if already projected at this timestamp or higher
        if (projection.isAlreadyProjected(nodeId, lamportTimestamp)) {
            return
        }

        when (kind) {
            is LavaNodeKind.Folder -> {
                projection.upsertNode(
                    nodeId = nodeId,
                    parentNodeId = parentForDb,
                    name = meta.name,
                    type = "Folder",
                    targetDocId = null,
                    docTypeId = null,
                    sortOrder = meta.sortOrder,
                    updatedAt = meta.updatedAt,
                )
            }
            is LavaNodeKind.DocRef -> {
                projection.upsertNode(
                    nodeId = nodeId,
                    parentNodeId = parentForDb,
                    name = meta.name,
                    type = "DocRef",
                    targetDocId = kind.docId,
                    docTypeId = kind.docTypeId,
                    sortOrder = meta.sortOrder,
                    updatedAt = meta.updatedAt,
                )
                projection.upsertDocument(
                    docId = kind.docId,
                    docTypeId = kind.docTypeId,
                    title = meta.name,
                    versionLamport = lamportTimestamp,
                    updatedAt = meta.updatedAt,
                )
                projection.upsertWatermark(
                    entityId = kind.docId,
                    lamportTimestamp = lamportTimestamp,
                    stateHash = "doc:${kind.docId}:${meta.name}".hashCode().toString(),
                )
            }
            is LavaNodeKind.DocAlias -> {
                projection.upsertNode(
                    nodeId = nodeId,
                    parentNodeId = parentForDb,
                    name = meta.name,
                    type = "DocAlias",
                    targetDocId = kind.docId,
                    docTypeId = kind.docTypeId,
                    sortOrder = meta.sortOrder,
                    updatedAt = meta.updatedAt,
                )
            }
        }

        // Record watermark after successful projection
        projection.upsertWatermark(nodeId, lamportTimestamp, stateHash)
    }
}
