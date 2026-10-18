package us.tractat.kuilt.ext.richtext

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.cbor.Cbor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.descriptors.element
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

public typealias PeerId = String

/**
 * Record of a peer's deletion state for a specific CRDT node.
 *
 * @param deleted whether the node is marked as deleted by the peer
 * @param lamport Lamport timestamp for LWW resolution of deletion/undeletion toggles
 */
@Serializable
public data class DeletionRecord(
    val deleted: Boolean,
    val lamport: Long = 0L,
)

/**
 * Composite key identifying a specific peer's deletion state for a given CRDT operation.
 *
 * @param opId the identifier of the mutated node/operation in the sequence
 * @param peerId the identifier of the peer whose deletion state is tracked
 */
@Serializable
public data class DeletionKey(
    val opId: FugueId,
    val peerId: PeerId,
)

/**
 * A logical span of rich-text attributes bounded by paired start and end anchors.
 *
 * Implements Kuilt's native [Quilted] semilattice interface, enabling deterministic
 * composition across concurrent updates.
 *
 * @param spanId unique identifier for this span
 * @param payload domain payload (e.g., formatting styles or semantic graph annotations)
 * @param expand how characters typed at boundary are absorbed
 * @param lamport Lamport timestamp for causal ordering and LWW tie-breaking
 * @param peerId identifier of the authoring peer
 */
@Serializable
public data class RichTextSpan<T>(
    val spanId: String,
    val payload: T,
    val expand: ExpandBehavior = ExpandBehavior.Both,
    val lamport: Long = 0L,
    val peerId: String = "",
) : Quilted<RichTextSpan<T>> {

    override fun piece(other: RichTextSpan<T>): RichTextSpan<T> {
        require(spanId == other.spanId) { "Cannot piece spans with different spanId: $spanId != ${other.spanId}" }
        val mergedPayload = mergeAnchorPayload(payload, other.payload, lamport, other.lamport, peerId, other.peerId)
        val maxLamport = maxOf(lamport, other.lamport)
        val winnerPeer = if (lamport > other.lamport) {
            peerId
        } else if (lamport < other.lamport) {
            other.peerId
        } else {
            maxOf(peerId, other.peerId)
        }
        val winnerExpand = if (lamport > other.lamport) {
            expand
        } else if (lamport < other.lamport) {
            other.expand
        } else {
            if (peerId >= other.peerId) expand else other.expand
        }
        return RichTextSpan(
            spanId = spanId,
            payload = mergedPayload,
            expand = winnerExpand,
            lamport = maxLamport,
            peerId = winnerPeer,
        )
    }

    override fun causalDots(): Set<Dot> = (payload as? Quilted<*>)?.causalDots() ?: emptySet()
    override fun causalFloor(): VersionVector = (payload as? Quilted<*>)?.causalFloor() ?: VersionVector()
}

@Suppress("UNCHECKED_CAST")
private fun <S : Quilted<S>> callPiece(a: Any, b: Any): Any {
    val qa = a as S
    return qa.piece(b as S)
}

/**
 * Merges two anchor payloads deterministically.
 * If both payloads conform to [Quilted], they are merged using [Quilted.piece].
 * Otherwise, conflicts resolve deterministically via Lamport timestamps and peer IDs.
 */
@Suppress("UNCHECKED_CAST")
internal fun <T> mergeAnchorPayload(
    a: T,
    b: T,
    lamportA: Long = 0L,
    lamportB: Long = 0L,
    peerA: String = "",
    peerB: String = "",
): T {
    if (a == b) return a
    if (a is Quilted<*> && b is Quilted<*>) {
        return callPiece(a, b) as T
    }
    // LWW tie-break preserving commutativity, associativity, and idempotence
    return if (lamportA > lamportB) {
        a
    } else if (lamportA < lamportB) {
        b
    } else if (peerA > peerB) {
        a
    } else if (peerA < peerB) {
        b
    } else {
        if (a.toString() >= b.toString()) a else b
    }
}

/**
 * Type of anchor within a paired span.
 *
 * Anchors always appear in matching [Start]/[End] pairs sharing the same
 * [RichTextItem.Anchor.spanId]. The [Start] anchor marks the left boundary
 * of a formatting style or entity annotation, and the [End] anchor marks the
 * right boundary.
 */
@Serializable
public enum class AnchorType {
    /** Left boundary of a span — inserted before the first enclosed character. */
    Start,
    /** Right boundary of a span — inserted after the last enclosed character. */
    End,
}

/**
 * Controls how characters typed at an anchor boundary are absorbed into the span.
 *
 * This is the core mechanism for Peritext intent preservation: formatting styles
 * expand naturally to new typing, while entity annotations maintain strict
 * non-expanding boundaries to protect semantic graph assertions.
 */
@Serializable
public enum class ExpandBehavior {
    /** Expand only when typing immediately before the anchor (left side). */
    Before,
    /** Expand only when typing immediately after the anchor (right side). */
    After,
    /** Expand on both sides — formatting styles typically use this. */
    Both,
    /** Never expand — entity annotations use this to prevent adjacent prose
     * from being swallowed into links or semantic tags. */
    None,
}

/**
 * A single element in a [RichText] sequence.
 *
 * The sequence is governed by a [Fugue] CRDT tree that orders character tokens
 * and zero-length control anchors within a single immutable structural topology.
 *
 * - [Text] carries a single visible character (Unicode length 1, entity length 1).
 * - [Anchor] is an immutable zero-length structural anchor (Unicode length 0, entity length 1)
 *   that marks the boundary of a formatting style or entity annotation without embedded mutable style payloads.
 */
@Serializable
public sealed interface RichTextItem {

    /**
     * A single visible character in the rich-text sequence.
     */
    @Serializable
    public data class Text(val char: Char) : RichTextItem

