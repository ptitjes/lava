@file:Suppress(
    "TooManyFunctions",
    "LongMethod",
    "CyclomaticComplexMethod",
    "LargeClass",
    "DestructuringDeclarationWithTooManyEntries",
)

package io.github.ptitjes.lava.core.tree

import io.github.ptitjes.lava.core.foundation.storage.StoreCbor
import io.github.ptitjes.lava.core.foundation.storage.TypedStoreKey
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.foundation.storage.write
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.crdt.MovableTree
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.store.DurableStore
import us.tractat.kuilt.store.StoreKey

public class ReplicatedTree<K, M>(
    public val replicaId: ReplicaId,
    private val kindSerializer: KSerializer<K>,
    private val metadataSerializer: KSerializer<M>,
    initialState: TreeState<K, M> = TreeState.empty(),
    initialLamportClock: Long = 0L,
) {
    public constructor(
        replicaId: ReplicaId,
        kindSerializer: KSerializer<K>,
        metadataSerializer: KSerializer<M>,
        initialTree: MovableTree<K>,
        initialMetadata: LWWMap<String, M> = LWWMap.empty(),
        initialKinds: LWWMap<String, K> = LWWMap.empty(),
        initialLamportClock: Long = 0L,
    ) : this(
        replicaId = replicaId,
        kindSerializer = kindSerializer,
        metadataSerializer = metadataSerializer,
        initialState = TreeState(initialTree, initialMetadata, initialKinds),
        initialLamportClock = initialLamportClock,
    )

    private val _stateFlow = MutableStateFlow(initialState)
    public val stateFlow: StateFlow<TreeState<K, M>> = _stateFlow.asStateFlow()

    public var state: TreeState<K, M>
        get() = _stateFlow.value
        set(value) {
            val changed = _stateFlow.value != value
            _stateFlow.value = value
            if (changed) {
                _mutations.tryEmit(value)
            }
        }

    private val _patches =
        MutableSharedFlow<Patch<TreeState<K, M>>>(
            replay = 0,
            extraBufferCapacity = 64,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    public val patches: SharedFlow<Patch<TreeState<K, M>>> = _patches.asSharedFlow()

    private val _mutations =
        MutableSharedFlow<TreeState<K, M>>(
            replay = 0,
            extraBufferCapacity = 64,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    public val mutations: SharedFlow<TreeState<K, M>> = _mutations.asSharedFlow()

    public val tree: MovableTree<K>
        get() = state.tree

    public val metadataMap: LWWMap<String, M>
        get() = state.metadata

    public val kindsMap: LWWMap<String, K>
        get() = state.kinds

    public var lamportClock: Long = initialLamportClock
        private set

    public fun addNode(
        parent: String = ROOT_ID,
        kind: K,
        metadata: M,
    ): String {
        lamportClock++
        val result = state.addNode(replicaId, lamportClock, parent, kind, metadata)
        _stateFlow.value = result.state
        _patches.tryEmit(result.patch)
        _mutations.tryEmit(result.state)
        return result.value
    }

    public fun move(
        nodeId: String,
        newParent: String,
    ): Boolean {
        lamportClock++
        val result = state.move(replicaId, lamportClock, nodeId, newParent)
        if (result.value) {
            _stateFlow.value = result.state
            _patches.tryEmit(result.patch)
            _mutations.tryEmit(result.state)
        }
        return result.value
    }

    public fun updateMetadata(
        nodeId: String,
        metadata: M,
    ) {
        lamportClock++
        val result = state.updateMetadata(replicaId, lamportClock, nodeId, metadata)
        _stateFlow.value = result.state
        _patches.tryEmit(result.patch)
        _mutations.tryEmit(result.state)
    }

    public fun updateKind(
        nodeId: String,
        kind: K,
    ) {
        lamportClock++
        val result = state.updateKind(replicaId, lamportClock, nodeId, kind)
        _stateFlow.value = result.state
        _patches.tryEmit(result.patch)
        _mutations.tryEmit(result.state)
    }

    public fun deleteNode(nodeId: String): Boolean {
        lamportClock++
        val result = state.deleteNode(replicaId, lamportClock, nodeId)
        if (result.value) {
            _stateFlow.value = result.state
            _patches.tryEmit(result.patch)
            _mutations.tryEmit(result.state)
        }
        return result.value
    }

    public fun getMetadata(nodeId: String): M? = state.getMetadata(nodeId)

    public fun getKind(nodeId: String): K? = state.getKind(nodeId)

    public fun parentOf(nodeId: String): String? = state.parentOf(nodeId)

    public fun childrenOf(nodeId: String): Set<String> = state.childrenOf(nodeId)

    public fun contains(nodeId: String): Boolean = state.contains(nodeId)

    public fun allNodes(): Set<String> = state.allNodes()

    /**
     * Apply a single delta [Patch] produced by a local mutation or received from a remote peer.
     *
     * @param patch the delta patch to apply
     * @return true if the patch changed the state, false otherwise
     */
    public fun piece(patch: Patch<TreeState<K, M>>): Boolean {
        val result = state.piece(patch.delta)
        if (result != state) {
            _stateFlow.value = result
            _mutations.tryEmit(result)
            return true
        }
        return false
    }

    /**
     * Merge remote [TreeState] into this instance.
     *
     * @param remoteState the remote tree state to merge
     * @return true if any changes were applied
     */
    public fun piece(remoteState: TreeState<K, M>): Boolean {
        val result = state.piece(remoteState)
        if (result != state) {
            _stateFlow.value = result
            _mutations.tryEmit(result)
            return true
        }
        return false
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

    /** Return the kinds map for backwards compatibility. */
    public fun getKinds(): Map<String, K> = state.kinds.entries

    /**
     * Compact the underlying [MovableTree] move log when operations are causally stable across
     * active peers.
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
        val newState = state.copy(tree = compactedTree)
        val changed = newState != state
        if (changed) {
            _stateFlow.value = newState
            _mutations.tryEmit(newState)
        }
        return true
    }

    public suspend fun save(store: DurableStore, keyPrefix: String) {
        store.write(
            StoreKey("$keyPrefix/tree.crdt"),
            StoreCbor.encodeToByteArray(MovableTree.serializer(kindSerializer), state.tree),
        )
        store.write(
            StoreKey("$keyPrefix/node-meta.crdt"),
            StoreCbor.encodeToByteArray(
                LWWMap.serializer(String.serializer(), metadataSerializer),
                state.metadata,
            ),
        )
        store.write(
            StoreKey("$keyPrefix/kinds.json"),
            json
                .encodeToString(
                    LWWMap.serializer(String.serializer(), kindSerializer),
                    state.kinds,
                )
                .encodeToByteArray(),
        )
        store.write(
            TypedStoreKey("$keyPrefix/clock.meta", Long.serializer()),
            lamportClock,
        )
    }

    public companion object {
        public const val ROOT_ID: String = MovableTree.ROOT_ID
        public const val TRASH_ID: String = "\$trash"

        private val json = Json { ignoreUnknownKeys = true }

        public suspend fun <K, M> load(
            store: DurableStore,
            keyPrefix: String,
            replicaId: ReplicaId,
            kindSerializer: KSerializer<K>,
            metadataSerializer: KSerializer<M>,
        ): ReplicatedTree<K, M>? {
            val loadedTreeBytes = store.read(StoreKey("$keyPrefix/tree.crdt")) ?: return null
            val loadedTree =
                StoreCbor.decodeFromByteArray(
                    MovableTree.serializer(kindSerializer),
                    loadedTreeBytes,
                )
            val loadedMetaBytes = store.read(StoreKey("$keyPrefix/node-meta.crdt")) ?: return null
            val loadedMeta =
                StoreCbor.decodeFromByteArray(
                    LWWMap.serializer(String.serializer(), metadataSerializer),
                    loadedMetaBytes,
                )
            val loadedKinds = runSuspendCatching {
                store.read(StoreKey("$keyPrefix/kinds.json"))?.let { bytes ->
                    json.decodeFromString(
                        LWWMap.serializer(String.serializer(), kindSerializer),
                        bytes.decodeToString(),
                    )
                } ?: LWWMap.empty()
            }
                .getOrDefault(LWWMap.empty())
            val loadedClock =
                store.read(TypedStoreKey("$keyPrefix/clock.meta", Long.serializer())) ?: 0L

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
