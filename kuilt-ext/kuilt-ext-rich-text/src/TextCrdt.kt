package us.tractat.kuilt.ext.richtext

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
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.quilter.CutFrontier

/**
 * Result of a mutating edit operation on [TextCrdt].
 *
 * Encapsulates the updated [state], a minimal delta [patch] satisfying the Kuilt
 * Delta-Mutator Law (`priorState.piece(patch.delta) == state`), and the operation [value].
 *
 * @param state the new immutable [TextCrdt] state after applying the mutation
 * @param patch the minimal delta patch to broadcast or apply to replica quilters
 * @param value operation-specific result payload (such as minted [FugueId] or list of affected IDs)
 */
public data class TextEditResult<out R>(
    public val state: TextCrdt,
    public val patch: Patch<TextCrdt>,
    public val value: R,
)

/**
 * Custom [KSerializer] for [TextCrdt].
 */
public object TextCrdtSerializer : KSerializer<TextCrdt> {
    private val sequenceSerializer: KSerializer<Fugue<Char>> = Fugue.wireSerializer(Char.serializer())
    private val deletionsSerializer: KSerializer<ReversibleDeletions<FugueId>> = ReversibleDeletionsSerializer(FugueId.serializer())

    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor("us.tractat.kuilt.ext.richtext.TextCrdt") {
            element("sequence", sequenceSerializer.descriptor)
            element("peerDeletions", deletionsSerializer.descriptor, isOptional = true)
            element("baseSequence", sequenceSerializer.descriptor, isOptional = true)
        }

    override fun serialize(encoder: Encoder, value: TextCrdt) {
        encoder.encodeStructure(descriptor) {
            encodeSerializableElement(descriptor, 0, sequenceSerializer, value.fullSequence)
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
                fullSequence = finalBase,
                deletions = finalDel,
            )
        }
    }
}

/**
 * Pure CRDT state representing a plain text document sequence combining [Fugue]
 * sequence topology and multi-peer deletion intent tracking [ReversibleDeletions] into
 * a unified join-semilattice conforming to [Quilted].
 *
 * Merging satisfies semilattice invariants:
 * - Commutativity: `a.piece(b) == b.piece(a)`
 * - Associativity: `(a.piece(b)).piece(c) == a.piece(b.piece(c))`
 * - Idempotence: `a.piece(a) == a`
 *
 * Every mutation returns a structured [TextEditResult] containing a minimal delta [Patch]
 * that satisfies the Delta-Mutator Law (`priorState.piece(result.patch.delta) == result.state`).
 */
