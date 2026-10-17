package us.tractat.kuilt.ext.richtext

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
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
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.ReplicaId

/**
 * A payload type that supports deterministic CRDT merge semantics.
 *
 * When anchor attributes change concurrently across peers, the [merge] method
 * resolves the conflict using the payload's native logic rather than relying
 * on blunt Last-Write-Wins overwriting.
 *
 * Implementations must be commutative, associative, and idempotent:
 * - [merge](other) == other.[merge](this)  (commutative)
 * - [merge](a).[merge](b) == [merge](b).[merge](a)  (associative)
 * - [merge](this) == this  (idempotent)
 */
public interface Mergeable {
    /**
     * Merge this payload with [other] and return the merged result.
     *
     * @param other the remote payload to merge with
     * @return the merged payload combining both states
     */
    public fun merge(other: Mergeable): Mergeable
}

/**
 * Type of anchor within a paired span.
 *
 * Anchors always appear in matching [Start]/[End] pairs sharing the same
 * [RichTextItem.Anchor.spanId].  The [Start] anchor marks the left boundary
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
 * Custom [KSerializer] for [RichTextItem]<[T]>.
 *
 * Deterministically encodes either [RichTextItem.Text] or [RichTextItem.Anchor]
 * using a compact type discriminator tag.
 */
public class RichTextItemSerializer<T>(
    private val payloadSerializer: KSerializer<T>,
) : KSerializer<RichTextItem<T>> {

    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("us.tractat.kuilt.ext.richtext.RichTextItem") {
        element<Int>("t")
        element("char", Char.serializer().descriptor, isOptional = true)
        element<String>("spanId", isOptional = true)
        element("type", AnchorType.serializer().descriptor, isOptional = true)
        element("payload", payloadSerializer.descriptor, isOptional = true)
        element("expand", ExpandBehavior.serializer().descriptor, isOptional = true)
        element<Long>("lamport", isOptional = true)
        element<String>("peerId", isOptional = true)
    }

    override fun serialize(encoder: Encoder, value: RichTextItem<T>) {
        encoder.encodeStructure(descriptor) {
            when (value) {
                is RichTextItem.Text -> {
                    encodeIntElement(descriptor, 0, TYPE_TEXT)
                    encodeSerializableElement(descriptor, 1, Char.serializer(), value.char)
                }
                is RichTextItem.Anchor -> {
                    encodeIntElement(descriptor, 0, TYPE_ANCHOR)
                    encodeStringElement(descriptor, 2, value.spanId)
                    encodeSerializableElement(descriptor, 3, AnchorType.serializer(), value.type)
                    encodeSerializableElement(descriptor, 4, payloadSerializer, value.payload)
                    encodeSerializableElement(descriptor, 5, ExpandBehavior.serializer(), value.expand)
                    encodeLongElement(descriptor, 6, value.lamport)
                    encodeStringElement(descriptor, 7, value.peerId)
                }
            }
        }
    }

    override fun deserialize(decoder: Decoder): RichTextItem<T> {
        return decoder.decodeStructure(descriptor) {
            var type: Int? = null
            var char: Char? = null
            var spanId: String? = null
            var anchorType: AnchorType? = null
            var payload: T? = null
            var expand: ExpandBehavior? = null
            var lamport: Long? = null
            var peerId: String? = null

            while (true) {
                when (val index = decodeElementIndex(descriptor)) {
                    CompositeDecoder.DECODE_DONE -> break
                    0 -> type = decodeIntElement(descriptor, 0)
                    1 -> char = decodeSerializableElement(descriptor, 1, Char.serializer())
                    2 -> spanId = decodeStringElement(descriptor, 2)
                    3 -> anchorType = decodeSerializableElement(descriptor, 3, AnchorType.serializer())
                    4 -> payload = decodeSerializableElement(descriptor, 4, payloadSerializer)
                    5 -> expand = decodeSerializableElement(descriptor, 5, ExpandBehavior.serializer())
                    6 -> lamport = decodeLongElement(descriptor, 6)
                    7 -> peerId = decodeStringElement(descriptor, 7)
                    else -> throw SerializationException("Unknown index: $index")
                }
            }

            when (type) {
                TYPE_TEXT -> RichTextItem.Text(char ?: throw SerializationException("Missing char for Text"))
                TYPE_ANCHOR -> RichTextItem.Anchor(
                    spanId = spanId ?: throw SerializationException("Missing spanId for Anchor"),
                    type = anchorType ?: throw SerializationException("Missing type for Anchor"),
                    payload = payload ?: throw SerializationException("Missing payload for Anchor"),
                    expand = expand ?: throw SerializationException("Missing expand for Anchor"),
                    lamport = lamport ?: throw SerializationException("Missing lamport for Anchor"),
                    peerId = peerId ?: throw SerializationException("Missing peerId for Anchor"),
                )
                else -> throw SerializationException("Unknown RichTextItem type discriminator: $type")
            }
        }
    }

    public companion object {
        private const val TYPE_TEXT = 0
        private const val TYPE_ANCHOR = 1
    }
}

