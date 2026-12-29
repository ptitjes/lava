@file:Suppress(
    "TooManyFunctions",
    "LongMethod",
    "CyclomaticComplexMethod",
    "LargeClass",
    "DestructuringDeclarationWithTooManyEntries",
)

package io.github.ptitjes.lava.core.tree

import io.github.ptitjes.lava.core.foundation.sync.CausalWatermark
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.crdt.MovableTree
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/**
 * Composite CRDT state representing hierarchical tree topology, node metadata, and node kind
 * registries unified into a single join-semilattice conforming to [Quilted].
 *
 * Merging satisfies semilattice invariants:
 * - Commutativity: `a.piece(b) == b.piece(a)`
 * - Associativity: `(a.piece(b)).piece(c) == a.piece(b.piece(c))`
 * - Idempotence: `a.piece(a) == a`
 *
 * @param tree the underlying [MovableTree] governing cycle-safe hierarchical topology
 * @param metadata the [LWWMap] governing node metadata attributes
 * @param kinds the monotonic [LWWMap] governing node kinds
 */
@Serializable
public data class TreeState<K, M>(
    val tree: MovableTree<K> = MovableTree.empty(),
    val metadata: LWWMap<String, M> = LWWMap.empty(),
    val kinds: LWWMap<String, K> = LWWMap.empty(),
) : Quilted<TreeState<K, M>> {

    override fun piece(other: TreeState<K, M>): TreeState<K, M> {
        val mergedTree = tree.piece(other.tree)
        val mergedMeta = metadata.piece(other.metadata)
        val mergedKinds = kinds.piece(other.kinds)
        return TreeState(
            tree = mergedTree,
            metadata = mergedMeta,
            kinds = mergedKinds,
        )
    }

    override fun causalDots(): Set<Dot> =
        tree.causalDots() + metadata.causalDots() + kinds.causalDots()

    override fun causalFloor(): VersionVector =
        tree.causalFloor().ceilWith(metadata.causalFloor()).ceilWith(kinds.causalFloor())

    /**
     * Compute the contiguous [CausalWatermark] representing the current delivery state of the tree.
     */
    public fun causalWatermark(): CausalWatermark =
        CausalWatermark(delivered = VersionVector.contiguous(causalDots(), causalFloor()))

    /** Query children of a given parent node in the tree hierarchy. */
    public fun childrenOf(parentId: String): Set<String> {
        val children = tree.childrenOf(parentId)
        return children.filterTo(mutableSetOf()) { it != TRASH_ID && parentOf(it) != TRASH_ID }
    }

    /** Query the parent of a given node in the tree hierarchy. */
    public fun parentOf(nodeId: String): String? = tree.parentOf(nodeId)

    /** Check whether a node exists and is not in trash. */
    public fun contains(nodeId: String): Boolean {
        if (!tree.contains(nodeId)) return false
        if (nodeId == TRASH_ID) return false
        return parentOf(nodeId) != TRASH_ID
    }

    /** Return all active node identifiers present in the tree. */
    public fun allNodes(): Set<String> {
        val activeKindKeys = kinds.entries.keys
        return activeKindKeys.filterTo(mutableSetOf()) { nodeId ->
            nodeId != MovableTree.ROOT_ID && nodeId != TRASH_ID && parentOf(nodeId) != TRASH_ID
        }
    }

    /** Query metadata for a given node. */
    public fun getMetadata(nodeId: String): M? = metadata.get(nodeId)

    /** Query the kind for a given node. */
    public fun getKind(nodeId: String): K? = kinds.get(nodeId)

    // ── Pure mutators satisfying Delta-Mutator Law ───────────────────────────

    /**
     * Add a fresh node under [parent] tagged with ([replica], [timestamp]).
     *
     * Returns a [TreeEditResult] containing the updated state, the minimal delta [Patch], and the
     * newly minted [nodeId] satisfying `priorState.piece(patch.delta) == state`.
     */
    public fun addNode(
        replica: ReplicaId,
        timestamp: Long,
        parent: String = MovableTree.ROOT_ID,
        kind: K,
        metadata: M,
    ): TreeEditResult<K, M, String> {
        val treeResult = tree.addNode(replica, timestamp, parent, kind)
        val nodeId = treeResult.nodeId
        val metaPatch = this.metadata.set(replica, timestamp, nodeId, metadata)
        val kindPatch = this.kinds.set(replica, timestamp, nodeId, kind)

        val deltaState =
            TreeState(
                tree = treeResult.patch.delta,
                metadata = metaPatch.delta,
                kinds = kindPatch.delta,
            )
        val newState =
            TreeState(
                tree = treeResult.tree,
                metadata = this.metadata.piece(metaPatch.delta),
                kinds = this.kinds.piece(kindPatch.delta),
            )
        return TreeEditResult(
            state = newState,
            patch = Patch(deltaState),
            value = nodeId,
        )
    }

    /**
     * Move [nodeId] to [newParent] tagged with ([replica], [timestamp]).
     *
     * Returns a [TreeEditResult] containing the updated state, the minimal delta [Patch], and a
     * boolean indicating whether the move was valid.
     */
    public fun move(
        replica: ReplicaId,
        timestamp: Long,
        nodeId: String,
        newParent: String,
    ): TreeEditResult<K, M, Boolean> {
        if (nodeId == MovableTree.ROOT_ID || nodeId == TRASH_ID) {
            return TreeEditResult(this, Patch(empty()), false)
        }
        if (nodeId == newParent) {
            return TreeEditResult(this, Patch(empty()), false)
        }
        if (!tree.contains(nodeId)) {
            return TreeEditResult(this, Patch(empty()), false)
        }
        if (
            newParent != MovableTree.ROOT_ID && newParent != TRASH_ID && !tree.contains(newParent)
        ) {
            return TreeEditResult(this, Patch(empty()), false)
        }
        if (tree.isAncestor(ancestor = nodeId, descendant = newParent)) {
            return TreeEditResult(this, Patch(empty()), false)
        }

        val (newTree, treePatch) = tree.move(replica, timestamp, nodeId, newParent)
        val deltaState =
            TreeState<K, M>(
                tree = treePatch.delta,
                metadata = LWWMap.empty(),
                kinds = LWWMap.empty(),
            )
        val newState = copy(tree = newTree)
        return TreeEditResult(
            state = newState,
            patch = Patch(deltaState),
            value = true,
        )
    }

    /**
     * Update metadata for [nodeId] tagged with ([replica], [timestamp]).
     *
     * Returns a [TreeEditResult] containing the updated state, the minimal delta [Patch], and
     * [Unit].
     */
    public fun updateMetadata(
        replica: ReplicaId,
        timestamp: Long,
        nodeId: String,
        metadata: M,
    ): TreeEditResult<K, M, Unit> {
        val metaPatch = this.metadata.set(replica, timestamp, nodeId, metadata)
        val deltaState =
            TreeState<K, M>(
                tree = MovableTree.empty(),
                metadata = metaPatch.delta,
                kinds = LWWMap.empty(),
            )
        val newState = copy(metadata = this.metadata.piece(metaPatch.delta))
        return TreeEditResult(
            state = newState,
            patch = Patch(deltaState),
            value = Unit,
        )
    }

    /**
     * Update kind for [nodeId] tagged with ([replica], [timestamp]).
     *
     * Returns a [TreeEditResult] containing the updated state, the minimal delta [Patch], and
     * [Unit].
     */
    public fun updateKind(
        replica: ReplicaId,
        timestamp: Long,
        nodeId: String,
        kind: K,
    ): TreeEditResult<K, M, Unit> {
        val kindPatch = this.kinds.set(replica, timestamp, nodeId, kind)
        val deltaState =
            TreeState<K, M>(
                tree = MovableTree.empty(),
                metadata = LWWMap.empty(),
                kinds = kindPatch.delta,
            )
        val newState = copy(kinds = this.kinds.piece(kindPatch.delta))
        return TreeEditResult(
            state = newState,
            patch = Patch(deltaState),
            value = Unit,
        )
    }

    /**
     * Delete [nodeId] by moving it to [TRASH_ID] tagged with ([replica], [timestamp]).
     *
     * This preserves monotonic convergence under [piece] without reviving deleted nodes.
     *
     * Returns a [TreeEditResult] containing the updated state, the minimal delta [Patch], and a
     * boolean indicating whether the deletion succeeded.
     */
    public fun deleteNode(
        replica: ReplicaId,
        timestamp: Long,
        nodeId: String,
    ): TreeEditResult<K, M, Boolean> {
        if (nodeId == MovableTree.ROOT_ID || nodeId == TRASH_ID) {
            return TreeEditResult(this, Patch(empty()), false)
        }
        if (!tree.contains(nodeId)) {
            return TreeEditResult(this, Patch(empty()), false)
        }
        if (parentOf(nodeId) == TRASH_ID) {
            return TreeEditResult(this, Patch(empty()), false)
        }

        val (newTree, treePatch) = tree.move(replica, timestamp, nodeId, TRASH_ID)
        val deltaState =
            TreeState<K, M>(
                tree = treePatch.delta,
                metadata = LWWMap.empty(),
                kinds = LWWMap.empty(),
            )
        val newState = copy(tree = newTree)
        return TreeEditResult(
            state = newState,
            patch = Patch(deltaState),
            value = true,
        )
    }

    public companion object {
        public const val ROOT_ID: String = MovableTree.ROOT_ID
        public const val TRASH_ID: String = "\$trash"

        public fun <K, M> empty(): TreeState<K, M> = TreeState()
    }
}
