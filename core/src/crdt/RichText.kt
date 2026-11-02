package io.github.ptitjes.lava.core.crdt

import io.github.ptitjes.lava.core.crdt.AttributeMap
import io.github.ptitjes.lava.core.crdt.NoBlock
import io.github.ptitjes.lava.core.crdt.fugue.ReversibleDeletions
import io.github.ptitjes.lava.core.crdt.rope.BTreeTextRope
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.crdt.span.RichTextItem
import io.github.ptitjes.lava.core.crdt.span.SpanAttributeMap
import io.github.ptitjes.lava.core.crdt.span.SpanId
import io.github.ptitjes.lava.core.crdt.span.SpanRange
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

private class RichTextRopeAdapter<T : Quilted<T>>(
    private val crdt: RichTextCrdt<T>,
) : RichTextRope<NoBlock, T> {
    private val textRope: BTreeTextRope by lazy {
        val charFugue = crdt.baseSequence.operations().fold(Fugue.empty<Char>()) { acc, op ->
            when (op) {
                is FugueOp.Insert -> {
                    val item = op.value
                    val ch = (item as? RichTextItem.Text)?.char ?: '\u0000'
                    acc.apply(FugueOp.Insert(op.id, ch, op.parent, op.side, op.rightOrigin))
                }
                is FugueOp.Remove -> acc.apply(FugueOp.Remove(op.id))
                is FugueOp.Compact -> acc.apply(op)
            }
        }
        val extraDeleted = crdt.baseSequence.operations()
            .filterIsInstance<FugueOp.Insert<RichTextItem>>()
            .filter { it.value !is RichTextItem.Text }
            .map { it.id }
            .toSet()
        var dels = crdt.deletions
        for (id in extraDeleted) {
            dels = dels.delete(ReplicaId("__zero__"), 1L, id).first
        }
        BTreeTextRope.fromBaseAndDeletions(charFugue, dels)
    }

    override val length: Int get() = textRope.length
    override val lineCount: Int get() = textRope.lineCount
    override val blockCount: Int get() = textRope.blockCount
    override fun get(index: Int): Char = textRope[index]
    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = textRope.subSequence(startIndex, endIndex)
    override fun text(range: IntRange): String = textRope.text(range)
    override fun indexToPosition(index: Int): Position = textRope.indexToPosition(index)
    override fun positionToIndex(position: Position): Int = textRope.positionToIndex(position)
    override fun lineRange(line: Int): IntRange = textRope.lineRange(line)
    override val blocks: List<BlockRange<NoBlock>>
        get() = textRope.blocks.map { BlockRange(it.id, it.blockIndex, it.charRange, it.lineRange, NoBlock) }
    override fun blockAt(blockIndex: Int): BlockRange<NoBlock> =
        textRope.blockAt(blockIndex).let { BlockRange(it.id, it.blockIndex, it.charRange, it.lineRange, NoBlock) }
    override fun blockAtIndex(index: Int): BlockRange<NoBlock> =
        textRope.blockAtIndex(index).let { BlockRange(it.id, it.blockIndex, it.charRange, it.lineRange, NoBlock) }
    override fun blockAtPosition(position: Position): BlockRange<NoBlock> =
        textRope.blockAtPosition(position).let { BlockRange(it.id, it.blockIndex, it.charRange, it.lineRange, NoBlock) }
    override fun blockById(blockId: BlockId): BlockRange<NoBlock>? =
        textRope.blockById(blockId)?.let { BlockRange(it.id, it.blockIndex, it.charRange, it.lineRange, NoBlock) }

    override val spans: List<SpanRange<T>> get() = crdt.spans()
    override fun spanById(spanId: SpanId): SpanRange<T>? = crdt.span(spanId)
    override fun spansAt(index: Int): List<SpanRange<T>> = crdt.spansAt(index)
    override fun spansAt(position: Position): List<SpanRange<T>> = crdt.spansAt(positionToIndex(position))
    override fun spansIn(range: IntRange): List<SpanRange<T>> =
        crdt.spans().filter { it.start <= range.last && it.end >= range.first }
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
) : Document<RichTextCrdt<T>, RichTextRope<NoBlock, T>, RichTextEditor<NoBlock, T>>(
    replicaId = replicaId,
    initialState = initialState,
    initialRope = RichTextRopeAdapter(initialState),
) {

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

    public val baseSequence: Fugue<RichTextItem> get() = currentState.baseSequence
    public val activeSequence: Fugue<RichTextItem> get() = currentState.activeSequence
    public val attributes: SpanAttributeMap<T> get() = currentState.attributes
    public val deletions: ReversibleDeletions<FugueId> get() = currentState.deletions

    public val lamportClock: Long get() = currentState.lamport

    private val undoManager: UndoManager<RichTextUndoEntry<T>, RichTextEditType> = UndoManager()

    override fun rebuildRope(newState: RichTextCrdt<T>): RichTextRope<NoBlock, T> =
        RichTextRopeAdapter(newState)

    override fun <R> edit(coalesce: Boolean, block: RichTextEditor<NoBlock, T>.() -> R): R {
        val editor = object : RichTextEditor<NoBlock, T>, RichTextRope<NoBlock, T> by currentRope {
            override fun insert(index: Int, text: CharSequence, bias: CaretBias) {
                insertText(index, text.toString())
            }
            override fun insert(position: Position, text: CharSequence, bias: CaretBias) {
                insertText(positionToIndex(position), text.toString())
            }
            override fun delete(range: IntRange) {
                if (!range.isEmpty()) deleteRange(range.first, range.last + 1)
            }
            override fun delete(position: Position, count: Int) {
                val start = positionToIndex(position)
                deleteRange(start, start + count)
            }
            override fun replace(range: IntRange, text: CharSequence, bias: CaretBias) {
                if (!range.isEmpty()) deleteRange(range.first, range.last + 1)
                if (text.isNotEmpty()) insertText(range.first, text.toString())
            }
            override fun splitBlock(index: Int, newBlockAttributes: NoBlock): BlockId {
                insertChar(index, '\n')
                return BlockId(currentState.charIdAt(index))
            }
            override fun splitBlock(position: Position, newBlockAttributes: NoBlock): BlockId =
                splitBlock(positionToIndex(position), newBlockAttributes)
            override fun joinBlock(blockId: BlockId): Boolean = false
            override fun updateBlock(blockId: BlockId, attributes: NoBlock): Boolean = true
            override fun addSpan(range: IntRange, attributes: T, expand: ExpandBehavior, spanId: SpanId): SpanId {
                insertAnchorPair(spanId, range.first, range.last + 1, attributes, expand)
                return spanId
            }
            override fun removeSpan(spanId: SpanId): Boolean = deleteAnchorPair(spanId)
            override fun updateSpan(spanId: SpanId, attributes: T): Boolean = updateSpanPayload(spanId, attributes)
        }
        return if (coalesce) {
            editor.block()
        } else {
            undoManager.transact { editor.block() }
        }
    }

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

    override fun text(): String = currentState.text()
    override val length: Int get() = currentState.length
    public fun length(): Int = currentState.length

    internal fun entityLength(): Int = currentState.entityLength()
    internal fun allItems(): List<RichTextItem> = currentState.allItems()
    internal fun visibleItems(): List<RichTextItem> = currentState.visibleItems()
    internal fun unicodeToEntityIndex(unicodeIndex: Int): Int = currentState.unicodeToEntityIndex(unicodeIndex)
    internal fun entityToUnicodeIndex(entityIndex: Int): Int = currentState.entityToUnicodeIndex(entityIndex)

    public fun spans(): List<SpanRange<T>> = currentState.spans()
    public fun spansAt(index: Int): List<SpanRange<T>> = currentState.spansAt(index)
    public fun span(spanId: SpanId): SpanRange<T>? = currentState.span(spanId)

    public fun getPayload(spanId: SpanId): T? = currentState.getPayload(spanId)

    public fun deletingPeers(id: FugueId): Set<ReplicaId> = currentState.deletingPeers(id)

    public fun insertChar(index: Int, ch: Char) {
        val priorState = currentState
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

    public fun deleteChar(index: Int) {
        if (index < 0 || index >= length) return
        val ch = text().getOrNull(index) ?: return
        val charId = currentState.charIdAt(index)
        val priorState = currentState
        val result = priorState.deleteChar(replicaId, index)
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
                deleteChar(s)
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
        val priorState = currentState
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

    public fun deleteAnchorPair(spanId: SpanId): Boolean {
        val existingPayload = currentState.attributes[spanId]
        val priorState = currentState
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

    public fun updateSpanPayload(spanId: SpanId, newPayload: T): Boolean {
        val priorState = currentState
        val result = priorState.updateSpanPayload(replicaId, spanId, newPayload)
        if (!result.value) return false
        updateLocalState(result.state, result.patch)
        return true
    }

    override fun undo(): Boolean {
        var accumulatedPatch = Patch(RichTextCrdt.empty<T>())
        var modified = false

        val success = undoManager.undo { entry ->
            when (entry.editType) {
                RichTextEditType.INSERT_TEXT -> {
                    val id = entry.fugueId ?: return@undo
                    val result = currentState.deleteText(replicaId, id)
                    _stateFlow.value = result.state
                    accumulatedPatch = Patch(accumulatedPatch.delta.piece(result.patch.delta))
                    modified = true
                }
                RichTextEditType.DELETE_TEXT -> {
                    val id = entry.fugueId ?: return@undo
                    val result = currentState.undeleteText(replicaId, id)
                    _stateFlow.value = result.state
                    accumulatedPatch = Patch(accumulatedPatch.delta.piece(result.patch.delta))
                    modified = true
                }
                RichTextEditType.FORMAT_SPAN -> {
                    val sId = entry.spanId ?: return@undo
                    val result = currentState.deleteAnchorPair(replicaId, sId)
                    _stateFlow.value = result.state
                    accumulatedPatch = Patch(accumulatedPatch.delta.piece(result.patch.delta))
                    modified = true
                }
                RichTextEditType.UNFORMAT_SPAN -> {
                    val sId = entry.spanId ?: return@undo
                    val result = currentState.reviveAnchorPair(replicaId, sId, entry.payload)
                    _stateFlow.value = result.state
                    accumulatedPatch = Patch(accumulatedPatch.delta.piece(result.patch.delta))
                    modified = true
                }
            }
        }

        if (success && modified) {
            setRopeSnapshot(rebuildRope(currentState))
            _patches.tryEmit(accumulatedPatch)
            _mutations.tryEmit(currentState)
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
                    val result = currentState.undeleteText(replicaId, id)
                    _stateFlow.value = result.state
                    accumulatedPatch = Patch(accumulatedPatch.delta.piece(result.patch.delta))
                    modified = true
                }
                RichTextEditType.DELETE_TEXT -> {
                    val id = entry.fugueId ?: return@redo
                    val result = currentState.deleteText(replicaId, id)
                    _stateFlow.value = result.state
                    accumulatedPatch = Patch(accumulatedPatch.delta.piece(result.patch.delta))
                    modified = true
                }
                RichTextEditType.FORMAT_SPAN -> {
                    val sId = entry.spanId ?: return@redo
                    val result = currentState.reviveAnchorPair(replicaId, sId, entry.payload)
                    _stateFlow.value = result.state
                    accumulatedPatch = Patch(accumulatedPatch.delta.piece(result.patch.delta))
                    modified = true
                }
                RichTextEditType.UNFORMAT_SPAN -> {
                    val sId = entry.spanId ?: return@redo
                    val result = currentState.deleteAnchorPair(replicaId, sId)
                    _stateFlow.value = result.state
                    accumulatedPatch = Patch(accumulatedPatch.delta.piece(result.patch.delta))
                    modified = true
                }
            }
        }

        if (success && modified) {
            setRopeSnapshot(rebuildRope(currentState))
            _patches.tryEmit(accumulatedPatch)
            _mutations.tryEmit(currentState)
        }

        return success
    }

    public fun piece(other: RichText<T>): Boolean = piece(other.currentState)

    public fun compact(stableCut: VersionVector, frontierMax: VersionVector, delivered: VersionVector): Boolean {
        val (compacted, patch) = currentState.compact(stableCut, frontierMax, delivered)
        if (patch == null) return false
        _stateFlow.value = compacted
        setRopeSnapshot(rebuildRope(compacted))
        _mutations.tryEmit(compacted)
        return true
    }

    public fun apply(op: FugueOp<RichTextItem>): Boolean {
        val priorState = currentState
        val result = priorState.apply(op)
        if (!result.value) return false
        _stateFlow.value = result.state
        setRopeSnapshot(rebuildRope(result.state))
        _mutations.tryEmit(result.state)
        return true
    }

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    public fun encode(payloadSerializer: kotlinx.serialization.KSerializer<T>): ByteArray {
        return kotlinx.serialization.cbor.Cbor { ignoreUnknownKeys = true }.encodeToByteArray(
            RichTextCrdt.serializer(payloadSerializer),
            currentState,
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
            replicaId: ReplicaId,
            bytes: ByteArray,
            payloadSerializer: kotlinx.serialization.KSerializer<T>,
        ): RichText<T> {
            val state = decode(bytes, payloadSerializer)
            return RichText(replicaId, state)
        }

        public fun <T : Quilted<T>> fromBytes(
            replicaId: String,
            bytes: ByteArray,
            payloadSerializer: kotlinx.serialization.KSerializer<T>,
        ): RichText<T> = fromBytes(ReplicaId(replicaId), bytes, payloadSerializer)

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