    /**
     * A zero-length structural control anchor marking a span boundary.
     *
     * Anchors represent immutable structural positions in the [Fugue] sequence
     * without embedded mutable style payloads. Style formatting payloads and
     * Linked Data annotations are maintained in a companion [LWWMap].
     *
     * Anchors are paired: a [AnchorType.Start] and [AnchorType.End] share
     * the same [spanId] to identify the span boundary they mark.
     *
     * @param spanId unique identifier for the span this anchor belongs to
     * @param type whether this is the left (Start) or right (End) boundary
     * @param expand how characters typed at this anchor's boundary are absorbed
     */
    @Serializable
    public data class Anchor(
        val spanId: String,
        val type: AnchorType,
        val expand: ExpandBehavior = ExpandBehavior.Both,
    ) : RichTextItem
}

/**
 * Custom [KSerializer] for [RichTextState]<[T]>.
 *
 * Deterministically encodes both the underlying [Fugue] sequence topology and
 * companion [LWWMap] span attributes.
 */
public class RichTextStateSerializer<T : Any>(
    private val payloadSerializer: KSerializer<T>,
) : KSerializer<RichTextState<T>> {

    private val sequenceSerializer = Fugue.wireSerializer(RichTextItem.serializer())
    private val attributesSerializer = LWWMap.serializer(String.serializer(), payloadSerializer)
    private val deletionsSerializer = LWWMap.serializer(DeletionKey.serializer(), Boolean.serializer())

    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("us.tractat.kuilt.ext.richtext.RichTextState") {
        element("sequence", sequenceSerializer.descriptor)
        element("attributes", attributesSerializer.descriptor)
        element("peerDeletions", deletionsSerializer.descriptor, isOptional = true)
        element("baseSequence", sequenceSerializer.descriptor, isOptional = true)
    }

    override fun serialize(encoder: Encoder, value: RichTextState<T>) {
        encoder.encodeStructure(descriptor) {
            encodeSerializableElement(descriptor, 0, sequenceSerializer, value.baseSequence)
            encodeSerializableElement(descriptor, 1, attributesSerializer, value.attributes)
            if (value.peerDeletions.entries.isNotEmpty()) {
                encodeSerializableElement(descriptor, 2, deletionsSerializer, value.peerDeletions)
            }
        }
    }

    override fun deserialize(decoder: Decoder): RichTextState<T> {
        return decoder.decodeStructure(descriptor) {
            var seq: Fugue<RichTextItem>? = null
            var attr: LWWMap<String, T>? = null
            var del: LWWMap<DeletionKey, Boolean>? = null
            var baseSeq: Fugue<RichTextItem>? = null

            while (true) {
                when (val index = decodeElementIndex(descriptor)) {
                    CompositeDecoder.DECODE_DONE -> break
                    0 -> seq = decodeSerializableElement(descriptor, 0, sequenceSerializer)
                    1 -> attr = decodeSerializableElement(descriptor, 1, attributesSerializer)
                    2 -> del = decodeSerializableElement(descriptor, 2, deletionsSerializer)
                    3 -> baseSeq = decodeSerializableElement(descriptor, 3, sequenceSerializer)
                    else -> throw SerializationException("Unknown index: $index")
                }
            }

            val finalBase = baseSeq ?: seq ?: Fugue.empty()
            val finalDel = del ?: LWWMap.empty()
            val finalAttr = attr ?: LWWMap.empty()

            RichTextState(
                baseSequence = finalBase,
                attributes = finalAttr,
                peerDeletions = finalDel,
            )
        }
    }
}

/**
 * Composite CRDT state combining [Fugue] sequence topology and companion [LWWMap]
 * span formatting attributes into a single unified join-semilattice conforming to [Quilted].
 *
 * Merging satisfies semilattice invariants:
 * - Commutativity: `a.piece(b) == b.piece(a)`
 * - Associativity: `(a.piece(b)).piece(c) == a.piece(b.piece(c))`
 * - Idempotence: `a.piece(a) == a`
 *
 * @param baseSequence the full underlying Fugue tree of all inserted nodes
 * @param attributes the companion [LWWMap] governing span formatting payloads and semantic annotations
 * @param peerDeletions multi-peer deletion tracking mapping node FugueId to peer deletion records
 */
