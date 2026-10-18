package us.tractat.kuilt.ext.tree

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.crdt.MovableTree
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

public class ReplicatedTree<K, M>(
    public val replicaId: String,
    private val kindSerializer: KSerializer<K>,
    private val metadataSerializer: KSerializer<M>,
    initialState: TreeState<K, M> = TreeState.empty(),
    initialLamportClock: Long = 0L,
) {
    public constructor(
        replicaId: String,
        kindSerializer: KSerializer<K>,
        metadataSerializer: KSerializer<M>,
        initialTree: MovableTree<K>,
        initialMetadata: LWWMap<String, M> = LWWMap.empty(),
        initialKinds: Map<String, K> = emptyMap(),
        initialLamportClock: Long = 0L,
    ) : this(
        replicaId = replicaId,
        kindSerializer = kindSerializer,
        metadataSerializer = metadataSerializer,
        initialState = TreeState(initialTree, initialMetadata, initialKinds),
        initialLamportClock = initialLamportClock,
    )

    public var state: TreeState<K, M> = initialState
        private set

    public val tree: MovableTree<K> get() = state.tree
    public val metadataMap: LWWMap<String, M> get() = state.metadata

    public var lamportClock: Long = initialLamportClock
        private set

    public fun addNode(
        parent: String = ROOT_ID,
        kind: K,
        metadata: M,
    ): String {
        lamportClock++
        val result = state.tree.addNode(ReplicaId(replicaId), lamportClock, parent, kind)
        val nodeId = result.nodeId

        val patch = state.metadata.set(ReplicaId(replicaId), lamportClock, nodeId, metadata)
        val newMeta = state.metadata.piece(patch.delta)

        state = TreeState(
            tree = result.tree,
            metadata = newMeta,
            kinds = state.kinds + (nodeId to kind),
        )
        return nodeId
    }

    public fun move(
        nodeId: String,
        newParent: String,
    ): Boolean {
        if (nodeId == ROOT_ID) return false
        if (nodeId == newParent) return false
        if (!state.tree.contains(nodeId)) return false
        if (newParent != ROOT_ID && !state.tree.contains(newParent)) return false
        if (state.tree.isAncestor(ancestor = nodeId, descendant = newParent)) return false

        lamportClock++
        val (newTree, _) = state.tree.move(ReplicaId(replicaId), lamportClock, nodeId, newParent)
        state = state.copy(tree = newTree)
        return true
    }

    public fun updateMetadata(nodeId: String, metadata: M) {
        lamportClock++
        val patch = state.metadata.set(ReplicaId(replicaId), lamportClock, nodeId, metadata)
        state = state.copy(metadata = state.metadata.piece(patch.delta))
    }

    public fun updateKind(nodeId: String, kind: K) {
        state = state.copy(kinds = state.kinds + (nodeId to kind))
    }

    public fun getMetadata(nodeId: String): M? = state.getMetadata(nodeId)

    public fun getKind(nodeId: String): K? = state.getKind(nodeId)

    public fun parentOf(nodeId: String): String? = state.parentOf(nodeId)

    public fun childrenOf(nodeId: String): Set<String> = state.childrenOf(nodeId)

    public fun contains(nodeId: String): Boolean = state.contains(nodeId)

    public fun allNodes(): Set<String> = state.allNodes()

    /**
     * Merge remote [TreeState] into this instance using semilattice composition.
     *
     * @param other the remote composite tree state
     * @return true if any changes were applied
     */
    public fun piece(other: TreeState<K, M>): Boolean {
        val merged = state.piece(other)
        val changed = merged != state
        state = merged
        return changed
    }

    /**
     * Merge remote [ReplicatedTree] state into this instance.
     *
     * @param other the remote replicated tree
     * @return true if any changes were applied
     */
    public fun piece(other: ReplicatedTree<K, M>): Boolean {
        val changed = piece(other.state)
        lamportClock = maxOf(lamportClock, other.lamportClock)
        return changed
    }

    /**
     * Merge remote CRDT state into this instance.
     * Replaced by idiomatic [.piece].
     *
     * @param remoteTree the remote peer's MovableTree state
     * @param remoteMetadata the remote peer's LWWMap metadata
     * @param remoteKinds the kinds map from the remote peer
     * @return true if any changes were applied during the merge
     */
    @Deprecated("Use piece(other) instead", ReplaceWith("piece(TreeState(remoteTree, remoteMetadata, remoteKinds))"))
    public fun merge(
        remoteTree: MovableTree<K>,
        remoteMetadata: LWWMap<String, M>,
        remoteKinds: Map<String, K>,
    ): Boolean {
        return piece(TreeState(remoteTree, remoteMetadata, remoteKinds))
    }

    /**
     * Return the kinds map for merging purposes.
     */
    public fun getKinds(): Map<String, K> = state.kinds

    /**
     * Compact the underlying [MovableTree] move log when operations are causally stable
     * across active peers.
     *
     * Purges superseded move operations from operational memory.
     *
     * @param stableCut the minimum version vector acknowledged by all active peers
     * @param frontierMax the maximum known frontier version vector
     * @param delivered the delivered version vector
     * @return true if the tree was compacted
     */
    public fun compact(
        stableCut: VersionVector,
        frontierMax: VersionVector,
        delivered: VersionVector,
    ): Boolean {
        val result = state.tree.compact(stableCut, frontierMax, delivered) ?: return false
        val (compactedTree, _) = result
        state = state.copy(tree = compactedTree)
        return true
    }

    public suspend fun save(store: DurableStore, keyPrefix: String) {
        val treeJson = json.encodeToString(MovableTree.serializer(kindSerializer), state.tree)
        store.writeAtomically(StoreKey("$keyPrefix/tree.crdt"), treeJson.encodeToByteArray())

        val metaJson = json.encodeToString(LWWMap.serializer(String.serializer(), metadataSerializer), state.metadata)
        store.writeAtomically(StoreKey("$keyPrefix/node-meta.crdt"), metaJson.encodeToByteArray())

        val kindsJson = json.encodeToString(MapSerializer(String.serializer(), kindSerializer), state.kinds)
        store.writeAtomically(StoreKey("$keyPrefix/kinds.json"), kindsJson.encodeToByteArray())

        store.writeAtomically(StoreKey("$keyPrefix/clock.meta"), lamportClock.toString().encodeToByteArray())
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
