package io.github.ptitjes.lava.core.crdt.fugue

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

/**
 * Custom [KSerializer] for [UndoableFugue].
 */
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
 * [FugueOp.Remove] operations for uncompacted elements. Active visibility is projected in
 * [activeSequence] by filtering out elements present in [deletions].
 *
 * Insertions mint their [FugueOp.Insert] origins against [activeSequence], ensuring that typing
 * after preceding deletions always lands at the exact visible character offset.
 */
@Serializable(with = UndoableFugueSerializer::class)
public class UndoableFugue<V : Any> private constructor(
    public val baseSequence: Fugue<V>,
    public val deletions: ReversibleDeletions<FugueId>,
    public val activeSequence: Fugue<V>,
) : Quilted<UndoableFugue<V>> {

    public constructor(
        baseSequence: Fugue<V> = Fugue.empty(),
        deletions: ReversibleDeletions<FugueId> = ReversibleDeletions.empty(),
    ) : this(
        baseSequence = baseSequence,
        deletions = deletions,
        activeSequence = computeActiveSequence(baseSequence, deletions),
    )

    /** Number of visible (non-deleted) elements in the sequence. */
    public val size: Int get() = activeSequence.size

    /** Return visible items in sequence order. */
    public fun toList(): List<V> = activeSequence.toList()

    /** Check whether the sequence has no visible elements. */
    public fun isEmpty(): Boolean = activeSequence.size == 0

    /** Check whether the sequence has visible elements. */
    public fun isNotEmpty(): Boolean = activeSequence.size > 0

    /** Query whether an element ID is currently marked as deleted by any peer. */
    public fun isDeleted(id: FugueId): Boolean = deletions.isDeleted(id)

    /** Query which peers have marked an element ID as deleted. */
    public fun deletingPeers(id: FugueId): Set<ReplicaId> = deletions.deletingPeers(id)

    /** Return all element IDs currently in deleted state. */
    public fun allDeletedIds(): Set<FugueId> = deletions.allDeleted()

    public val lamport: Long get() = maxLamport()

    /**
     * Retrieve the [FugueId] of the visible element at [index].
     */
    public fun idAt(index: Int): FugueId? {
        if (index < 0 || index >= activeSequence.size) return null
        return activeSequence.removeAt(index)?.second?.id
    }

    /**
     * Return the visible index of [id], or -1 if deleted or not in sequence.
     */
    public fun indexOf(id: FugueId): Int {
        if (deletions.isDeleted(id)) return -1
        for (idx in 0 until activeSequence.size) {
            if (idAt(idx) == id) {
                return idx
            }
        }
        return -1
    }

    /**
     * Return all visible insert operations in sequence order.
     */
    public fun visibleOps(): List<FugueOp.Insert<V>> {
        val opsById = baseSequence.operations().filterIsInstance<FugueOp.Insert<V>>().associateBy { it.id }
        return (0 until activeSequence.size).mapNotNull { idx ->
            val id = idAt(idx) ?: return@mapNotNull null
            opsById[id]
        }
    }

    /**
     * Maximum Lamport clock observed across underlying sequence operations and deletion records.
     */
    public fun maxLamport(): Long {
        val seqLamport = baseSequence.operations().maxOfOrNull { it.id.lamport } ?: 0L
        return maxOf(seqLamport, deletions.maxLamport)
    }

    /**
     * Insert [value] at `baseSequence` entity position [entityIndex] (in `0..baseSequence.size`).
     *
     * Origins are resolved directly against [baseSequence].
     */
    public fun insertAtEntity(
        replicaId: ReplicaId,
        entityIndex: Int,
        value: V,
    ): Pair<UndoableFugue<V>, FugueOp.Insert<V>> {
        require(entityIndex in 0..baseSequence.size) {
            "Entity index $entityIndex out of bounds for baseSequence size ${baseSequence.size}"
        }

        val (newBase, insertOp) = baseSequence.insertAt(replicaId, entityIndex, value)
        val newActive = activeSequence.apply(insertOp)
        val newState = UndoableFugue(
            baseSequence = newBase,
            deletions = deletions,
            activeSequence = newActive,
        )
        return newState to insertOp
    }

    /**
     * Insert [value] at visible position [index].
     *
     * Origins are resolved against [activeSequence],
     * and the resulting [FugueOp.Insert] is applied to both [baseSequence] and [activeSequence].
     */
    public fun insertAt(
        replicaId: ReplicaId,
        index: Int,
        value: V,
    ): Pair<UndoableFugue<V>, FugueOp.Insert<V>> {
        require(index in 0..size) { "Index $index out of bounds for size $size" }

        val (newActive, insertOp) = activeSequence.insertAt(replicaId, index, value)
        val newBase = baseSequence.apply(insertOp)
        val newState = UndoableFugue(
            baseSequence = newBase,
            deletions = deletions,
            activeSequence = newActive,
        )
        return newState to insertOp
    }

    /**
     * Mark an element ID as deleted by [replicaId] at [lamport].
     */
    public fun delete(
        replicaId: ReplicaId,
        lamport: Long,
        id: FugueId,
    ): Pair<UndoableFugue<V>, Patch<ReversibleDeletions<FugueId>>> {
        val wasDeleted = deletions.isDeleted(id)
        val (newDeletions, patch) = deletions.delete(replicaId, lamport, id)
        val newActive = if (!wasDeleted && newDeletions.isDeleted(id)) {
            activeSequence.apply(FugueOp.Remove(id))
        } else {
            activeSequence
        }
        val newState = UndoableFugue(
            baseSequence = baseSequence,
            deletions = newDeletions,
            activeSequence = newActive,
        )
        return newState to patch
    }

    /**
     * Clear deletion intent for an element ID by [replicaId] at [lamport].
     */
    public fun undelete(
        replicaId: ReplicaId,
        lamport: Long,
        id: FugueId,
    ): Pair<UndoableFugue<V>, Patch<ReversibleDeletions<FugueId>>> {
        val wasDeleted = deletions.isDeleted(id)
        val (newDeletions, patch) = deletions.undelete(replicaId, lamport, id)
        val newActive = if (wasDeleted && !newDeletions.isDeleted(id)) {
            computeActiveSequence(baseSequence, newDeletions)
        } else {
            activeSequence
        }
        val newState = UndoableFugue(
            baseSequence = baseSequence,
            deletions = newDeletions,
            activeSequence = newActive,
        )
        return newState to patch
    }

    /**
     * Mark the visible element at [index] as deleted by [replicaId] at [lamport].
     */
    public fun removeAt(
        replicaId: ReplicaId,
        lamport: Long,
        index: Int,
    ): Pair<UndoableFugue<V>, FugueId?> {
        if (index < 0 || index >= size) return this to null
        val id = idAt(index) ?: return this to null
        val (newState, _) = delete(replicaId, lamport, id)
        return newState to id
    }

    /**
     * Apply a discrete remote [FugueOp] mutation operation.
     */
    public fun apply(op: FugueOp<V>): Pair<UndoableFugue<V>, Boolean> {
        val newBase = baseSequence.apply(op)
        if (newBase === baseSequence) return this to false
        val newActive = computeActiveSequence(newBase, deletions)
        val newState = UndoableFugue(
            baseSequence = newBase,
            deletions = deletions,
            activeSequence = newActive,
        )
        return newState to true
    }

    public fun piece(other: Fugue<V>): Pair<UndoableFugue<V>, Boolean> {
        val newBase = baseSequence.piece(other)
        if (newBase === baseSequence) return this to false
        val newActive = computeActiveSequence(newBase, deletions)
        val newState = UndoableFugue(
            baseSequence = newBase,
            deletions = deletions,
            activeSequence = newActive,
        )
        return newState to true
    }

    /**
     * Compact the underlying [Fugue] sequence when operations are causally stable.
     */
    public fun compact(
        stableCut: VersionVector,
        frontierMax: VersionVector,
        delivered: VersionVector,
    ): Pair<UndoableFugue<V>, Patch<UndoableFugue<V>>?> {
        var currentActive = activeSequence
        var currentBase = baseSequence
        var currentDeletions = deletions
        var compactedAny = false

        while (true) {
            val activeBeforeIds = currentActive.operations().filterIsInstance<FugueOp.Insert<V>>().map { it.id }.toSet()
            val result = currentActive.compact(stableCut, frontierMax, delivered)
                ?: currentBase.compact(stableCut, frontierMax, delivered)
                ?: break
            val (compactedActive, compactOp) = result
            val activeAfterIds = compactedActive.operations().filterIsInstance<FugueOp.Insert<V>>().map { it.id }.toSet()
            val compactedIds = (activeBeforeIds - activeAfterIds) + compactOp.positions.keys

            currentActive = compactedActive
            currentBase = compactedActive
            currentDeletions = currentDeletions.purge(compactedIds)
            compactedAny = true
        }

        if (!compactedAny) return this to null

        val baseIds = currentBase.operations().filterIsInstance<FugueOp.Insert<V>>().map { it.id }.toSet()
        val missingFromBase = currentDeletions.allDeleted().filter { it !in baseIds }.toSet()
        if (missingFromBase.isNotEmpty()) {
            currentDeletions = currentDeletions.purge(missingFromBase)
        }

        val newState = UndoableFugue(
            baseSequence = currentBase,
            deletions = currentDeletions,
            activeSequence = computeActiveSequence(currentBase, currentDeletions),
        )
        val delta = UndoableFugue<V>(
            baseSequence = currentBase,
            deletions = ReversibleDeletions.empty(),
        )
        return newState to Patch(delta)
    }

    /**
     * Merge another [UndoableFugue] state using join-semilattice composition.
     */
    override fun piece(other: UndoableFugue<V>): UndoableFugue<V> {
        val mergedBase = baseSequence.piece(other.baseSequence)
        val mergedDeletions = deletions.piece(other.deletions)
        val baseIds = mergedBase.operations().filterIsInstance<FugueOp.Insert<V>>().map { it.id }.toSet()
        val missingIds = mergedDeletions.allDeleted().filter { it !in baseIds }.toSet()
        val finalDeletions = if (missingIds.isNotEmpty()) {
            mergedDeletions.purge(missingIds)
        } else {
            mergedDeletions
        }
        return UndoableFugue(
            baseSequence = mergedBase,
            deletions = finalDeletions,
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
        public fun <V : Any> empty(): UndoableFugue<V> = UndoableFugue()

        private fun <V : Any> computeActiveSequence(
            base: Fugue<V>,
            deletions: ReversibleDeletions<FugueId>,
        ): Fugue<V> {
            val baseIds = base.operations().filterIsInstance<FugueOp.Insert<V>>().map { it.id }.toSet()
            val validDeleted = deletions.allDeleted().filter { it in baseIds }
            return if (validDeleted.isEmpty()) {
                base
            } else {
                validDeleted.fold(base) { f, id -> f.apply(FugueOp.Remove(id)) }
            }
        }
    }
}
