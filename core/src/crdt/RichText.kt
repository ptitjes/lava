package io.github.ptitjes.lava.core.crdt

import io.github.ptitjes.lava.core.crdt.block.BlockAttributeMap
import io.github.ptitjes.lava.core.crdt.block.BlockAttributes
import io.github.ptitjes.lava.core.crdt.block.WrapperId
import io.github.ptitjes.lava.core.crdt.block.WrapperProjection
import io.github.ptitjes.lava.core.crdt.fugue.ReversibleDeletions
import io.github.ptitjes.lava.core.crdt.rope.BTreeRichTextRope
import io.github.ptitjes.lava.core.crdt.span.AnchorType
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.crdt.span.RichTextItem
import io.github.ptitjes.lava.core.crdt.span.SpanAttributeMap
import io.github.ptitjes.lava.core.crdt.span.SpanId
import io.github.ptitjes.lava.core.crdt.span.SpanRange
import kotlinx.serialization.KSerializer
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

public typealias CompositeRichTextState<Block, Span> = RichTextCrdt<Block, Span>

public enum class RichTextEditType {
    INSERT_TEXT,
    DELETE_TEXT,
    SPLIT_BLOCK,
    JOIN_BLOCK,
    UPDATE_BLOCK,
    FORMAT_SPAN,
    UNFORMAT_SPAN,
    UPDATE_SPAN,
}

public data class RichTextUndoEntry<Block : Quilted<Block>, Span : Quilted<Span>>(
    public val editType: RichTextEditType,
    public val fugueId: FugueId? = null,
    public val markerId: FugueId? = null,
    public val char: Char? = null,
    public val blockId: BlockId? = null,
    public val previousBlockAttributes: Block? = null,
    public val newBlockAttributes: Block? = null,
    public val spanId: SpanId? = null,
    public val previousSpanAttributes: Span? = null,
    public val newSpanAttributes: Span? = null,
    override val index: Int,
    override val timestamp: Long,
) : UndoOperation<RichTextEditType> {
    public val payload: Span? get() = newSpanAttributes ?: previousSpanAttributes
    override val kind: RichTextEditType get() = editType
    override val text: String? get() = char?.toString()
}

/**
 * Stateful editing session for a rich-text document with block and inline span attributes,
 * backed by [RichTextCrdt]`<Block, Span>` and a persistent [RichTextRope]`<Block, Span>`,
 * with local undo/redo, 750ms typing coalescing, punctuation boundary breaks, and
 * transactional [edit] lambdas.
 *
 * Extends [Document] and encapsulates all [FugueId] references so only visible character
 * coordinates (`0..length`), [Position] `(line, column)`, [BlockId], and [SpanId] are exposed
 * on public signatures.
 */
