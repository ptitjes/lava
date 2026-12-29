package io.github.ptitjes.lava.core.text.crdt

import io.github.ptitjes.lava.core.foundation.sync.CausalWatermark
import io.github.ptitjes.lava.core.foundation.util.deterministicHash64
import io.github.ptitjes.lava.core.foundation.util.splitMix64
import io.github.ptitjes.lava.core.text.internals.BTreeBaseTextRope
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/**
 * A composite sequence CRDT uniting [Fugue] topology and multi-peer [ReversibleDeletions].
 *
 * Implements Kuilt's native [Quilted] semilattice interface.
 *
 * Invariant: [baseSequence] contains only insertions and causal compactions, never permanent
 * [FugueOp.Remove] operations for uncompacted elements. Active visibility is determined by
 * filtering out elements marked deleted in [deletions].
 *
 * Local insertions take an `entityIndex: Int` in `0..baseSequence.size` (resolved in $O(\log N)$ by
 * the Rope), and deletions/undeletions operate strictly by [FugueId].
 */
@Serializable(with = UndoableFugueSerializer::class)
public class UndoableFugue<V : Any>
internal constructor(
    public val baseSequence: Fugue<V>,
    public val deletions: ReversibleDeletions<FugueId>,
    private val seqMaxLamport: Long,
) : Quilted<UndoableFugue<V>> {

    public constructor(
        baseSequence: Fugue<V> = Fugue.empty(),
        deletions: ReversibleDeletions<FugueId> = ReversibleDeletions.empty(),
    ) : this(
        baseSequence = baseSequence,
        deletions = deletions,
        seqMaxLamport = computeSequenceMaxLamport(baseSequence),
    )

    /** Total number of entities in [baseSequence] (including uncompacted tombstones). */
    public val entityCount: Int
        get() = baseSequence.size

    /** Number of visible (non-deleted) elements in the sequence. */
    public val size: Int
        get() {
            if (baseSequence.size == 0) return 0
            if (deletions.records.isEmpty()) return baseSequence.size
            var count = 0
            for (op in baseSequence.operations()) {
                if (op is FugueOp.Insert<V> && !deletions.isDeleted(op.id)) {
                    count++
                }
            }
            return count
        }

    /** Return visible items in sequence order. */
    public fun toList(): List<V> {
        if (baseSequence.size == 0) return emptyList()
        if (deletions.records.isEmpty()) return baseSequence.toList()
        return visibleOps().map { it.value }
    }

    /** Check whether the sequence has no visible elements. */
    public fun isEmpty(): Boolean = size == 0

    /** Check whether the sequence has visible elements. */
    public fun isNotEmpty(): Boolean = size > 0

    /** Query whether an element ID is currently marked as deleted by any peer. */
    public fun isDeleted(id: FugueId): Boolean = deletions.isDeleted(id)

    /** Query which peers have marked an element ID as deleted. */
    public fun deletingPeers(id: FugueId): Set<ReplicaId> = deletions.deletingPeers(id)

    /** Return all element IDs currently in deleted state. */
    public fun allDeletedIds(): Set<FugueId> = deletions.allDeleted()

    /** Return all `baseSequence` insert operations in canonical Fugue sequence order. */
    public fun orderedBaseOps(): List<FugueOp.Insert<V>> {
        if (baseSequence.size == 0) return emptyList()
        val orderedIds = BTreeBaseTextRope.extractOrderedBaseIds(baseSequence)
        val opsById = HashMap<FugueId, FugueOp.Insert<V>>(baseSequence.size)
        for (op in baseSequence.operations()) {
            if (op is FugueOp.Insert<V>) {
                opsById[op.id] = op
            }
        }
        return orderedIds.mapNotNull { opsById[it] }
    }

    /** Return all visible (non-deleted) insert operations in sequence order. */
    public fun visibleOps(): List<FugueOp.Insert<V>> {
        if (baseSequence.size == 0) return emptyList()
        return orderedBaseOps().filter { !deletions.isDeleted(it.id) }
    }

    /** Retrieve the [FugueId] of the entity at `baseSequence` [entityIndex]. */
    public fun entityIdAt(entityIndex: Int): FugueId? {
        if (entityIndex < 0 || entityIndex >= baseSequence.size) return null
        return baseSequence.removeAt(entityIndex)?.second?.id
    }

    /**
     * Maximum Lamport clock observed across underlying sequence operations and deletion records.
     */
    public fun maxLamport(): Long = maxOf(seqMaxLamport, deletions.maxLamport)

    /**
     * Insert [value] at `baseSequence` entity position [entityIndex] (in `0..baseSequence.size`).
     *
     * Origins are resolved directly against [baseSequence].
     */
    public fun insertAt(
        replicaId: ReplicaId,
        entityIndex: Int,
        value: V,
    ): Pair<UndoableFugue<V>, FugueOp.Insert<V>> {
        require(entityIndex in 0..baseSequence.size) {
            "Entity index $entityIndex out of bounds for baseSequence size ${baseSequence.size}"
        }

        val (newBase, insertOp) = baseSequence.insertAt(replicaId, entityIndex, value)
        val newState =
            UndoableFugue(
                baseSequence = newBase,
                deletions = deletions,
                seqMaxLamport = maxOf(seqMaxLamport, insertOp.id.lamport),
            )
        return newState to insertOp
    }

    /**
     * Insert a contiguous list of [values] at `baseSequence` entity position [entityIndex] (in
     * `0..baseSequence.size`).
     */
    public fun insertAllAt(
        replicaId: ReplicaId,
        entityIndex: Int,
        values: List<V>,
    ): Pair<UndoableFugue<V>, List<FugueOp.Insert<V>>> {
        require(entityIndex in 0..baseSequence.size) {
            "Entity index $entityIndex out of bounds for baseSequence size ${baseSequence.size}"
        }

        val result = baseSequence.insertAllAt(replicaId, entityIndex, values)
        val batchMaxLamport = result.ops.lastOrNull()?.id?.lamport ?: 0L
        val newState =
            UndoableFugue(
                baseSequence = result.state,
                deletions = deletions,
                seqMaxLamport = maxOf(seqMaxLamport, batchMaxLamport),
            )
        return newState to result.ops
    }

    /** Mark an element ID as deleted by [replicaId] at [lamport]. */
    public fun delete(
        replicaId: ReplicaId,
        lamport: Long,
        id: FugueId,
    ): Pair<UndoableFugue<V>, Patch<ReversibleDeletions<FugueId>>> {
        val (newDeletions, patch) = deletions.delete(replicaId, lamport, id)
        val newState =
            UndoableFugue(
                baseSequence = baseSequence,
                deletions = newDeletions,
                seqMaxLamport = seqMaxLamport,
            )
        return newState to patch
    }

    /** Mark multiple element IDs as deleted by [replicaId] at [lamport]. */
    public fun deleteAll(
        replicaId: ReplicaId,
        lamport: Long,
        ids: Collection<FugueId>,
    ): Pair<UndoableFugue<V>, Patch<ReversibleDeletions<FugueId>>> {
        val (newDeletions, patch) = deletions.deleteAll(replicaId, lamport, ids)
        val newState =
            UndoableFugue(
                baseSequence = baseSequence,
                deletions = newDeletions,
                seqMaxLamport = seqMaxLamport,
            )
        return newState to patch
    }

    /** Clear deletion intent for an element ID by [replicaId] at [lamport]. */
    public fun undelete(
        replicaId: ReplicaId,
        lamport: Long,
        id: FugueId,
    ): Pair<UndoableFugue<V>, Patch<ReversibleDeletions<FugueId>>> {
        val (newDeletions, patch) = deletions.undelete(replicaId, lamport, id)
        val newState =
            UndoableFugue(
                baseSequence = baseSequence,
                deletions = newDeletions,
                seqMaxLamport = seqMaxLamport,
            )
        return newState to patch
    }

    /** Clear deletion intent for multiple element IDs by [replicaId] at [lamport]. */
    public fun undeleteAll(
        replicaId: ReplicaId,
        lamport: Long,
        ids: Collection<FugueId>,
    ): Pair<UndoableFugue<V>, Patch<ReversibleDeletions<FugueId>>> {
        val (newDeletions, patch) = deletions.undeleteAll(replicaId, lamport, ids)
        val newState =
            UndoableFugue(
                baseSequence = baseSequence,
                deletions = newDeletions,
                seqMaxLamport = seqMaxLamport,
            )
        return newState to patch
    }

    /** Apply a discrete remote [FugueOp] mutation operation. */
    public fun apply(op: FugueOp<V>): Pair<UndoableFugue<V>, Boolean> {
        val newBase = baseSequence.apply(op)
        if (newBase === baseSequence) return this to false
        val newState =
            UndoableFugue(
                baseSequence = newBase,
                deletions = deletions,
                seqMaxLamport = maxOf(seqMaxLamport, op.id.lamport),
            )
        return newState to true
    }

    public fun piece(other: Fugue<V>): Pair<UndoableFugue<V>, Boolean> {
        val newBase = baseSequence.piece(other)
        if (newBase === baseSequence) return this to false
        val newState =
            UndoableFugue(
                baseSequence = newBase,
                deletions = deletions,
                seqMaxLamport = maxOf(seqMaxLamport, computeSequenceMaxLamport(other)),
            )
        return newState to true
    }

    /** Compact the underlying [Fugue] sequence when operations are causally stable. */
    public fun compact(
        stableCut: VersionVector,
        frontierMax: VersionVector,
        delivered: VersionVector,
    ): Pair<UndoableFugue<V>, Patch<UndoableFugue<V>>?> {
        var currentBase = baseSequence
        var currentDeletions = deletions
        val newCompactOps = mutableListOf<FugueOp.Compact>()

        while (true) {
            val baseIdsBefore =
                currentBase.operations().filterIsInstance<FugueOp.Insert<V>>().map { it.id }.toSet()
            val validDeleted = currentDeletions.allDeleted().filter { it in baseIdsBefore }
            val sequenceWithTombstones =
                if (validDeleted.isEmpty()) {
                    currentBase
                } else {
                    validDeleted.fold(currentBase) { f, id -> f.apply(FugueOp.Remove(id)) }
                }

            val result =
                sequenceWithTombstones.compact(stableCut, frontierMax, delivered)
                    ?: currentBase.compact(stableCut, frontierMax, delivered)
                    ?: break
            val (_, compactOp) = result
            val compactedIds = compactOp.positions.keys
            if (compactedIds.isEmpty()) break

            val nextBase = currentBase.apply(compactOp)
            if (nextBase == currentBase) break

            currentBase = nextBase
            currentDeletions = currentDeletions.purge(compactedIds)
            newCompactOps.add(compactOp)
        }

        if (newCompactOps.isEmpty()) return this to null

        val mergedCompactOp =
            if (newCompactOps.size == 1) {
                newCompactOps[0]
            } else {
                val mergedPositions = LinkedHashMap<FugueId, FugueId>()
                for (op in newCompactOps) {
                    mergedPositions.putAll(op.positions)
                }
                FugueOp.Compact(mergedPositions)
            }
        val finalBase = baseSequence.apply(mergedCompactOp)

        val baseIds =
            finalBase.operations().filterIsInstance<FugueOp.Insert<V>>().map { it.id }.toSet()
        val missingFromBase = currentDeletions.allDeleted().filter { it !in baseIds }.toSet()
        if (missingFromBase.isNotEmpty()) {
            currentDeletions = currentDeletions.purge(missingFromBase)
        }

        val newState =
            UndoableFugue(
                baseSequence = finalBase,
                deletions = currentDeletions,
            )
        val delta =
            UndoableFugue<V>(
                baseSequence = Fugue.empty<V>().apply(mergedCompactOp),
                deletions = ReversibleDeletions.empty(),
            )
        return newState to Patch(delta)
    }

    /** Merge another [UndoableFugue] state using join-semilattice composition. */
    override fun piece(other: UndoableFugue<V>): UndoableFugue<V> {
        val mergedBase = baseSequence.piece(other.baseSequence)
        val mergedDeletions = deletions.piece(other.deletions)
        val hasCompaction =
            other.baseSequence.operations().any { it is FugueOp.Compact } ||
                (baseSequence.operations().any { it is FugueOp.Compact } &&
                    (other.baseSequence.size > 0 || other.deletions.isNotEmpty()))
        val finalDeletions =
            if (hasCompaction && mergedDeletions.isNotEmpty()) {
                val baseIds =
                    mergedBase
                        .operations()
                        .filterIsInstance<FugueOp.Insert<V>>()
                        .map { it.id }
                        .toSet()
                val missingIds = mergedDeletions.allDeleted().filter { it !in baseIds }.toSet()
                if (missingIds.isNotEmpty()) {
                    mergedDeletions.purge(missingIds)
                } else {
                    mergedDeletions
                }
            } else {
                mergedDeletions
            }
        val mergedMaxLamport =
            if (hasCompaction) {
                computeSequenceMaxLamport(mergedBase)
            } else {
                maxOf(seqMaxLamport, other.seqMaxLamport)
            }
        return UndoableFugue(
            baseSequence = mergedBase,
            deletions = finalDeletions,
            seqMaxLamport = mergedMaxLamport,
        )
    }

    override fun causalDots(): Set<Dot> = baseSequence.causalDots()

    override fun causalFloor(): VersionVector = baseSequence.causalFloor()

    /**
     * Order-independent deterministic 64-bit digest of all [FugueOp.Compact] operations in
     * [baseSequence].
     */
    public fun compactDigest(): Long {
        var acc = 0L
        for (op in baseSequence.operations()) {
            if (op is FugueOp.Compact) {
                var posAcc = 0L
                for ((k, v) in op.positions) {
                    val kh = splitMix64(deterministicHash64(k))
                    val vh = splitMix64(deterministicHash64(v))
                    posAcc += splitMix64(kh xor (vh * 0x9E3779B97F4A7C15UL.toLong()))
                }
                acc += deterministicHash64 {
                    updateFugueId(op.id)
                    updateInt(op.positions.size)
                    updateLong(posAcc)
                }
            }
        }
        return acc
    }

    /**
     * Produce a minimal [UndoableFugue] slice containing only operations and deletion records not
     * yet delivered according to [watermark], or `null` if [watermark] is behind a compaction
     * boundary.
     */
    public fun sliceSince(watermark: CausalWatermark): UndoableFugue<V>? {
        if (!watermark.delivered.dominates(causalFloor())) return null

        val localCompactDigest = compactDigest()
        val includeCompact = watermark.compactDigest != localCompactDigest
        var sliceBase = Fugue.empty<V>()

        for (op in baseSequence.operations()) {
            when (op) {
                is FugueOp.Compact -> {
                    for (compactedId in op.positions.keys) {
                        if (!watermark.delivered.contains(compactedId.dot)) return null
                    }
                    if (includeCompact) {
                        sliceBase = sliceBase.apply(op)
                    }
                }
                else -> {
                    if (!watermark.delivered.contains(op.id.dot)) {
                        sliceBase = sliceBase.apply(op)
                    }
                }
            }
        }

        val slicedDeletions =
            deletions.sliceSince(watermark.deletionLamports, watermark.deletionsDigest)

        return UndoableFugue(
            baseSequence = sliceBase,
            deletions = slicedDeletions,
        )
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is UndoableFugue<*>) return false
        return baseSequence == other.baseSequence && deletions == other.deletions
    }

    override fun hashCode(): Int = 31 * baseSequence.hashCode() + deletions.hashCode()

    override fun toString(): String = "UndoableFugue(size=$size, active=${toList()})"

    public companion object {
        private val EMPTY: UndoableFugue<Any> =
            UndoableFugue(
                baseSequence = Fugue.empty(),
                deletions = ReversibleDeletions.empty(),
                seqMaxLamport = 0L,
            )

        @Suppress("UNCHECKED_CAST")
        public fun <V : Any> empty(): UndoableFugue<V> = EMPTY as UndoableFugue<V>

        private fun <V : Any> computeSequenceMaxLamport(sequence: Fugue<V>): Long =
            sequence.operations().maxOfOrNull { it.id.lamport } ?: 0L
    }
}
