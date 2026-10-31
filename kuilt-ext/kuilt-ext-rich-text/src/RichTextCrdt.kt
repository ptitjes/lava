package us.tractat.kuilt.ext.richtext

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
import us.tractat.kuilt.quilter.CutFrontier

/**
 * Immutable CRDT state for rich-text documents with paired anchors and lattice-merged span attributes.
 *
 * Backed by [UndoableFugue] over [RichTextItem] and [SpanAttributeMap].
 */
@Serializable(with = RichTextCrdtSerializer::class)
public class RichTextCrdt<T : Quilted<T>> private constructor(
    public val fugue: UndoableFugue<RichTextItem>,
    public val attributes: SpanAttributeMap<T>,
) : Quilted<RichTextCrdt<T>> {

    public constructor(
        fullSequence: Fugue<RichTextItem> = Fugue.empty(),
        attributes: SpanAttributeMap<T> = SpanAttributeMap.empty(),
        deletions: ReversibleDeletions<FugueId> = ReversibleDeletions.empty(),
    ) : this(
        fugue = UndoableFugue(fullSequence, deletions),
        attributes = attributes,
    )

    public constructor(
        sequence: Fugue<RichTextItem>,
        attributes: SpanAttributeMap<T> = SpanAttributeMap.empty(),
    ) : this(
        fullSequence = sequence,
        attributes = attributes,
        deletions = ReversibleDeletions.empty(),
    )

    public val fullSequence: Fugue<RichTextItem> get() = fugue.baseSequence
    public val deletions: ReversibleDeletions<FugueId> get() = fugue.deletions
    public val sequence: Fugue<RichTextItem> get() = fugue.activeSequence

    public val lamport: Long
        get() = maxOf(fugue.lamport, deletions.maxLamport)

    private fun nextLamport(): Long = lamport + 1L

    public val length: Int get() = visibleItems().count { it is RichTextItem.Text }

    public fun length(): Int = length

    @Deprecated("Use length instead", ReplaceWith("length"))
    public fun unicodeLength(): Int = length

    internal fun entityLength(): Int = sequence.size

    public fun text(): String {
        val sb = StringBuilder()
        for (item in visibleItems()) {
            if (item is RichTextItem.Text) {
                sb.append(item.char)
            }
        }
        return sb.toString()
    }

    internal fun allItems(): List<RichTextItem> = fullSequence.toList()

    internal fun visibleItems(): List<RichTextItem> = sequence.toList()

    public fun visibleOps(): List<FugueOp.Insert<RichTextItem>> = fugue.visibleOps()

    public fun isDeleted(id: FugueId): Boolean = fugue.isDeleted(id)

    public fun deletingPeers(id: FugueId): Set<PeerId> =
        fugue.deletingPeers(id).mapTo(HashSet()) { it.value }

    public fun deletingReplicas(id: FugueId): Set<ReplicaId> =
        fugue.deletingPeers(id)

    public fun allDeletedIds(): Set<FugueId> = fugue.allDeletedIds()

    public fun charIdAt(index: Int): FugueId {
        require(index in 0 until length) { "Index $index out of bounds (0 until $length)" }
        val ops = visibleOps().filter { it.value is RichTextItem.Text }
        return ops[index].id
    }

    public fun indexOf(id: FugueId): Int {
        val ops = visibleOps()
        var charCount = 0
        for (op in ops) {
            if (op.id == id) {
                return if (op.value is RichTextItem.Text) charCount else -1
            }
            if (op.value is RichTextItem.Text) {
                charCount++
            }
        }
        return -1
    }

    internal fun unicodeToEntityIndex(unicodeIndex: Int): Int {
        val active = visibleItems()
        val totalChars = length
        require(unicodeIndex in 0..totalChars) {
            "Unicode index $unicodeIndex out of bounds (0..$totalChars)"
        }
        if (unicodeIndex == 0) return 0
        var textCount = 0
        for (i in active.indices) {
            if (active[i] is RichTextItem.Text) {
                textCount++
                if (textCount == unicodeIndex) {
                    return i + 1
                }
            }
        }
        return active.size
    }

    private fun resolveInsertEntityIndex(unicodeIndex: Int): Int {
        val active = visibleItems()
        val totalChars = length
        require(unicodeIndex in 0..totalChars) {
            "Unicode index $unicodeIndex out of bounds (0..$totalChars)"
        }
        var baseIdx = unicodeToEntityIndex(unicodeIndex)

        while (baseIdx < active.size) {
            val item = active[baseIdx]
            if (item is RichTextItem.Anchor) {
                val shouldStepPast = when (item.type) {
                    AnchorType.Start -> item.expand == ExpandBehavior.Before || item.expand == ExpandBehavior.Both
                    AnchorType.End -> item.expand == ExpandBehavior.None || item.expand == ExpandBehavior.Before
                }
                if (shouldStepPast) {
                    baseIdx++
                } else {
                    break
                }
            } else {
                break
            }
        }
        return baseIdx
    }

    internal fun entityToUnicodeIndex(entityIndex: Int): Int {
        val active = visibleItems()
        if (entityIndex < 0 || entityIndex > active.size) return -1
        var textCount = 0
        for (i in 0 until entityIndex) {
            if (active[i] is RichTextItem.Text) {
                textCount++
            }
        }
        return textCount
    }

    public fun spans(): List<SpanRange<T>> {
        val active = visibleItems()
        val activeOps = visibleOps()

        val startAnchors = mutableMapOf<SpanId, Pair<Int, FugueOp.Insert<RichTextItem>>>()
        val endAnchors = mutableMapOf<SpanId, Pair<Int, FugueOp.Insert<RichTextItem>>>()

        for (i in 0 until minOf(active.size, activeOps.size)) {
            val item = active[i]
            if (item is RichTextItem.Anchor) {
                val op = activeOps[i]
                when (item.type) {
                    AnchorType.Start -> startAnchors[item.spanId] = i to op
                    AnchorType.End -> endAnchors[item.spanId] = i to op
                }
            }
        }

        val result = mutableListOf<SpanRange<T>>()
        for ((spanId, startPair) in startAnchors) {
            val endPair = endAnchors[spanId] ?: continue
            val (startEntityIdx, startOp) = startPair
            val (endEntityIdx, endOp) = endPair

            if (startEntityIdx > endEntityIdx) continue

            val payload = attributes[spanId] ?: continue
            val anchorItem = startOp.value as RichTextItem.Anchor

            val startChar = entityToUnicodeIndex(startEntityIdx)
            val endChar = entityToUnicodeIndex(endEntityIdx)

            if (startChar <= endChar) {
                result.add(
                    SpanRange(
                        spanId = spanId,
                        start = startChar,
                        end = endChar,
                        payload = payload,
                        expand = anchorItem.expand,
                        startAnchorId = startOp.id,
                        endAnchorId = endOp.id,
                    )
                )
            }
        }
        return result
    }

    public fun spansAt(index: Int): List<SpanRange<T>> {
        if (index < 0 || index >= length()) return emptyList()
        return spans().filter { span ->
            if (span.start == span.end) {
                index == span.start
            } else {
                index in span.start until span.end
            }
        }
    }

    public fun span(spanId: SpanId): SpanRange<T>? =
        spans().firstOrNull { it.spanId == spanId }

    public fun span(spanId: String): SpanRange<T>? =
        span(SpanId(spanId))

    public fun getPayload(spanId: SpanId): T? =
        if (span(spanId) != null) attributes[spanId] else null

    public fun getPayload(spanId: String): T? =
        getPayload(SpanId(spanId))

    public fun getSpans(lamport: Long = 0L, peerId: PeerId = ""): List<RichTextSpan<T>> {
        val items = visibleItems()
        val startAnchors = items.filterIsInstance<RichTextItem.Anchor>().filter { it.type == AnchorType.Start }
        return startAnchors.mapNotNull { anchor ->
            val payload = attributes[anchor.spanId] ?: return@mapNotNull null
            RichTextSpan(
                spanId = anchor.spanId,
                payload = payload,
                expand = anchor.expand,
                lamport = lamport,
                peerId = peerId,
            )
        }
    }

    public fun getSpan(spanId: String, lamport: Long = 0L, peerId: PeerId = ""): RichTextSpan<T>? {
        val id = SpanId(spanId)
        val anchor = visibleItems().filterIsInstance<RichTextItem.Anchor>().firstOrNull { it.spanId == id && it.type == AnchorType.Start }
        val payload = attributes[id] ?: return null
        return RichTextSpan(
            spanId = id,
            payload = payload,
            expand = anchor?.expand ?: ExpandBehavior.Both,
            lamport = lamport,
            peerId = peerId,
        )
    }

    public fun richSpansAt(index: Int, lamport: Long = 0L, peerId: PeerId = ""): List<RichTextSpan<T>> {
        return spansAt(index).map { span ->
            RichTextSpan(
                spanId = span.spanId,
                payload = span.payload,
                expand = span.expand,
                lamport = lamport,
                peerId = peerId,
            )
        }
    }

    // -------------------------------------------------------------------------
    // Mutators returning EditResult
    // -------------------------------------------------------------------------

    public fun insertChar(
        replicaId: ReplicaId,
        index: Int,
        ch: Char,
    ): EditResult<RichTextCrdt<T>, FugueId> {
        val entityIdx = resolveInsertEntityIndex(index)
        val (newFugue, insertOp) = fugue.insertAt(replicaId, entityIdx, RichTextItem.Text(ch))
        val newState = RichTextCrdt(fugue = newFugue, attributes = attributes)
        val deltaFugue = Fugue.empty<RichTextItem>().apply(insertOp)
        val delta = RichTextCrdt<T>(
            fullSequence = deltaFugue,
            attributes = SpanAttributeMap.empty(),
            deletions = ReversibleDeletions.empty(),
        )
        return EditResult(newState, Patch(delta), insertOp.id)
    }

    public fun insertText(
        replicaId: ReplicaId,
        index: Int,
        text: String,
    ): EditResult<RichTextCrdt<T>, List<FugueId>> {
        var currentState = this
        val opIds = mutableListOf<FugueId>()
        var accumulatedFugueDelta = Fugue.empty<RichTextItem>()

        for ((offset, ch) in text.withIndex()) {
            val result = currentState.insertChar(replicaId, index + offset, ch)
            currentState = result.state
            opIds.add(result.value)
            accumulatedFugueDelta = accumulatedFugueDelta.piece(result.patch.delta.fullSequence)
        }

        val delta = RichTextCrdt<T>(
            fullSequence = accumulatedFugueDelta,
            attributes = SpanAttributeMap.empty(),
            deletions = ReversibleDeletions.empty(),
        )
        return EditResult(currentState, Patch(delta), opIds)
    }

    public fun removeChar(
        replicaId: ReplicaId,
        index: Int,
    ): EditResult<RichTextCrdt<T>, FugueId?> {
        val totalChars = length()
        if (index < 0 || index >= totalChars) {
            return EditResult(this, Patch(RichTextCrdt.empty<T>()), null)
        }
        val id = charIdAt(index)
        val result = deleteText(replicaId, id)
        return EditResult(result.state, result.patch, if (result.value) id else null)
    }

    public fun deleteRange(
        replicaId: ReplicaId,
        start: Int,
        end: Int,
    ): EditResult<RichTextCrdt<T>, List<FugueId>> {
        val totalChars = length()
        val s = start.coerceIn(0, totalChars)
        val e = end.coerceIn(s, totalChars)
        if (s == e) {
            return EditResult(this, Patch(RichTextCrdt.empty<T>()), emptyList())
        }

        val deletedIds = mutableListOf<FugueId>()
        var currentState = this
        var accumulatedDeletions = ReversibleDeletions.empty<FugueId>()

        for (i in 0 until (e - s)) {
            val result = currentState.removeChar(replicaId, s)
            if (result.value != null) {
                deletedIds.add(result.value)
                accumulatedDeletions = accumulatedDeletions.piece(result.patch.delta.deletions)
                currentState = result.state
            }
        }

        val delta = RichTextCrdt<T>(
            fullSequence = Fugue.empty(),
            attributes = SpanAttributeMap.empty(),
            deletions = accumulatedDeletions,
        )
        return EditResult(currentState, Patch(delta), deletedIds)
    }

    public fun deleteText(
        replicaId: ReplicaId,
        id: FugueId,
    ): EditResult<RichTextCrdt<T>, Boolean> {
        val (newFugue, patch) = fugue.delete(replicaId, nextLamport(), id)
        val newState = RichTextCrdt(fugue = newFugue, attributes = attributes)
        val delta = RichTextCrdt<T>(
            fullSequence = Fugue.empty(),
            attributes = SpanAttributeMap.empty(),
            deletions = patch.delta,
        )
        return EditResult(newState, Patch(delta), true)
    }

    public fun undeleteText(
        replicaId: ReplicaId,
        id: FugueId,
    ): EditResult<RichTextCrdt<T>, Boolean> {
        val (newFugue, patch) = fugue.undelete(replicaId, nextLamport(), id)
        val newState = RichTextCrdt(fugue = newFugue, attributes = attributes)
        val delta = RichTextCrdt<T>(
            fullSequence = Fugue.empty(),
            attributes = SpanAttributeMap.empty(),
            deletions = patch.delta,
        )
        return EditResult(newState, Patch(delta), true)
    }

    public fun insertAnchorPair(
        replicaId: ReplicaId,
        spanId: SpanId,
        startIndex: Int,
        endIndex: Int,
        payload: T,
        expand: ExpandBehavior = ExpandBehavior.Both,
    ): EditResult<RichTextCrdt<T>, Pair<FugueId, FugueId>> {
        val totalChars = length()
        val s = startIndex.coerceIn(0, totalChars)
        val e = endIndex.coerceIn(s, totalChars)

        val endEntityIdx = unicodeToEntityIndex(e)
        val (fugueAfterEnd, endOp) = fugue.insertAt(
            replicaId = replicaId,
            index = endEntityIdx,
            value = RichTextItem.Anchor(spanId, AnchorType.End, expand),
        )

        // Determine start position on the updated sequence
        val startEntityIdx = unicodeToEntityIndex(s)
        val (fugueAfterStart, startOp) = fugueAfterEnd.insertAt(
            replicaId = replicaId,
            index = startEntityIdx,
            value = RichTextItem.Anchor(spanId, AnchorType.Start, expand),
        )

        val (newAttributes, deltaAttributes) = attributes.put(spanId, payload)
        val newState = RichTextCrdt(fugue = fugueAfterStart, attributes = newAttributes)

        val deltaFugue = Fugue.empty<RichTextItem>().apply(endOp).apply(startOp)
        val delta = RichTextCrdt<T>(
            fullSequence = deltaFugue,
            attributes = deltaAttributes,
            deletions = ReversibleDeletions.empty(),
        )
        return EditResult(newState, Patch(delta), startOp.id to endOp.id)
    }

    public fun insertAnchorPair(
        replicaId: ReplicaId,
        spanId: String,
        startIndex: Int,
        endIndex: Int,
        payload: T,
        expand: ExpandBehavior = ExpandBehavior.Both,
    ): EditResult<RichTextCrdt<T>, Pair<FugueId, FugueId>> =
        insertAnchorPair(replicaId, SpanId(spanId), startIndex, endIndex, payload, expand)

    public fun deleteAnchorPair(
        replicaId: ReplicaId,
        spanId: SpanId,
    ): EditResult<RichTextCrdt<T>, Boolean> {
        val items = fullSequence.operations().filterIsInstance<FugueOp.Insert<RichTextItem>>().toList()
        val anchors = items.filter { it.value is RichTextItem.Anchor && (it.value as RichTextItem.Anchor).spanId == spanId }
        if (anchors.isEmpty() && attributes[spanId] == null) {
            return EditResult(this, Patch(RichTextCrdt.empty<T>()), false)
        }

        var currentFugue = fugue
        var accumulatedDeletions = ReversibleDeletions.empty<FugueId>()
        for (anchor in anchors) {
            val lamportVal = maxOf(currentFugue.lamport, currentFugue.deletions.maxLamport) + 1L
            val (updatedFugue, patch) = currentFugue.delete(replicaId, lamportVal, anchor.id)
            currentFugue = updatedFugue
            accumulatedDeletions = accumulatedDeletions.piece(patch.delta)
        }

        val newState = RichTextCrdt(fugue = currentFugue, attributes = attributes)
        val delta = RichTextCrdt<T>(
            fullSequence = Fugue.empty(),
            attributes = SpanAttributeMap.empty(),
            deletions = accumulatedDeletions,
        )
        return EditResult(newState, Patch(delta), true)
    }

    public fun deleteAnchorPair(
        replicaId: ReplicaId,
        spanId: String,
    ): EditResult<RichTextCrdt<T>, Boolean> =
        deleteAnchorPair(replicaId, SpanId(spanId))

    public fun reviveAnchorPair(
        replicaId: ReplicaId,
        spanId: SpanId,
        payload: T? = null,
    ): EditResult<RichTextCrdt<T>, Boolean> {
        val items = fullSequence.operations().filterIsInstance<FugueOp.Insert<RichTextItem>>().toList()
        val anchors = items.filter { it.value is RichTextItem.Anchor && (it.value as RichTextItem.Anchor).spanId == spanId }
        if (anchors.isEmpty() && payload == null) {
            return EditResult(this, Patch(RichTextCrdt.empty<T>()), false)
        }

        var currentFugue = fugue
        var accumulatedDeletions = ReversibleDeletions.empty<FugueId>()
        for (anchor in anchors) {
            val lamportVal = maxOf(currentFugue.lamport, currentFugue.deletions.maxLamport) + 1L
            val (updatedFugue, patch) = currentFugue.undelete(replicaId, lamportVal, anchor.id)
            currentFugue = updatedFugue
            accumulatedDeletions = accumulatedDeletions.piece(patch.delta)
        }

        var newAttributes = attributes
        var deltaAttributes = SpanAttributeMap.empty<T>()
        val targetPayload = payload ?: attributes[spanId]
        if (targetPayload != null) {
            val (updatedAttr, deltaAttr) = attributes.put(spanId, targetPayload)
            newAttributes = updatedAttr
            deltaAttributes = deltaAttr
        }

        val newState = RichTextCrdt(fugue = currentFugue, attributes = newAttributes)
        val delta = RichTextCrdt<T>(
            fullSequence = Fugue.empty(),
            attributes = deltaAttributes,
            deletions = accumulatedDeletions,
        )
        return EditResult(newState, Patch(delta), true)
    }

    public fun reviveAnchorPair(
        replicaId: ReplicaId,
        spanId: String,
        payload: T? = null,
    ): EditResult<RichTextCrdt<T>, Boolean> =
        reviveAnchorPair(replicaId, SpanId(spanId), payload)

    public fun updateSpanPayload(
        replicaId: ReplicaId,
        spanId: SpanId,
        newPayload: T,
    ): EditResult<RichTextCrdt<T>, Boolean> {
        val spanExists = attributes[spanId] != null ||
            allItems().any { it is RichTextItem.Anchor && it.spanId == spanId }
        if (!spanExists) {
            return EditResult(this, Patch(RichTextCrdt.empty<T>()), false)
        }

        val (newAttributes, deltaAttributes) = attributes.put(spanId, newPayload)
        val newState = RichTextCrdt(fugue = fugue, attributes = newAttributes)
        val delta = RichTextCrdt<T>(
            fullSequence = Fugue.empty(),
            attributes = deltaAttributes,
            deletions = ReversibleDeletions.empty(),
        )
        return EditResult(newState, Patch(delta), true)
    }

    public fun updateSpanPayload(
        replicaId: ReplicaId,
        spanId: String,
        newPayload: T,
    ): EditResult<RichTextCrdt<T>, Boolean> =
        updateSpanPayload(replicaId, SpanId(spanId), newPayload)

    public fun updateAnchorPayload(
        replicaId: ReplicaId,
        spanId: SpanId,
        newPayload: T,
    ): EditResult<RichTextCrdt<T>, Boolean> =
        updateSpanPayload(replicaId, spanId, newPayload)

    public fun updateAnchorPayload(
        replicaId: ReplicaId,
        spanId: String,
        newPayload: T,
    ): EditResult<RichTextCrdt<T>, Boolean> =
        updateSpanPayload(replicaId, SpanId(spanId), newPayload)

    public fun apply(op: FugueOp<RichTextItem>): EditResult<RichTextCrdt<T>, Boolean> {
        val (newFugue, applied) = fugue.apply(op)
        val newState = RichTextCrdt(fugue = newFugue, attributes = attributes)
        val delta = if (applied) {
            RichTextCrdt<T>(
                fullSequence = Fugue.empty<RichTextItem>().apply(op),
                attributes = SpanAttributeMap.empty(),
                deletions = ReversibleDeletions.empty(),
            )
        } else {
            RichTextCrdt.empty<T>()
        }
        return EditResult(newState, Patch(delta), applied)
    }

    public fun piece(other: Fugue<RichTextItem>): EditResult<RichTextCrdt<T>, Boolean> {
        val (newFugue, changed) = fugue.piece(other)
        val newState = RichTextCrdt(fugue = newFugue, attributes = attributes)
        val delta = if (changed) {
            RichTextCrdt<T>(
                fullSequence = other,
                attributes = SpanAttributeMap.empty(),
                deletions = ReversibleDeletions.empty(),
            )
        } else {
            RichTextCrdt.empty<T>()
        }
        return EditResult(newState, Patch(delta), changed)
    }

    /**
     * Compact the underlying [Fugue] sequence when operations are causally stable.
     */
    public fun compact(
        stableCut: VersionVector,
        frontierMax: VersionVector,
        delivered: VersionVector,
    ): Pair<RichTextCrdt<T>, Patch<RichTextCrdt<T>>?> {
        val (newFugue, patch) = fugue.compact(stableCut, frontierMax, delivered)
        if (patch == null) return this to null

        val remainingAnchorSpanIds = newFugue.baseSequence.operations()
            .mapNotNull { (it as? FugueOp.Insert<RichTextItem>)?.value as? RichTextItem.Anchor }
            .map { it.spanId }
            .toSet()

        val spansToPurge = attributes.keys.filter { it !in remainingAnchorSpanIds }.toSet()
        val newAttributes = if (spansToPurge.isNotEmpty()) {
            attributes.purge(spansToPurge)
        } else {
            attributes
        }

        val newState = RichTextCrdt(
            fugue = newFugue,
            attributes = newAttributes,
        )
        val delta = RichTextCrdt<T>(
            fugue = patch.delta,
            attributes = SpanAttributeMap.empty(),
        )
        return newState to Patch(delta)
    }

    /**
     * Compact the underlying [Fugue] sequence using a [CutFrontier].
     */
    public fun compact(
        cut: CutFrontier,
        delivered: VersionVector,
    ): Pair<RichTextCrdt<T>, Patch<RichTextCrdt<T>>?> =
        compact(cut.stableCut, cut.frontierMax, delivered)

    override fun piece(other: RichTextCrdt<T>): RichTextCrdt<T> {
        val mergedFugue = fugue.piece(other.fugue)
        val mergedAttributes = attributes.piece(other.attributes)

        val finalAttributes = if (mergedFugue.baseSequence.size > 0 && (other.fugue.baseSequence.operations().any { it is FugueOp.Compact } || (fugue.baseSequence.operations().any { it is FugueOp.Compact } && other.fugue.baseSequence.size > 0))) {
            val remainingAnchorSpanIds = mergedFugue.baseSequence.operations()
                .mapNotNull { (it as? FugueOp.Insert<RichTextItem>)?.value as? RichTextItem.Anchor }
                .map { it.spanId }
                .toSet()
            val spansToPurge = mergedAttributes.keys.filter { it !in remainingAnchorSpanIds }.toSet()
            if (spansToPurge.isNotEmpty()) {
                mergedAttributes.purge(spansToPurge)
            } else {
                mergedAttributes
            }
        } else {
            mergedAttributes
        }

        return RichTextCrdt(
            fugue = mergedFugue,
            attributes = finalAttributes,
        )
    }

    override fun causalDots(): Set<Dot> = fugue.causalDots()

    override fun causalFloor(): VersionVector = fugue.causalFloor()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RichTextCrdt<*>) return false
        return fugue == other.fugue && attributes == other.attributes
    }

    override fun hashCode(): Int = 31 * fugue.hashCode() + attributes.hashCode()

    override fun toString(): String =
        "RichTextCrdt(text='${text()}', spans=${spans().size}, deleted=${allDeletedIds().size})"

    public companion object {
        public fun <T : Quilted<T>> empty(): RichTextCrdt<T> = RichTextCrdt()
    }
}