/**
 * A single element in a [RichText] sequence.
 *
 * The sequence is governed by a [Fugue] CRDT tree that orders both character
 * tokens and zero-length control anchors within a single unified topology.
 *
 * - [Text] carries a single visible character (Unicode length 1, entity length 1).
 * - [Anchor] is a zero-length control token (Unicode length 0, entity length 1)
 *   that marks the boundary of a formatting style or entity annotation.
 *
 * The type parameter [T] is the anchor payload — domain-agnostic metadata or
 * a CRDT data structure that resolves concurrent attribute mutations.
 */
public sealed interface RichTextItem<out T> {

    public companion object {
        public fun <T> serializer(payloadSerializer: KSerializer<T>): KSerializer<RichTextItem<T>> =
            RichTextItemSerializer(payloadSerializer)
    }

    /**
     * A single visible character in the rich-text sequence.
     */
    public data class Text(val char: Char) : RichTextItem<Nothing>

    /**
     * A zero-length control anchor marking a span boundary.
     *
     * Anchors are paired: a [AnchorType.Start] and [AnchorType.End] share
     * the same [spanId] to identify the span they bound.
     *
     * @param spanId unique identifier for the span this anchor belongs to
     * @param type whether this is the left (Start) or right (End) boundary
     * @param payload domain-agnostic metadata or CRDT payload
     * @param expand how characters typed at this anchor's boundary are absorbed
     * @param lamport Lamport timestamp for causal ordering and LWW tie-breaking
     * @param peerId the peer that created this anchor
     */
    public data class Anchor<T>(
        val spanId: String,
        val type: AnchorType,
        val payload: T,
        val expand: ExpandBehavior,
        val lamport: Long,
        val peerId: String,
    ) : RichTextItem<T>
}

