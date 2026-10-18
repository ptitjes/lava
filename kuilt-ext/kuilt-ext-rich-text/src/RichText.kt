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
 * Merges two maps of peer deletions deterministically using LWW per (FugueId, peerId).
 */
internal fun mergePeerDeletions(
    a: Map<FugueId, Map<String, DeletionRecord>>,
    b: Map<FugueId, Map<String, DeletionRecord>>,
): Map<FugueId, Map<String, DeletionRecord>> {
    if (a.isEmpty()) return b
    if (b.isEmpty()) return a
    val allIds = a.keys + b.keys
    val result = mutableMapOf<FugueId, Map<String, DeletionRecord>>()
    for (id in allIds) {
        val mapA = a[id] ?: emptyMap()
        val mapB = b[id] ?: emptyMap()
        val allPeers = mapA.keys + mapB.keys
        val mergedPeers = mutableMapOf<String, DeletionRecord>()
        for (peer in allPeers) {
            val recA = mapA[peer]
            val recB = mapB[peer]
            mergedPeers[peer] = when {
                recA == null -> recB!!
                recB == null -> recA
                recA.lamport > recB.lamport -> recA
                recB.lamport > recA.lamport -> recB
                recA.deleted == recB.deleted -> recA
                else -> if (recA.deleted) recA else recB
            }
        }
        result[id] = mergedPeers
    }
    return result
}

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
    private val deletionsSerializer = MapSerializer(
        FugueId.serializer(),
        MapSerializer(String.serializer(), DeletionRecord.serializer()),
    )

    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("us.tractat.kuilt.ext.richtext.RichTextState") {
        element("sequence", sequenceSerializer.descriptor)
        element("attributes", attributesSerializer.descriptor)
        element("peerDeletions", deletionsSerializer.descriptor, isOptional = true)
        element("baseSequence", sequenceSerializer.descriptor, isOptional = true)
    }

    override fun serialize(encoder: Encoder, value: RichTextState<T>) {
        encoder.encodeStructure(descriptor) {
            encodeSerializableElement(descriptor, 0, sequenceSerializer, value.sequence)
            encodeSerializableElement(descriptor, 1, attributesSerializer, value.attributes)
            if (value.peerDeletions.isNotEmpty()) {
                encodeSerializableElement(descriptor, 2, deletionsSerializer, value.peerDeletions)
            }
            if (value.baseSequence != value.sequence) {
                encodeSerializableElement(descriptor, 3, sequenceSerializer, value.baseSequence)
            }
        }
    }

    override fun deserialize(decoder: Decoder): RichTextState<T> {
        return decoder.decodeStructure(descriptor) {
            var seq: Fugue<RichTextItem>? = null
            var attr: LWWMap<String, T>? = null
            var del: Map<FugueId, Map<String, DeletionRecord>>? = null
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

            val finalSeq = seq ?: Fugue.empty()
            val finalBase = baseSeq ?: finalSeq
            val finalDel = del ?: emptyMap()
            val activeDeleted = finalDel.filterValues { map -> map.values.any { it.deleted } }.keys
            val activeSeq = if (activeDeleted.isNotEmpty()) {
                activeDeleted.fold(finalBase) { f, id -> f.apply(FugueOp.Remove(id)) }
            } else {
                finalSeq
            }

            RichTextState(
                sequence = activeSeq,
                attributes = attr ?: LWWMap.empty(),
                peerDeletions = finalDel,
                baseSequence = finalBase,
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
 * @param sequence the [Fugue] sequence governing text characters and zero-length structural anchors
 * @param attributes the companion [LWWMap] governing span formatting payloads and semantic annotations
 * @param peerDeletions multi-peer deletion tracking mapping node FugueId to peer deletion records
 * @param baseSequence the full underlying Fugue tree of all inserted nodes without local tombstones
 */
@Serializable(with = RichTextStateSerializer::class)
public data class RichTextState<T : Any>(
    val sequence: Fugue<RichTextItem> = Fugue.empty(),
    val attributes: LWWMap<String, T> = LWWMap.empty(),
    val peerDeletions: Map<FugueId, Map<String, DeletionRecord>> = emptyMap(),
    val baseSequence: Fugue<RichTextItem> = sequence,
) : Quilted<RichTextState<T>> {

    public fun deletingPeers(id: FugueId): Set<String> =
        peerDeletions[id]?.filterValues { it.deleted }?.keys ?: emptySet()

    public fun isDeleted(id: FugueId): Boolean = deletingPeers(id).isNotEmpty()

    public fun allDeletedIds(): Set<FugueId> =
        peerDeletions.filterValues { map -> map.values.any { it.deleted } }.keys

    override fun piece(other: RichTextState<T>): RichTextState<T> {
        val thisBase = if (baseSequence.size >= sequence.size) baseSequence else sequence
        val otherBase = if (other.baseSequence.size >= other.sequence.size) other.baseSequence else other.sequence
        val mergedBase = thisBase.piece(otherBase)
        val mergedAttributes = attributes.piece(other.attributes)
        val mergedDeletions = mergePeerDeletions(peerDeletions, other.peerDeletions)
        val activeDeleted = mergedDeletions.filterValues { map -> map.values.any { it.deleted } }.keys
        val activeSeq = activeDeleted.fold(mergedBase) { f, id -> f.apply(FugueOp.Remove(id)) }
        return RichTextState(
            sequence = activeSeq,
            attributes = mergedAttributes,
            peerDeletions = mergedDeletions,
            baseSequence = mergedBase,
        )
    }

    override fun causalDots(): Set<Dot> = (if (baseSequence.size >= sequence.size) baseSequence else sequence).causalDots() + attributes.causalDots()

    override fun causalFloor(): VersionVector = (if (baseSequence.size >= sequence.size) baseSequence else sequence).causalFloor().ceilWith(attributes.causalFloor())

    public companion object {
        public fun <T : Any> empty(): RichTextState<T> = RichTextState()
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

private fun applyDeletions(base: Fugue<RichTextItem>, deletions: Map<FugueId, Map<String, DeletionRecord>>): Fugue<RichTextItem> {
    val activeDeleted = deletions.filterValues { map -> map.values.any { it.deleted } }.keys
    return if (activeDeleted.isEmpty()) {
        base
    } else {
        activeDeleted.fold(base) { f, id -> f.apply(FugueOp.Remove(id)) }
    }
}

/**
 * Polymorphic dual-CRDT rich-text sequence combining [Fugue]<[RichTextItem]>
 * and companion [LWWMap]<String, T> attribute CRDT.
 *
 * In this dual-CRDT architecture:
 * - Structural positions (characters and zero-length span anchors) are ordered
 *   in an immutable [Fugue] sequence.
 * - Span formatting payloads, style attributes, and Linked Data annotations
 *   are maintained in a companion [LWWMap] keyed by unique span ID.
 * - Modifying the formatting or attributes of an existing span updates the companion
 *   [LWWMap] without tombstoning, deleting, or re-inserting anchors in the [Fugue] sequence.
 * - The composite [RichTextState] entity conforms to [Quilted] and replicates atomically.
 *
 * Maintains dual coordinate indexing:
 * - **Unicode index**: length 1 for text, 0 for anchors — used for UI caret placement.
 * - **Entity index**: length 1 for all items — used for CRDT positioning within [Fugue].
 *
 * @param replicaId the local peer identifier for CRDT operations
 * @param T the anchor payload type — may be a simple data class or a CRDT datatype
 */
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

    public fun deletingPeers(id: FugueId): Set<String> = state.deletingPeers(id)
    public fun isDeleted(id: FugueId): Boolean = state.isDeleted(id)

    public fun visibleOps(): List<FugueOp.Insert<RichTextItem>> {
        val allOps = sequence.operations().filterIsInstance<FugueOp.Insert<RichTextItem>>().toList()
        return allOps.filter { !state.isDeleted(it.id) }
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
        // At the end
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
        require(index in 0..unicodeLength()) { "Index $index out of bounds for unicode length ${unicodeLength()}" }

        var entityIdx = unicodeToEntityIndex(index)

        // Apply boundary expansion: skip past EndAnchors with ExpandBehavior.None
        // so the character lands outside the entity span.
        val items = allItems()
        while (entityIdx < items.size) {
            val item = items[entityIdx]
            if (item is RichTextItem.Anchor && item.type == AnchorType.End && item.expand == ExpandBehavior.None) {
                entityIdx++
            } else {
                break
            }
        }

        val (newBase, insertOp) = state.baseSequence.insertAt(kuiltReplicaId, entityIdx, RichTextItem.Text(ch))
        val newSeq = applyDeletions(newBase, state.peerDeletions)
        state = state.copy(
            sequence = newSeq,
            baseSequence = newBase,
        )

        recordEdit(
            RichTextUndoEntry(
                editType = RichTextEditType.INSERT_TEXT,
                fugueId = insertOp.id,
                char = ch,
                index = index,
                timestamp = nowMs(),
            )
        )

        return insertOp.id
    }

    /**
     * Remove (tombstone) the visible character at the given Unicode [index].
     *
     * @param index the visible position to remove (0-based)
     * @return the [FugueId] of the tombstoned element, or null if [index] is out of bounds
     */
    public fun removeChar(index: Int): FugueId? {
        val pair = sequence.removeAt(index) ?: return null
        val removeId = pair.second.id
        val char = (allItems().getOrNull(index) as? RichTextItem.Text)?.char

        deleteText(removeId, replicaId)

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
        require(startUnicode <= endUnicode) { "Start $startUnicode must not exceed end $endUnicode" }
        require(startUnicode in 0..unicodeLength()) { "Start $startUnicode out of bounds" }
        require(endUnicode in 0..unicodeLength()) { "End $endUnicode out of bounds" }

        lamportClock++

        // Compute both entity indices from the current state before any insertion
        val startEntityIdx = unicodeToEntityIndex(startUnicode)
        val endEntityIdx = unicodeToEntityIndex(endUnicode)

        // Insert end anchor first (at higher entity index) so the start index remains valid
        val endAnchor = RichTextItem.Anchor(
            spanId = spanId,
            type = AnchorType.End,
            expand = expand,
        )
        val (baseAfterEnd, endOp) = state.baseSequence.insertAt(kuiltReplicaId, endEntityIdx, endAnchor)

        // Insert start anchor (at lower entity index — unaffected by end anchor insertion)
        val startAnchor = RichTextItem.Anchor(
            spanId = spanId,
            type = AnchorType.Start,
            expand = expand,
        )
        val (baseAfterStart, startOp) = baseAfterEnd.insertAt(kuiltReplicaId, startEntityIdx, startAnchor)

        // Store payload in companion LWWMap
        val patch = state.attributes.set(kuiltReplicaId, lamportClock, spanId, payload)
        val newAttributes = state.attributes.piece(patch.delta)

        val newSeq = applyDeletions(baseAfterStart, state.peerDeletions)

        state = state.copy(
            sequence = newSeq,
            baseSequence = baseAfterStart,
            attributes = newAttributes,
        )

        recordEdit(
            RichTextUndoEntry(
                editType = RichTextEditType.FORMAT_SPAN,
                fugueId = startOp.id,
                spanId = spanId,
                startAnchorId = startOp.id,
                endAnchorId = endOp.id,
                payload = payload,
                expand = expand,
                timestamp = nowMs(),
            )
        )

        return startOp.id to endOp.id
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

    public fun deleteText(id: FugueId, peerId: String = replicaId): Boolean {
        lamportClock++
        val nodeMap = state.peerDeletions[id]?.toMutableMap() ?: mutableMapOf()
        nodeMap[peerId] = DeletionRecord(deleted = true, lamport = lamportClock)
        val newDeletions = state.peerDeletions + (id to nodeMap)
        val newSeq = applyDeletions(state.baseSequence, newDeletions)
        state = state.copy(
            sequence = newSeq,
            peerDeletions = newDeletions,
        )
        return true
    }

    public fun undeleteText(id: FugueId, peerId: String = replicaId): Boolean {
        lamportClock++
        val nodeMap = state.peerDeletions[id]?.toMutableMap() ?: mutableMapOf()
        nodeMap[peerId] = DeletionRecord(deleted = false, lamport = lamportClock)
        val newDeletions = state.peerDeletions + (id to nodeMap)
        val newSeq = applyDeletions(state.baseSequence, newDeletions)
        state = state.copy(
            sequence = newSeq,
            peerDeletions = newDeletions,
        )
        return true
    }

    public fun deleteAnchorPair(spanId: String, peerId: String = replicaId): Boolean {
        val items = state.baseSequence.operations().filterIsInstance<FugueOp.Insert<RichTextItem>>().toList()
        val anchors = items.filter { it.value is RichTextItem.Anchor && (it.value as RichTextItem.Anchor).spanId == spanId }
        if (anchors.isEmpty() && state.attributes.get(spanId) == null) return false
        lamportClock++
        var updatedDeletions = state.peerDeletions
        for (anchor in anchors) {
            val nodeMap = updatedDeletions[anchor.id]?.toMutableMap() ?: mutableMapOf()
            nodeMap[peerId] = DeletionRecord(deleted = true, lamport = lamportClock)
            updatedDeletions = updatedDeletions + (anchor.id to nodeMap)
        }
        val patch = state.attributes.remove(kuiltReplicaId, lamportClock, spanId)
        val newAttributes = state.attributes.piece(patch.delta)
        val newSeq = applyDeletions(state.baseSequence, updatedDeletions)
        state = state.copy(
            sequence = newSeq,
            attributes = newAttributes,
            peerDeletions = updatedDeletions,
        )
        return true
    }

    public fun reviveAnchorPair(spanId: String, payload: T? = null, peerId: String = replicaId): Boolean {
        val items = state.baseSequence.operations().filterIsInstance<FugueOp.Insert<RichTextItem>>().toList()
        val anchors = items.filter { it.value is RichTextItem.Anchor && (it.value as RichTextItem.Anchor).spanId == spanId }
        if (anchors.isEmpty() && payload == null) return false
        lamportClock++
        var updatedDeletions = state.peerDeletions
        for (anchor in anchors) {
            val nodeMap = updatedDeletions[anchor.id]?.toMutableMap() ?: mutableMapOf()
            nodeMap[peerId] = DeletionRecord(deleted = false, lamport = lamportClock)
            updatedDeletions = updatedDeletions + (anchor.id to nodeMap)
        }
        var newAttributes = state.attributes
        val targetPayload = payload ?: state.attributes.get(spanId)
        if (targetPayload != null) {
            val patch = state.attributes.set(kuiltReplicaId, lamportClock, spanId, targetPayload)
            newAttributes = state.attributes.piece(patch.delta)
        }
        val newSeq = applyDeletions(state.baseSequence, updatedDeletions)
        state = state.copy(
            sequence = newSeq,
            attributes = newAttributes,
            peerDeletions = updatedDeletions,
        )
        return true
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
        val spanExists = state.attributes.get(spanId) != null ||
            allItems().any { it is RichTextItem.Anchor && it.spanId == spanId }
        if (!spanExists) return false

        lamportClock++
        val currentPayload = state.attributes.get(spanId)
        val payloadToSet = if (currentPayload != null) {
            mergeAnchorPayload(
                a = newPayload,
                b = currentPayload,
                lamportA = lamportClock,
                lamportB = lamportClock - 1,
                peerA = replicaId,
                peerB = replicaId,
            )
        } else {
            newPayload
        }

        val patch = state.attributes.set(kuiltReplicaId, lamportClock, spanId, payloadToSet)
        state = state.copy(attributes = state.attributes.piece(patch.delta))
        return true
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
        val mergedSeq = sequence.piece(other)
        val changed = mergedSeq !== sequence
        state = state.copy(sequence = mergedSeq)
        return changed
    }

    @Deprecated("Use piece(other) instead", ReplaceWith("piece(remoteFugue)"))
    public fun merge(remoteFugue: Fugue<RichTextItem>): Boolean {
        return piece(remoteFugue)
    }

    /**
     * Return all logical spans present in the rich text sequence.
     */
    public fun getSpans(): List<RichTextSpan<T>> {
        val items = allItems()
        val startAnchors = items.filterIsInstance<RichTextItem.Anchor>().filter { it.type == AnchorType.Start }
        return startAnchors.mapNotNull { anchor ->
            val payload = state.attributes.get(anchor.spanId) ?: return@mapNotNull null
            RichTextSpan(
                spanId = anchor.spanId,
                payload = payload,
                expand = anchor.expand,
                lamport = lamportClock,
                peerId = replicaId,
            )
        }
    }

    /**
     * Query the payload for a given span identifier.
     */
    public fun getPayload(spanId: String): T? = state.attributes.get(spanId)

    /**
     * Return the span with the given [spanId], or null if not found.
     */
    public fun getSpan(spanId: String): RichTextSpan<T>? {
        val anchor = allItems().filterIsInstance<RichTextItem.Anchor>().firstOrNull { it.spanId == spanId && it.type == AnchorType.Start }
        val payload = state.attributes.get(spanId) ?: return null
        return RichTextSpan(
            spanId = spanId,
            payload = payload,
            expand = anchor?.expand ?: ExpandBehavior.Both,
            lamport = lamportClock,
            peerId = replicaId,
        )
    }

    /**
     * Return the active start anchors covering the character at the given Unicode [index].
     *
     * @param index the Unicode index of the character
     * @return list of start anchors that form active spans covering this position
     */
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

    /**
     * Return active [RichTextSpan] instances covering the character at the given Unicode [index].
     */
    public fun richSpansAt(index: Int): List<RichTextSpan<T>> {
        return spansAt(index).mapNotNull { anchor ->
            val payload = state.attributes.get(anchor.spanId) ?: return@mapNotNull null
            RichTextSpan(
                spanId = anchor.spanId,
                payload = payload,
                expand = anchor.expand,
                lamport = lamportClock,
                peerId = replicaId,
            )
        }
    }

    /**
     * Apply a discrete remote [FugueOp] mutation operation to this rich-text sequence.
     *
     * @param op the mutation operation to apply
     * @return true if the sequence state changed
     */
    public fun apply(op: FugueOp<RichTextItem>): Boolean {
        val updated = sequence.apply(op)
        val changed = updated !== sequence
        state = state.copy(sequence = updated)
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
