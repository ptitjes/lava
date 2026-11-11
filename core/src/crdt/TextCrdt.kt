package io.github.ptitjes.lava.core.crdt

import io.github.ptitjes.lava.core.crdt.fugue.ReversibleDeletions
import io.github.ptitjes.lava.core.crdt.fugue.ReversibleDeletionsSerializer
import io.github.ptitjes.lava.core.crdt.fugue.UndoableFugue
import io.github.ptitjes.lava.core.crdt.fugue.insertCharsAt
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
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
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.quilter.CutFrontier

/** Custom [KSerializer] for [TextCrdt]. */
public object TextCrdtSerializer : KSerializer<TextCrdt> {
    private val sequenceSerializer: KSerializer<Fugue<Char>> =
        Fugue.wireSerializer(Char.serializer())
    private val deletionsSerializer: KSerializer<ReversibleDeletions<FugueId>> =
        ReversibleDeletionsSerializer(FugueId.serializer())

    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor("io.github.ptitjes.lava.core.crdt.TextCrdt") {
            element("sequence", sequenceSerializer.descriptor)
            element("peerDeletions", deletionsSerializer.descriptor, isOptional = true)
            element("baseSequence", sequenceSerializer.descriptor, isOptional = true)
        }

    override fun serialize(encoder: Encoder, value: TextCrdt) {
        encoder.encodeStructure(descriptor) {
            encodeSerializableElement(descriptor, 0, sequenceSerializer, value.baseSequence)
            if (value.deletions.records.isNotEmpty()) {
                encodeSerializableElement(descriptor, 1, deletionsSerializer, value.deletions)
            }
        }
    }

    override fun deserialize(decoder: Decoder): TextCrdt {
        return decoder.decodeStructure(descriptor) {
            var seq: Fugue<Char>? = null
            var del: ReversibleDeletions<FugueId>? = null
            var baseSeq: Fugue<Char>? = null

            while (true) {
                when (val index = decodeElementIndex(descriptor)) {
                    CompositeDecoder.DECODE_DONE -> break
                    0 -> seq = decodeSerializableElement(descriptor, 0, sequenceSerializer)
                    1 -> del = decodeSerializableElement(descriptor, 1, deletionsSerializer)
                    2 -> baseSeq = decodeSerializableElement(descriptor, 2, sequenceSerializer)
                    else -> error("Unexpected index: $index")
                }
            }

            val finalBase = baseSeq ?: seq ?: Fugue.empty()
            val finalDel = del ?: ReversibleDeletions.empty()

            TextCrdt(
                baseSequence = finalBase,
                deletions = finalDel,
            )
        }
    }
}

/**
 * Pure CRDT state representing a plain text document sequence combining [Fugue] sequence topology
 * and multi-peer deletion intent tracking [ReversibleDeletions] into a unified join-semilattice
 * conforming to [Quilted].
 *
 * Merging satisfies semilattice invariants:
 * - Commutativity: `a.piece(b) == b.piece(a)`
 * - Associativity: `(a.piece(b)).piece(c) == a.piece(b.piece(c))`
 * - Idempotence: `a.piece(a) == a`
 *
 * Every mutation returns a structured [EditResult] containing a minimal delta [Patch] that
 * satisfies the Delta-Mutator Law (`priorState.piece(result.patch.delta) == result.state`).
 */
