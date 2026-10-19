package io.github.ptitjes.lava.core

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.cbor.Cbor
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
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.ext.richtext.DeletionKey
import us.tractat.kuilt.ext.richtext.PeerId
import us.tractat.kuilt.quilter.CutFrontier

/**
 * Recomputes the active visible [Fugue] sequence by filtering out all operations
 * that have an active deletion record across any peer.
 */
private fun computeActiveSequence(
    fullSequence: Fugue<Char>,
    deletions: LWWMap<DeletionKey, Boolean>,
): Fugue<Char> {
    val activeDeleted = deletions.entries
        .filter { it.value }
        .map { it.key.opId }
        .toSet()
    return if (activeDeleted.isEmpty()) {
        fullSequence
    } else {
        activeDeleted.fold(fullSequence) { f, id -> f.apply(FugueOp.Remove(id)) }
    }
}

/**
 * Custom [KSerializer] for [TextCrdt].
 *
 * Deterministically encodes the underlying [Fugue] sequence topology and
 * multi-peer deletion tracking records.
 */
public object TextCrdtSerializer : KSerializer<TextCrdt> {
    private val sequenceSerializer = Fugue.wireSerializer(Char.serializer())
    private val deletionsSerializer = LWWMap.serializer(DeletionKey.serializer(), Boolean.serializer())

    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("io.github.ptitjes.lava.core.TextCrdt") {
        element("sequence", sequenceSerializer.descriptor)
        element("peerDeletions", deletionsSerializer.descriptor, isOptional = true)
        element("baseSequence", sequenceSerializer.descriptor, isOptional = true)
    }

    override fun serialize(encoder: Encoder, value: TextCrdt) {
        encoder.encodeStructure(descriptor) {
            encodeSerializableElement(descriptor, 0, sequenceSerializer, value.fullSequence)
            if (value.deletions.entries.isNotEmpty()) {
                encodeSerializableElement(descriptor, 1, deletionsSerializer, value.deletions)
            }
        }
    }

    override fun deserialize(decoder: Decoder): TextCrdt {
        return decoder.decodeStructure(descriptor) {
            var seq: Fugue<Char>? = null
            var del: LWWMap<DeletionKey, Boolean>? = null
            var baseSeq: Fugue<Char>? = null

            while (true) {
                when (val index = decodeElementIndex(descriptor)) {
                    CompositeDecoder.DECODE_DONE -> break
                    0 -> seq = decodeSerializableElement(descriptor, 0, sequenceSerializer)
                    1 -> del = decodeSerializableElement(descriptor, 1, deletionsSerializer)
                    2 -> baseSeq = decodeSerializableElement(descriptor, 2, sequenceSerializer)
                    else -> throw SerializationException("Unknown index: $index")
                }
            }

            val finalBase = baseSeq ?: seq ?: Fugue.empty()
            val finalDel = del ?: LWWMap.empty()

            TextCrdt(
                fullSequence = finalBase,
                deletions = finalDel,
            )
        }
    }
}

/**
 * Pure CRDT state representing a plain text document sequence combining [Fugue]
 * sequence topology and multi-peer deletion intent tracking [LWWMap] into a unified
 * join-semilattice conforming to [Quilted].
 *
 * Merging satisfies semilattice invariants:
 * - Commutativity: `a.piece(b) == b.piece(a)`
 * - Associativity: `(a.piece(b)).piece(c) == a.piece(b.piece(c))`
 * - Idempotence: `a.piece(a) == a`
 *
 * @param fullSequence the full underlying Fugue tree of all inserted character nodes
 * @param deletions multi-peer deletion tracking mapping node FugueId to peer deletion records
 */
