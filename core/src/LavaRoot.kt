package io.github.ptitjes.lava.core

import io.github.ptitjes.lava.core.util.lavaSynchronized
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.ext.access.RootAccessPolicy
import us.tractat.kuilt.ext.tree.DurableStore
import us.tractat.kuilt.ext.tree.DurableStoreKeys
import us.tractat.kuilt.ext.tree.ReplicatedTree

/**
 * Summary metadata for a Root discovered in the DurableStore.
 */
public data class RootInfo(
    public val rootId: String,
    public val name: String,
    public val isShared: Boolean = false,
)

/**
 * Persisted manifest for a Root.
 */
@Serializable
public data class RootManifest(
    public val rootId: String,
    public val name: String,
    public val createdAt: Long = 0L,
    public val isShared: Boolean = false,
)

/**
 * Internal single-root tree manager encapsulated inside [io.github.ptitjes.lava.core.repository.TreeRepository].
 *
 * Scoped strictly to a single Root's [ReplicatedTree], [RootManifest], and durable snapshot
 * persistence. External modules coordinate through [io.github.ptitjes.lava.core.repository.TreeRepository]
 * and reactive [io.github.ptitjes.lava.core.repository.TreeChangeEvent] flows.
 */
internal class LavaRoot internal constructor(
    public val rootId: String,
    initialManifest: RootManifest,
    internal val tree: ReplicatedTree<LavaNodeKind, LavaNodeMetadata>,
    internal val store: DurableStore,
) {
    internal constructor(
        rootId: String,
        name: String,
        tree: ReplicatedTree<LavaNodeKind, LavaNodeMetadata>,
        store: DurableStore,
    ) : this(
        rootId = rootId,
        initialManifest = RootManifest(rootId = rootId, name = name),
        tree = tree,
        store = store,
    )

    public var manifest: RootManifest = initialManifest
        private set

    public val name: String get() = manifest.name

    internal var projection: TreeProjection? = null

    internal var onDocRefCreated: (suspend (String) -> Unit)? = null

    private val replicators = mutableListOf<TreeReplicator<LavaNodeKind, LavaNodeMetadata>>()

    internal val mutationMutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    internal fun addReplicator(rep: TreeReplicator<LavaNodeKind, LavaNodeMetadata>) {
        lavaSynchronized(replicators) {
            replicators.add(rep)
        }
    }

    internal fun setReplicator(rep: TreeReplicator<LavaNodeKind, LavaNodeMetadata>) {
        lavaSynchronized(replicators) {
            replicators.clear()
            replicators.add(rep)
        }
    }

    internal fun clearReplicator() {
        lavaSynchronized(replicators) {
            replicators.clear()
        }
    }

    private suspend fun broadcastTreeChange() {
        val reps = lavaSynchronized(replicators) { replicators.toList() }
        reps.forEach { it.broadcastFullState() }
    }

    internal suspend fun onRemoteStateMerged() {
        mutationMutex.withLock {
            val remoteRootMeta = tree.getMetadata(ReplicatedTree.ROOT_ID)
            if (remoteRootMeta != null && remoteRootMeta.name.isNotBlank() && remoteRootMeta.name != manifest.name) {
                manifest = manifest.copy(name = remoteRootMeta.name)
            }
            persist()
            for (nodeId in tree.allNodes()) {
                projectNode(nodeId)
            }
        }
    }

    private suspend fun projectNode(nodeId: String) {
        val proj = projection ?: return
        val kind = tree.getKind(nodeId) ?: return
        val meta = tree.getMetadata(nodeId) ?: return
        val parent = tree.parentOf(nodeId)
        val parentForDb = if (parent == ReplicatedTree.ROOT_ID) null else parent

        val stateContent = "${parent}:${meta.name}:${meta.sortOrder}:${kind}"
        val stateHash = stateContent.hashCode().toString()
        val lamportTimestamp = tree.lamportClock

        if (!proj.isAlreadyProjected(nodeId, lamportTimestamp)) {
            when (kind) {
                is LavaNodeKind.Folder -> {
                    proj.upsertNode(nodeId, parentForDb, meta.name, "Folder", null, null, meta.sortOrder, meta.updatedAt)
                }
                is LavaNodeKind.DocRef -> {
                    proj.upsertNode(nodeId, parentForDb, meta.name, "DocRef", kind.docId, kind.docTypeId, meta.sortOrder, meta.updatedAt)
                }
                is LavaNodeKind.DocAlias -> {
                    proj.upsertNode(nodeId, parentForDb, meta.name, "DocAlias", kind.docId, kind.docTypeId, meta.sortOrder, meta.updatedAt)
                }
            }
            proj.upsertWatermark(nodeId, lamportTimestamp, stateHash)
        }
    }

    public suspend fun renameRoot(newName: String): Boolean {
        mutationMutex.withLock {
            manifest = manifest.copy(name = newName)
            tree.updateMetadata(ReplicatedTree.ROOT_ID, LavaNodeMetadata(name = newName))
            persist()
            broadcastTreeChange()
            return true
        }
    }

    public suspend fun setShared(isShared: Boolean) {
        mutationMutex.withLock {
            manifest = manifest.copy(isShared = isShared)
            persist()
            broadcastTreeChange()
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
            broadcastTreeChange()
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
        docTypeId: String = "lava:type:markdown-ld",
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
            broadcastTreeChange()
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
            broadcastTreeChange()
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

    public suspend fun moveNode(
        nodeId: String,
        newParentFolderId: String? = null,
        sortOrder: Double = 0.0,
    ): Boolean {
        mutationMutex.withLock {
            val targetParent = newParentFolderId ?: ReplicatedTree.ROOT_ID
            val success = tree.move(nodeId, targetParent)
            if (success) {
                val currentMeta = tree.getMetadata(nodeId)
                if (currentMeta != null && currentMeta.sortOrder != sortOrder) {
                    tree.updateMetadata(nodeId, currentMeta.copy(sortOrder = sortOrder))
                }
                persist()
                projectNode(nodeId)
                broadcastTreeChange()
            }
            return success
        }
    }

    public suspend fun move(
        nodeId: String,
        newParentFolderId: String? = null,
        sortOrder: Double = 0.0,
    ): Boolean = moveNode(nodeId, newParentFolderId, sortOrder)

    public suspend fun moveNodeToRoot(nodeId: String): Boolean = moveNode(nodeId, null)

    public suspend fun renameNode(nodeId: String, newName: String): Boolean {
        mutationMutex.withLock {
            val currentMeta = tree.getMetadata(nodeId) ?: return false
            tree.updateMetadata(nodeId, currentMeta.copy(name = newName))
            persist()
            projectNode(nodeId)
            broadcastTreeChange()
            return true
        }
    }

    public suspend fun rename(nodeId: String, newName: String): Boolean = renameNode(nodeId, newName)

    public suspend fun renameDocument(docId: String, newTitle: String): Boolean {
        for (nodeId in tree.allNodes()) {
            val kind = tree.getKind(nodeId)
            if ((kind is LavaNodeKind.DocRef && kind.docId == docId) || (kind is LavaNodeKind.DocAlias && kind.docId == docId)) {
                return renameNode(nodeId, newTitle)
            }
        }
        return false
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
            val currentMeta = tree.getMetadata(nodeId) ?: return false

            val updatedKind = LavaNodeKind.DocAlias(docId = newDocId, docTypeId = newDocTypeId)
            val updatedMeta = if (newName != null) currentMeta.copy(name = newName) else currentMeta

            val parent = tree.parentOf(nodeId) ?: ReplicatedTree.ROOT_ID
            tree.state = tree.state.copy(kinds = tree.state.kinds - nodeId)
            val newNodeId = tree.addNode(parent = parent, kind = updatedKind, metadata = updatedMeta)
            persist()
            projectNode(newNodeId)
            broadcastTreeChange()
            return newNodeId.isNotEmpty()
        }
    }

    public suspend fun deleteNode(nodeId: String): Boolean {
        mutationMutex.withLock {
            if (!tree.contains(nodeId)) return false
            tree.state = tree.state.copy(kinds = tree.state.kinds - nodeId)
            persist()
            projection?.rebuildFromTree(tree)
            broadcastTreeChange()
            return true
        }
    }

    public suspend fun delete(nodeId: String): Boolean = deleteNode(nodeId)

    public fun listNodes(): List<LavaTreeNode> {
        val allNodeIds = tree.allNodes()
        return allNodeIds.mapNotNull { getNode(it) }
    }

    public fun listChildren(parentFolderId: String? = null): List<LavaTreeNode> {
        val parent = parentFolderId ?: ReplicatedTree.ROOT_ID
        return tree.childrenOf(parent).mapNotNull { getNode(it) }.sortedWith(
            compareBy<LavaTreeNode> { it.sortOrder }
                .thenBy { it.name }
                .thenBy { it.nodeId }
        )
    }

    public fun getNode(nodeId: String): LavaTreeNode? {
        val kind = tree.getKind(nodeId) ?: return null
        val meta = tree.getMetadata(nodeId) ?: return null
        val parent = tree.parentOf(nodeId)
        val parentForModel = if (parent == ReplicatedTree.ROOT_ID) null else parent

        return when (kind) {
            is LavaNodeKind.Folder -> LavaTreeNode.Folder(
                nodeId = nodeId,
                name = meta.name,
                sortOrder = meta.sortOrder,
                parentId = parentForModel,
            )
            is LavaNodeKind.DocRef -> LavaTreeNode.DocRefNode(
                nodeId = nodeId,
                name = meta.name,
                docId = kind.docId,
                docTypeId = kind.docTypeId,
                sortOrder = meta.sortOrder,
                parentId = parentForModel,
            )
            is LavaNodeKind.DocAlias -> LavaTreeNode.DocAliasNode(
                nodeId = nodeId,
                name = meta.name,
                docId = kind.docId,
                docTypeId = kind.docTypeId,
                sortOrder = meta.sortOrder,
                parentId = parentForModel,
            )
        }
    }

    public fun findNode(nodeId: String): LavaTreeNode? = getNode(nodeId)

    public fun findDocNode(docId: String): LavaTreeNode? {
        for (nodeId in tree.allNodes()) {
            val kind = tree.getKind(nodeId)
            if ((kind is LavaNodeKind.DocRef && kind.docId == docId) || (kind is LavaNodeKind.DocAlias && kind.docId == docId)) {
                return getNode(nodeId)
            }
        }
        return null
    }

    public fun docIds(): Set<String> {
        val result = mutableSetOf<String>()
        for (nodeId in tree.allNodes()) {
            when (val kind = tree.getKind(nodeId)) {
                is LavaNodeKind.DocRef -> result.add(kind.docId)
                is LavaNodeKind.DocAlias -> result.add(kind.docId)
                else -> {}
            }
        }
        return result
    }

    public fun resolveCanonicalUrl(docId: String): CanonicalUrlResolution? {
        for (nodeId in tree.allNodes()) {
            val kind = tree.getKind(nodeId) ?: continue
            val meta = tree.getMetadata(nodeId) ?: continue
            if (kind is LavaNodeKind.DocRef && kind.docId == docId) {
                val parent = tree.parentOf(nodeId)
                val parentForDb = if (parent == ReplicatedTree.ROOT_ID) null else parent
                return CanonicalUrlResolution(
                    docId = docId,
                    nodeId = nodeId,
                    parentNodeId = parentForDb,
                    name = meta.name,
                    type = "DocRef",
                    docTypeId = kind.docTypeId,
                    pathAlias = buildPathAlias(nodeId),
                )
            }
        }
        return null
    }

    public fun resolvePathAlias(pathSegments: List<String>): PathAliasResolution? {
        if (pathSegments.isEmpty()) return null
        var currentParent: String = ReplicatedTree.ROOT_ID
        for (i in pathSegments.indices) {
            val segment = pathSegments[i]
            val isLast = i == pathSegments.size - 1
            val childId = findChildByName(currentParent, segment) ?: return null
            currentParent = childId
            if (!isLast) {
                val kind = tree.getKind(childId)
                if (kind !is LavaNodeKind.Folder) return null
            }
        }
        val kind = tree.getKind(currentParent) ?: return null
        val meta = tree.getMetadata(currentParent) ?: return null
        val parent = tree.parentOf(currentParent)
        val parentForDb = if (parent == ReplicatedTree.ROOT_ID) null else parent

        return when (kind) {
            is LavaNodeKind.Folder -> PathAliasResolution(
                nodeId = currentParent,
                parentNodeId = parentForDb,
                name = meta.name,
                type = "Folder",
                targetDocId = null,
                docTypeId = null,
            )
            is LavaNodeKind.DocRef -> PathAliasResolution(
                nodeId = currentParent,
                parentNodeId = parentForDb,
                name = meta.name,
                type = "DocRef",
                targetDocId = kind.docId,
                docTypeId = kind.docTypeId,
            )
            is LavaNodeKind.DocAlias -> PathAliasResolution(
                nodeId = currentParent,
                parentNodeId = parentForDb,
                name = meta.name,
                type = "DocAlias",
                targetDocId = kind.docId,
                docTypeId = kind.docTypeId,
            )
        }
    }

    public fun resolvePathAlias(url: String): PathAliasResolution? {
        val stripped = url.removePrefix("lava:")
        val segments = stripped.split("/").filter { it.isNotBlank() }
        if (segments.isEmpty()) return null
        val pathSegments = when {
            segments.size >= 3 && segments[1] == rootId -> segments.drop(2)
            segments.size >= 2 && segments[0] == rootId -> segments.drop(1)
            else -> segments
        }
        return resolvePathAlias(pathSegments)
    }

    private fun findChildByName(parent: String, name: String): String? {
        for (childId in tree.childrenOf(parent)) {
            val meta = tree.getMetadata(childId) ?: continue
            if (meta.name == name) return childId
        }
        return null
    }

    private fun buildPathAlias(nodeId: String): String {
        val pathParts = mutableListOf<String>()
        var current = nodeId
        while (true) {
            val meta = tree.getMetadata(current) ?: break
            pathParts.add(0, meta.name)
            val parent = tree.parentOf(current)
            if (parent == null || parent == ReplicatedTree.ROOT_ID) break
            current = parent
        }
        return pathParts.joinToString("/")
    }

    internal suspend fun persist() {
        tree.save(store, "roots/$rootId")
        val manifestJson = json.encodeToString(RootManifest.serializer(), manifest)
        store.writeAtomically(DurableStoreKeys.rootManifest(rootId), manifestJson.encodeToByteArray())
    }

    public suspend fun compact(
        stableCut: VersionVector,
        frontierMax: VersionVector,
        delivered: VersionVector,
    ): Boolean {
        mutationMutex.withLock {
            val treeCompacted = tree.compact(stableCut, frontierMax, delivered)
            if (treeCompacted) {
                persist()
            }
            return treeCompacted
        }
    }
}
