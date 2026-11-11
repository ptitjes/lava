package io.github.ptitjes.lava.core.crdt.fugue

import io.github.ptitjes.lava.core.crdt.rope.BTreeBaseTextRope
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.encoding.decodeStructure
import kotlinx.serialization.encoding.encodeStructure
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/** Custom [KSerializer] for [UndoableFugue]. */
public class UndoableFugueSerializer<V : Any>(
    valueSerializer: KSerializer<V>,
) : KSerializer<UndoableFugue<V>> {

    private val sequenceSerializer = Fugue.wireSerializer(valueSerializer)
    private val deletionsSerializer = ReversibleDeletionsSerializer(FugueId.serializer())

    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor("io.github.ptitjes.lava.core.crdt.fugue.UndoableFugue") {
            element("baseSequence", sequenceSerializer.descriptor)
            element("deletions", deletionsSerializer.descriptor, isOptional = true)
        }

    override fun serialize(encoder: Encoder, value: UndoableFugue<V>) {
        encoder.encodeStructure(descriptor) {
            encodeSerializableElement(descriptor, 0, sequenceSerializer, value.baseSequence)
            if (value.deletions.records.isNotEmpty()) {
                encodeSerializableElement(descriptor, 1, deletionsSerializer, value.deletions)
            }
        }
    }

    override fun deserialize(decoder: Decoder): UndoableFugue<V> {
        return decoder.decodeStructure(descriptor) {
            var baseSeq: Fugue<V>? = null
            var del: ReversibleDeletions<FugueId>? = null

            while (true) {
                when (val index = decodeElementIndex(descriptor)) {
                    CompositeDecoder.DECODE_DONE -> break
                    0 -> baseSeq = decodeSerializableElement(descriptor, 0, sequenceSerializer)
                    1 -> del = decodeSerializableElement(descriptor, 1, deletionsSerializer)
                    else -> error("Unexpected index: $index")
                }
            }

            val finalBase = baseSeq ?: Fugue.empty()
            val finalDel = del ?: ReversibleDeletions.empty()

            UndoableFugue(
                baseSequence = finalBase,
                deletions = finalDel,
            )
        }
    }
}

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
        var compactedAny = false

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
            val (compactedSeq, compactOp) = result
            val afterIds =
                compactedSeq
                    .operations()
                    .filterIsInstance<FugueOp.Insert<V>>()
                    .map { it.id }
                    .toSet()
            val compactedIds = (baseIdsBefore - afterIds) + compactOp.positions.keys
            if (compactedIds.isEmpty() && compactedSeq === sequenceWithTombstones) break

            currentBase = compactedSeq
            currentDeletions = currentDeletions.purge(compactedIds)
            compactedAny = true
        }

        if (!compactedAny) return this to null

        val baseIds =
            currentBase.operations().filterIsInstance<FugueOp.Insert<V>>().map { it.id }.toSet()
        val missingFromBase = currentDeletions.allDeleted().filter { it !in baseIds }.toSet()
        if (missingFromBase.isNotEmpty()) {
            currentDeletions = currentDeletions.purge(missingFromBase)
        }

        val newState =
            UndoableFugue(
                baseSequence = currentBase,
                deletions = currentDeletions,
            )
        val delta =
            UndoableFugue<V>(
                baseSequence = currentBase,
                deletions = ReversibleDeletions.empty(),
            )
        return newState to Patch(delta)
    }

    /** Merge another [UndoableFugue] state using join-semilattice composition. */
    override fun piece(other: UndoableFugue<V>): UndoableFugue<V> {
        val mergedBase = baseSequence.piece(other.baseSequence)
        val mergedDeletions = deletions.piece(other.deletions)
        val hasCompaction =
            mergedBase.size > 0 &&
                (other.baseSequence.operations().any { it is FugueOp.Compact } ||
                    (baseSequence.operations().any { it is FugueOp.Compact } &&
                        other.baseSequence.size > 0))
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

        internal fun <V : Any> computeSequenceMaxLamport(sequence: Fugue<V>): Long =
            sequence.operations().maxOfOrNull { it.id.lamport } ?: 0L
    }
}
