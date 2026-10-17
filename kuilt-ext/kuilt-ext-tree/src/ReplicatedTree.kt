package us.tractat.kuilt.ext.tree

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.crdt.MovableTree
import us.tractat.kuilt.crdt.ReplicaId

public class ReplicatedTree<K, M>(
    public val replicaId: String,
    private val kindSerializer: KSerializer<K>,
    private val metadataSerializer: KSerializer<M>,
    initialTree: MovableTree<K> = MovableTree.empty(),
    initialMetadata: LWWMap<String, M> = LWWMap.empty(),
    initialKinds: Map<String, K> = emptyMap(),
    initialLamportClock: Long = 0L,
) {
    public var tree: MovableTree<K> = initialTree
        private set

    public var metadataMap: LWWMap<String, M> = initialMetadata
        private set

    private val kinds: MutableMap<String, K> = initialKinds.toMutableMap()

    public var lamportClock: Long = initialLamportClock
        private set

    public fun addNode(
        parent: String = ROOT_ID,
        kind: K,
        metadata: M,
    ): String {
        lamportClock++
        val result = tree.addNode(ReplicaId(replicaId), lamportClock, parent, kind)
        tree = result.tree
        val nodeId = result.nodeId
        kinds[nodeId] = kind

        val patch = metadataMap.set(ReplicaId(replicaId), lamportClock, nodeId, metadata)
        metadataMap = metadataMap.piece(patch.delta)
        return nodeId
    }

    public fun move(
        nodeId: String,
        newParent: String,
    ): Boolean {
        if (nodeId == ROOT_ID) return false
        if (nodeId == newParent) return false
        if (!tree.contains(nodeId)) return false
        if (newParent != ROOT_ID && !tree.contains(newParent)) return false
        if (tree.isAncestor(ancestor = nodeId, descendant = newParent)) return false

        lamportClock++
        val (newTree, _) = tree.move(ReplicaId(replicaId), lamportClock, nodeId, newParent)
        tree = newTree
        return true
    }

    public fun updateMetadata(nodeId: String, metadata: M) {
        lamportClock++
        val patch = metadataMap.set(ReplicaId(replicaId), lamportClock, nodeId, metadata)
        metadataMap = metadataMap.piece(patch.delta)
    }

    public fun getMetadata(nodeId: String): M? = metadataMap[nodeId]

    public fun getKind(nodeId: String): K? = kinds[nodeId]

    public fun parentOf(nodeId: String): String? = tree.parentOf(nodeId)

    public fun childrenOf(nodeId: String): Set<String> = tree.childrenOf(nodeId)

    public fun contains(nodeId: String): Boolean = tree.contains(nodeId)

    /**
     * Merge remote CRDT state into this instance.
     *
     * This method applies the union of both peers' MovableTree and LWWMap states,
     * ensuring deterministic convergence. After merging, the [kinds] registry is
     * updated with any new kinds from the remote peer.
     *
     * @param remoteTree the remote peer's MovableTree state
     * @param remoteMetadata the remote peer's LWWMap metadata
     * @param remoteKinds the kinds map from the remote peer
     * @return true if any changes were applied during the merge
     */
    public fun merge(
        remoteTree: MovableTree<K>,
        remoteMetadata: LWWMap<String, M>,
        remoteKinds: Map<String, K>,
    ): Boolean {
        val mergedTree = tree.piece(remoteTree)
        val mergedMeta = metadataMap.piece(remoteMetadata)

        val treeChanged = mergedTree !== tree
        val metaChanged = mergedMeta !== metadataMap

        kinds.putAll(remoteKinds)
        tree = mergedTree
        metadataMap = mergedMeta

        return treeChanged || metaChanged
    }

    /**
     * Return the kinds map for merging purposes.
     */
    public fun getKinds(): Map<String, K> = kinds.toMap()

    public suspend fun save(store: DurableStore, keyPrefix: String) {
        val treeJson = json.encodeToString(MovableTree.serializer(kindSerializer), tree)
        store.write(StoreKey("$keyPrefix/tree.crdt"), treeJson.encodeToByteArray())

        val metaJson = json.encodeToString(LWWMap.serializer(String.serializer(), metadataSerializer), metadataMap)
        store.write(StoreKey("$keyPrefix/node-meta.crdt"), metaJson.encodeToByteArray())

        val kindsJson = json.encodeToString(MapSerializer(String.serializer(), kindSerializer), kinds)
        store.write(StoreKey("$keyPrefix/kinds.json"), kindsJson.encodeToByteArray())

        store.write(StoreKey("$keyPrefix/clock.meta"), lamportClock.toString().encodeToByteArray())
    }

    public companion object {
        public const val ROOT_ID: String = MovableTree.ROOT_ID

        private val json = Json { ignoreUnknownKeys = true }

        public suspend fun <K, M> load(
            store: DurableStore,
            keyPrefix: String,
            replicaId: String,
            kindSerializer: KSerializer<K>,
            metadataSerializer: KSerializer<M>,
        ): ReplicatedTree<K, M>? {
            val treeBytes = store.read(StoreKey("$keyPrefix/tree.crdt")) ?: return null
            val metaBytes = store.read(StoreKey("$keyPrefix/node-meta.crdt")) ?: return null
            val kindsBytes = store.read(StoreKey("$keyPrefix/kinds.json"))
            val clockBytes = store.read(StoreKey("$keyPrefix/clock.meta"))

            val loadedTree = json.decodeFromString(MovableTree.serializer(kindSerializer), treeBytes.decodeToString())
            val loadedMeta = json.decodeFromString(LWWMap.serializer(String.serializer(), metadataSerializer), metaBytes.decodeToString())
            val loadedKinds = if (kindsBytes != null) {
                json.decodeFromString(MapSerializer(String.serializer(), kindSerializer), kindsBytes.decodeToString())
            } else {
                emptyMap()
            }
            val loadedClock = clockBytes?.decodeToString()?.toLongOrNull() ?: 0L

            return ReplicatedTree(
                replicaId = replicaId,
                kindSerializer = kindSerializer,
                metadataSerializer = metadataSerializer,
                initialTree = loadedTree,
                initialMetadata = loadedMeta,
                initialKinds = loadedKinds,
                initialLamportClock = loadedClock,
            )
        }
    }
}