@Serializable(with = RichTextStateSerializer::class)
public class RichTextState<T : Any> private constructor(
    public val baseSequence: Fugue<RichTextItem>,
    public val attributes: LWWMap<String, T>,
    public val peerDeletions: LWWMap<DeletionKey, Boolean>,
    private val cachedSequence: Fugue<RichTextItem>,
) : Quilted<RichTextState<T>> {

    public val sequence: Fugue<RichTextItem> get() = cachedSequence

    public constructor(
        baseSequence: Fugue<RichTextItem> = Fugue.empty(),
        attributes: LWWMap<String, T> = LWWMap.empty(),
        peerDeletions: LWWMap<DeletionKey, Boolean> = LWWMap.empty(),
    ) : this(
        baseSequence = baseSequence,
        attributes = attributes,
        peerDeletions = peerDeletions,
        cachedSequence = computeActiveSequence(baseSequence, peerDeletions),
    )

    public fun deletingPeers(id: FugueId): Set<PeerId> =
        peerDeletions.entries
            .filter { (key, deleted) -> deleted && key.opId == id }
            .map { (key, _) -> key.peerId }
            .toSet()

    public fun isDeleted(id: FugueId): Boolean =
        peerDeletions.entries.any { (key, deleted) -> deleted && key.opId == id }

    public fun allDeletedIds(): Set<FugueId> =
        peerDeletions.entries
            .filter { it.value }
            .map { it.key.opId }
            .toSet()

    public fun visibleOps(): List<FugueOp.Insert<RichTextItem>> {
        val allOps = sequence.operations().filterIsInstance<FugueOp.Insert<RichTextItem>>().toList()
        return allOps.filter { !isDeleted(it.id) }
    }

    /**
     * Return the visible text content, excluding zero-length anchors.
     */
    public fun text(): String = allItems().filterIsInstance<RichTextItem.Text>().map { it.char }.joinToString("")

    /**
     * Return the Unicode length — the number of visible characters.
     * Anchors contribute 0 to this count.
     */
    public fun unicodeLength(): Int = allItems().count { it is RichTextItem.Text }

    /**
     * Return the entity length — the total number of all items including anchors.
     * This corresponds to the [Fugue] sequence size.
     */
    public fun entityLength(): Int = allItems().size

    /**
     * Return all items in sequence order.
     */
    public fun allItems(): List<RichTextItem> = sequence.toList()

    /**
     * Return only visible (non-tombstoned) items in sequence order.
     */
    public fun visibleItems(): List<RichTextItem> = sequence.toList()

    /**
     * Convert a Unicode index (visible character offset) to an entity index
     * (position in the [Fugue] sequence including anchors).
     *
     * @param unicodeIndex the visible character position (0-based)
     * @return the corresponding entity index, or -1 if out of bounds
     */
    public fun unicodeToEntityIndex(unicodeIndex: Int): Int {
        if (unicodeIndex < 0 || unicodeIndex > unicodeLength()) return -1
        if (unicodeIndex == 0) return 0

        var charCount = 0
        for ((i, item) in allItems().withIndex()) {
            if (item is RichTextItem.Text) {
                charCount++
                if (charCount == unicodeIndex) {
                    return i + 1
                }
            }
        }
        return allItems().size
    }

    /**
     * Convert an entity index (position in the [Fugue] sequence) to a Unicode index
     * (visible character offset).
     *
     * @param entityIndex the position in the Fugue sequence (0-based)
     * @return the corresponding Unicode index, or -1 if out of bounds
     */
    public fun entityToUnicodeIndex(entityIndex: Int): Int {
        if (entityIndex < 0 || entityIndex > entityLength()) return -1
        var charCount = 0
        for (i in 0 until entityIndex) {
            if (allItems().getOrNull(i) is RichTextItem.Text) {
                charCount++
            }
        }
        return charCount
    }

    /**
     * Insert a character at the given Unicode [index].
     *
     * @param replicaId the local replica ID
     * @param index the visible Unicode position to insert at (0-based, must be in `0..unicodeLength()`)
     * @param ch the character to insert
     * @return a pair of updated [RichTextState] and the [FugueId] of the inserted item
     */
    public fun insertChar(replicaId: ReplicaId, index: Int, ch: Char): Pair<RichTextState<T>, FugueId> {
        require(index in 0..unicodeLength()) { "Index $index out of bounds for unicode length ${unicodeLength()}" }

        var entityIdx = unicodeToEntityIndex(index)

        // Apply boundary expansion: skip past EndAnchors with ExpandBehavior.None
        val items = allItems()
        while (entityIdx < items.size) {
            val item = items[entityIdx]
            if (item is RichTextItem.Anchor && item.type == AnchorType.End && item.expand == ExpandBehavior.None) {
                entityIdx++
            } else {
                break
            }
        }

        val (newBase, insertOp) = baseSequence.insertAt(replicaId, entityIdx, RichTextItem.Text(ch))
        val newCached = computeActiveSequence(newBase, peerDeletions)
        val newState = RichTextState(
            baseSequence = newBase,
            attributes = attributes,
            peerDeletions = peerDeletions,
            cachedSequence = newCached,
        )
        return newState to insertOp.id
    }

    /**
     * Remove (tombstone) the visible character at the given Unicode [index].
     *
     * @param replicaId the local replica ID
     * @param lamport the Lamport timestamp for the deletion record
     * @param index the visible position to remove (0-based)
     * @param peerId the peer ID recording the deletion
     * @return a pair of updated [RichTextState] and the [FugueId] of the tombstoned element (or null if out of bounds)
     */
    public fun removeChar(
        replicaId: ReplicaId,
        lamport: Long,
        index: Int,
        peerId: PeerId = replicaId.value,
    ): Pair<RichTextState<T>, FugueId?> {
        if (index < 0 || index >= unicodeLength()) return this to null
        val textOps = sequence.operations().filterIsInstance<FugueOp.Insert<RichTextItem>>()
            .filter { !isDeleted(it.id) && it.value is RichTextItem.Text }
            .toList()
        val targetOp = textOps.getOrNull(index) ?: return this to null
        val removeId = targetOp.id
        val (newState, _) = deleteText(replicaId, lamport, removeId, peerId)
        return newState to removeId
    }

    public fun deleteText(
        replicaId: ReplicaId,
        lamport: Long,
        id: FugueId,
        peerId: PeerId = replicaId.value,
    ): Pair<RichTextState<T>, Boolean> {
        val patch = peerDeletions.set(replicaId, lamport, DeletionKey(id, peerId), true)
        val newDeletions = peerDeletions.piece(patch.delta)
        val newCached = computeActiveSequence(baseSequence, newDeletions)
        val newState = RichTextState(
            baseSequence = baseSequence,
            attributes = attributes,
            peerDeletions = newDeletions,
            cachedSequence = newCached,
        )
        return newState to true
    }

    public fun undeleteText(
        replicaId: ReplicaId,
        lamport: Long,
        id: FugueId,
        peerId: PeerId = replicaId.value,
    ): Pair<RichTextState<T>, Boolean> {
        val patch = peerDeletions.set(replicaId, lamport, DeletionKey(id, peerId), false)
        val newDeletions = peerDeletions.piece(patch.delta)
        val newCached = computeActiveSequence(baseSequence, newDeletions)
        val newState = RichTextState(
            baseSequence = baseSequence,
            attributes = attributes,
            peerDeletions = newDeletions,
            cachedSequence = newCached,
        )
        return newState to true
    }

    public fun insertAnchorPair(
        replicaId: ReplicaId,
        lamport: Long,
        spanId: String,
        startUnicode: Int,
        endUnicode: Int,
        payload: T,
        expand: ExpandBehavior = ExpandBehavior.Both,
    ): Pair<RichTextState<T>, Pair<FugueId, FugueId>> {
        require(startUnicode <= endUnicode) { "Start $startUnicode must not exceed end $endUnicode" }
        require(startUnicode in 0..unicodeLength()) { "Start $startUnicode out of bounds" }
        require(endUnicode in 0..unicodeLength()) { "End $endUnicode out of bounds" }

        val startEntityIdx = unicodeToEntityIndex(startUnicode)
        val endEntityIdx = unicodeToEntityIndex(endUnicode)

        val endAnchor = RichTextItem.Anchor(
            spanId = spanId,
            type = AnchorType.End,
            expand = expand,
        )
        val (baseAfterEnd, endOp) = baseSequence.insertAt(replicaId, endEntityIdx, endAnchor)

        val startAnchor = RichTextItem.Anchor(
            spanId = spanId,
            type = AnchorType.Start,
            expand = expand,
        )
        val (baseAfterStart, startOp) = baseAfterEnd.insertAt(replicaId, startEntityIdx, startAnchor)

        val patch = attributes.set(replicaId, lamport, spanId, payload)
        val newAttributes = attributes.piece(patch.delta)
        val newCached = computeActiveSequence(baseAfterStart, peerDeletions)

        val newState = RichTextState(
            baseSequence = baseAfterStart,
            attributes = newAttributes,
            peerDeletions = peerDeletions,
            cachedSequence = newCached,
        )
        return newState to (startOp.id to endOp.id)
    }

    public fun deleteAnchorPair(
        replicaId: ReplicaId,
        lamport: Long,
        spanId: String,
        peerId: PeerId = replicaId.value,
    ): Pair<RichTextState<T>, Boolean> {
        val items = baseSequence.operations().filterIsInstance<FugueOp.Insert<RichTextItem>>().toList()
        val anchors = items.filter { it.value is RichTextItem.Anchor && (it.value as RichTextItem.Anchor).spanId == spanId }
        if (anchors.isEmpty() && attributes.get(spanId) == null) return this to false

        var updatedDeletions = peerDeletions
        for (anchor in anchors) {
            val patch = updatedDeletions.set(replicaId, lamport, DeletionKey(anchor.id, peerId), true)
            updatedDeletions = updatedDeletions.piece(patch.delta)
        }
        val patch = attributes.remove(replicaId, lamport, spanId)
        val newAttributes = attributes.piece(patch.delta)
        val newCached = computeActiveSequence(baseSequence, updatedDeletions)

        val newState = RichTextState(
            baseSequence = baseSequence,
            attributes = newAttributes,
            peerDeletions = updatedDeletions,
            cachedSequence = newCached,
        )
        return newState to true
    }

    public fun reviveAnchorPair(
        replicaId: ReplicaId,
        lamport: Long,
        spanId: String,
        payload: T? = null,
        peerId: PeerId = replicaId.value,
    ): Pair<RichTextState<T>, Boolean> {
        val items = baseSequence.operations().filterIsInstance<FugueOp.Insert<RichTextItem>>().toList()
        val anchors = items.filter { it.value is RichTextItem.Anchor && (it.value as RichTextItem.Anchor).spanId == spanId }
        if (anchors.isEmpty() && payload == null) return this to false

        var updatedDeletions = peerDeletions
        for (anchor in anchors) {
            val patch = updatedDeletions.set(replicaId, lamport, DeletionKey(anchor.id, peerId), false)
            updatedDeletions = updatedDeletions.piece(patch.delta)
        }
        var newAttributes = attributes
        val targetPayload = payload ?: attributes.get(spanId)
        if (targetPayload != null) {
            val patch = attributes.set(replicaId, lamport, spanId, targetPayload)
            newAttributes = attributes.piece(patch.delta)
        }
        val newCached = computeActiveSequence(baseSequence, updatedDeletions)

        val newState = RichTextState(
            baseSequence = baseSequence,
            attributes = newAttributes,
            peerDeletions = updatedDeletions,
            cachedSequence = newCached,
        )
        return newState to true
    }

    public fun removeAnchorPair(
        replicaId: ReplicaId,
        lamport: Long,
        spanId: String,
        peerId: PeerId = replicaId.value,
    ): Pair<RichTextState<T>, Boolean> =
        deleteAnchorPair(replicaId, lamport, spanId, peerId)

    public fun updateAnchorPayload(
        replicaId: ReplicaId,
        lamport: Long,
        spanId: String,
        newPayload: T,
    ): Pair<RichTextState<T>, Boolean> {
        val spanExists = attributes.get(spanId) != null ||
            allItems().any { it is RichTextItem.Anchor && it.spanId == spanId }
        if (!spanExists) return this to false

        val currentPayload = attributes.get(spanId)
        val payloadToSet = if (currentPayload != null) {
            mergeAnchorPayload(
                a = newPayload,
                b = currentPayload,
                lamportA = lamport,
                lamportB = lamport - 1,
                peerA = replicaId.value,
                peerB = replicaId.value,
            )
        } else {
            newPayload
        }

        val patch = attributes.set(replicaId, lamport, spanId, payloadToSet)
        val newAttributes = attributes.piece(patch.delta)
        val newState = RichTextState(
            baseSequence = baseSequence,
            attributes = newAttributes,
            peerDeletions = peerDeletions,
            cachedSequence = cachedSequence,
        )
        return newState to true
    }

    public fun apply(op: FugueOp<RichTextItem>): Pair<RichTextState<T>, Boolean> {
        val newBase = baseSequence.apply(op)
        if (newBase === baseSequence) return this to false
        val newCached = computeActiveSequence(newBase, peerDeletions)
        val newState = RichTextState(
            baseSequence = newBase,
            attributes = attributes,
            peerDeletions = peerDeletions,
            cachedSequence = newCached,
        )
        return newState to true
    }

    public fun piece(other: Fugue<RichTextItem>): Pair<RichTextState<T>, Boolean> {
        val mergedBase = baseSequence.piece(other)
        if (mergedBase === baseSequence) return this to false
        val mergedCached = computeActiveSequence(mergedBase, peerDeletions)
        val newState = RichTextState(
            baseSequence = mergedBase,
            attributes = attributes,
            peerDeletions = peerDeletions,
            cachedSequence = mergedCached,
        )
        return newState to true
    }

    override fun piece(other: RichTextState<T>): RichTextState<T> {
        val mergedBase = baseSequence.piece(other.baseSequence)
        val mergedAttributes = attributes.piece(other.attributes)
        val mergedDeletions = peerDeletions.piece(other.peerDeletions)
        val mergedCached = computeActiveSequence(mergedBase, mergedDeletions)
        return RichTextState(
            baseSequence = mergedBase,
            attributes = mergedAttributes,
            peerDeletions = mergedDeletions,
            cachedSequence = mergedCached,
        )
    }

    override fun causalDots(): Set<Dot> =
        baseSequence.causalDots() + attributes.causalDots() + peerDeletions.causalDots()

    override fun causalFloor(): VersionVector =
        baseSequence.causalFloor()
            .ceilWith(attributes.causalFloor())
            .ceilWith(peerDeletions.causalFloor())

    public fun getSpans(lamport: Long = 0L, peerId: PeerId = ""): List<RichTextSpan<T>> {
        val items = allItems()
        val startAnchors = items.filterIsInstance<RichTextItem.Anchor>().filter { it.type == AnchorType.Start }
        return startAnchors.mapNotNull { anchor ->
            val payload = attributes.get(anchor.spanId) ?: return@mapNotNull null
            RichTextSpan(
                spanId = anchor.spanId,
                payload = payload,
                expand = anchor.expand,
                lamport = lamport,
                peerId = peerId,
            )
        }
    }

    public fun getPayload(spanId: String): T? = attributes.get(spanId)

    public fun getSpan(spanId: String, lamport: Long = 0L, peerId: PeerId = ""): RichTextSpan<T>? {
        val anchor = allItems().filterIsInstance<RichTextItem.Anchor>().firstOrNull { it.spanId == spanId && it.type == AnchorType.Start }
        val payload = attributes.get(spanId) ?: return null
        return RichTextSpan(
            spanId = spanId,
            payload = payload,
            expand = anchor?.expand ?: ExpandBehavior.Both,
            lamport = lamport,
            peerId = peerId,
        )
    }

    public fun spansAt(index: Int): List<RichTextItem.Anchor> {
        if (index < 0 || index >= unicodeLength()) return emptyList()

        val items = allItems()
        val openSpans = mutableMapOf<String, RichTextItem.Anchor>()
        var charCount = 0
        for (item in items) {
            when (item) {
                is RichTextItem.Text -> {
                    if (charCount == index) {
                        return openSpans.values.toList()
                    }
                    charCount++
                }
                is RichTextItem.Anchor -> {
                    when (item.type) {
                        AnchorType.Start -> openSpans[item.spanId] = item
                        AnchorType.End -> openSpans.remove(item.spanId)
                    }
                }
            }
        }
        return emptyList()
    }

    public fun richSpansAt(index: Int, lamport: Long = 0L, peerId: PeerId = ""): List<RichTextSpan<T>> {
        return spansAt(index).mapNotNull { anchor ->
            val payload = attributes.get(anchor.spanId) ?: return@mapNotNull null
            RichTextSpan(
                spanId = anchor.spanId,
                payload = payload,
                expand = anchor.expand,
                lamport = lamport,
                peerId = peerId,
            )
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RichTextState<*>) return false
        return baseSequence == other.baseSequence &&
            attributes == other.attributes &&
            peerDeletions == other.peerDeletions
    }

    override fun hashCode(): Int {
        var result = baseSequence.hashCode()
        result = 31 * result + attributes.hashCode()
        result = 31 * result + peerDeletions.hashCode()
        return result
    }

    override fun toString(): String =
        "RichTextState(text='${text()}', spans=${getSpans().size}, deleted=${allDeletedIds().size})"

    public companion object {
        public fun <T : Any> empty(): RichTextState<T> = RichTextState()

        internal fun computeActiveSequence(
            base: Fugue<RichTextItem>,
            deletions: LWWMap<DeletionKey, Boolean>,
        ): Fugue<RichTextItem> {
            val activeDeleted = deletions.entries
                .filter { it.value }
                .map { it.key.opId }
                .toSet()
            return if (activeDeleted.isEmpty()) {
                base
            } else {
                activeDeleted.fold(base) { f, id -> f.apply(FugueOp.Remove(id)) }
            }
        }
    }
}

