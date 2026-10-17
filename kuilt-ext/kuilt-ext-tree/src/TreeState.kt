package us.tractat.kuilt.ext.tree

import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.crdt.MovableTree
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.VersionVector

/**
 * Composite CRDT state representing hierarchical tree topology, node metadata,
 * and node kind registries unified into a single join-semilattice conforming to [Quilted].
 *
 * Merging satisfies semilattice invariants:
 * - Commutativity: `a.piece(b) == b.piece(a)`
 * - Associativity: `(a.piece(b)).piece(c) == a.piece(b.piece(c))`
 * - Idempotence: `a.piece(a) == a`
 *
 * @param tree the underlying [MovableTree] governing cycle-safe hierarchical topology
 * @param metadata the [LWWMap] governing node metadata attributes
 * @param kinds the registry mapping node IDs to their immutable node kinds
 */
@Serializable
public data class TreeState<K, M>(
    val tree: MovableTree<K> = MovableTree.empty(),
    val metadata: LWWMap<String, M> = LWWMap.empty(),
    val kinds: Map<String, K> = emptyMap(),
) : Quilted<TreeState<K, M>> {

    override fun piece(other: TreeState<K, M>): TreeState<K, M> {
        val mergedTree = tree.piece(other.tree)
        val mergedMeta = metadata.piece(other.metadata)
        val mergedKinds = mergeKinds(kinds, other.kinds)
        return TreeState(
            tree = mergedTree,
            metadata = mergedMeta,
            kinds = mergedKinds,
        )
    }

    override fun causalDots(): Set<Dot> = tree.causalDots() + metadata.causalDots()

    override fun causalFloor(): VersionVector = tree.causalFloor().ceilWith(metadata.causalFloor())

    /** Query children of a given parent node in the tree hierarchy. */
    public fun childrenOf(parentId: String): Set<String> = tree.childrenOf(parentId)

    /** Query the parent of a given node in the tree hierarchy. */
    public fun parentOf(nodeId: String): String? = tree.parentOf(nodeId)

    /** Check whether a node exists in the tree. */
    public fun contains(nodeId: String): Boolean = tree.contains(nodeId)

    /** Return all node identifiers present in the tree. */
    public fun allNodes(): Set<String> = kinds.keys

    /** Query metadata for a given node. */
    public fun getMetadata(nodeId: String): M? = metadata.get(nodeId)

    /** Query the kind for a given node. */
    public fun getKind(nodeId: String): K? = kinds[nodeId]

    public companion object {
        public fun <K, M> empty(): TreeState<K, M> = TreeState()

        internal fun <K> mergeKinds(a: Map<String, K>, b: Map<String, K>): Map<String, K> {
            if (a.isEmpty()) return b
            if (b.isEmpty()) return a
            val result = HashMap<String, K>(a.size + b.size)
            result.putAll(a)
            for ((key, valueB) in b) {
                val valueA = result[key]
                if (valueA == null) {
                    result[key] = valueB
                } else if (valueA != valueB) {
                    val cmp = valueA.toString().compareTo(valueB.toString())
                    result[key] = if (cmp > 0) {
                        valueA
                    } else if (cmp < 0) {
                        valueB
                    } else {
                        if (valueA.hashCode() >= valueB.hashCode()) valueA else valueB
                    }
                }
            }
            return result
        }
    }
}

public typealias CompositeTreeState<K, M> = TreeState<K, M>
