package us.tractat.kuilt.ext.richtext

import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

public typealias CompositeRichTextState<T> = RichTextCrdt<T>

public enum class RichTextEditType {
    INSERT_TEXT,
    DELETE_TEXT,
    FORMAT_SPAN,
    UNFORMAT_SPAN,
}

public data class RichTextUndoEntry<T : Quilted<T>>(
    public val editType: RichTextEditType,
    public val fugueId: FugueId,
    public val char: Char? = null,
    public val index: Int = 0,
    public val timestamp: Long = 0L,
    public val spanId: SpanId? = null,
    public val startAnchorId: FugueId? = null,
    public val endAnchorId: FugueId? = null,
    public val payload: T? = null,
    public val expand: ExpandBehavior? = null,
)

public data class RichTextUndoGroup<T : Quilted<T>>(
    public val entries: List<RichTextUndoEntry<T>>,
) {
    public val editType: RichTextEditType = entries.first().editType
    public val timestamp: Long = entries.last().timestamp
}

/**
 * Stateful editing session for a rich-text document with local undo/redo, 750ms typing coalescing,
 * and transactions.
 */
public class RichText<T : Quilted<T>>(
    public val replicaId: String,
    initialState: RichTextCrdt<T> = RichTextCrdt.empty(),
    initialLamportClock: Long = 0L,
) {
    public constructor(
        replicaId: String,
        initialFugue: Fugue<RichTextItem>,
        initialAttributes: SpanAttributeMap<T> = SpanAttributeMap.empty(),
        initialLamportClock: Long = 0L,
    ) : this(
        replicaId = replicaId,
        initialState = RichTextCrdt(initialFugue, initialAttributes),
        initialLamportClock = initialLamportClock,
    )

    public var state: RichTextCrdt<T> = initialState
        private set

    public val sequence: Fugue<RichTextItem> get() = state.sequence
    public val fugue: Fugue<RichTextItem> get() = state.sequence
    public val attributes: SpanAttributeMap<T> get() = state.attributes
    public val fullSequence: Fugue<RichTextItem> get() = state.fullSequence
    public val deletions: ReversibleDeletions<FugueId> get() = state.deletions

    public val lamportClock: Long get() = state.lamport

    private val kuiltReplicaId: ReplicaId = ReplicaId(replicaId)

    private val undoStack: MutableList<RichTextUndoGroup<T>> = mutableListOf()
    private val redoStack: MutableList<RichTextUndoGroup<T>> = mutableListOf()
    private var activeGroup: MutableList<RichTextUndoEntry<T>> = mutableListOf()
    private var inTransaction: Boolean = false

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

    public fun transact(action: () -> Unit) {
        flushActiveGroup()
        inTransaction = true
        val preGroup = mutableListOf<RichTextUndoEntry<T>>()
        val originalActiveGroup = activeGroup
        activeGroup = preGroup
        try {
            action()
            if (preGroup.isNotEmpty()) {
                pushUndoGroup(RichTextUndoGroup(preGroup.toList()))
            }
        } finally {
            activeGroup = originalActiveGroup
            inTransaction = false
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
        if (inTransaction) {
            activeGroup.add(entry)
            return
        }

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
    public fun deletingReplicas(id: FugueId): Set<ReplicaId> = state.deletingReplicas(id)
    public fun isDeleted(id: FugueId): Boolean = state.isDeleted(id)
    public fun allDeletedIds(): Set<FugueId> = state.allDeletedIds()

    public fun visibleOps(): List<FugueOp.Insert<RichTextItem>> = state.visibleOps()

    public fun text(): String = state.text()
    public val length: Int get() = state.length
    public fun length(): Int = state.length
    @Deprecated("Use length instead", ReplaceWith("length"))
    public fun unicodeLength(): Int = state.length

    internal fun entityLength(): Int = state.entityLength()
    internal fun allItems(): List<RichTextItem> = state.allItems()
    internal fun visibleItems(): List<RichTextItem> = state.visibleItems()
    internal fun unicodeToEntityIndex(unicodeIndex: Int): Int = state.unicodeToEntityIndex(unicodeIndex)
    internal fun entityToUnicodeIndex(entityIndex: Int): Int = state.entityToUnicodeIndex(entityIndex)

    public fun charIdAt(index: Int): FugueId = state.charIdAt(index)
    public fun indexOf(id: FugueId): Int = state.indexOf(id)

    public fun spans(): List<SpanRange<T>> = state.spans()
    public fun spansAt(index: Int): List<SpanRange<T>> = state.spansAt(index)
    public fun span(spanId: SpanId): SpanRange<T>? = state.span(spanId)
    public fun span(spanId: String): SpanRange<T>? = state.span(spanId)

    public fun getPayload(spanId: SpanId): T? = state.getPayload(spanId)
    public fun getPayload(spanId: String): T? = state.getPayload(spanId)

    public fun getSpans(lamport: Long = 0L, peerId: PeerId = ""): List<RichTextSpan<T>> =
        state.getSpans(lamport, peerId)

    public fun getSpan(spanId: String, lamport: Long = 0L, peerId: PeerId = ""): RichTextSpan<T>? =
        state.getSpan(spanId, lamport, peerId)

    public fun richSpansAt(index: Int, lamport: Long = 0L, peerId: PeerId = ""): List<RichTextSpan<T>> =
        state.richSpansAt(index, lamport, peerId)

    public fun insertChar(index: Int, ch: Char): FugueId {
        val result = state.insertChar(kuiltReplicaId, index, ch)
        state = result.state

        recordEdit(
            RichTextUndoEntry(
                editType = RichTextEditType.INSERT_TEXT,
                fugueId = result.value,
                char = ch,
                index = index,
                timestamp = nowMs(),
            )
        )
        return result.value
    }

    public fun insertText(index: Int, text: String): List<FugueId> {
        val result = state.insertText(kuiltReplicaId, index, text)
        state = result.state

        for ((offset, ch) in text.withIndex()) {
            val opId = result.value[offset]
            recordEdit(
                RichTextUndoEntry(
                    editType = RichTextEditType.INSERT_TEXT,
                    fugueId = opId,
                    char = ch,
                    index = index + offset,
                    timestamp = nowMs(),
                )
            )
        }
        return result.value
    }

    public fun removeChar(index: Int): FugueId? {
        val char = text().getOrNull(index)
        val result = state.removeChar(kuiltReplicaId, index)
        if (result.value == null) return null
        state = result.state

        if (char != null) {
            recordEdit(
                RichTextUndoEntry(
                    editType = RichTextEditType.DELETE_TEXT,
                    fugueId = result.value,
                    char = char,
                    index = index,
                    timestamp = nowMs(),
                )
            )
        }
        return result.value
    }

    public fun deleteRange(start: Int, end: Int): List<FugueId> {
        val currentText = text()
        val s = start.coerceIn(0, currentText.length)
        val e = end.coerceIn(s, currentText.length)
        val removedChars = currentText.substring(s, e)

        val result = state.deleteRange(kuiltReplicaId, start, end)
        state = result.state

        for ((offset, ch) in removedChars.withIndex()) {
            val id = result.value.getOrNull(offset) ?: continue
            recordEdit(
                RichTextUndoEntry(
                    editType = RichTextEditType.DELETE_TEXT,
                    fugueId = id,
                    char = ch,
                    index = s,
                    timestamp = nowMs(),
                )
            )
        }
        return result.value
    }

    public fun insertAnchorPair(
        spanId: SpanId,
        start: Int,
        end: Int,
        payload: T,
        expand: ExpandBehavior = ExpandBehavior.Both,
    ): Pair<FugueId, FugueId> {
        val result = state.insertAnchorPair(
            replicaId = kuiltReplicaId,
            spanId = spanId,
            startIndex = start,
            endIndex = end,
            payload = payload,
            expand = expand,
        )
        state = result.state

        recordEdit(
            RichTextUndoEntry(
                editType = RichTextEditType.FORMAT_SPAN,
                fugueId = result.value.first,
                spanId = spanId,
                startAnchorId = result.value.first,
                endAnchorId = result.value.second,
                payload = payload,
                expand = expand,
                timestamp = nowMs(),
            )
        )
        return result.value
    }

    public fun insertAnchorPair(
        spanId: String,
        start: Int,
        end: Int,
        payload: T,
        expand: ExpandBehavior = ExpandBehavior.Both,
    ): Pair<FugueId, FugueId> =
        insertAnchorPair(SpanId(spanId), start, end, payload, expand)

    @Deprecated("Use start and end instead")
    public fun insertAnchorPair(
        spanId: SpanId,
        startUnicode: Int = 0,
        endUnicode: Int = 0,
        payload: T,
        expand: ExpandBehavior = ExpandBehavior.Both,
        @Suppress("UNUSED_PARAMETER") disambiguate: Boolean = true,
    ): Pair<FugueId, FugueId> =
        insertAnchorPair(spanId, start = startUnicode, end = endUnicode, payload = payload, expand = expand)

    @Deprecated("Use start and end instead")
    public fun insertAnchorPair(
        spanId: String,
        startUnicode: Int = 0,
        endUnicode: Int = 0,
        payload: T,
        expand: ExpandBehavior = ExpandBehavior.Both,
        @Suppress("UNUSED_PARAMETER") disambiguate: Boolean = true,
    ): Pair<FugueId, FugueId> =
        insertAnchorPair(SpanId(spanId), start = startUnicode, end = endUnicode, payload = payload, expand = expand)

    public fun removeAnchorPair(spanId: SpanId): Boolean {
        val existingPayload = state.attributes[spanId]
        val spans = state.spans()
        val spanRange = spans.firstOrNull { it.spanId == spanId }

        val result = state.deleteAnchorPair(kuiltReplicaId, spanId)
        if (!result.value) return false
        state = result.state

        recordEdit(
            RichTextUndoEntry(
                editType = RichTextEditType.UNFORMAT_SPAN,
                fugueId = spanRange?.startAnchorId ?: FugueId.HEAD,
                spanId = spanId,
                startAnchorId = spanRange?.startAnchorId,
                endAnchorId = spanRange?.endAnchorId,
                payload = existingPayload,
                expand = spanRange?.expand ?: ExpandBehavior.Both,
                timestamp = nowMs(),
            )
        )
        return true
    }

    public fun removeAnchorPair(spanId: String): Boolean =
        removeAnchorPair(SpanId(spanId))

    public fun deleteText(id: FugueId): Boolean {
        val result = state.deleteText(kuiltReplicaId, id)
        state = result.state
        return result.value
    }

    public fun deleteText(id: FugueId, peerId: PeerId = replicaId): Boolean {
        val result = state.deleteText(ReplicaId(peerId), id)
        state = result.state
        return result.value
    }

    public fun undeleteText(id: FugueId): Boolean {
        val result = state.undeleteText(kuiltReplicaId, id)
        state = result.state
        return result.value
    }

    public fun undeleteText(id: FugueId, peerId: PeerId = replicaId): Boolean {
        val result = state.undeleteText(ReplicaId(peerId), id)
        state = result.state
        return result.value
    }

    public fun deleteAnchorPair(spanId: SpanId): Boolean {
        val result = state.deleteAnchorPair(kuiltReplicaId, spanId)
        state = result.state
        return result.value
    }

    public fun deleteAnchorPair(spanId: String, peerId: PeerId = replicaId): Boolean {
        val result = state.deleteAnchorPair(ReplicaId(peerId), SpanId(spanId))
        state = result.state
        return result.value
    }

    public fun reviveAnchorPair(spanId: SpanId, payload: T? = null): Boolean {
        val result = state.reviveAnchorPair(kuiltReplicaId, spanId, payload)
        state = result.state
        return result.value
    }

    public fun reviveAnchorPair(spanId: String, payload: T? = null, peerId: PeerId = replicaId): Boolean {
        val result = state.reviveAnchorPair(ReplicaId(peerId), SpanId(spanId), payload)
        state = result.state
        return result.value
    }

    public fun updateSpanPayload(spanId: SpanId, newPayload: T): Boolean {
        val result = state.updateSpanPayload(kuiltReplicaId, spanId, newPayload)
        state = result.state
        return result.value
    }

    public fun updateSpanPayload(spanId: String, newPayload: T): Boolean =
        updateSpanPayload(SpanId(spanId), newPayload)

    public fun updateAnchorPayload(spanId: SpanId, newPayload: T): Boolean =
        updateSpanPayload(spanId, newPayload)

    public fun updateAnchorPayload(spanId: String, newPayload: T): Boolean =
        updateSpanPayload(SpanId(spanId), newPayload)

    public fun undo(): Boolean {
        flushActiveGroup()
        if (undoStack.isEmpty()) return false
        val group = undoStack.removeAt(undoStack.size - 1)
        redoStack.add(group)
        for (entry in group.entries.asReversed()) {
            when (entry.editType) {
                RichTextEditType.INSERT_TEXT -> deleteText(entry.fugueId)
                RichTextEditType.DELETE_TEXT -> undeleteText(entry.fugueId)
                RichTextEditType.FORMAT_SPAN -> deleteAnchorPair(entry.spanId ?: SpanId(""))
                RichTextEditType.UNFORMAT_SPAN -> reviveAnchorPair(entry.spanId ?: SpanId(""), entry.payload)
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
                RichTextEditType.INSERT_TEXT -> undeleteText(entry.fugueId)
                RichTextEditType.DELETE_TEXT -> deleteText(entry.fugueId)
                RichTextEditType.FORMAT_SPAN -> reviveAnchorPair(entry.spanId ?: SpanId(""), entry.payload)
                RichTextEditType.UNFORMAT_SPAN -> deleteAnchorPair(entry.spanId ?: SpanId(""))
            }
        }
        return true
    }

    public fun piece(other: RichTextCrdt<T>): Boolean {
        val merged = state.piece(other)
        val changed = merged != state
        state = merged
        return changed
    }

    public fun piece(other: RichText<T>): Boolean = piece(other.state)

    public fun applyPatch(patch: Patch<RichTextCrdt<T>>): Boolean = piece(patch.delta)

    public fun compact(stableCut: VersionVector, frontierMax: VersionVector, delivered: VersionVector): Boolean {
        val (compacted, patch) = state.compact(stableCut, frontierMax, delivered)
        if (patch == null) return false
        state = compacted
        return true
    }

    public fun apply(op: FugueOp<RichTextItem>): Boolean {
        val result = state.apply(op)
        state = result.state
        return result.value
    }

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    public fun encode(payloadSerializer: kotlinx.serialization.KSerializer<T>): ByteArray {
        return kotlinx.serialization.cbor.Cbor { ignoreUnknownKeys = true }.encodeToByteArray(
            RichTextCrdt.serializer(payloadSerializer),
            state,
        )
    }

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    public companion object {
        private val cbor = kotlinx.serialization.cbor.Cbor { ignoreUnknownKeys = true }

        public fun <T : Quilted<T>> of(
            replicaId: ReplicaId,
            initialState: RichTextCrdt<T> = RichTextCrdt.empty(),
            initialLamportClock: Long = 0L,
        ): RichText<T> = RichText(replicaId.value, initialState, initialLamportClock)

        public fun <T : Quilted<T>> decode(
            bytes: ByteArray,
            payloadSerializer: kotlinx.serialization.KSerializer<T>,
        ): RichTextCrdt<T> {
            return cbor.decodeFromByteArray(
                RichTextCrdt.serializer(payloadSerializer),
                bytes,
            )
        }

        public fun <T : Quilted<T>> fromBytes(
            replicaId: String,
            bytes: ByteArray,
            payloadSerializer: kotlinx.serialization.KSerializer<T>,
        ): RichText<T> {
            val state = decode(bytes, payloadSerializer)
            return RichText(replicaId, state)
        }

        public fun encodeOp(op: FugueOp<RichTextItem>): ByteArray {
            return cbor.encodeToByteArray(
                Fugue.opSerializer(RichTextItem.serializer()),
                op,
            )
        }

        public fun decodeOp(bytes: ByteArray): FugueOp<RichTextItem> {
            return cbor.decodeFromByteArray(
                Fugue.opSerializer(RichTextItem.serializer()),
                bytes,
            )
        }
    }
}