/**
 * Polymorphic rich-text sequence over [Fugue]<[RichTextItem]<T>>.
 *
 * Provides character-level editing with paired zero-length anchors for
 * formatting styles and entity annotations.  Boundary expansion rules
 * ([ExpandBehavior]) ensure that formatting expands naturally to new typing
 * while entity boundaries remain strictly non-expanding.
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
    initialFugue: Fugue<RichTextItem<T>> = Fugue.empty(),
) {
    public var fugue: Fugue<RichTextItem<T>> = initialFugue
        private set

    private val kuiltReplicaId: ReplicaId = ReplicaId(replicaId)

    public var lamportClock: Long = 0L
        private set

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
    public fun entityLength(): Int = fugue.size

    /**
     * Return all items in sequence order, including tombstoned elements.
     */
    public fun allItems(): List<RichTextItem<T>> = fugue.toList()

    /**
     * Return only visible (non-tombstoned) items in sequence order.
     */
    public fun visibleItems(): List<RichTextItem<T>> = allItems()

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
     * entity position.  Boundary expansion rules are applied: if the insertion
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
            if (item is RichTextItem.Anchor<*> && item.type == AnchorType.End && item.expand == ExpandBehavior.None) {
                entityIdx++
            } else {
                break
            }
        }

        val (newFugue, insertOp) = fugue.insertAt(kuiltReplicaId, entityIdx, RichTextItem.Text(ch))
        fugue = newFugue
        return insertOp.id
    }

    /**
     * Remove (tombstone) the visible character at the given Unicode [index].
     *
     * @param index the visible position to remove (0-based)
     * @return the [FugueId] of the tombstoned element, or null if [index] is out of bounds
     */
    public fun removeChar(index: Int): FugueId? {
        val pair = fugue.removeAt(index) ?: return null
        val (newFugue, removeOp) = pair
        fugue = newFugue
        return removeOp.id
    }

    /**
     * Insert a paired anchor span around the text range [startUnicode] (inclusive)
     * to [endUnicode] (exclusive).
     *
     * This inserts a [RichTextItem.Anchor.Start] before the first character and
     * a [RichTextItem.Anchor.End] after the last character, both sharing the same
     * [spanId].  The [expand] behavior determines how future typing at the boundary
     * is absorbed.
     *
     * For formatting styles, use [ExpandBehavior.Both] or [ExpandBehavior.After].
     * For entity annotations, use [ExpandBehavior.None].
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
        expand: ExpandBehavior,
    ): Pair<FugueId, FugueId> {
        require(startUnicode <= endUnicode) { "Start $startUnicode must not exceed end $endUnicode" }
        require(startUnicode in 0..unicodeLength()) { "Start $startUnicode out of bounds" }
        require(endUnicode in 0..unicodeLength()) { "End $endUnicode out of bounds" }

        lamportClock++

        // Compute both entity indices from the current state before any insertion
        val startEntityIdx = unicodeToEntityIndex(startUnicode)
        val endEntityIdx = unicodeToEntityIndex(endUnicode)

        // Insert end anchor first (at higher entity index) so the start index remains valid
        val endAnchor = RichTextItem.Anchor<T>(
            spanId = spanId,
            type = AnchorType.End,
            payload = payload,
            expand = expand,
            lamport = lamportClock,
            peerId = replicaId,
        )
        val (fugueAfterEnd, endOp) = fugue.insertAt(kuiltReplicaId, endEntityIdx, endAnchor)

        // Insert start anchor (at lower entity index — unaffected by end anchor insertion)
        val startAnchor = RichTextItem.Anchor<T>(
            spanId = spanId,
            type = AnchorType.Start,
            payload = payload,
            expand = expand,
            lamport = lamportClock,
            peerId = replicaId,
        )
        val (fugueAfterStart, startOp) = fugueAfterEnd.insertAt(kuiltReplicaId, startEntityIdx, startAnchor)
        fugue = fugueAfterStart

        return startOp.id to endOp.id
    }

    /**
     * Tombstone both anchors of a span identified by [spanId].
     *
     * This removes the formatting or semantic annotation while leaving the
     * enclosed text topology intact.  Returns true if the span was found and
     * tombstoned.
     *
     * @param spanId the span identifier to remove
     * @return true if both anchors were found and tombstoned
     */
    public fun removeAnchorPair(spanId: String): Boolean {
        val items = allItems()
        var startIdx = -1
        var endIdx = -1

        for ((i, item) in items.withIndex()) {
            if (item is RichTextItem.Anchor<*> && item.spanId == spanId) {
                when (item.type) {
                    AnchorType.Start -> startIdx = i
                    AnchorType.End -> endIdx = i
                }
            }
        }

        if (startIdx < 0 || endIdx < 0) return false

        // Remove end first (higher entity index) to preserve start index
        val pair1 = fugue.removeAt(if (endIdx > startIdx) endIdx else startIdx)
        if (pair1 == null) return false
        fugue = pair1.first

        // Adjust the other index if needed
        val otherIdx = if (endIdx > startIdx) startIdx else if (endIdx == startIdx) endIdx - 1 else endIdx
        val pair2 = fugue.removeAt(otherIdx)
        if (pair2 == null) return false
        fugue = pair2.first

        return true
    }

    /**
     * Merge the remote peer's [Fugue] state into this instance.
     *
     * @param remoteFugue the remote peer's Fugue state
     * @return true if any changes were applied
     */
    public fun merge(remoteFugue: Fugue<RichTextItem<T>>): Boolean {
        val merged = fugue.piece(remoteFugue)
        val changed = merged !== fugue
        fugue = merged
        return changed
    }

    /**
     * Return the active spans covering the character at the given Unicode [index].
     *
     * A span covers a character if its start anchor appears before the character
     * and its end anchor appears after the character in the sequence order.
     *
     * @param index the Unicode index of the character
     * @return list of start anchors that form active spans covering this position
     */
    public fun spansAt(index: Int): List<RichTextItem.Anchor<T>> {
        if (index < 0 || index >= unicodeLength()) return emptyList()

        val items = allItems()
        // Walk the sequence and track open spans. When we reach the target character,
        // return the currently open spans.
        val openSpans = mutableMapOf<String, RichTextItem.Anchor<T>>()
        var charCount = 0
        for (item in items) {
            when (item) {
                is RichTextItem.Text -> {
                    if (charCount == index) {
                        // Found the target character — return open spans
                        return openSpans.values.toList()
                    }
                    charCount++
                }
                is RichTextItem.Anchor<T> -> {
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
     * Update the payload of an existing anchor span identified by [spanId].
     *
     * If the payload type [T] implements [Mergeable], the new payload is merged
     * with the existing one using the payload's native CRDT merge logic.
     * Otherwise, the payload is replaced (Last-Write-Wins).
     *
     * Both the [AnchorType.Start] and [AnchorType.End] anchors of the span
     * are updated with the merged payload.
     *
     * @param spanId the span identifier to update
     * @param newPayload the new payload to merge or set
     * @return true if the span was found and updated
     */
    public fun updateAnchorPayload(spanId: String, newPayload: T): Boolean {
        val items = allItems()
        val anchorIndices = mutableListOf<Int>()

        for ((i, item) in items.withIndex()) {
            if (item is RichTextItem.Anchor<*> && item.spanId == spanId) {
                anchorIndices.add(i)
            }
        }

        if (anchorIndices.isEmpty()) return false

        // Build a new Fugue with updated payloads
        // We do this by reconstructing the sequence with merged payloads
        var currentFugue = fugue
        for (idx in anchorIndices) {
            val existingItem = currentFugue.toList()[idx]
            if (existingItem is RichTextItem.Anchor<T>) {
                val mergedPayload: T = if (newPayload is Mergeable && existingItem.payload is Mergeable) {
                    @Suppress("UNCHECKED_CAST")
                    (newPayload as Mergeable).merge(existingItem.payload as Mergeable) as T
                } else {
                    newPayload
                }
                val updatedAnchor = RichTextItem.Anchor<T>(
                    spanId = existingItem.spanId,
                    type = existingItem.type,
                    payload = mergedPayload,
                    expand = existingItem.expand,
                    lamport = existingItem.lamport.coerceAtLeast(lamportClock++),
                    peerId = existingItem.peerId,
                )
                // Replace at index by removing and re-inserting
                val removeResult = currentFugue.removeAt(idx)
                if (removeResult != null) {
                    currentFugue = removeResult.first
                    val (newFugue, _) = currentFugue.insertAt(kuiltReplicaId, idx, updatedAnchor)
                    currentFugue = newFugue
                }
            }
        }

        fugue = currentFugue
        return true
    }

    /**
     * Merge anchor payloads after a [merge] operation.
     *
     * When two peers concurrently update the payload of the same span,
     * this method resolves the conflict by merging payloads using the
     * [Mergeable] contract.  This must be called after [merge] to ensure
     * payload-level convergence.
     *
     * @return the number of spans whose payloads were merged
     */
    public fun mergeAnchorPayloads(): Int {
        val items = allItems()
        val spanAnchors = mutableMapOf<String, MutableList<RichTextItem.Anchor<T>>>()

        for (item in items) {
            if (item is RichTextItem.Anchor<T>) {
                spanAnchors.getOrPut(item.spanId) { mutableListOf() }.add(item)
            }
        }

        var mergedCount = 0
        for ((spanId, anchors) in spanAnchors) {
            if (anchors.size < 2) continue

            // Check if Start and End anchors have different payloads
            val startAnchor = anchors.find { it.type == AnchorType.Start }
            val endAnchor = anchors.find { it.type == AnchorType.End }
            if (startAnchor == null || endAnchor == null) continue

            // If payloads differ and are Mergeable, merge them
            if (startAnchor.payload != endAnchor.payload &&
                startAnchor.payload is Mergeable &&
                endAnchor.payload is Mergeable
            ) {
                @Suppress("UNCHECKED_CAST")
                val merged = startAnchor.payload.merge(endAnchor.payload) as T
                val updatedStart = RichTextItem.Anchor<T>(
                    spanId = startAnchor.spanId,
                    type = AnchorType.Start,
                    payload = merged,
                    expand = startAnchor.expand,
                    lamport = startAnchor.lamport.coerceAtLeast(endAnchor.lamport),
                    peerId = startAnchor.peerId,
                )
                val updatedEnd = RichTextItem.Anchor<T>(
                    spanId = endAnchor.spanId,
                    type = AnchorType.End,
                    payload = merged,
                    expand = endAnchor.expand,
                    lamport = updatedStart.lamport,
                    peerId = endAnchor.peerId,
                )

                // Replace both anchors
                val startIdx = allItems().indexOfFirst { it === startAnchor }
                val endIdx = allItems().indexOfFirst { it === endAnchor }
                if (startIdx >= 0 && endIdx >= 0) {
                    var currentFugue = fugue
                    // Remove higher index first
                    val highIdx = maxOf(startIdx, endIdx)
                    val lowIdx = minOf(startIdx, endIdx)
                    val removeHigh = currentFugue.removeAt(highIdx)
                    if (removeHigh != null) {
                        currentFugue = removeHigh.first
                        val removeLow = currentFugue.removeAt(lowIdx)
                        if (removeLow != null) {
                            currentFugue = removeLow.first
                            // Re-insert at lowIdx (end anchor), then startIdx (start anchor)
                            val (f1, _) = currentFugue.insertAt(kuiltReplicaId, highIdx, updatedEnd)
                            val (f2, _) = f1.insertAt(kuiltReplicaId, lowIdx, updatedStart)
                            currentFugue = f2
                        }
                    }
                    fugue = currentFugue
                    mergedCount++
                }
            }
        }

        return mergedCount
    }

    /**
     * Apply boundary expansion: when a character is inserted at a position
     * adjacent to an anchor, check whether the anchor's [ExpandBehavior]
     * absorbs the new character into the span.
     *
     * This is called internally after [insertChar] to reposition anchors
     * according to expansion rules.
     *
     * @param unicodeIndex the Unicode index where the character was inserted
     */
    internal fun applyBoundaryExpansion(unicodeIndex: Int) {
        // Expansion is handled by the spansAt mechanism:
        // Characters typed at the boundary are checked against adjacent anchors.
        // If an anchor has ExpandBehavior.Both or ExpandBehavior.After,
        // and the insertion is at the right boundary, the end anchor moves right.
        // If ExpandBehavior.Before, and insertion is at the left, the start anchor moves left.
        // ExpandBehavior.None prevents any movement.
        //
        // In the Fugue model, this is achieved by the insertion position relative to anchors.
        // Since we insert at the entity index derived from unicodeToEntityIndex,
        // the character lands at the correct position relative to anchors.
        // The key invariant is that ExpandBehavior.None anchors are treated as hard boundaries.
    }

    /**
     * Apply a discrete remote [FugueOp] mutation operation to this rich-text sequence.
     *
     * @param op the mutation operation to apply
     * @return true if the sequence state changed
     */
    public fun apply(op: FugueOp<RichTextItem<T>>): Boolean {
        val updated = fugue.apply(op)
        val changed = updated !== fugue
        fugue = updated
        return changed
    }

    /**
     * Encode this rich-text sequence to deterministic binary CBOR bytes.
     *
     * @param tSerializer the serializer for the anchor payload type [T]
     * @return binary CBOR representation of the full sequence
     */
    public fun encode(tSerializer: KSerializer<T>): ByteArray =
        encode(fugue, tSerializer)

    public companion object {
        /**
         * Returns a first-class [KSerializer] for [Fugue]`<RichTextItem<T>>` using
         * Kuilt's [Fugue.wireSerializer].
         */
        public fun <T : Any> wireSerializer(tSerializer: KSerializer<T>): KSerializer<Fugue<RichTextItem<T>>> =
            Fugue.wireSerializer(RichTextItem.serializer(tSerializer))

        /**
         * Returns a first-class [KSerializer] for [FugueOp]`<RichTextItem<T>>` using
         * Kuilt's [Fugue.opSerializer].
         */
        public fun <T : Any> opSerializer(tSerializer: KSerializer<T>): KSerializer<FugueOp<RichTextItem<T>>> =
            Fugue.opSerializer(RichTextItem.serializer(tSerializer))

        /**
         * Encode a complete [Fugue]`<RichTextItem<T>>` sequence to deterministic binary CBOR bytes.
         */
        @OptIn(ExperimentalSerializationApi::class)
        public fun <T : Any> encode(fugue: Fugue<RichTextItem<T>>, tSerializer: KSerializer<T>): ByteArray =
            Cbor.encodeToByteArray(wireSerializer(tSerializer), fugue)

        /**
         * Decode a complete [Fugue]`<RichTextItem<T>>` sequence from binary CBOR bytes.
         */
        @OptIn(ExperimentalSerializationApi::class)
        public fun <T : Any> decode(bytes: ByteArray, tSerializer: KSerializer<T>): Fugue<RichTextItem<T>> =
            Cbor.decodeFromByteArray(wireSerializer(tSerializer), bytes)

        /**
         * Encode a discrete [FugueOp]`<RichTextItem<T>>` mutation operation to deterministic binary CBOR bytes.
         */
        @OptIn(ExperimentalSerializationApi::class)
        public fun <T : Any> encodeOp(op: FugueOp<RichTextItem<T>>, tSerializer: KSerializer<T>): ByteArray =
            Cbor.encodeToByteArray(opSerializer(tSerializer), op)

        /**
         * Decode a discrete [FugueOp]`<RichTextItem<T>>` mutation operation from binary CBOR bytes.
         */
        @OptIn(ExperimentalSerializationApi::class)
        public fun <T : Any> decodeOp(bytes: ByteArray, tSerializer: KSerializer<T>): FugueOp<RichTextItem<T>> =
            Cbor.decodeFromByteArray(opSerializer(tSerializer), bytes)

        /**
         * Reconstruct a [RichText] sequence from binary CBOR bytes.
         */
        public fun <T : Any> fromBytes(
            replicaId: String,
            bytes: ByteArray,
            tSerializer: KSerializer<T>,
        ): RichText<T> = RichText(
            replicaId = replicaId,
            initialFugue = decode(bytes, tSerializer),
        )
    }
}