@Serializable(with = TextCrdtSerializer::class)
public class TextCrdt private constructor(
    public val fugue: UndoableFugue<Char>,
) : Quilted<TextCrdt> {

    public constructor(
        fullSequence: Fugue<Char> = Fugue.empty(),
        deletions: ReversibleDeletions<FugueId> = ReversibleDeletions.empty(),
    ) : this(UndoableFugue(fullSequence, deletions))

    public val fullSequence: Fugue<Char> get() = fugue.baseSequence
    public val sequence: Fugue<Char> get() = fugue.activeSequence
    public val deletions: ReversibleDeletions<FugueId> get() = fugue.deletions

    /** Return visible text content as a [String]. */
    public fun text(): String = fugue.toList().joinToString("")

    /** Return number of visible characters. */
    public val length: Int get() = fugue.size

    /** Return number of visible characters. */
    public fun length(): Int = fugue.size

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

    /** Retrieve the [FugueId] of the visible character at [index]. */
    public fun idAt(index: Int): FugueId? = fugue.idAt(index)

    /** Return the visible index of character node [id], or -1 if deleted or missing. */
    public fun indexOf(id: FugueId): Int = fugue.indexOf(id)

    /** Return all visible insert operations in sequence order. */
    public fun visibleOps(): List<FugueOp.Insert<Char>> = fugue.visibleOps()

    /** Maximum Lamport clock observed across operations and deletion records. */
    public fun maxLamport(): Long = fugue.maxLamport()

    /**
     * Insert a character at the given visible [index].
     *
     * @param replicaId the local replica ID
     * @param index the visible character position to insert at (0-based, in `0..length()`)
     * @param ch the character to insert
     * @return structured [TextEditResult] with updated state, minimal delta patch, and inserted [FugueId]
     */
    public fun insertAt(replicaId: ReplicaId, index: Int, ch: Char): TextEditResult<FugueId> {
        require(index in 0..length()) { "Index $index out of bounds for length ${length()}" }
        val (newFugue, insertOp) = fugue.insertAt(replicaId, index, ch)
        val newState = TextCrdt(newFugue)
        val delta = TextCrdt(
            fullSequence = Fugue.empty<Char>().apply(insertOp),
            deletions = ReversibleDeletions.empty(),
        )
        return TextEditResult(newState, Patch(delta), insertOp.id)
    }

    /**
     * Insert a character at the given visible [index].
     */
    public fun insertChar(replicaId: ReplicaId, index: Int, ch: Char): TextEditResult<FugueId> =
        insertAt(replicaId, index, ch)

    /**
     * Insert a string of text at the given visible [index].
     *
     * @param replicaId the local replica ID
     * @param index the visible character position to insert at
     * @param text the text to insert
     * @return structured [TextEditResult] with updated state, minimal delta patch, and list of inserted [FugueId]s
     */
    public fun insertText(replicaId: ReplicaId, index: Int, text: CharSequence): TextEditResult<List<FugueId>> {
        require(index in 0..length()) { "Index $index out of bounds for length ${length()}" }
        if (text.isEmpty()) {
            return TextEditResult(this, Patch(empty()), emptyList())
        }

        var currentFugue = fugue
        val insertedIds = ArrayList<FugueId>(text.length)
        var deltaBase = Fugue.empty<Char>()

        for (i in text.indices) {
            val (nextFugue, op) = currentFugue.insertAt(replicaId, index + i, text[i])
            currentFugue = nextFugue
            insertedIds.add(op.id)
            deltaBase = deltaBase.apply(op)
        }

        val newState = TextCrdt(currentFugue)
        val delta = TextCrdt(fullSequence = deltaBase, deletions = ReversibleDeletions.empty())
        return TextEditResult(newState, Patch(delta), insertedIds)
    }

    /**
     * Mark a character node as deleted by [replicaId].
     * Automatically increments the unified Lamport clock.
     */
    public fun deleteById(replicaId: ReplicaId, id: FugueId): TextEditResult<Boolean> {
        val nextLamport = maxLamport() + 1L
        val (newFugue, delPatch) = fugue.delete(replicaId, nextLamport, id)
        val newState = TextCrdt(newFugue)
        val delta = TextCrdt(fullSequence = Fugue.empty(), deletions = delPatch.delta)
        return TextEditResult(newState, Patch(delta), true)
    }

    /**
     * Clear deletion mark for a character node by [replicaId].
     * Automatically increments the unified Lamport clock.
     */
    public fun undeleteById(replicaId: ReplicaId, id: FugueId): TextEditResult<Boolean> {
        val nextLamport = maxLamport() + 1L
        val (newFugue, delPatch) = fugue.undelete(replicaId, nextLamport, id)
        val newState = TextCrdt(newFugue)
        val delta = TextCrdt(fullSequence = Fugue.empty(), deletions = delPatch.delta)
        return TextEditResult(newState, Patch(delta), true)
    }

    /**
     * Remove the visible character at the given [index].
     *
     * @param replicaId the local replica ID
     * @param index the visible position to remove (0-based)
     * @return structured [TextEditResult] with updated state, minimal delta patch, and deleted [FugueId] (or null if out of bounds)
     */
    public fun removeAt(replicaId: ReplicaId, index: Int): TextEditResult<FugueId?> {
        if (index < 0 || index >= length()) {
            return TextEditResult(this, Patch(empty()), null)
        }
        val id = idAt(index) ?: return TextEditResult(this, Patch(empty()), null)
        val result = deleteById(replicaId, id)
        return TextEditResult(result.state, result.patch, id)
    }

    /**
     * Remove the visible character at the given [index].
     */
    public fun removeChar(replicaId: ReplicaId, index: Int): TextEditResult<FugueId?> =
        removeAt(replicaId, index)

    /**
     * Delete a contiguous range of visible characters `start until end`.
     */
    public fun deleteRange(replicaId: ReplicaId, start: Int, end: Int): TextEditResult<List<FugueId>> {
        require(start in 0..end && end <= length()) { "Invalid range $start..$end for length ${length()}" }
        if (start == end) {
            return TextEditResult(this, Patch(empty()), emptyList())
        }

        val idsToDelete = (start until end).mapNotNull { idAt(it) }
        var currentFugue = fugue
        var mergedDeletions = ReversibleDeletions.empty<FugueId>()
        var nextLamport = maxLamport()

        for (id in idsToDelete) {
            nextLamport++
            val (nextFugue, patch) = currentFugue.delete(replicaId, nextLamport, id)
            currentFugue = nextFugue
            mergedDeletions = mergedDeletions.piece(patch.delta)
        }

        val newState = TextCrdt(currentFugue)
        val delta = TextCrdt(fullSequence = Fugue.empty(), deletions = mergedDeletions)
        return TextEditResult(newState, Patch(delta), idsToDelete)
    }

    /**
     * Apply a discrete remote [FugueOp] mutation operation.
     */
    public fun apply(op: FugueOp<Char>): Pair<TextCrdt, Boolean> {
        val (newFugue, changed) = fugue.apply(op)
        if (!changed) return this to false
        return TextCrdt(newFugue) to true
    }

    /**
     * Compact the underlying [Fugue] sequence when operations are causally stable.
     */
    public fun compact(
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

    /**
     * Compact the underlying [Fugue] sequence using a [CutFrontier].
     */
    public fun compact(
        cut: CutFrontier,
        delivered: VersionVector,
    ): Pair<TextCrdt, Patch<TextCrdt>?> = compact(cut.stableCut, cut.frontierMax, delivered)

    /**
     * Merge another [TextCrdt] state using join-semilattice composition.
     */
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
