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
    public val fugueId: FugueId? = null,
    public val char: Char? = null,
    public val spanId: SpanId? = null,
    public val payload: T? = null,
    override val index: Int,
    override val timestamp: Long,
) : UndoOperation<RichTextEditType> {
    override val kind: RichTextEditType get() = editType
    override val text: String? get() = char?.toString()
}

/**
 * Stateful editing session for a rich-text document with local undo/redo,
 * 750ms typing coalescing, punctuation boundary breaks, and transactions.
 *
 * Extends [Document] and encapsulates all [FugueId] references so only visible
 * character coordinates (`0..length`) and [SpanId] are exposed on public signatures.
 */
public class RichText<T : Quilted<T>>(
    replicaId: ReplicaId,
    initialState: RichTextCrdt<T> = RichTextCrdt.empty(),
    initialLamportClock: Long = 0L,
    private val clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) : Document<RichTextCrdt<T>>(replicaId, initialState) {

    public constructor(
        replicaId: String,
        initialState: RichTextCrdt<T> = RichTextCrdt.empty(),
        initialLamportClock: Long = 0L,
    ) : this(ReplicaId(replicaId), initialState, initialLamportClock)

    public constructor(
        replicaId: String,
        initialFugue: Fugue<RichTextItem>,
        initialAttributes: SpanAttributeMap<T> = SpanAttributeMap.empty(),
        initialLamportClock: Long = 0L,
    ) : this(
        replicaId = ReplicaId(replicaId),
        initialState = RichTextCrdt(initialFugue, initialAttributes),
        initialLamportClock = initialLamportClock,
    )

    public val sequence: Fugue<RichTextItem> get() = state.sequence
    public val fugue: Fugue<RichTextItem> get() = state.sequence
    public val attributes: SpanAttributeMap<T> get() = state.attributes
    public val fullSequence: Fugue<RichTextItem> get() = state.fullSequence
    public val deletions: ReversibleDeletions<FugueId> get() = state.deletions

    public val lamportClock: Long get() = state.lamport

    private val undoManager: UndoManager<RichTextUndoEntry<T>, RichTextEditType> = UndoManager()

    public fun undoStackDepth(): Int = undoManager.undoStackDepth()
    public fun redoStackDepth(): Int = undoManager.redoStackDepth()

    override fun canUndo(): Boolean = undoManager.canUndo()
    override fun canRedo(): Boolean = undoManager.canRedo()

    override fun flushActiveGroup() {
        undoManager.flushActiveGroup()
    }

    override fun <R> transact(block: () -> R): R = undoManager.transact(block)

    public fun transact(action: () -> Unit) {
        undoManager.transact(action)
    }

    override fun text(): String = state.text()
    override val length: Int get() = state.length
    public fun length(): Int = state.length

    @Deprecated("Use length instead", ReplaceWith("length"))
    public fun unicodeLength(): Int = state.length

    internal fun entityLength(): Int = state.entityLength()
    internal fun allItems(): List<RichTextItem> = state.allItems()
    internal fun visibleItems(): List<RichTextItem> = state.visibleItems()
    internal fun unicodeToEntityIndex(unicodeIndex: Int): Int = state.unicodeToEntityIndex(unicodeIndex)
    internal fun entityToUnicodeIndex(entityIndex: Int): Int = state.entityToUnicodeIndex(entityIndex)

    public fun spans(): List<SpanRange<T>> = state.spans()
    public fun spansAt(index: Int): List<SpanRange<T>> = state.spansAt(index)
    public fun span(spanId: SpanId): SpanRange<T>? = state.span(spanId)
    public fun span(spanId: String): SpanRange<T>? = state.span(spanId)

    public fun getPayload(spanId: SpanId): T? = state.getPayload(spanId)
    public fun getPayload(spanId: String): T? = state.getPayload(spanId)

    public fun getSpans(lamport: Long = 0L, peerId: String = ""): List<RichTextSpan<T>> =
        state.getSpans(lamport, peerId)

    public fun getSpan(spanId: String, lamport: Long = 0L, peerId: String = ""): RichTextSpan<T>? =
        state.getSpan(spanId, lamport, peerId)

    public fun richSpansAt(index: Int, lamport: Long = 0L, peerId: String = ""): List<RichTextSpan<T>> =
        state.richSpansAt(index, lamport, peerId)

    public fun insertChar(index: Int, ch: Char) {
        val priorState = state
        val result = priorState.insertChar(replicaId, index, ch)
        updateLocalState(result.state, result.patch)

        undoManager.record(
            RichTextUndoEntry(
                editType = RichTextEditType.INSERT_TEXT,
                fugueId = result.value,
                char = ch,
                index = index,
                timestamp = clock(),
            )
        )
    }

    public fun insertText(index: Int, text: String) {
        if (text.isEmpty()) return
        for ((offset, ch) in text.withIndex()) {
            insertChar(index + offset, ch)
        }
    }

    public fun removeChar(index: Int) {
        if (index < 0 || index >= length) return
        val ch = text().getOrNull(index) ?: return
        val charId = state.charIdAt(index)
        val priorState = state
        val result = priorState.removeChar(replicaId, index)
        if (result.value == null) return
        updateLocalState(result.state, result.patch)

        undoManager.record(
            RichTextUndoEntry(
                editType = RichTextEditType.DELETE_TEXT,
                fugueId = charId,
                char = ch,
                index = index,
                timestamp = clock(),
            )
        )
    }

    public fun deleteRange(start: Int, end: Int) {
        val s = start.coerceIn(0, length)
        val e = end.coerceIn(s, length)
        if (s == e) return
        transact {
            for (i in (e - 1) downTo s) {
                removeChar(s)
            }
        }
    }

    public fun insertAnchorPair(
        spanId: SpanId,
        start: Int,
        end: Int,
        payload: T,
        expand: ExpandBehavior = ExpandBehavior.Both,
    ) {
        val priorState = state
        val result = priorState.insertAnchorPair(
            replicaId = replicaId,
            spanId = spanId,
            startIndex = start,
            endIndex = end,
            payload = payload,
            expand = expand,
        )
        updateLocalState(result.state, result.patch)

        undoManager.record(
            RichTextUndoEntry(
                editType = RichTextEditType.FORMAT_SPAN,
                spanId = spanId,
                payload = payload,
                index = start,
                timestamp = clock(),
            )
        )
    }

    public fun insertAnchorPair(
        spanId: String,
        start: Int,
        end: Int,
        payload: T,
        expand: ExpandBehavior = ExpandBehavior.Both,
    ) {
        insertAnchorPair(SpanId(spanId), start, end, payload, expand)
    }

    @Deprecated("Use start and end instead")
    public fun insertAnchorPair(
        spanId: SpanId,
        startUnicode: Int = 0,
        endUnicode: Int = 0,
        payload: T,
        expand: ExpandBehavior = ExpandBehavior.Both,
        @Suppress("UNUSED_PARAMETER") disambiguate: Boolean = true,
    ) {
        insertAnchorPair(spanId, start = startUnicode, end = endUnicode, payload = payload, expand = expand)
    }

    @Deprecated("Use start and end instead")
    public fun insertAnchorPair(
        spanId: String,
        startUnicode: Int = 0,
        endUnicode: Int = 0,
        payload: T,
        expand: ExpandBehavior = ExpandBehavior.Both,
        @Suppress("UNUSED_PARAMETER") disambiguate: Boolean = true,
    ) {
        insertAnchorPair(SpanId(spanId), start = startUnicode, end = endUnicode, payload = payload, expand = expand)
    }

    public fun removeAnchorPair(spanId: SpanId): Boolean {
        val existingPayload = state.attributes[spanId]
        val priorState = state
        val result = priorState.deleteAnchorPair(replicaId, spanId)
        if (!result.value) return false
        updateLocalState(result.state, result.patch)

        undoManager.record(
            RichTextUndoEntry(
                editType = RichTextEditType.UNFORMAT_SPAN,
                spanId = spanId,
                payload = existingPayload,
                index = -1,
                timestamp = clock(),
            )
        )
        return true
    }

    public fun removeAnchorPair(spanId: String): Boolean =
        removeAnchorPair(SpanId(spanId))

    public fun updateSpanPayload(spanId: SpanId, newPayload: T): Boolean {
        val priorState = state
        val result = priorState.updateSpanPayload(replicaId, spanId, newPayload)
        if (!result.value) return false
        updateLocalState(result.state, result.patch)
        return true
    }

    public fun updateSpanPayload(spanId: String, newPayload: T): Boolean =
        updateSpanPayload(SpanId(spanId), newPayload)

    public fun updateAnchorPayload(spanId: SpanId, newPayload: T): Boolean =
        updateSpanPayload(spanId, newPayload)

    public fun updateAnchorPayload(spanId: String, newPayload: T): Boolean =
        updateSpanPayload(SpanId(spanId), newPayload)

    override fun undo(): Boolean {
        var accumulatedPatch = Patch(RichTextCrdt.empty<T>())
        var modified = false

        val success = undoManager.undo { entry ->
            when (entry.editType) {
                RichTextEditType.INSERT_TEXT -> {
                    val id = entry.fugueId ?: return@undo
                    val result = state.deleteText(replicaId, id)
                    _stateFlow.value = result.state
                    accumulatedPatch = Patch(accumulatedPatch.delta.piece(result.patch.delta))
                    modified = true
                }
                RichTextEditType.DELETE_TEXT -> {
                    val id = entry.fugueId ?: return@undo
                    val result = state.undeleteText(replicaId, id)
                    _stateFlow.value = result.state
                    accumulatedPatch = Patch(accumulatedPatch.delta.piece(result.patch.delta))
                    modified = true
                }
                RichTextEditType.FORMAT_SPAN -> {
                    val sId = entry.spanId ?: return@undo
                    val result = state.deleteAnchorPair(replicaId, sId)
                    _stateFlow.value = result.state
                    accumulatedPatch = Patch(accumulatedPatch.delta.piece(result.patch.delta))
                    modified = true
                }
                RichTextEditType.UNFORMAT_SPAN -> {
                    val sId = entry.spanId ?: return@undo
                    val result = state.reviveAnchorPair(replicaId, sId, entry.payload)
                    _stateFlow.value = result.state
                    accumulatedPatch = Patch(accumulatedPatch.delta.piece(result.patch.delta))
                    modified = true
                }
            }
        }

        if (success && modified) {
            _patches.tryEmit(accumulatedPatch)
            _mutations.tryEmit(state)
        }

        return success
    }

    override fun redo(): Boolean {
        var accumulatedPatch = Patch(RichTextCrdt.empty<T>())
        var modified = false

        val success = undoManager.redo { entry ->
            when (entry.editType) {
                RichTextEditType.INSERT_TEXT -> {
                    val id = entry.fugueId ?: return@redo
                    val result = state.undeleteText(replicaId, id)
                    _stateFlow.value = result.state
                    accumulatedPatch = Patch(accumulatedPatch.delta.piece(result.patch.delta))
                    modified = true
                }
                RichTextEditType.DELETE_TEXT -> {
                    val id = entry.fugueId ?: return@redo
                    val result = state.deleteText(replicaId, id)
                    _stateFlow.value = result.state
                    accumulatedPatch = Patch(accumulatedPatch.delta.piece(result.patch.delta))
                    modified = true
                }
                RichTextEditType.FORMAT_SPAN -> {
                    val sId = entry.spanId ?: return@redo
                    val result = state.reviveAnchorPair(replicaId, sId, entry.payload)
                    _stateFlow.value = result.state
                    accumulatedPatch = Patch(accumulatedPatch.delta.piece(result.patch.delta))
                    modified = true
                }
                RichTextEditType.UNFORMAT_SPAN -> {
                    val sId = entry.spanId ?: return@redo
                    val result = state.deleteAnchorPair(replicaId, sId)
                    _stateFlow.value = result.state
                    accumulatedPatch = Patch(accumulatedPatch.delta.piece(result.patch.delta))
                    modified = true
                }
            }
        }

        if (success && modified) {
            _patches.tryEmit(accumulatedPatch)
            _mutations.tryEmit(state)
        }

        return success
    }

    public fun piece(other: RichText<T>): Boolean = piece(other.state)

    public fun compact(stableCut: VersionVector, frontierMax: VersionVector, delivered: VersionVector): Boolean {
        val (compacted, patch) = state.compact(stableCut, frontierMax, delivered)
        if (patch == null) return false
        _stateFlow.value = compacted
        _mutations.tryEmit(compacted)
        return true
    }

    public fun apply(op: FugueOp<RichTextItem>): Boolean {
        val priorState = state
        val result = priorState.apply(op)
        if (!result.value) return false
        _stateFlow.value = result.state
        _mutations.tryEmit(result.state)
        return true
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
        ): RichText<T> = RichText(replicaId, initialState, initialLamportClock)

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