public class RichText<Block : Quilted<Block>, Span : Quilted<Span>>(
    replicaId: ReplicaId,
    initialState: RichTextCrdt<Block, Span> = RichTextCrdt.empty(),
    public val defaultBlockAttributes: Block,
    initialLamportClock: Long = 0L,
    private val clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) : Document<RichTextCrdt<Block, Span>, RichTextRope<Block, Span>, RichTextEditor<Block, Span>>(
    replicaId = replicaId,
    initialState = initialState,
    initialRope = BTreeRichTextRope.fromCrdt(initialState, defaultBlockAttributes),
) {

    public constructor(
        replicaId: String,
        initialState: RichTextCrdt<Block, Span> = RichTextCrdt.empty(),
        defaultBlockAttributes: Block,
        initialLamportClock: Long = 0L,
    ) : this(ReplicaId(replicaId), initialState, defaultBlockAttributes, initialLamportClock)

    public constructor(
        replicaId: String,
        defaultBlockAttributes: Block,
        clock: () -> Long,
    ) : this(
        replicaId = ReplicaId(replicaId),
        initialState = RichTextCrdt.empty(),
        defaultBlockAttributes = defaultBlockAttributes,
        initialLamportClock = 0L,
        clock = clock,
    )

    public constructor(
        replicaId: String,
        initialFugue: Fugue<RichTextItem>,
        defaultBlockAttributes: Block,
        initialBlockAttributes: BlockAttributeMap<Block> = BlockAttributeMap.empty(),
        initialSpanAttributes: SpanAttributeMap<Span> = SpanAttributeMap.empty(),
        initialLamportClock: Long = 0L,
    ) : this(
        replicaId = ReplicaId(replicaId),
        initialState = RichTextCrdt(
            baseSequence = initialFugue,
            blockAttributes = initialBlockAttributes,
            spanAttributes = initialSpanAttributes,
        ),
        defaultBlockAttributes = defaultBlockAttributes,
        initialLamportClock = initialLamportClock,
    )

    public val baseSequence: Fugue<RichTextItem> get() = currentState.baseSequence
    public val blockAttributes: BlockAttributeMap<Block> get() = currentState.blockAttributes
    public val spanAttributes: SpanAttributeMap<Span> get() = currentState.spanAttributes
    public val attributes: SpanAttributeMap<Span> get() = currentState.spanAttributes
    public val deletions: ReversibleDeletions<FugueId> get() = currentState.deletions

    public var lamportClock: Long = maxOf(initialLamportClock, initialState.maxLamport())
        private set

    private val undoManager: UndoManager<RichTextUndoEntry<Block, Span>, RichTextEditType> = UndoManager()

    private var activeTransaction: RichTextEditorTransaction? = null

    private val currentBTreeRope: BTreeRichTextRope<Block, Span>
        get() = currentRope as BTreeRichTextRope<Block, Span>

    override fun rebuildRope(newState: RichTextCrdt<Block, Span>): RichTextRope<Block, Span> =
        BTreeRichTextRope.fromCrdt(newState, defaultBlockAttributes)

    override fun piece(remoteState: RichTextCrdt<Block, Span>): Boolean {
        val changed = super.piece(remoteState)
        if (changed) {
            lamportClock = maxOf(lamportClock, currentState.maxLamport())
        }
        return changed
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

    override fun text(): String = currentRope.text()
    override val length: Int get() = currentRope.length
    public fun length(): Int = currentRope.length

    internal fun entityLength(): Int = currentBTreeRope.entityCount
    internal fun allItems(): List<RichTextItem> = currentState.allItems()
    internal fun visibleItems(): List<RichTextItem> = currentState.visibleItems()
    internal fun unicodeToEntityIndex(unicodeIndex: Int): Int =
        currentBTreeRope.resolveSpanStartEntityIndex(unicodeIndex)
    internal fun entityToUnicodeIndex(entityIndex: Int): Int =
        currentBTreeRope.entityIndexToCharIndex(entityIndex)

    public val blocks: List<BlockRange<Block>> get() = currentRope.blocks
    public fun blockAt(blockIndex: Int): BlockRange<Block> = currentRope.blockAt(blockIndex)
    public fun blockAtIndex(index: Int): BlockRange<Block> = currentRope.blockAtIndex(index)
    public fun blockAtPosition(position: Position): BlockRange<Block> = currentRope.blockAtPosition(position)
    public fun blockById(blockId: BlockId): BlockRange<Block>? = currentRope.blockById(blockId)

    public fun spans(): List<SpanRange<Span>> = currentRope.spans
    public fun spansAt(index: Int): List<SpanRange<Span>> = currentRope.spansAt(index)
    public fun spansAt(position: Position): List<SpanRange<Span>> = currentRope.spansAt(position)
    public fun spansIn(range: IntRange): List<SpanRange<Span>> = currentRope.spansIn(range)
    public fun span(spanId: SpanId): SpanRange<Span>? = currentRope.spanById(spanId)
    public fun spanById(spanId: SpanId): SpanRange<Span>? = currentRope.spanById(spanId)

    public fun getPayload(spanId: SpanId): Span? =
        if (currentRope.spanById(spanId) != null) currentState.spanAttributes[spanId] else null

    public fun getBlockAttributes(blockId: BlockId): Block? =
        currentRope.blockById(blockId)?.attributes

    public fun deletingPeers(id: FugueId): Set<ReplicaId> = currentState.deletingPeers(id)

    /**
     * Execute a transactional edit block against [RichTextEditor]`<Block, Span>`.
     *
     * Emits a single coalesced [Patch]`<RichTextCrdt<Block, Span>>` and updated [RichTextRope] snapshot upon completion.
     * Single-character typing/deletion edits with `coalesce = true` coalesce across calls within the 750ms
     * typing window and punctuation boundaries; multi-operation or structural edits (or `coalesce = false`)
     * form an atomic [UndoGroup].
     */
    override fun <T> edit(coalesce: Boolean, block: RichTextEditor<Block, Span>.() -> T): T {
        val existingTx = activeTransaction
        if (existingTx != null) {
            if (!coalesce) {
                existingTx.forceAtomicGroup = true
            }
            return existingTx.block()
        }

        val tx = RichTextEditorTransaction(
            initialState = currentState,
            initialRope = currentBTreeRope,
            forceAtomicGroup = !coalesce,
        )
        activeTransaction = tx
        return try {
            val result = tx.block()
            tx.commit()
            result
        } finally {
            activeTransaction = null
        }
    }

    private inner class RichTextEditorTransaction(
        initialState: RichTextCrdt<Block, Span>,
        initialRope: BTreeRichTextRope<Block, Span>,
        var forceAtomicGroup: Boolean,
    ) : RichTextEditor<Block, Span> {
        var workingState: RichTextCrdt<Block, Span> = initialState
        var workingRope: BTreeRichTextRope<Block, Span> = initialRope
        var accumulatedDeltaBase: Fugue<RichTextItem> = Fugue.empty()
        var accumulatedDeltaBlockAttrs: BlockAttributeMap<Block> = BlockAttributeMap.empty()
        var accumulatedDeltaSpanAttrs: SpanAttributeMap<Span> = SpanAttributeMap.empty()
        var accumulatedDeltaDeletions: ReversibleDeletions<FugueId> = ReversibleDeletions.empty()
        val recordedEntries: ArrayList<RichTextUndoEntry<Block, Span>> = ArrayList()
        var editorMethodCallCount: Int = 0

        override val length: Int get() = workingRope.length
        override val lineCount: Int get() = workingRope.lineCount
        override val blockCount: Int get() = workingRope.blockCount
        override fun get(index: Int): Char = workingRope[index]
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
            workingRope.subSequence(startIndex, endIndex)
        override fun text(range: IntRange): String = workingRope.text(range)
        override fun indexToPosition(index: Int): Position = workingRope.indexToPosition(index)
        override fun positionToIndex(position: Position): Int = workingRope.positionToIndex(position)
        override fun lineRange(line: Int): IntRange = workingRope.lineRange(line)
        override val blocks: List<BlockRange<Block>> get() = workingRope.blocks
        override fun blockAt(blockIndex: Int): BlockRange<Block> = workingRope.blockAt(blockIndex)
        override fun blockAtIndex(index: Int): BlockRange<Block> = workingRope.blockAtIndex(index)
        override fun blockAtPosition(position: Position): BlockRange<Block> = workingRope.blockAtPosition(position)
        override fun blockById(blockId: BlockId): BlockRange<Block>? = workingRope.blockById(blockId)
        override val spans: List<SpanRange<Span>> get() = workingRope.spans
        override fun spanById(spanId: SpanId): SpanRange<Span>? = workingRope.spanById(spanId)
        override fun spansAt(index: Int): List<SpanRange<Span>> = workingRope.spansAt(index)
        override fun spansAt(position: Position): List<SpanRange<Span>> = workingRope.spansAt(position)
        override fun spansIn(range: IntRange): List<SpanRange<Span>> = workingRope.spansIn(range)

        override fun insert(index: Int, text: CharSequence, bias: CaretBias) {
            require(index in 0..length) { "Index $index out of bounds for length $length" }
            editorMethodCallCount++
            if (text.isEmpty()) return

            val startEntityIdx = workingRope.resolveInsertEntityIndex(index, bias)
            val ts = clock()
            if (text.length == 1) {
                val ch = text[0]
                val res = workingState.insertChar(replicaId, startEntityIdx, ch)
                workingState = res.state
                workingRope = workingRope.insertEntity(
                    entityIndex = startEntityIdx,
                    id = res.value,
                    item = RichTextItem.Text(ch),
                    deleted = false,
                )
                accumulatedDeltaBase = accumulatedDeltaBase.piece(res.patch.delta.baseSequence)
                recordedEntries.add(
                    RichTextUndoEntry(
                        editType = RichTextEditType.INSERT_TEXT,
                        fugueId = res.value,
                        char = ch,
                        index = index,
                        timestamp = ts,
                    ),
                )
            } else {
                val res = workingState.insertText(replicaId, startEntityIdx, text)
                workingState = res.state
                val batch = ArrayList<Triple<FugueId, RichTextItem, Boolean>>(text.length)
                for (i in text.indices) {
                    val ch = text[i]
                    val id = res.value[i]
                    batch.add(Triple(id, RichTextItem.Text(ch), false))
                    recordedEntries.add(
                        RichTextUndoEntry(
                            editType = RichTextEditType.INSERT_TEXT,
                            fugueId = id,
                            char = ch,
                            index = index + i,
                            timestamp = ts,
                        ),
                    )
                }
                workingRope = workingRope.insertEntities(startEntityIdx, batch)
                accumulatedDeltaBase = accumulatedDeltaBase.piece(res.patch.delta.baseSequence)
            }
        }

        override fun insert(position: Position, text: CharSequence, bias: CaretBias) {
            val idx = workingRope.positionToIndex(position)
            insert(idx, text, bias)
        }

        override fun delete(range: IntRange) {
            editorMethodCallCount++
            if (range.isEmpty()) {
                require(range.first in 0..length) { "Range $range out of bounds for length $length" }
                return
            }
            val start = range.first
            val endExclusive = range.last + 1
            require(start >= 0 && endExclusive <= length && start <= endExclusive) {
                "Range $range out of bounds for length $length"
            }
            val count = endExclusive - start
            val ts = clock()
            // Delete from right to left so character index of remaining items stays `start + offset`
            for (offset in (count - 1) downTo 0) {
                val charIdx = start + offset
                val entityIdx = workingRope.charIndexToEntityIndex(charIdx)
                val entity = workingRope.tree[entityIdx]
                val ch = (entity.item as? RichTextItem.Text)?.char ?: continue

                // Check if this character is a block-splitting '\n' followed by an active BlockMarker
                val activeMarkerId = findActiveBlockMarkerIdForNewline(entity.id)
                if (activeMarkerId != null) {
                    val blockId = BlockId(entity.id)
                    val prevAttrs = workingState.blockAttributes[blockId]
                    val res = workingState.deleteBlockBreak(replicaId, blockId, activeMarkerId)
                    workingState = res.state
                    workingRope = workingRope
                        .setEntityDeletedAt(entityIdx, true)
                        .setEntityDeleted(activeMarkerId, true)
                    accumulatedDeltaDeletions = accumulatedDeltaDeletions.piece(res.patch.delta.deletions)
                    recordedEntries.add(
                        RichTextUndoEntry(
                            editType = RichTextEditType.JOIN_BLOCK,
                            fugueId = entity.id,
                            markerId = activeMarkerId,
                            char = '\n',
                            blockId = blockId,
                            previousBlockAttributes = prevAttrs,
                            index = charIdx,
                            timestamp = ts,
                        ),
                    )
                } else {
                    val res = workingState.deleteById(replicaId, entity.id)
                    workingState = res.state
                    workingRope = workingRope.setEntityDeletedAt(entityIdx, true)
                    accumulatedDeltaDeletions = accumulatedDeltaDeletions.piece(res.patch.delta.deletions)
                    recordedEntries.add(
                        RichTextUndoEntry(
                            editType = RichTextEditType.DELETE_TEXT,
                            fugueId = entity.id,
                            char = ch,
                            index = charIdx,
                            timestamp = ts,
                        ),
                    )
                }
            }
        }

        override fun delete(position: Position, count: Int) {
            require(count >= 0) { "Delete count must be non-negative, got $count" }
            val start = workingRope.positionToIndex(position)
            if (count == 0) {
                editorMethodCallCount++
                return
            }
            require(start + count <= length) {
                "Delete count $count at $position (index $start) exceeds length $length"
            }
            delete(start..<(start + count))
        }

        override fun replace(range: IntRange, text: CharSequence, bias: CaretBias) {
            forceAtomicGroup = true
            if (!range.isEmpty()) {
                delete(range)
            } else {
                require(range.first in 0..length) { "Range $range out of bounds for length $length" }
            }
            if (text.isNotEmpty()) {
                insert(range.first, text, bias)
            }
        }

        override fun splitBlock(index: Int, newBlockAttributes: Block): BlockId {
            require(index in 0..length) { "Index $index out of bounds for length $length" }
            editorMethodCallCount++
            forceAtomicGroup = true

            val sourceBlock = workingRope.blockAtIndex(index)
            val entityIdx = workingRope.resolveInsertEntityIndex(index, CaretBias.Right)
            val ts = clock()

            val res = workingState.insertBlockBreak(replicaId, entityIdx, newBlockAttributes)
            val (newBlockId, nlId, markerId) = res.value
            workingState = res.state
            workingRope = workingRope
                .insertEntity(entityIdx, nlId, RichTextItem.Text('\n'), deleted = false)
                .insertEntity(entityIdx + 1, markerId, RichTextItem.BlockMarker, deleted = false)
                .withBlockAttributes(newBlockId, workingState.blockAttributes[newBlockId] ?: newBlockAttributes)
            accumulatedDeltaBase = accumulatedDeltaBase.piece(res.patch.delta.baseSequence)
            accumulatedDeltaBlockAttrs = accumulatedDeltaBlockAttrs.piece(res.patch.delta.blockAttributes)

            recordedEntries.add(
                RichTextUndoEntry(
                    editType = RichTextEditType.SPLIT_BLOCK,
                    fugueId = nlId,
                    markerId = markerId,
                    char = '\n',
                    blockId = newBlockId,
                    newBlockAttributes = workingState.blockAttributes[newBlockId] ?: newBlockAttributes,
                    index = index,
                    timestamp = ts,
                ),
            )

            // If Block is BlockAttributes and the new block mints a new WrapperId at any depth d
            // (splitting a multi-block wrapper container where sourceBlock had w1 at depth d and
            // newBlockAttributes has w2 != w1 at depth d), update contiguous trailing continuation
            // blocks from w1 to w2 in the same transaction.
            val srcBlockAttrs = sourceBlock.attributes as? BlockAttributes
            val newBlockAttrsTyped = (workingState.blockAttributes[newBlockId] ?: newBlockAttributes) as? BlockAttributes
            if (srcBlockAttrs != null && newBlockAttrsTyped != null) {
                rebindTrailingContinuationBlocksOnSplit(
                    sourceBlockIndex = sourceBlock.blockIndex,
                    sourceAttrs = srcBlockAttrs,
                    newBlockAttrs = newBlockAttrsTyped,
                    timestamp = ts,
                )
            }

            return newBlockId
        }

        override fun splitBlock(position: Position, newBlockAttributes: Block): BlockId {
            val idx = workingRope.positionToIndex(position)
            return splitBlock(idx, newBlockAttributes)
        }

        @Suppress("UNCHECKED_CAST")
        private fun rebindTrailingContinuationBlocksOnSplit(
            sourceBlockIndex: Int,
            sourceAttrs: BlockAttributes,
            newBlockAttrs: BlockAttributes,
            timestamp: Long,
        ) {
            val trailingStartBlockIndex = sourceBlockIndex + 2
            val currentBlocks = workingRope.blocks
            if (trailingStartBlockIndex >= currentBlocks.size) return

            val minDepth = minOf(sourceAttrs.wrappers.size, newBlockAttrs.wrappers.size)
            for (depth in 0 until minDepth) {
                val oldWrapperId = sourceAttrs.wrappers[depth].id
                val newWrapperId = newBlockAttrs.wrappers[depth].id
                if (oldWrapperId != newWrapperId) {
                    val blockPairs = workingRope.blocks.map { it.id to (it.attributes as BlockAttributes) }
                    val nextLamp = maxOf(workingState.maxLamport(), sourceAttrs.lamport, newBlockAttrs.lamport) + 1L
                    val updates = WrapperProjection.rebindTrailingContiguousWrappers(
                        blocks = blockPairs,
                        startBlockIndex = trailingStartBlockIndex,
                        depth = depth,
                        oldWrapperId = oldWrapperId,
                        newWrapperId = newWrapperId,
                        lamport = nextLamp,
                        replicaId = replicaId,
                    )
                    for ((trailingBlockId, updatedAttrs) in updates) {
                        val typedUpdated = updatedAttrs as Block
                        applyBlockAttributeUpdateInternal(
                            blockId = trailingBlockId,
                            attributes = typedUpdated,
                            timestamp = timestamp,
                        )
                    }
                }
            }
        }

        override fun joinBlock(blockId: BlockId): Boolean {
            editorMethodCallCount++
            forceAtomicGroup = true
            if (blockId == BlockId.HEAD) return false
            val blockRange = workingRope.blockById(blockId) ?: return false
            val markerEntityIdx = workingRope.blockMarkerEntityIndexByBlockId[blockId] ?: return false
            val markerEntity = workingRope.tree[markerEntityIdx]
            if (!markerEntity.isActiveBlockMarker || markerEntity.precedingNewlineId != blockId.id) {
                return false
            }

            val prevAttrs = workingState.blockAttributes[blockId] ?: blockRange.attributes
            val newlineCharIdx = (blockRange.charRange.first - 1).coerceAtLeast(0)
            val res = workingState.deleteBlockBreak(replicaId, blockId, markerEntity.id)
            if (!res.value) return false

            workingState = res.state
            workingRope = workingRope
                .setEntityDeleted(blockId.id, true)
                .setEntityDeleted(markerEntity.id, true)
            accumulatedDeltaDeletions = accumulatedDeltaDeletions.piece(res.patch.delta.deletions)

            recordedEntries.add(
                RichTextUndoEntry(
                    editType = RichTextEditType.JOIN_BLOCK,
                    fugueId = blockId.id,
                    markerId = markerEntity.id,
                    char = '\n',
                    blockId = blockId,
                    previousBlockAttributes = prevAttrs,
                    index = newlineCharIdx,
                    timestamp = clock(),
                ),
            )
            return true
        }

        override fun updateBlock(blockId: BlockId, attributes: Block): Boolean {
            editorMethodCallCount++
            forceAtomicGroup = true
            if (workingRope.blockById(blockId) == null) return false
            return applyBlockAttributeUpdateInternal(blockId, attributes, clock())
        }

        @Suppress("UNCHECKED_CAST")
        private fun applyBlockAttributeUpdateInternal(
            blockId: BlockId,
            attributes: Block,
            timestamp: Long,
        ): Boolean {
            val previousAttrs = workingState.blockAttributes[blockId] ?: defaultBlockAttributes
            val effectiveNewAttrs: Block = if (attributes is BlockAttributes && previousAttrs is BlockAttributes) {
                val targetLamport = maxOf(workingState.maxLamport(), previousAttrs.lamport, attributes.lamport) + 1L
                val stampedKind = if (attributes.kind != previousAttrs.kind || attributes.kindRegister.lamport <= previousAttrs.kindRegister.lamport) {
                    LWWRegister(attributes.kind, targetLamport, replicaId)
                } else {
                    attributes.kindRegister
                }
                val stampedWrappers = if (attributes.wrappers != previousAttrs.wrappers || attributes.wrappersRegister.lamport <= previousAttrs.wrappersRegister.lamport) {
                    LWWRegister(attributes.wrappers, targetLamport, replicaId)
                } else {
                    attributes.wrappersRegister
                }
                BlockAttributes(
                    kindRegister = stampedKind,
                    wrappersRegister = stampedWrappers,
                ) as Block
            } else {
                attributes
            }

            val res = workingState.updateBlock(replicaId, blockId, effectiveNewAttrs)
            if (!res.value) return false
            workingState = res.state
            val mergedAttr = workingState.blockAttributes[blockId] ?: effectiveNewAttrs
            workingRope = workingRope.withBlockAttributes(blockId, mergedAttr)
            accumulatedDeltaBlockAttrs = accumulatedDeltaBlockAttrs.piece(res.patch.delta.blockAttributes)

            recordedEntries.add(
                RichTextUndoEntry(
                    editType = RichTextEditType.UPDATE_BLOCK,
                    blockId = blockId,
                    previousBlockAttributes = previousAttrs,
                    newBlockAttributes = mergedAttr,
                    index = -1,
                    timestamp = timestamp,
                ),
            )
            return true
        }

        override fun addSpan(
            range: IntRange,
            attributes: Span,
            expand: ExpandBehavior,
            spanId: SpanId,
        ): SpanId {
            editorMethodCallCount++
            forceAtomicGroup = true
            val startChar = range.first
            val endExclusiveChar = if (range.isEmpty()) range.first else range.last + 1
            require(startChar in 0..length && endExclusiveChar in startChar..length) {
                "Span range $range out of bounds for length $length"
            }

            val (startEntityIdx, endEntityIdx) = workingRope.resolveSpanEntityRange(range, expand)
            val res = workingState.insertAnchorPair(
                replicaId = replicaId,
                spanId = spanId,
                startEntityIndex = startEntityIdx,
                endEntityIndex = endEntityIdx,
                payload = attributes,
                expand = expand,
            )
            val (startAnchorId, endAnchorId) = res.value
            workingState = res.state
            val mergedPayload = workingState.spanAttributes[spanId] ?: attributes
            // Note: insertAnchorPair inserts End at endEntityIdx first, then Start at startEntityIdx
            workingRope = workingRope
                .insertEntity(endEntityIdx, endAnchorId, RichTextItem.Anchor(spanId, AnchorType.End, expand), deleted = false)
                .insertEntity(startEntityIdx, startAnchorId, RichTextItem.Anchor(spanId, AnchorType.Start, expand), deleted = false)
                .withSpanAttributes(spanId, mergedPayload)

            accumulatedDeltaBase = accumulatedDeltaBase.piece(res.patch.delta.baseSequence)
            accumulatedDeltaSpanAttrs = accumulatedDeltaSpanAttrs.piece(res.patch.delta.spanAttributes)

            recordedEntries.add(
                RichTextUndoEntry(
                    editType = RichTextEditType.FORMAT_SPAN,
                    spanId = spanId,
                    newSpanAttributes = mergedPayload,
                    index = startChar,
                    timestamp = clock(),
                ),
            )
            return spanId
        }

        override fun removeSpan(spanId: SpanId): Boolean {
            editorMethodCallCount++
            forceAtomicGroup = true
            val existingPayload = workingState.spanAttributes[spanId]
            val anchorPair = workingRope.spanAnchorsById[spanId]
            val res = workingState.deleteAnchorPair(replicaId, spanId)
            if (!res.value) return false

            workingState = res.state
            if (anchorPair != null) {
                for (id in anchorPair.startIds) {
                    workingRope = workingRope.setEntityDeleted(id, workingState.isDeleted(id))
                }
                for (id in anchorPair.endIds) {
                    workingRope = workingRope.setEntityDeleted(id, workingState.isDeleted(id))
                }
            }
            accumulatedDeltaDeletions = accumulatedDeltaDeletions.piece(res.patch.delta.deletions)

            recordedEntries.add(
                RichTextUndoEntry(
                    editType = RichTextEditType.UNFORMAT_SPAN,
                    spanId = spanId,
                    previousSpanAttributes = existingPayload,
                    index = -1,
                    timestamp = clock(),
                ),
            )
            return true
        }

        override fun updateSpan(spanId: SpanId, attributes: Span): Boolean {
            editorMethodCallCount++
            forceAtomicGroup = true
            val previousPayload = workingState.spanAttributes[spanId]
            val res = workingState.updateSpan(replicaId, spanId, attributes)
            if (!res.value) return false

            workingState = res.state
            val mergedPayload = workingState.spanAttributes[spanId] ?: attributes
            workingRope = workingRope.withSpanAttributes(spanId, mergedPayload)
            accumulatedDeltaSpanAttrs = accumulatedDeltaSpanAttrs.piece(res.patch.delta.spanAttributes)

            recordedEntries.add(
                RichTextUndoEntry(
                    editType = RichTextEditType.UPDATE_SPAN,
                    spanId = spanId,
                    previousSpanAttributes = previousPayload,
                    newSpanAttributes = mergedPayload,
                    index = -1,
                    timestamp = clock(),
                ),
            )
            return true
        }

        private fun findActiveBlockMarkerIdForNewline(newlineId: FugueId): FugueId? {
            val blockId = BlockId(newlineId)
            val markerIdx = workingRope.blockMarkerEntityIndexByBlockId[blockId] ?: return null
            if (markerIdx !in 0 until workingRope.tree.size) return null
            val markerEntity = workingRope.tree[markerIdx]
            return if (markerEntity.isActiveBlockMarker && markerEntity.precedingNewlineId == newlineId) {
                markerEntity.id
            } else {
                null
            }
        }

        fun commit() {
            if (recordedEntries.isEmpty()) return
            lamportClock = maxOf(lamportClock, workingState.maxLamport())
            val patch = Patch(
                RichTextCrdt(
                    baseSequence = accumulatedDeltaBase,
                    blockAttributes = accumulatedDeltaBlockAttrs,
                    spanAttributes = accumulatedDeltaSpanAttrs,
                    deletions = accumulatedDeltaDeletions,
                ),
            )
            updateLocalState(workingState, workingRope, patch)

            val hasStructuralOrFormattingEntry = recordedEntries.any {
                it.editType != RichTextEditType.INSERT_TEXT && it.editType != RichTextEditType.DELETE_TEXT
            }
            val shouldGroupAtomically =
                forceAtomicGroup ||
                    editorMethodCallCount > 1 ||
                    recordedEntries.size > 1 ||
                    hasStructuralOrFormattingEntry
            if (shouldGroupAtomically) {
                undoManager.transact {
                    for (entry in recordedEntries) {
                        undoManager.record(entry)
                    }
                }
            } else {
                undoManager.record(recordedEntries[0])
            }
        }
    }

    // -------------------------------------------------------------------------
    // Convenience Methods Delegating to Transactional edit { ... }
    // -------------------------------------------------------------------------

    public fun insertChar(index: Int, ch: Char, bias: CaretBias = CaretBias.Right) {
        edit(coalesce = true) {
            insert(index, ch.toString(), bias)
        }
    }

    public fun insertText(index: Int, text: CharSequence, bias: CaretBias = CaretBias.Right) {
        if (text.isEmpty()) return
        edit(coalesce = true) {
            insert(index, text, bias)
        }
    }

    public fun deleteChar(index: Int) {
        if (index < 0 || index >= length) return
        edit(coalesce = true) {
            delete(index..index)
        }
    }

    public fun deleteRange(start: Int, end: Int) {
        val s = start.coerceIn(0, length)
        val e = end.coerceIn(s, length)
        if (s == e) return
        edit(coalesce = false) {
            delete(s..<e)
        }
    }

    public fun splitBlock(index: Int, newBlockAttributes: Block): BlockId =
        edit(coalesce = false) {
            splitBlock(index, newBlockAttributes)
        }

    public fun splitBlock(position: Position, newBlockAttributes: Block): BlockId =
        edit(coalesce = false) {
            splitBlock(position, newBlockAttributes)
        }

    public fun joinBlock(blockId: BlockId): Boolean =
        edit(coalesce = false) {
            joinBlock(blockId)
        }

    public fun updateBlock(blockId: BlockId, attributes: Block): Boolean =
        edit(coalesce = false) {
            updateBlock(blockId, attributes)
        }

    public fun insertAnchorPair(
        spanId: SpanId,
        start: Int,
        end: Int,
        payload: Span,
        expand: ExpandBehavior = ExpandBehavior.Both,
    ) {
        val s = start.coerceIn(0, length)
        val e = end.coerceIn(s, length)
        val range = if (s == e) s..<s else s..<e
        edit(coalesce = false) {
            addSpan(range = range, attributes = payload, expand = expand, spanId = spanId)
        }
    }

    public fun addSpan(
        range: IntRange,
        attributes: Span,
        expand: ExpandBehavior = ExpandBehavior.Both,
        spanId: SpanId = SpanId.random(),
    ): SpanId = edit(coalesce = false) {
        addSpan(range, attributes, expand, spanId)
    }

    public fun deleteAnchorPair(spanId: SpanId): Boolean =
        edit(coalesce = false) {
            removeSpan(spanId)
        }

    public fun removeSpan(spanId: SpanId): Boolean =
        edit(coalesce = false) {
            removeSpan(spanId)
        }

    public fun updateSpanPayload(spanId: SpanId, newPayload: Span): Boolean =
        edit(coalesce = false) {
            updateSpan(spanId, newPayload)
        }

    public fun updateSpan(spanId: SpanId, attributes: Span): Boolean =
        edit(coalesce = false) {
            updateSpan(spanId, attributes)
        }

    // -------------------------------------------------------------------------
    // Undo & Redo (O(log N) incremental rope updates)
    // -------------------------------------------------------------------------

    @Suppress("UNCHECKED_CAST")
    override fun undo(): Boolean {
        var workingState = currentState
        var workingRope = currentBTreeRope
        var accumulatedBlockAttrs = BlockAttributeMap.empty<Block>()
        var accumulatedSpanAttrs = SpanAttributeMap.empty<Span>()
        var accumulatedDeletions = ReversibleDeletions.empty<FugueId>()
        var modified = false

        val success = undoManager.undo { entry ->
            when (entry.editType) {
                RichTextEditType.INSERT_TEXT -> {
                    val id = entry.fugueId ?: return@undo
                    val result = workingState.deleteById(replicaId, id)
                    workingState = result.state
                    workingRope = workingRope.setEntityDeleted(id, workingState.isDeleted(id))
                    accumulatedDeletions = accumulatedDeletions.piece(result.patch.delta.deletions)
                    lamportClock = maxOf(lamportClock, workingState.maxLamport())
                    modified = true
                }
                RichTextEditType.DELETE_TEXT -> {
                    val id = entry.fugueId ?: return@undo
                    val result = workingState.undeleteById(replicaId, id)
                    workingState = result.state
                    workingRope = workingRope.setEntityDeleted(id, workingState.isDeleted(id))
                    accumulatedDeletions = accumulatedDeletions.piece(result.patch.delta.deletions)
                    lamportClock = maxOf(lamportClock, workingState.maxLamport())
                    modified = true
                }
                RichTextEditType.SPLIT_BLOCK -> {
                    val bId = entry.blockId ?: return@undo
                    val mId = entry.markerId ?: return@undo
                    val result = workingState.deleteBlockBreak(replicaId, bId, mId)
                    workingState = result.state
                    workingRope = workingRope
                        .setEntityDeleted(bId.id, workingState.isDeleted(bId.id))
                        .setEntityDeleted(mId, workingState.isDeleted(mId))
                    accumulatedDeletions = accumulatedDeletions.piece(result.patch.delta.deletions)
                    lamportClock = maxOf(lamportClock, workingState.maxLamport())
                    modified = true
                }
                RichTextEditType.JOIN_BLOCK -> {
                    val bId = entry.blockId ?: return@undo
                    val mId = entry.markerId ?: return@undo
                    val result = workingState.undeleteBlockBreak(replicaId, bId, mId, entry.previousBlockAttributes)
                    workingState = result.state
                    workingRope = workingRope
                        .setEntityDeleted(bId.id, workingState.isDeleted(bId.id))
                        .setEntityDeleted(mId, workingState.isDeleted(mId))
                    val restoredAttr = workingState.blockAttributes[bId] ?: entry.previousBlockAttributes
                    if (restoredAttr != null) {
                        workingRope = workingRope.withBlockAttributes(bId, restoredAttr)
                    }
                    accumulatedBlockAttrs = accumulatedBlockAttrs.piece(result.patch.delta.blockAttributes)
                    accumulatedDeletions = accumulatedDeletions.piece(result.patch.delta.deletions)
                    lamportClock = maxOf(lamportClock, workingState.maxLamport())
                    modified = true
                }
                RichTextEditType.UPDATE_BLOCK -> {
                    val bId = entry.blockId ?: return@undo
                    val prevAttr = entry.previousBlockAttributes
                    val restoredAttr: Block? = if (prevAttr is BlockAttributes) {
                        val currentAttr = workingState.blockAttributes[bId] as? BlockAttributes
                        val nextLamp = maxOf(
                            workingState.maxLamport(),
                            currentAttr?.lamport ?: 0L,
                            prevAttr.lamport,
                        ) + 1L
                        BlockAttributes(
                            kind = prevAttr.kind,
                            wrappers = prevAttr.wrappers,
                            lamport = nextLamp,
                            replicaId = replicaId,
                        ) as Block
                    } else {
                        prevAttr
                    }
                    val result = workingState.setBlock(bId, restoredAttr)
                    workingState = result.state
                    workingRope = workingRope.withBlockAttributes(bId, restoredAttr ?: defaultBlockAttributes)
                    accumulatedBlockAttrs = accumulatedBlockAttrs.piece(result.patch.delta.blockAttributes)
                    modified = true
                }
                RichTextEditType.FORMAT_SPAN -> {
                    val sId = entry.spanId ?: return@undo
                    val anchorPair = workingRope.spanAnchorsById[sId]
                    val result = workingState.deleteAnchorPair(replicaId, sId)
                    workingState = result.state
                    if (anchorPair != null) {
                        for (id in anchorPair.startIds) {
                            workingRope = workingRope.setEntityDeleted(id, workingState.isDeleted(id))
                        }
                        for (id in anchorPair.endIds) {
                            workingRope = workingRope.setEntityDeleted(id, workingState.isDeleted(id))
                        }
                    }
                    accumulatedDeletions = accumulatedDeletions.piece(result.patch.delta.deletions)
                    lamportClock = maxOf(lamportClock, workingState.maxLamport())
                    modified = true
                }
                RichTextEditType.UNFORMAT_SPAN -> {
                    val sId = entry.spanId ?: return@undo
                    val anchorPair = workingRope.spanAnchorsById[sId]
                    val result = workingState.reviveAnchorPair(replicaId, sId, entry.previousSpanAttributes)
                    workingState = result.state
                    if (anchorPair != null) {
                        for (id in anchorPair.startIds) {
                            workingRope = workingRope.setEntityDeleted(id, workingState.isDeleted(id))
                        }
                        for (id in anchorPair.endIds) {
                            workingRope = workingRope.setEntityDeleted(id, workingState.isDeleted(id))
                        }
                    }
                    val restoredSpan = workingState.spanAttributes[sId] ?: entry.previousSpanAttributes
                    if (restoredSpan != null) {
                        workingRope = workingRope.withSpanAttributes(sId, restoredSpan)
                    }
                    accumulatedSpanAttrs = accumulatedSpanAttrs.piece(result.patch.delta.spanAttributes)
                    accumulatedDeletions = accumulatedDeletions.piece(result.patch.delta.deletions)
                    lamportClock = maxOf(lamportClock, workingState.maxLamport())
                    modified = true
                }
                RichTextEditType.UPDATE_SPAN -> {
                    val sId = entry.spanId ?: return@undo
                    val prevSpan = entry.previousSpanAttributes
                    val result = workingState.setSpan(sId, prevSpan)
                    workingState = result.state
                    workingRope = if (prevSpan != null) {
                        workingRope.withSpanAttributes(sId, prevSpan)
                    } else {
                        workingRope.withSpanAttributesMap(workingRope.spanAttributes - sId)
                    }
                    accumulatedSpanAttrs = accumulatedSpanAttrs.piece(result.patch.delta.spanAttributes)
                    modified = true
                }
            }
        }

        if (success && modified) {
            val accumulatedPatch = Patch(
                RichTextCrdt(
                    baseSequence = Fugue.empty(),
                    blockAttributes = accumulatedBlockAttrs,
                    spanAttributes = accumulatedSpanAttrs,
                    deletions = accumulatedDeletions,
                ),
            )
            updateLocalState(workingState, workingRope, accumulatedPatch)
        }

        return success
    }

    @Suppress("UNCHECKED_CAST")
    override fun redo(): Boolean {
        var workingState = currentState
        var workingRope = currentBTreeRope
        var accumulatedBlockAttrs = BlockAttributeMap.empty<Block>()
        var accumulatedSpanAttrs = SpanAttributeMap.empty<Span>()
        var accumulatedDeletions = ReversibleDeletions.empty<FugueId>()
        var modified = false

        val success = undoManager.redo { entry ->
            when (entry.editType) {
                RichTextEditType.INSERT_TEXT -> {
                    val id = entry.fugueId ?: return@redo
                    val result = workingState.undeleteById(replicaId, id)
                    workingState = result.state
                    workingRope = workingRope.setEntityDeleted(id, workingState.isDeleted(id))
                    accumulatedDeletions = accumulatedDeletions.piece(result.patch.delta.deletions)
                    lamportClock = maxOf(lamportClock, workingState.maxLamport())
                    modified = true
                }
                RichTextEditType.DELETE_TEXT -> {
                    val id = entry.fugueId ?: return@redo
                    val result = workingState.deleteById(replicaId, id)
                    workingState = result.state
                    workingRope = workingRope.setEntityDeleted(id, workingState.isDeleted(id))
                    accumulatedDeletions = accumulatedDeletions.piece(result.patch.delta.deletions)
                    lamportClock = maxOf(lamportClock, workingState.maxLamport())
                    modified = true
                }
                RichTextEditType.SPLIT_BLOCK -> {
                    val bId = entry.blockId ?: return@redo
                    val mId = entry.markerId ?: return@redo
                    val result = workingState.undeleteBlockBreak(replicaId, bId, mId, entry.newBlockAttributes)
                    workingState = result.state
                    workingRope = workingRope
                        .setEntityDeleted(bId.id, workingState.isDeleted(bId.id))
                        .setEntityDeleted(mId, workingState.isDeleted(mId))
                    val restoredAttr = workingState.blockAttributes[bId] ?: entry.newBlockAttributes
                    if (restoredAttr != null) {
                        workingRope = workingRope.withBlockAttributes(bId, restoredAttr)
                    }
                    accumulatedBlockAttrs = accumulatedBlockAttrs.piece(result.patch.delta.blockAttributes)
                    accumulatedDeletions = accumulatedDeletions.piece(result.patch.delta.deletions)
                    lamportClock = maxOf(lamportClock, workingState.maxLamport())
                    modified = true
                }
                RichTextEditType.JOIN_BLOCK -> {
                    val bId = entry.blockId ?: return@redo
                    val mId = entry.markerId ?: return@redo
                    val result = workingState.deleteBlockBreak(replicaId, bId, mId)
                    workingState = result.state
                    workingRope = workingRope
                        .setEntityDeleted(bId.id, workingState.isDeleted(bId.id))
                        .setEntityDeleted(mId, workingState.isDeleted(mId))
                    accumulatedDeletions = accumulatedDeletions.piece(result.patch.delta.deletions)
                    lamportClock = maxOf(lamportClock, workingState.maxLamport())
                    modified = true
                }
                RichTextEditType.UPDATE_BLOCK -> {
                    val bId = entry.blockId ?: return@redo
                    val newAttr = entry.newBlockAttributes
                    val restoredAttr: Block? = if (newAttr is BlockAttributes) {
                        val currentAttr = workingState.blockAttributes[bId] as? BlockAttributes
                        val nextLamp = maxOf(
                            workingState.maxLamport(),
                            currentAttr?.lamport ?: 0L,
                            newAttr.lamport,
                        ) + 1L
                        BlockAttributes(
                            kind = newAttr.kind,
                            wrappers = newAttr.wrappers,
                            lamport = nextLamp,
                            replicaId = replicaId,
                        ) as Block
                    } else {
                        newAttr
                    }
                    val result = workingState.setBlock(bId, restoredAttr)
                    workingState = result.state
                    workingRope = workingRope.withBlockAttributes(bId, restoredAttr ?: defaultBlockAttributes)
                    accumulatedBlockAttrs = accumulatedBlockAttrs.piece(result.patch.delta.blockAttributes)
                    modified = true
                }
                RichTextEditType.FORMAT_SPAN -> {
                    val sId = entry.spanId ?: return@redo
                    val anchorPair = workingRope.spanAnchorsById[sId]
                    val result = workingState.reviveAnchorPair(replicaId, sId, entry.newSpanAttributes)
                    workingState = result.state
                    if (anchorPair != null) {
                        for (id in anchorPair.startIds) {
                            workingRope = workingRope.setEntityDeleted(id, workingState.isDeleted(id))
                        }
                        for (id in anchorPair.endIds) {
                            workingRope = workingRope.setEntityDeleted(id, workingState.isDeleted(id))
                        }
                    }
                    val restoredSpan = workingState.spanAttributes[sId] ?: entry.newSpanAttributes
                    if (restoredSpan != null) {
                        workingRope = workingRope.withSpanAttributes(sId, restoredSpan)
                    }
                    accumulatedSpanAttrs = accumulatedSpanAttrs.piece(result.patch.delta.spanAttributes)
                    accumulatedDeletions = accumulatedDeletions.piece(result.patch.delta.deletions)
                    lamportClock = maxOf(lamportClock, workingState.maxLamport())
                    modified = true
                }
                RichTextEditType.UNFORMAT_SPAN -> {
                    val sId = entry.spanId ?: return@redo
                    val anchorPair = workingRope.spanAnchorsById[sId]
                    val result = workingState.deleteAnchorPair(replicaId, sId)
                    workingState = result.state
                    if (anchorPair != null) {
                        for (id in anchorPair.startIds) {
                            workingRope = workingRope.setEntityDeleted(id, workingState.isDeleted(id))
                        }
                        for (id in anchorPair.endIds) {
                            workingRope = workingRope.setEntityDeleted(id, workingState.isDeleted(id))
                        }
                    }
                    accumulatedDeletions = accumulatedDeletions.piece(result.patch.delta.deletions)
                    lamportClock = maxOf(lamportClock, workingState.maxLamport())
                    modified = true
                }
                RichTextEditType.UPDATE_SPAN -> {
                    val sId = entry.spanId ?: return@redo
                    val newSpan = entry.newSpanAttributes
                    val result = workingState.setSpan(sId, newSpan)
                    workingState = result.state
                    workingRope = if (newSpan != null) {
                        workingRope.withSpanAttributes(sId, newSpan)
                    } else {
                        workingRope.withSpanAttributesMap(workingRope.spanAttributes - sId)
                    }
                    accumulatedSpanAttrs = accumulatedSpanAttrs.piece(result.patch.delta.spanAttributes)
                    modified = true
                }
            }
        }

        if (success && modified) {
            val accumulatedPatch = Patch(
                RichTextCrdt(
                    baseSequence = Fugue.empty(),
                    blockAttributes = accumulatedBlockAttrs,
                    spanAttributes = accumulatedSpanAttrs,
                    deletions = accumulatedDeletions,
                ),
            )
            updateLocalState(workingState, workingRope, accumulatedPatch)
        }

        return success
    }

    public fun piece(other: RichText<Block, Span>): Boolean = piece(other.currentState)

    public fun compact(stableCut: VersionVector, frontierMax: VersionVector, delivered: VersionVector): Boolean {
        val (compacted, patch) = currentState.compact(stableCut, frontierMax, delivered)
        if (patch == null) return false
        _stateFlow.value = compacted
        setRopeSnapshot(rebuildRope(compacted))
        _mutations.tryEmit(compacted)
        lamportClock = maxOf(lamportClock, currentState.maxLamport())
        return true
    }

    public fun apply(op: FugueOp<RichTextItem>): Boolean {
        val priorState = currentState
        val result = priorState.apply(op)
        if (!result.value) return false
        _stateFlow.value = result.state
        setRopeSnapshot(rebuildRope(result.state))
        _mutations.tryEmit(result.state)
        lamportClock = maxOf(lamportClock, currentState.maxLamport())
        return true
    }

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    public fun encode(
        blockSerializer: KSerializer<Block>,
        spanSerializer: KSerializer<Span>,
    ): ByteArray {
        return kotlinx.serialization.cbor.Cbor { ignoreUnknownKeys = true }.encodeToByteArray(
            RichTextCrdt.serializer(blockSerializer, spanSerializer),
            currentState,
        )
    }

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    public companion object {
        private val cbor = kotlinx.serialization.cbor.Cbor { ignoreUnknownKeys = true }

        @kotlin.jvm.JvmName("ofNoBlock")
        public operator fun <Span : Quilted<Span>> invoke(
            replicaId: ReplicaId,
            initialState: RichTextCrdt<NoBlock, Span> = RichTextCrdt.empty(),
            initialLamportClock: Long = 0L,
            clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
        ): RichText<NoBlock, Span> = RichText(
            replicaId = replicaId,
            initialState = initialState,
            defaultBlockAttributes = NoBlock,
            initialLamportClock = initialLamportClock,
            clock = clock,
        )

        @kotlin.jvm.JvmName("ofNoBlockString")
        public operator fun <Span : Quilted<Span>> invoke(
            replicaId: String,
            initialState: RichTextCrdt<NoBlock, Span> = RichTextCrdt.empty(),
            initialLamportClock: Long = 0L,
            clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
        ): RichText<NoBlock, Span> = RichText(
            replicaId = ReplicaId(replicaId),
            initialState = initialState,
            defaultBlockAttributes = NoBlock,
            initialLamportClock = initialLamportClock,
            clock = clock,
        )

        @kotlin.jvm.JvmName("ofNoBlockFugue")
        public operator fun <Span : Quilted<Span>> invoke(
            replicaId: String,
            initialFugue: Fugue<RichTextItem>,
            initialAttributes: SpanAttributeMap<Span> = SpanAttributeMap.empty(),
            initialLamportClock: Long = 0L,
        ): RichText<NoBlock, Span> = RichText(
            replicaId = ReplicaId(replicaId),
            initialState = RichTextCrdt(
                baseSequence = initialFugue,
                blockAttributes = BlockAttributeMap.empty(),
                spanAttributes = initialAttributes,
            ),
            defaultBlockAttributes = NoBlock,
            initialLamportClock = initialLamportClock,
        )

        public fun <Block : Quilted<Block>, Span : Quilted<Span>> of(
            replicaId: ReplicaId,
            defaultBlockAttributes: Block,
            initialState: RichTextCrdt<Block, Span> = RichTextCrdt.empty(),
            initialLamportClock: Long = 0L,
        ): RichText<Block, Span> = RichText(replicaId, initialState, defaultBlockAttributes, initialLamportClock)

        public fun <Span : Quilted<Span>> of(
            replicaId: ReplicaId,
            initialState: RichTextCrdt<NoBlock, Span> = RichTextCrdt.empty(),
            initialLamportClock: Long = 0L,
        ): RichText<NoBlock, Span> = RichText(replicaId, initialState, NoBlock, initialLamportClock)

        public fun <Block : Quilted<Block>, Span : Quilted<Span>> decode(
            bytes: ByteArray,
            blockSerializer: KSerializer<Block>,
            spanSerializer: KSerializer<Span>,
        ): RichTextCrdt<Block, Span> {
            return cbor.decodeFromByteArray(
                RichTextCrdt.serializer(blockSerializer, spanSerializer),
                bytes,
            )
        }

        public fun <Span : Quilted<Span>> decode(
            bytes: ByteArray,
            payloadSerializer: KSerializer<Span>,
        ): RichTextCrdt<NoBlock, Span> = decode(bytes, NoBlock.serializer(), payloadSerializer)

        public fun <Block : Quilted<Block>, Span : Quilted<Span>> fromBytes(
            replicaId: ReplicaId,
            bytes: ByteArray,
            defaultBlockAttributes: Block,
            blockSerializer: KSerializer<Block>,
            spanSerializer: KSerializer<Span>,
        ): RichText<Block, Span> {
            val state = decode(bytes, blockSerializer, spanSerializer)
            return RichText(replicaId, state, defaultBlockAttributes)
        }

        public fun <Block : Quilted<Block>, Span : Quilted<Span>> fromBytes(
            replicaId: String,
            bytes: ByteArray,
            defaultBlockAttributes: Block,
            blockSerializer: KSerializer<Block>,
            spanSerializer: KSerializer<Span>,
        ): RichText<Block, Span> = fromBytes(
            ReplicaId(replicaId),
            bytes,
            defaultBlockAttributes,
            blockSerializer,
            spanSerializer,
        )

        public fun <Span : Quilted<Span>> fromBytes(
            replicaId: ReplicaId,
            bytes: ByteArray,
            payloadSerializer: KSerializer<Span>,
        ): RichText<NoBlock, Span> = fromBytes(
            replicaId = replicaId,
            bytes = bytes,
            defaultBlockAttributes = NoBlock,
            blockSerializer = NoBlock.serializer(),
            spanSerializer = payloadSerializer,
        )

        public fun <Span : Quilted<Span>> fromBytes(
            replicaId: String,
            bytes: ByteArray,
            payloadSerializer: KSerializer<Span>,
        ): RichText<NoBlock, Span> = fromBytes(ReplicaId(replicaId), bytes, payloadSerializer)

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

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
public fun <Span : Quilted<Span>> RichText<NoBlock, Span>.encode(
    payloadSerializer: KSerializer<Span>,
): ByteArray = encode(NoBlock.serializer(), payloadSerializer)