public class RichTextCrdtSerializer<T : Quilted<T>>(
    payloadSerializer: KSerializer<T>,
) : KSerializer<RichTextCrdt<T>> {
    private val sequenceSerializer = Fugue.wireSerializer(RichTextItem.serializer())
    private val attributesSerializer = SpanAttributeMap.serializer(payloadSerializer)
    private val deletionsSerializer = ReversibleDeletionsSerializer(FugueId.serializer())

    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor("us.tractat.kuilt.ext.richtext.RichTextCrdt") {
            element("sequence", sequenceSerializer.descriptor)
            element("attributes", attributesSerializer.descriptor)
            element("peerDeletions", deletionsSerializer.descriptor, isOptional = true)
            element("baseSequence", sequenceSerializer.descriptor, isOptional = true)
        }

    override fun serialize(encoder: Encoder, value: RichTextCrdt<T>) {
        encoder.encodeStructure(descriptor) {
            encodeSerializableElement(descriptor, 0, sequenceSerializer, value.fullSequence)
            encodeSerializableElement(descriptor, 1, attributesSerializer, value.attributes)
            if (value.deletions.isNotEmpty()) {
                encodeSerializableElement(descriptor, 2, deletionsSerializer, value.deletions)
            }
        }
    }

    override fun deserialize(decoder: Decoder): RichTextCrdt<T> {
        return decoder.decodeStructure(descriptor) {
            var seq: Fugue<RichTextItem>? = null
            var attr: SpanAttributeMap<T>? = null
            var del: ReversibleDeletions<FugueId>? = null
            var baseSeq: Fugue<RichTextItem>? = null

            while (true) {
                when (val index = decodeElementIndex(descriptor)) {
                    CompositeDecoder.DECODE_DONE -> break
                    0 -> seq = decodeSerializableElement(descriptor, 0, sequenceSerializer)
                    1 -> attr = decodeSerializableElement(descriptor, 1, attributesSerializer)
                    2 -> del = decodeSerializableElement(descriptor, 2, deletionsSerializer)
                    3 -> baseSeq = decodeSerializableElement(descriptor, 3, sequenceSerializer)
                    else -> error("Unexpected index: $index")
                }
            }

            val finalSeq = baseSeq ?: seq ?: Fugue.empty()
            val finalAttr = attr ?: SpanAttributeMap.empty()
            val finalDel = del ?: ReversibleDeletions.empty()
            RichTextCrdt(fullSequence = finalSeq, attributes = finalAttr, deletions = finalDel)
        }
    }
}