public typealias CompositeRichTextState<T> = RichTextState<T>

public enum class RichTextEditType {
    INSERT_TEXT,
    DELETE_TEXT,
    FORMAT_SPAN,
    UNFORMAT_SPAN,
}

public data class RichTextUndoEntry<T>(
    public val editType: RichTextEditType,
    public val fugueId: FugueId,
    public val char: Char? = null,
    public val index: Int = 0,
    public val timestamp: Long = 0L,
    public val spanId: String? = null,
    public val startAnchorId: FugueId? = null,
    public val endAnchorId: FugueId? = null,
    public val payload: T? = null,
    public val expand: ExpandBehavior? = null,
)

public data class RichTextUndoGroup<T>(
    public val entries: List<RichTextUndoEntry<T>>,
) {
    public val editType: RichTextEditType = entries.first().editType
    public val timestamp: Long = entries.last().timestamp
}

public class RichText<T : Any>(
    public val replicaId: String,
    initialState: RichTextState<T> = RichTextState.empty(),
    initialLamportClock: Long = 0L,
) {
    public constructor(
        replicaId: String,
        initialFugue: Fugue<RichTextItem>,
        initialAttributes: LWWMap<String, T> = LWWMap.empty(),
        initialLamportClock: Long = 0L,
    ) : this(
        replicaId = replicaId,
        initialState = RichTextState(initialFugue, initialAttributes),
        initialLamportClock = initialLamportClock,
    )

    public var state: RichTextState<T> = initialState
        private set

    public val sequence: Fugue<RichTextItem> get() = state.sequence
    public val fugue: Fugue<RichTextItem> get() = state.sequence
    public val attributes: LWWMap<String, T> get() = state.attributes

    public var lamportClock: Long = initialLamportClock
        private set

    private val kuiltReplicaId: ReplicaId = ReplicaId(replicaId)

    private val undoStack: MutableList<RichTextUndoGroup<T>> = mutableListOf()
    private val redoStack: MutableList<RichTextUndoGroup<T>> = mutableListOf()
    private var activeGroup: MutableList<RichTextUndoEntry<T>> = mutableListOf()

    public fun undoStackDepth(): Int = undoStack.size + if (activeGroup.isNotEmpty()) 1 else 0
    public fun redoStackDepth(): Int = redoStack.size
    public fun canUndo(): Boolean = undoStack.isNotEmpty() || activeGroup.isNotEmpty()
    public fun canRedo(): Boolean = redoStack.isNotEmpty()

    public fun flushActiveGroup() {
        if (activeGroup.isNotEmpty()) {
            pushUndoGroup(RichTextUndoGroup(activeGroup.toList()))
            activeGroup.clear()
        }
    }

    private fun pushUndoGroup(group: RichTextUndoGroup<T>) {
        undoStack.add(group)
        while (undoStack.size > 200) {
            undoStack.removeAt(0)
        }
    }

    private fun recordEdit(entry: RichTextUndoEntry<T>) {
        redoStack.clear()
        val isFormatting = entry.editType == RichTextEditType.FORMAT_SPAN || entry.editType == RichTextEditType.UNFORMAT_SPAN
        if (isFormatting) {
            if (activeGroup.isNotEmpty()) {
                pushUndoGroup(RichTextUndoGroup(activeGroup.toList()))
                activeGroup.clear()
            }
            pushUndoGroup(RichTextUndoGroup(listOf(entry)))
            return
        }

        val shouldCoalesce = activeGroup.isNotEmpty() &&
            activeGroup.last().editType == entry.editType &&
            (entry.timestamp - activeGroup.last().timestamp) <= 750L &&
            (entry.index == activeGroup.last().index || entry.index == activeGroup.last().index + 1)

        if (shouldCoalesce) {
            activeGroup.add(entry)
        } else {
            if (activeGroup.isNotEmpty()) {
                pushUndoGroup(RichTextUndoGroup(activeGroup.toList()))
            }
            activeGroup = mutableListOf(entry)
        }
    }

    private fun nowMs(): Long = 0L

    public fun deletingPeers(id: FugueId): Set<PeerId> = state.deletingPeers(id)
    public fun isDeleted(id: FugueId): Boolean = state.isDeleted(id)

    public fun visibleOps(): List<FugueOp.Insert<RichTextItem>> = state.visibleOps()

    /**
     * Return the visible text content, excluding zero-length anchors.
     */
    public fun text(): String = state.text()

    /**
     * Return the Unicode length — the number of visible characters.
     * Anchors contribute 0 to this count.
     */
    public fun unicodeLength(): Int = state.unicodeLength()

    /**
     * Return the entity length — the total number of all items including anchors.
     * This corresponds to the [Fugue] sequence size.
     */
    public fun entityLength(): Int = state.entityLength()

    /**
     * Return all items in sequence order.
     */
    public fun allItems(): List<RichTextItem> = state.allItems()

    /**
     * Return only visible (non-tombstoned) items in sequence order.
     */
    public fun visibleItems(): List<RichTextItem> = state.visibleItems()

    /**
     * Convert a Unicode index (visible character offset) to an entity index
     * (position in the [Fugue] sequence including anchors).
     *
     * @param unicodeIndex the visible character position (0-based)
     * @return the corresponding entity index, or -1 if out of bounds
     */
    public fun unicodeToEntityIndex(unicodeIndex: Int): Int = state.unicodeToEntityIndex(unicodeIndex)

    /**
     * Convert an entity index (position in the [Fugue] sequence) to a Unicode index
     * (visible character offset).
     *
     * @param entityIndex the position in the Fugue sequence (0-based)
     * @return the corresponding Unicode index, or -1 if out of bounds
     */
    public fun entityToUnicodeIndex(entityIndex: Int): Int = state.entityToUnicodeIndex(entityIndex)

    /**
     * Insert a character at the given Unicode [index].
     *
     * The character is inserted into the [Fugue] sequence at the correct
     * entity position. Boundary expansion rules are applied: if the insertion
     * point is adjacent to an anchor with [ExpandBehavior.None], the character
     * is placed outside the span to protect entity boundaries.
     *
     * @param index the visible Unicode position to insert at (0-based, must be in `0..unicodeLength()`)
     * @param ch the character to insert
     * @return the [FugueId] of the newly inserted element
     * @throws IllegalArgumentException if [index] is out of bounds
     */
    public fun insertChar(index: Int, ch: Char): FugueId {
        val (newState, opId) = state.insertChar(kuiltReplicaId, index, ch)
        state = newState

        recordEdit(
            RichTextUndoEntry(
                editType = RichTextEditType.INSERT_TEXT,
                fugueId = opId,
                char = ch,
                index = index,
                timestamp = nowMs(),
            )
        )

        return opId
    }

    /**
     * Remove (tombstone) the visible character at the given Unicode [index].
     *
     * @param index the visible position to remove (0-based)
     * @return the [FugueId] of the tombstoned element, or null if [index] is out of bounds
     */
    public fun removeChar(index: Int): FugueId? {
        val char = (allItems().getOrNull(index) as? RichTextItem.Text)?.char
        lamportClock++
        val (newState, removeId) = state.removeChar(kuiltReplicaId, lamportClock, index, replicaId)
        if (removeId == null) return null
        state = newState

        if (char != null) {
            recordEdit(
                RichTextUndoEntry(
                    editType = RichTextEditType.DELETE_TEXT,
                    fugueId = removeId,
                    char = char,
                    index = index,
                    timestamp = nowMs(),
                )
            )
        }
        return removeId
    }

    /**
     * Insert a paired anchor span around the text range [startUnicode] (inclusive)
     * to [endUnicode] (exclusive).
     *
     * This inserts structural [RichTextItem.Anchor.Start] and [RichTextItem.Anchor.End]
     * markers in the [Fugue] sequence and stores the payload in the companion [LWWMap].
     *
     * @param spanId unique identifier for this span
     * @param startUnicode the inclusive Unicode index of the span start
     * @param endUnicode the exclusive Unicode index of the span end
     * @param payload the anchor payload
     * @param expand boundary expansion behavior
     * @return the [FugueId] of the start anchor and end anchor
     */
    public fun insertAnchorPair(
        spanId: String,
        startUnicode: Int,
        endUnicode: Int,
        payload: T,
        expand: ExpandBehavior = ExpandBehavior.Both,
    ): Pair<FugueId, FugueId> {
        lamportClock++
        val (newState, pair) = state.insertAnchorPair(
            replicaId = kuiltReplicaId,
            lamport = lamportClock,
            spanId = spanId,
            startUnicode = startUnicode,
            endUnicode = endUnicode,
            payload = payload,
            expand = expand,
        )
        state = newState

        recordEdit(
            RichTextUndoEntry(
                editType = RichTextEditType.FORMAT_SPAN,
                fugueId = pair.first,
                spanId = spanId,
                startAnchorId = pair.first,
                endAnchorId = pair.second,
                payload = payload,
                expand = expand,
                timestamp = nowMs(),
            )
        )

        return pair
    }

    /**
     * Tombstone both anchors of a span identified by [spanId] and remove its attributes.
     *
     * @param spanId the span identifier to remove
     * @return true if both anchors were found and tombstoned
     */
    public fun removeAnchorPair(spanId: String): Boolean {
        val items = allItems()
        val anchors = items.filterIsInstance<RichTextItem.Anchor>().filter { it.spanId == spanId }
        val existingPayload = state.attributes.get(spanId)
        if (anchors.isEmpty() && existingPayload == null) return false

        val startAnchor = anchors.firstOrNull { it.type == AnchorType.Start }
        val endAnchor = anchors.firstOrNull { it.type == AnchorType.End }
        val expand = startAnchor?.expand ?: ExpandBehavior.Both

        val startId = state.baseSequence.operations().filterIsInstance<FugueOp.Insert<RichTextItem>>()
            .firstOrNull { it.value is RichTextItem.Anchor && (it.value as RichTextItem.Anchor).spanId == spanId && (it.value as RichTextItem.Anchor).type == AnchorType.Start }?.id
        val endId = state.baseSequence.operations().filterIsInstance<FugueOp.Insert<RichTextItem>>()
            .firstOrNull { it.value is RichTextItem.Anchor && (it.value as RichTextItem.Anchor).spanId == spanId && (it.value as RichTextItem.Anchor).type == AnchorType.End }?.id

        deleteAnchorPair(spanId, replicaId)

        recordEdit(
            RichTextUndoEntry(
                editType = RichTextEditType.UNFORMAT_SPAN,
                fugueId = startId ?: FugueId.HEAD,
                spanId = spanId,
                startAnchorId = startId,
                endAnchorId = endId,
                payload = existingPayload,
                expand = expand,
                timestamp = nowMs(),
            )
        )
        return true
    }

    public fun deleteText(id: FugueId, peerId: PeerId = replicaId): Boolean {
        lamportClock++
        val (newState, result) = state.deleteText(ReplicaId(peerId), lamportClock, id, peerId)
        state = newState
        return result
    }

    public fun undeleteText(id: FugueId, peerId: PeerId = replicaId): Boolean {
        lamportClock++
        val (newState, result) = state.undeleteText(ReplicaId(peerId), lamportClock, id, peerId)
        state = newState
        return result
    }

    public fun deleteAnchorPair(spanId: String, peerId: PeerId = replicaId): Boolean {
        lamportClock++
        val (newState, result) = state.deleteAnchorPair(kuiltReplicaId, lamportClock, spanId, peerId)
        state = newState
        return result
    }

    public fun reviveAnchorPair(spanId: String, payload: T? = null, peerId: PeerId = replicaId): Boolean {
        lamportClock++
        val (newState, result) = state.reviveAnchorPair(kuiltReplicaId, lamportClock, spanId, payload, peerId)
        state = newState
        return result
    }

    public fun undo(): Boolean {
        flushActiveGroup()
        if (undoStack.isEmpty()) return false
        val group = undoStack.removeAt(undoStack.size - 1)
        redoStack.add(group)
        for (entry in group.entries.asReversed()) {
            when (entry.editType) {
                RichTextEditType.INSERT_TEXT -> deleteText(entry.fugueId, replicaId)
                RichTextEditType.DELETE_TEXT -> undeleteText(entry.fugueId, replicaId)
                RichTextEditType.FORMAT_SPAN -> deleteAnchorPair(entry.spanId ?: "", replicaId)
                RichTextEditType.UNFORMAT_SPAN -> reviveAnchorPair(entry.spanId ?: "", entry.payload, replicaId)
            }
        }
        return true
    }

    public fun redo(): Boolean {
        if (redoStack.isEmpty()) return false
        val group = redoStack.removeAt(redoStack.size - 1)
        undoStack.add(group)
        for (entry in group.entries) {
            when (entry.editType) {
                RichTextEditType.INSERT_TEXT -> undeleteText(entry.fugueId, replicaId)
                RichTextEditType.DELETE_TEXT -> deleteText(entry.fugueId, replicaId)
                RichTextEditType.FORMAT_SPAN -> reviveAnchorPair(entry.spanId ?: "", entry.payload, replicaId)
                RichTextEditType.UNFORMAT_SPAN -> deleteAnchorPair(entry.spanId ?: "", replicaId)
            }
        }
        return true
    }

    /**
     * Update the formatting payload or semantic attributes of an existing span identified by [spanId].
     *
     * This updates the companion [LWWMap] without tombstoning, deleting, or re-inserting anchors
     * in the [Fugue] sequence.
     *
     * If the payload conforms to [Quilted], the new payload is merged with the existing
     * one via semilattice composition ([Quilted.piece]). Otherwise, deterministic
     * tie-breaking is applied according to LWW rules.
     *
     * @param spanId the span identifier to update
     * @param newPayload the new payload to merge or set
     * @return true if the span was found and updated
     */
    public fun updateAnchorPayload(spanId: String, newPayload: T): Boolean {
        lamportClock++
        val (newState, result) = state.updateAnchorPayload(kuiltReplicaId, lamportClock, spanId, newPayload)
        state = newState
        return result
    }

    /**
     * Merge the remote peer's composite [RichTextState] into this instance using semilattice composition.
     *
     * @param other the remote composite state
     * @return true if any changes were applied
     */
    public fun piece(other: RichTextState<T>): Boolean {
        val merged = state.piece(other)
        val changed = merged != state
        state = merged
        return changed
    }

    /**
     * Merge the remote peer's [RichText] state into this instance using semilattice composition.
     *
     * @param other the remote peer's RichText state
     * @return true if any changes were applied
     */
    public fun piece(other: RichText<T>): Boolean {
        val changed = piece(other.state)
        lamportClock = maxOf(lamportClock, other.lamportClock)
        return changed
    }

    /**
     * Merge the remote peer's [Fugue] sequence into this instance.
     *
     * @param other the remote peer's Fugue sequence
     * @return true if any changes were applied
     */
    public fun piece(other: Fugue<RichTextItem>): Boolean {
        val (newState, changed) = state.piece(other)
        state = newState
        return changed
    }

    @Deprecated("Use piece(other) instead", ReplaceWith("piece(remoteFugue)"))
    public fun merge(remoteFugue: Fugue<RichTextItem>): Boolean {
        return piece(remoteFugue)
    }

    /**
     * Return all logical spans present in the rich text sequence.
     */
    public fun getSpans(): List<RichTextSpan<T>> = state.getSpans(lamportClock, replicaId)

    /**
     * Query the payload for a given span identifier.
     */
    public fun getPayload(spanId: String): T? = state.getPayload(spanId)

    /**
     * Return the span with the given [spanId], or null if not found.
     */
    public fun getSpan(spanId: String): RichTextSpan<T>? = state.getSpan(spanId, lamportClock, replicaId)

    /**
     * Return the active start anchors covering the character at the given Unicode [index].
     *
     * @param index the Unicode index of the character
     * @return list of start anchors that form active spans covering this position
     */
    public fun spansAt(index: Int): List<RichTextItem.Anchor> = state.spansAt(index)

    /**
     * Return active [RichTextSpan] instances covering the character at the given Unicode [index].
     */
    public fun richSpansAt(index: Int): List<RichTextSpan<T>> = state.richSpansAt(index, lamportClock, replicaId)

    /**
     * Apply a discrete remote [FugueOp] mutation operation to this rich-text sequence.
     *
     * @param op the mutation operation to apply
     * @return true if the sequence state changed
     */
    public fun apply(op: FugueOp<RichTextItem>): Boolean {
        val (newState, changed) = state.apply(op)
        state = newState
        return changed
    }

    /**
     * Encode this rich-text state to deterministic binary CBOR bytes.
     *
     * @param payloadSerializer the serializer for the anchor payload type [T]
     * @return binary CBOR representation of the full composite state
     */
    public fun encode(payloadSerializer: KSerializer<T>): ByteArray =
        encode(state, payloadSerializer)

    public companion object {
        /**
         * Returns a first-class [KSerializer] for [RichTextState]`<T>`.
         */
        public fun <T : Any> wireSerializer(payloadSerializer: KSerializer<T>): KSerializer<RichTextState<T>> =
            RichTextStateSerializer(payloadSerializer)

        /**
         * Returns a first-class [KSerializer] for [FugueOp]`<RichTextItem>` using
         * Kuilt's [Fugue.opSerializer].
         */
        public fun opSerializer(): KSerializer<FugueOp<RichTextItem>> =
            Fugue.opSerializer(RichTextItem.serializer())

        @Deprecated("Use opSerializer() without arguments instead", ReplaceWith("opSerializer()"))
        public fun <T : Any> opSerializer(payloadSerializer: KSerializer<T>): KSerializer<FugueOp<RichTextItem>> =
            opSerializer()

        /**
         * Encode a complete [RichTextState]`<T>` to deterministic binary CBOR bytes.
         */
        @OptIn(ExperimentalSerializationApi::class)
        public fun <T : Any> encode(state: RichTextState<T>, payloadSerializer: KSerializer<T>): ByteArray =
            Cbor.encodeToByteArray(wireSerializer(payloadSerializer), state)

        /**
         * Encode a complete [Fugue]`<RichTextItem>` sequence to deterministic binary CBOR bytes.
         */
        @OptIn(ExperimentalSerializationApi::class)
        public fun encodeSequence(sequence: Fugue<RichTextItem>): ByteArray =
            Cbor.encodeToByteArray(Fugue.wireSerializer(RichTextItem.serializer()), sequence)

        /**
         * Decode a complete [RichTextState]`<T>` from binary CBOR bytes.
         */
        @OptIn(ExperimentalSerializationApi::class)
        public fun <T : Any> decode(bytes: ByteArray, payloadSerializer: KSerializer<T>): RichTextState<T> =
            Cbor.decodeFromByteArray(wireSerializer(payloadSerializer), bytes)

        /**
         * Encode a discrete [FugueOp]`<RichTextItem>` mutation operation to deterministic binary CBOR bytes.
         */
        @OptIn(ExperimentalSerializationApi::class)
        public fun encodeOp(op: FugueOp<RichTextItem>): ByteArray =
            Cbor.encodeToByteArray(opSerializer(), op)

        @OptIn(ExperimentalSerializationApi::class)
        @Deprecated("Use encodeOp(op) without payloadSerializer instead", ReplaceWith("encodeOp(op)"))
        public fun <T : Any> encodeOp(op: FugueOp<RichTextItem>, payloadSerializer: KSerializer<T>): ByteArray =
            encodeOp(op)

        /**
         * Decode a discrete [FugueOp]`<RichTextItem>` mutation operation from binary CBOR bytes.
         */
        @OptIn(ExperimentalSerializationApi::class)
        public fun decodeOp(bytes: ByteArray): FugueOp<RichTextItem> =
            Cbor.decodeFromByteArray(opSerializer(), bytes)

        @OptIn(ExperimentalSerializationApi::class)
        @Deprecated("Use decodeOp(bytes) without payloadSerializer instead", ReplaceWith("decodeOp(bytes)"))
        public fun <T : Any> decodeOp(bytes: ByteArray, payloadSerializer: KSerializer<T>): FugueOp<RichTextItem> =
            decodeOp(bytes)

        /**
         * Reconstruct a [RichText] sequence from binary CBOR bytes.
         */
        public fun <T : Any> fromBytes(
            replicaId: String,
            bytes: ByteArray,
            payloadSerializer: KSerializer<T>,
        ): RichText<T> = RichText(
            replicaId = replicaId,
            initialState = decode(bytes, payloadSerializer),
        )
    }
}