@Serializable(with = TextCrdtSerializer::class)
public class TextCrdt
private constructor(
    public val fugue: UndoableFugue<Char>,
) : DocumentCrdt<TextCrdt> {

    public constructor(
        baseSequence: Fugue<Char> = Fugue.empty(),
        deletions: ReversibleDeletions<FugueId> = ReversibleDeletions.empty(),
    ) : this(UndoableFugue(baseSequence, deletions))

    public val baseSequence: Fugue<Char>
        get() = fugue.baseSequence

    public val deletions: ReversibleDeletions<FugueId>
        get() = fugue.deletions

    /** Return visible text content as a [String]. */
    public fun text(): String = fugue.toList().joinToString("")

    /** Return number of visible characters. */
    public val length: Int
        get() = fugue.size

    /** Return number of entities in [baseSequence] (including uncompacted tombstones). */
    public val entityCount: Int
        get() = baseSequence.size

    /** Check whether visible text is empty. */
    public fun isEmpty(): Boolean = fugue.size == 0

    /** Check whether visible text is not empty. */
    public fun isNotEmpty(): Boolean = fugue.size > 0

    /** Get visible character at 0-based [index]. */
    public fun get(index: Int): Char = fugue.toList()[index]

    /** Query whether character node [id] is marked as deleted by any peer. */
    public fun isDeleted(id: FugueId): Boolean = deletions.isDeleted(id)

    /** Query set of peers who have marked character node [id] as deleted. */
    public fun deletingPeers(id: FugueId): Set<ReplicaId> = deletions.deletingPeers(id)

    /** Return all character node IDs currently marked as deleted. */
    public fun allDeletedIds(): Set<FugueId> = deletions.allDeleted()

    /** Maximum Lamport clock observed across operations and deletion records. */
    override fun maxLamport(): Long = fugue.maxLamport()

    /**
     * Insert a character at the given `baseSequence` [entityIndex].
     *
     * @param replicaId the local replica ID
     * @param entityIndex the `baseSequence` entity position to insert at (0-based, in
     *   `0..baseSequence.size`)
     * @param char the character to insert
     * @return structured [EditResult] with updated state, minimal delta patch, and inserted
     *   [FugueId]
     */
    public fun insertChar(
        replicaId: ReplicaId,
        entityIndex: Int,
        char: Char,
    ): EditResult<TextCrdt, FugueId> {
        require(entityIndex in 0..baseSequence.size) {
            "Entity index $entityIndex out of bounds for baseSequence size ${baseSequence.size}"
        }
        val (newFugue, insertOp) = fugue.insertAt(replicaId, entityIndex, char)
        val newState = TextCrdt(newFugue)
        val delta =
            TextCrdt(
                baseSequence = Fugue.empty<Char>().apply(insertOp),
                deletions = ReversibleDeletions.empty(),
            )
        return EditResult(newState, Patch(delta), insertOp.id)
    }

    /**
     * Insert a string of text starting at the given `baseSequence` [entityIndex].
     *
     * @param replicaId the local replica ID
     * @param entityIndex the `baseSequence` entity position to insert at (0-based, in
     *   `0..baseSequence.size`)
     * @param text the text to insert
     * @return structured [EditResult] with updated state, minimal delta patch, and list of inserted
     *   [FugueId]s
     */
    public fun insertText(
        replicaId: ReplicaId,
        entityIndex: Int,
        text: CharSequence,
    ): EditResult<TextCrdt, List<FugueId>> {
        require(entityIndex in 0..baseSequence.size) {
            "Entity index $entityIndex out of bounds for baseSequence size ${baseSequence.size}"
        }
        if (text.isEmpty()) {
            return EditResult(this, Patch(empty()), emptyList())
        }

        val result = baseSequence.insertCharsAt(replicaId, entityIndex, text)
        val batchMaxLamport = result.ops.lastOrNull()?.id?.lamport ?: 0L
        val newFugue =
            UndoableFugue(
                baseSequence = result.state,
                deletions = deletions,
                seqMaxLamport = maxOf(fugue.maxLamport(), batchMaxLamport),
            )
        val newState = TextCrdt(newFugue)
        val delta =
            TextCrdt(
                baseSequence = result.delta,
                deletions = ReversibleDeletions.empty(),
            )
        return EditResult(newState, Patch(delta), result.ops.map { it.id })
    }

    /**
     * Mark a character node as deleted by [replicaId]. Automatically increments the unified Lamport
     * clock.
     */
    public fun deleteById(replicaId: ReplicaId, id: FugueId): EditResult<TextCrdt, Boolean> {
        val nextLamport = maxLamport() + 1L
        val (newFugue, delPatch) = fugue.delete(replicaId, nextLamport, id)
        val newState = TextCrdt(newFugue)
        val delta = TextCrdt(baseSequence = Fugue.empty(), deletions = delPatch.delta)
        return EditResult(newState, Patch(delta), true)
    }

    /**
     * Mark multiple character nodes as deleted by [replicaId]. Automatically increments the unified
     * Lamport clock.
     */
    public fun deleteByIds(
        replicaId: ReplicaId,
        ids: Collection<FugueId>,
    ): EditResult<TextCrdt, Boolean> {
        if (ids.isEmpty()) return EditResult(this, Patch(empty()), false)
        val nextLamport = maxLamport() + 1L
        val (newFugue, delPatch) = fugue.deleteAll(replicaId, nextLamport, ids)
        val newState = TextCrdt(newFugue)
        val delta = TextCrdt(baseSequence = Fugue.empty(), deletions = delPatch.delta)
        return EditResult(newState, Patch(delta), true)
    }

    /**
     * Clear deletion mark for a character node by [replicaId]. Automatically increments the unified
     * Lamport clock.
     */
    public fun undeleteById(replicaId: ReplicaId, id: FugueId): EditResult<TextCrdt, Boolean> {
        val nextLamport = maxLamport() + 1L
        val (newFugue, delPatch) = fugue.undelete(replicaId, nextLamport, id)
        val newState = TextCrdt(newFugue)
        val delta = TextCrdt(baseSequence = Fugue.empty(), deletions = delPatch.delta)
        return EditResult(newState, Patch(delta), true)
    }

    /**
     * Clear deletion mark for multiple character nodes by [replicaId]. Automatically increments the
     * unified Lamport clock.
     */
    public fun undeleteByIds(
        replicaId: ReplicaId,
        ids: Collection<FugueId>,
    ): EditResult<TextCrdt, Boolean> {
        if (ids.isEmpty()) return EditResult(this, Patch(empty()), false)
        val nextLamport = maxLamport() + 1L
        val (newFugue, delPatch) = fugue.undeleteAll(replicaId, nextLamport, ids)
        val newState = TextCrdt(newFugue)
        val delta = TextCrdt(baseSequence = Fugue.empty(), deletions = delPatch.delta)
        return EditResult(newState, Patch(delta), true)
    }

    /** Apply a discrete remote [FugueOp] mutation operation. */
    public fun apply(op: FugueOp<Char>): Pair<TextCrdt, Boolean> {
        val (newFugue, changed) = fugue.apply(op)
        if (!changed) return this to false
        return TextCrdt(newFugue) to true
    }

    /** Compact the underlying [Fugue] sequence when operations are causally stable. */
    override fun compact(
        stableCut: VersionVector,
        frontierMax: VersionVector,
        delivered: VersionVector,
    ): Pair<TextCrdt, Patch<TextCrdt>?> {
        val (newFugue, patch) = fugue.compact(stableCut, frontierMax, delivered)
        if (patch == null) return this to null
        val newState = TextCrdt(newFugue)
        val textPatch = Patch(TextCrdt(patch.delta))
        return newState to textPatch
    }

    /** Compact the underlying [Fugue] sequence using a [CutFrontier]. */
    public fun compact(
        cut: CutFrontier,
        delivered: VersionVector,
    ): Pair<TextCrdt, Patch<TextCrdt>?> = compact(cut.stableCut, cut.frontierMax, delivered)

    /** Merge another [TextCrdt] state using join-semilattice composition. */
    override fun piece(other: TextCrdt): TextCrdt = TextCrdt(fugue.piece(other.fugue))

    override fun causalDots(): Set<Dot> = fugue.causalDots()

    override fun causalFloor(): VersionVector = fugue.causalFloor()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TextCrdt) return false
        return fugue == other.fugue
    }

    override fun hashCode(): Int = fugue.hashCode()

    override fun toString(): String = "TextCrdt(text=\"${text()}\")"

    public companion object {
        public fun empty(): TextCrdt = TextCrdt()

        public fun wireSerializer(): KSerializer<TextCrdt> = TextCrdtSerializer

        public fun opSerializer(): KSerializer<FugueOp<Char>> =
            Fugue.opSerializer(Char.serializer())

        @OptIn(ExperimentalSerializationApi::class)
        public fun encode(state: TextCrdt): ByteArray =
            Cbor.encodeToByteArray(TextCrdtSerializer, state)

        @OptIn(ExperimentalSerializationApi::class)
        public fun decode(bytes: ByteArray): TextCrdt {
            return try {
                Cbor.decodeFromByteArray(TextCrdtSerializer, bytes)
            } catch (_: Exception) {
                val rawFugue =
                    Cbor.decodeFromByteArray(Fugue.wireSerializer(Char.serializer()), bytes)
                TextCrdt(baseSequence = rawFugue)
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