@Serializable(with = TextCrdtSerializer::class)
public class TextCrdt private constructor(
    public val fullSequence: Fugue<Char>,
    public val deletions: LWWMap<DeletionKey, Boolean>,
    public val sequence: Fugue<Char>,
) : Quilted<TextCrdt> {

    public constructor(
        fullSequence: Fugue<Char> = Fugue.empty(),
        deletions: LWWMap<DeletionKey, Boolean> = LWWMap.empty(),
    ) : this(
        fullSequence = fullSequence,
        deletions = deletions,
        sequence = computeActiveSequence(fullSequence, deletions),
    )

    public fun deletingPeers(id: FugueId): Set<PeerId> =
        deletions.entries
            .filter { (key, deleted) -> deleted && key.opId == id }
            .map { (key, _) -> key.peerId }
            .toSet()

    public fun isDeleted(id: FugueId): Boolean =
        deletions.entries.any { (key, deleted) -> deleted && key.opId == id }

    public fun allDeletedIds(): Set<FugueId> =
        deletions.entries
            .filter { it.value }
            .map { it.key.opId }
            .toSet()

    private fun visibleOps(): List<FugueOp.Insert<Char>> {
        val opsById = sequence.operations().filterIsInstance<FugueOp.Insert<Char>>().associateBy { it.id }
        return (0 until sequence.size).mapNotNull { idx ->
            val id = sequence.removeAt(idx)?.second?.id ?: return@mapNotNull null
            opsById[id]
        }
    }

    /**
     * Return the visible text content.
     */
    public fun text(): String = sequence.toList().joinToString("")

    /**
     * Return the number of visible characters.
     */
    public fun length(): Int = sequence.size

    /**
     * Insert a character at the given visible [index].
     *
     * @param replicaId the local replica ID
     * @param index the visible character position to insert at (0-based, must be in `0..length()`)
     * @param ch the character to insert
     * @return a pair of updated [TextCrdt] and the [FugueId] of the inserted item
     */
    public fun insertAt(replicaId: ReplicaId, index: Int, ch: Char): Pair<TextCrdt, FugueId> {
        require(index in 0..length()) { "Index $index out of bounds for length ${length()}" }

        val (newSeq, insertOp) = sequence.insertAt(replicaId, index, ch)
        val newFull = fullSequence.apply(insertOp)
        val newState = TextCrdt(
            fullSequence = newFull,
            deletions = deletions,
            sequence = newSeq,
        )
        return newState to insertOp.id
    }

    /**
     * Insert a character at the given visible [index].
     */
    public fun insertChar(replicaId: ReplicaId, index: Int, ch: Char): Pair<TextCrdt, FugueId> =
        insertAt(replicaId, index, ch)

    /**
     * Remove (tombstone) the visible character at the given [index].
     *
     * @param replicaId the local replica ID
     * @param lamport the Lamport timestamp for the deletion record
     * @param index the visible position to remove (0-based)
     * @param peerId the peer ID recording the deletion
     * @return a pair of updated [TextCrdt] and the [FugueId] of the tombstoned element (or null if out of bounds)
     */
    public fun removeAt(
        replicaId: ReplicaId,
        lamport: Long,
        index: Int,
        peerId: PeerId = replicaId.value,
    ): Pair<TextCrdt, FugueId?> {
        if (index < 0 || index >= length()) return this to null
        val (_, removeOp) = sequence.removeAt(index) ?: return this to null
        val removeId = removeOp.id
        val (newState, _) = deleteText(replicaId, lamport, removeId, peerId)
        return newState to removeId
    }

    /**
     * Remove (tombstone) the visible character at the given [index].
     */
    public fun removeChar(
        replicaId: ReplicaId,
        lamport: Long,
        index: Int,
        peerId: PeerId = replicaId.value,
    ): Pair<TextCrdt, FugueId?> =
        removeAt(replicaId, lamport, index, peerId)

    /**
     * Mark a specific character node as deleted by [peerId].
     */
    public fun deleteText(
        replicaId: ReplicaId,
        lamport: Long,
        id: FugueId,
        peerId: PeerId = replicaId.value,
    ): Pair<TextCrdt, Boolean> {
        val patch = deletions.set(replicaId, lamport, DeletionKey(id, peerId), true)
        val newDeletions = deletions.piece(patch.delta)
        val newCached = computeActiveSequence(fullSequence, newDeletions)
        val newState = TextCrdt(
            fullSequence = fullSequence,
            deletions = newDeletions,
            sequence = newCached,
        )
        return newState to true
    }

    /**
     * Clear the deletion mark on a specific character node for [peerId].
     */
    public fun undeleteText(
        replicaId: ReplicaId,
        lamport: Long,
        id: FugueId,
        peerId: PeerId = replicaId.value,
    ): Pair<TextCrdt, Boolean> {
        val patch = deletions.set(replicaId, lamport, DeletionKey(id, peerId), false)
        val newDeletions = deletions.piece(patch.delta)
        val newCached = computeActiveSequence(fullSequence, newDeletions)
        val newState = TextCrdt(
            fullSequence = fullSequence,
            deletions = newDeletions,
            sequence = newCached,
        )
        return newState to true
    }

    /**
     * Apply a discrete remote [FugueOp] mutation operation to the underlying sequence.
     *
     * @param op the mutation operation to apply
     * @return a pair of updated [TextCrdt] and true if the state changed
     */
    internal fun apply(op: FugueOp<Char>): Pair<TextCrdt, Boolean> {
        val newFull = fullSequence.apply(op)
        if (newFull === fullSequence) return this to false
        val newCached = computeActiveSequence(newFull, deletions)
        val newState = TextCrdt(
            fullSequence = newFull,
            deletions = deletions,
            sequence = newCached,
        )
        return newState to true
    }

    /**
     * Compact the underlying [Fugue] sequence when operations are causally stable
     * across active peers.
     */
    public fun compact(
        stableCut: VersionVector,
        frontierMax: VersionVector,
        delivered: VersionVector,
    ): Pair<TextCrdt, Boolean> {
        val result = sequence.compact(stableCut, frontierMax, delivered)
            ?: fullSequence.compact(stableCut, frontierMax, delivered)
            ?: return this to false
        val (compacted, _) = result
        val newState = TextCrdt(
            fullSequence = compacted,
            deletions = deletions,
            sequence = computeActiveSequence(compacted, deletions),
        )
        return newState to true
    }

    /**
     * Compact the underlying [Fugue] sequence using a [CutFrontier].
     */
    public fun compact(cut: CutFrontier, delivered: VersionVector): Pair<TextCrdt, Boolean> =
        compact(cut.stableCut, cut.frontierMax, delivered)

    /**
     * Merges another [TextCrdt] state using join-semilattice composition.
     */
    override fun piece(other: TextCrdt): TextCrdt {
        val mergedFull = fullSequence.piece(other.fullSequence)
        val mergedDeletions = deletions.piece(other.deletions)
        return TextCrdt(
            fullSequence = mergedFull,
            deletions = mergedDeletions,
        )
    }

    override fun causalDots(): Set<Dot> = fullSequence.causalDots() + deletions.causalDots()

    override fun causalFloor(): VersionVector = fullSequence.causalFloor().ceilWith(deletions.causalFloor())

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TextCrdt) return false
        return fullSequence == other.fullSequence && deletions == other.deletions
    }

    override fun hashCode(): Int = 31 * fullSequence.hashCode() + deletions.hashCode()

    override fun toString(): String =
        "TextCrdt(text='${text()}', fullLength=${fullSequence.size}, deletionsCount=${deletions.entries.size})"

    public companion object {
        public fun empty(): TextCrdt = TextCrdt()

        public fun wireSerializer(): KSerializer<TextCrdt> = TextCrdtSerializer

        public fun opSerializer(): KSerializer<FugueOp<Char>> = Fugue.opSerializer(Char.serializer())

        @OptIn(ExperimentalSerializationApi::class)
        public fun encode(state: TextCrdt): ByteArray =
            Cbor.encodeToByteArray(TextCrdtSerializer, state)

        @OptIn(ExperimentalSerializationApi::class)
        public fun decode(bytes: ByteArray): TextCrdt {
            return try {
                Cbor.decodeFromByteArray(TextCrdtSerializer, bytes)
            } catch (_: Exception) {
                val rawFugue = Cbor.decodeFromByteArray(Fugue.wireSerializer(Char.serializer()), bytes)
                TextCrdt(fullSequence = rawFugue)
            }
        }

        @OptIn(ExperimentalSerializationApi::class)
        public fun encodeOp(op: FugueOp<Char>): ByteArray =
            Cbor.encodeToByteArray(opSerializer(), op)

        @OptIn(ExperimentalSerializationApi::class)
        public fun decodeOp(bytes: ByteArray): FugueOp<Char> =
            Cbor.decodeFromByteArray(opSerializer(), bytes)
    }
}
