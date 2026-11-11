package io.github.ptitjes.lava.core.crdt

import io.github.ptitjes.lava.core.crdt.block.BlockAttributes
import io.github.ptitjes.lava.core.crdt.fugue.ReversibleDeletions
import io.github.ptitjes.lava.core.crdt.mdld.MdldBlock
import io.github.ptitjes.lava.core.crdt.mdld.MdldSpan
import io.github.ptitjes.lava.core.crdt.rope.BTreeRichTextRope
import io.github.ptitjes.lava.core.crdt.span.AnchorType
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.crdt.span.RichTextItem
import io.github.ptitjes.lava.core.crdt.span.SpanId
import kotlinx.serialization.KSerializer
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId

internal enum class RichTextEditType {
    INSERT_TEXT,
    DELETE_TEXT,
    SPLIT_BLOCK,
    JOIN_BLOCK,
    UPDATE_BLOCK,
    FORMAT_SPAN,
    UNFORMAT_SPAN,
    UPDATE_SPAN,
}

internal data class RichTextUndoEntry<Block : Quilted<Block>, Span : Quilted<Span>>(
    val editType: RichTextEditType,
    val fugueId: FugueId? = null,
    val markerId: FugueId? = null,
    val startAnchorId: FugueId? = null,
    val endAnchorId: FugueId? = null,
    val char: Char? = null,
    val blockId: BlockId? = null,
    val previousBlockAttributes: Block? = null,
    val newBlockAttributes: Block? = null,
    val spanId: SpanId? = null,
    val previousSpanAttributes: Span? = null,
    val newSpanAttributes: Span? = null,
    override val index: Int,
    override val timestamp: Long,
) : UndoOperation<RichTextEditType> {
    val payload: Span?
        get() = newSpanAttributes ?: previousSpanAttributes

    override val kind: RichTextEditType
        get() = editType

    override val text: String?
        get() = char?.toString()
}

/**
 * Stateful editing session for a rich-text document with block and inline span attributes, backed
 * by [RichTextCrdt]`<Block, Span>` and a persistent [RichTextRope]`<Block, Span>`, with local
 * undo/redo, 750ms typing coalescing, punctuation boundary breaks, and transactional [edit]
 * lambdas.
 *
 * Extends [Document] and encapsulates all [FugueId] references so only visible character
 * coordinates (`0..length`), [Position] `(line, column)`, [BlockId], and [SpanId] are exposed on
 * public signatures.
 */
public class RichText<Block : Quilted<Block>, Span : Quilted<Span>>(
    replicaId: ReplicaId,
    initialState: RichTextCrdt<Block, Span> = RichTextCrdt.empty(),
    public val defaultBlockAttributes: Block,
    initialLamportClock: Long = 0L,
    clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) :
    Document<RichTextCrdt<Block, Span>, RichTextRope<Block, Span>, RichTextEditor<Block, Span>>(
        replicaId = replicaId,
        initialState = initialState,
        initialRope = BTreeRichTextRope.fromCrdt(initialState, defaultBlockAttributes),
        initialLamportClock = initialLamportClock,
        clock = clock,
    ),
    RichTextRope<Block, Span> {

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
        initialBlockAttributes: AttributeMap<BlockId, Block> = AttributeMap.empty(),
        initialSpanAttributes: AttributeMap<SpanId, Span> = AttributeMap.empty(),
        initialLamportClock: Long = 0L,
    ) : this(
        replicaId = ReplicaId(replicaId),
        initialState =
            RichTextCrdt(
                baseSequence = initialFugue,
                blockAttributes = initialBlockAttributes,
                spanAttributes = initialSpanAttributes,
            ),
        defaultBlockAttributes = defaultBlockAttributes,
        initialLamportClock = initialLamportClock,
    )

    public val baseSequence: Fugue<RichTextItem>
        get() = currentState.baseSequence

    public val blockAttributes: AttributeMap<BlockId, Block>
        get() = currentState.blockAttributes

    public val spanAttributes: AttributeMap<SpanId, Span>
        get() = currentState.spanAttributes

    public val deletions: ReversibleDeletions<FugueId>
        get() = currentState.deletions

    override val undoManager: UndoManager<RichTextUndoEntry<Block, Span>, RichTextEditType> =
        UndoManager()

    private val currentBTreeRope: BTreeRichTextRope<Block, Span>
        get() = currentRope as BTreeRichTextRope<Block, Span>

    override fun rebuildRope(newState: RichTextCrdt<Block, Span>): RichTextRope<Block, Span> =
        BTreeRichTextRope.fromCrdt(newState, defaultBlockAttributes)

    override val blocks: List<RichBlockRange<Block>>
        get() = currentRope.blocks

    override val blockIds: Set<BlockId>
        get() = currentRope.blockIds

    override fun blockByIndex(blockIndex: Int): RichBlockRange<Block> =
        currentRope.blockByIndex(blockIndex)

    override fun blockAt(index: Int): RichBlockRange<Block> = currentRope.blockAt(index)

    override fun blockAt(position: Position): RichBlockRange<Block> = currentRope.blockAt(position)

    override fun blockById(blockId: BlockId): RichBlockRange<Block>? =
        currentRope.blockById(blockId)

    override val spans: List<RichSpanRange<Span>>
        get() = currentRope.spans

    override fun spanById(spanId: SpanId): RichSpanRange<Span>? = currentRope.spanById(spanId)

    override fun spansAt(index: Int): List<RichSpanRange<Span>> = currentRope.spansAt(index)

    override fun spansAt(position: Position): List<RichSpanRange<Span>> =
        currentRope.spansAt(position)

    override fun spansIn(range: IntRange): List<RichSpanRange<Span>> = currentRope.spansIn(range)

    internal fun entityLength(): Int = currentBTreeRope.entityCount

    internal fun allItems(): List<RichTextItem> = currentState.allItems()

    internal fun visibleItems(): List<RichTextItem> = currentState.visibleItems()

    internal fun unicodeToEntityIndex(unicodeIndex: Int): Int =
        currentBTreeRope.resolveSpanStartEntityIndex(unicodeIndex)

    internal fun entityToUnicodeIndex(entityIndex: Int): Int =
        currentBTreeRope.entityIndexToCharIndex(entityIndex)

    override fun createTransaction(
        forceAtomicGroup: Boolean,
    ): BaseEditorTransaction<RichTextCrdt<Block, Span>, *, *, *> =
        RichTextEditorTransaction(
            initialState = currentState,
            initialRope = currentBTreeRope,
            forceAtomicGroup = forceAtomicGroup,
        )

    private inner class RichTextEditorTransaction(
        initialState: RichTextCrdt<Block, Span>,
        initialRope: BTreeRichTextRope<Block, Span>,
        forceAtomicGroup: Boolean,
    ) :
        BaseEditorTransaction<
            RichTextCrdt<Block, Span>,
            BTreeRichTextRope<Block, Span>,
            RichTextUndoEntry<Block, Span>,
            RichTextEditType,
        >(
            document = this@RichText,
            undoManager = undoManager,
            workingState = initialState,
            workingRope = initialRope,
            forceAtomicGroup = forceAtomicGroup,
        ),
        RichTextEditor<Block, Span> {
        var accumulatedDeltaBase: Fugue<RichTextItem> = Fugue.empty()
        var accumulatedDeltaBlockAttrs: AttributeMap<BlockId, Block> = AttributeMap.empty()
        var accumulatedDeltaSpanAttrs: AttributeMap<SpanId, Span> = AttributeMap.empty()
        var accumulatedDeltaDeletions: ReversibleDeletions<FugueId> = ReversibleDeletions.empty()

        override val blocks: List<RichBlockRange<Block>>
            get() = workingRope.blocks

        override val blockIds: Set<BlockId>
            get() = workingRope.blockIds

        override fun blockByIndex(blockIndex: Int): RichBlockRange<Block> =
            workingRope.blockByIndex(blockIndex)

        override fun blockAt(index: Int): RichBlockRange<Block> = workingRope.blockAt(index)

        override fun blockAt(position: Position): RichBlockRange<Block> =
            workingRope.blockAt(position)

        override fun blockById(blockId: BlockId): RichBlockRange<Block>? =
            workingRope.blockById(blockId)

        override val spans: List<RichSpanRange<Span>>
            get() = workingRope.spans

        override fun spanById(spanId: SpanId): RichSpanRange<Span>? = workingRope.spanById(spanId)

        override fun spansAt(index: Int): List<RichSpanRange<Span>> = workingRope.spansAt(index)

        override fun spansAt(position: Position): List<RichSpanRange<Span>> =
            workingRope.spansAt(position)

        override fun spansIn(range: IntRange): List<RichSpanRange<Span>> =
            workingRope.spansIn(range)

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
                workingRope =
                    workingRope.insertEntity(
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
            insert(workingRope.positionToIndex(position), text, bias)
        }

        override fun delete(range: IntRange) {
            editorMethodCallCount++
            if (range.isEmpty()) {
                require(range.first in 0..length) {
                    "Range $range out of bounds for length $length"
                }
                return
            }
            val start = range.first
            val endExclusive = range.last + 1
            require(start >= 0 && endExclusive <= length && start <= endExclusive) {
                "Range $range out of bounds for length $length"
            }
            val count = endExclusive - start
            val ts = clock()

            val idsToDelete = ArrayList<FugueId>(count)
            val undoEntries = ArrayList<RichTextUndoEntry<Block, Span>>(count)

            val startEntityIdx = workingRope.charIndexToEntityIndex(start)
            val endEntityIdx = workingRope.charIndexToEntityIndex(endExclusive - 1)

            var currentVisibleCharIdx = start
            for (entityIdx in startEntityIdx..endEntityIdx) {
                val entity = workingRope.tree[entityIdx]
                if (entity.deleted) continue
                val item = entity.item
                if (item !is RichTextItem.Text) continue
                val ch = item.char
                val charIdx = currentVisibleCharIdx++

                val activeMarkerId =
                    if (ch == '\n') findActiveBlockMarkerIdForNewline(entity.id) else null
                if (activeMarkerId != null) {
                    val blockId = BlockId(entity.id)
                    val prevAttrs = workingState.blockAttributes[blockId]
                    idsToDelete.add(entity.id)
                    idsToDelete.add(activeMarkerId)
                    undoEntries.add(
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
                    idsToDelete.add(entity.id)
                    undoEntries.add(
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

            if (idsToDelete.isNotEmpty()) {
                val res = workingState.deleteByIds(replicaId, idsToDelete)
                workingState = res.state
                accumulatedDeltaDeletions =
                    accumulatedDeltaDeletions.piece(res.patch.delta.deletions)
                val deletionsMap = HashMap<FugueId, Boolean>(idsToDelete.size)
                for (id in idsToDelete) deletionsMap[id] = true
                workingRope = workingRope.setEntitiesDeleted(deletionsMap)
                for (i in undoEntries.indices.reversed()) {
                    recordedEntries.add(undoEntries[i])
                }
            }
            pruneEmptySemanticSpans(start)
        }

        private fun pruneEmptySemanticSpans(deletedAtChar: Int) {
            val collapsedIndex = deletedAtChar.coerceIn(0, workingRope.length)
            val candidateSpans = workingRope.spansIn(collapsedIndex..collapsedIndex)
            val emptySemanticSpans = candidateSpans.filter { span ->
                span.payload is MdldSpan.Semantic && span.start >= span.end
            }
            for (span in emptySemanticSpans) {
                removeSpan(span.spanId)
            }
        }

        override fun delete(position: Position, count: Int) {
            deleteAtPosition(position, count) { delete(it) }
        }

        override fun replace(range: IntRange, text: CharSequence, bias: CaretBias) {
            replaceRange(range, text, ::delete) { idx, t -> insert(idx, t, bias) }
        }

        override fun splitBlock(index: Int, newBlockAttributes: Block): BlockId {
            require(index in 0..length) { "Index $index out of bounds for length $length" }
            editorMethodCallCount++
            forceAtomicGroup = true

            val sourceBlock = workingRope.blockAt(index)
            val entityIdx = workingRope.resolveInsertEntityIndex(index, CaretBias.Right)
            val ts = clock()

            val res = workingState.insertBlockBreak(replicaId, entityIdx, newBlockAttributes)
            val (newBlockId, nlId, markerId) = res.value
            workingState = res.state
            workingRope =
                workingRope
                    .insertEntity(entityIdx, nlId, RichTextItem.Text('\n'), deleted = false)
                    .insertEntity(
                        entityIdx + 1,
                        markerId,
                        RichTextItem.BlockMarker,
                        deleted = false,
                    )
                    .withBlockAttributes(
                        newBlockId,
                        workingState.blockAttributes[newBlockId] ?: newBlockAttributes,
                    )
            accumulatedDeltaBase = accumulatedDeltaBase.piece(res.patch.delta.baseSequence)
            accumulatedDeltaBlockAttrs =
                accumulatedDeltaBlockAttrs.piece(res.patch.delta.blockAttributes)

            recordedEntries.add(
                RichTextUndoEntry(
                    editType = RichTextEditType.SPLIT_BLOCK,
                    fugueId = nlId,
                    markerId = markerId,
                    char = '\n',
                    blockId = newBlockId,
                    newBlockAttributes =
                        workingState.blockAttributes[newBlockId] ?: newBlockAttributes,
                    index = index,
                    timestamp = ts,
                ),
            )

            // If Block is BlockAttributes and the new block mints a new WrapperId at any depth d
            // (splitting a multi-block wrapper container where sourceBlock had w1 at depth d and
            // newBlockAttributes has w2 != w1 at depth d), update contiguous trailing continuation
            // blocks from w1 to w2 in the same transaction.
            val srcBlockAttrs =
                when (val a = sourceBlock.attributes) {
                    is BlockAttributes -> a
                    is MdldBlock -> a.markdown
                    else -> null
                }
            val newBlockRaw = workingState.blockAttributes[newBlockId] ?: newBlockAttributes
            val newBlockAttrsTyped =
                when (newBlockRaw) {
                    is BlockAttributes -> newBlockRaw
                    is MdldBlock -> newBlockRaw.markdown
                    else -> null
                }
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
            return splitBlock(workingRope.positionToIndex(position), newBlockAttributes)
        }

        @Suppress("UNCHECKED_CAST")
        private fun rebindTrailingContinuationBlocksOnSplit(
            sourceBlockIndex: Int,
            sourceAttrs: BlockAttributes,
            newBlockAttrs: BlockAttributes,
            timestamp: Long,
        ) {
            val trailingStartBlockIndex = sourceBlockIndex + 2
            val totalBlocks = workingRope.blockCount
            if (trailingStartBlockIndex >= totalBlocks) return

            val minDepth = minOf(sourceAttrs.wrappers.size, newBlockAttrs.wrappers.size)
            if (minDepth == 0) return

            var hasChangedWrapper = false
            for (depth in 0 until minDepth) {
                if (sourceAttrs.wrappers[depth].id != newBlockAttrs.wrappers[depth].id) {
                    hasChangedWrapper = true
                    break
                }
            }
            if (!hasChangedWrapper) return

            for (depth in 0 until minDepth) {
                val oldWrapperId = sourceAttrs.wrappers[depth].id
                val newWrapperId = newBlockAttrs.wrappers[depth].id
                if (oldWrapperId != newWrapperId) {
                    val nextLamp =
                        maxOf(
                            workingState.maxLamport(),
                            sourceAttrs.lamport,
                            newBlockAttrs.lamport,
                        ) + 1L
                    var currentLamport = nextLamp
                    for (i in trailingStartBlockIndex until workingRope.blockCount) {
                        val trailingBlock = workingRope.blockByIndex(i)
                        val existingBlockAttrs = trailingBlock.attributes
                        val mdAttr =
                            when (existingBlockAttrs) {
                                is BlockAttributes -> existingBlockAttrs
                                is MdldBlock -> existingBlockAttrs.markdown
                                else -> BlockAttributes.DEFAULT
                            }
                        val wrappers = mdAttr.wrappers
                        if (depth >= wrappers.size || wrappers[depth].id != oldWrapperId) {
                            break
                        }
                        val lamportForUpdate = currentLamport++
                        val updatedAttrs =
                            mdAttr.withWrapperIdAt(
                                depth = depth,
                                newId = newWrapperId,
                                lamport = lamportForUpdate,
                                replicaId = replicaId,
                            )
                        val typedUpdated: Block =
                            if (existingBlockAttrs is MdldBlock) {
                                existingBlockAttrs.withMarkdown(updatedAttrs) as Block
                            } else {
                                updatedAttrs as Block
                            }
                        applyBlockAttributeUpdateInternal(
                            blockId = trailingBlock.id,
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
            val markerEntityIdx = workingRope.findBlockMarkerEntityIndex(blockId) ?: return false
            val markerEntity = workingRope.tree[markerEntityIdx]
            if (
                !markerEntity.isActiveBlockMarker || markerEntity.precedingNewlineId != blockId.id
            ) {
                return false
            }

            val prevAttrs = workingState.blockAttributes[blockId] ?: blockRange.attributes
            val newlineCharIdx = (blockRange.charRange.first - 1).coerceAtLeast(0)
            val res = workingState.deleteBlockBreak(replicaId, blockId, markerEntity.id)
            if (!res.value) return false

            workingState = res.state
            workingRope =
                workingRope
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
            val effectiveNewAttrs: Block =
                when {
                    attributes is BlockAttributes && previousAttrs is BlockAttributes -> {
                        val targetLamport =
                            maxOf(
                                workingState.maxLamport(),
                                previousAttrs.lamport,
                                attributes.lamport,
                            ) + 1L
                        val stampedKind =
                            if (
                                attributes.kind != previousAttrs.kind ||
                                    attributes.kindRegister.lamport >
                                        previousAttrs.kindRegister.lamport
                            ) {
                                LWWRegister(attributes.kind, targetLamport, replicaId)
                            } else {
                                previousAttrs.kindRegister
                            }
                        val stampedWrappers =
                            if (
                                attributes.wrappers != previousAttrs.wrappers ||
                                    attributes.wrappersRegister.lamport >
                                        previousAttrs.wrappersRegister.lamport
                            ) {
                                LWWRegister(attributes.wrappers, targetLamport, replicaId)
                            } else {
                                previousAttrs.wrappersRegister
                            }
                        BlockAttributes(
                            kindRegister = stampedKind,
                            wrappersRegister = stampedWrappers,
                        )
                            as Block
                    }
                    attributes is MdldBlock && previousAttrs is MdldBlock -> {
                        val targetLamport =
                            maxOf(
                                workingState.maxLamport(),
                                previousAttrs.lamport,
                                attributes.lamport,
                            ) + 1L
                        val stampedKind =
                            if (
                                attributes.kind != previousAttrs.kind ||
                                    attributes.markdown.kindRegister.lamport >
                                        previousAttrs.markdown.kindRegister.lamport
                            ) {
                                LWWRegister(attributes.kind, targetLamport, replicaId)
                            } else {
                                previousAttrs.markdown.kindRegister
                            }
                        val stampedWrappers =
                            if (
                                attributes.wrappers != previousAttrs.wrappers ||
                                    attributes.markdown.wrappersRegister.lamport >
                                        previousAttrs.markdown.wrappersRegister.lamport
                            ) {
                                LWWRegister(attributes.wrappers, targetLamport, replicaId)
                            } else {
                                previousAttrs.markdown.wrappersRegister
                            }
                        val stampedLd =
                            if (
                                attributes.ld != previousAttrs.ld ||
                                    attributes.ldRegister.lamport > previousAttrs.ldRegister.lamport
                            ) {
                                LWWRegister(attributes.ld, targetLamport, replicaId)
                            } else {
                                previousAttrs.ldRegister
                            }
                        val stampedPrefix =
                            if (
                                attributes.prefixDeclaration != previousAttrs.prefixDeclaration ||
                                    attributes.prefixRegister.lamport >
                                        previousAttrs.prefixRegister.lamport
                            ) {
                                LWWRegister(attributes.prefixDeclaration, targetLamport, replicaId)
                            } else {
                                previousAttrs.prefixRegister
                            }
                        MdldBlock(
                            markdown =
                                BlockAttributes(
                                    kindRegister = stampedKind,
                                    wrappersRegister = stampedWrappers,
                                ),
                            ldRegister = stampedLd,
                            prefixRegister = stampedPrefix,
                        )
                            as Block
                    }
                    else -> attributes
                }

            val res = workingState.updateBlock(blockId, effectiveNewAttrs)
            if (!res.value) return false
            workingState = res.state
            val mergedAttr = workingState.blockAttributes[blockId] ?: effectiveNewAttrs
            workingRope = workingRope.withBlockAttributes(blockId, mergedAttr)
            accumulatedDeltaBlockAttrs =
                accumulatedDeltaBlockAttrs.piece(res.patch.delta.blockAttributes)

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
            val res =
                workingState.insertAnchorPair(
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
            // Note: insertAnchorPair inserts End at endEntityIdx first, then Start at
            // startEntityIdx
            workingRope =
                workingRope
                    .insertEntity(
                        endEntityIdx,
                        endAnchorId,
                        RichTextItem.Anchor(spanId, AnchorType.End, expand),
                        deleted = false,
                    )
                    .insertEntity(
                        startEntityIdx,
                        startAnchorId,
                        RichTextItem.Anchor(spanId, AnchorType.Start, expand),
                        deleted = false,
                    )
                    .withSpanAttributes(spanId, mergedPayload)

            accumulatedDeltaBase = accumulatedDeltaBase.piece(res.patch.delta.baseSequence)
            accumulatedDeltaSpanAttrs =
                accumulatedDeltaSpanAttrs.piece(res.patch.delta.spanAttributes)

            recordedEntries.add(
                RichTextUndoEntry(
                    editType = RichTextEditType.FORMAT_SPAN,
                    spanId = spanId,
                    startAnchorId = startAnchorId,
                    endAnchorId = endAnchorId,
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
            val anchorIds = workingRope.findSpanAnchorIds(spanId)
            val res = workingState.deleteAnchorPair(replicaId, spanId)
            if (!res.value) return false

            workingState = res.state
            for (id in anchorIds) {
                workingRope = workingRope.setEntityDeleted(id, workingState.isDeleted(id))
            }
            accumulatedDeltaDeletions = accumulatedDeltaDeletions.piece(res.patch.delta.deletions)

            recordedEntries.add(
                RichTextUndoEntry(
                    editType = RichTextEditType.UNFORMAT_SPAN,
                    spanId = spanId,
                    startAnchorId = anchorIds.firstOrNull(),
                    endAnchorId = anchorIds.lastOrNull(),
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
            val res = workingState.updateSpan(spanId, attributes)
            if (!res.value) return false

            workingState = res.state
            val mergedPayload = workingState.spanAttributes[spanId] ?: attributes
            workingRope = workingRope.withSpanAttributes(spanId, mergedPayload)
            accumulatedDeltaSpanAttrs =
                accumulatedDeltaSpanAttrs.piece(res.patch.delta.spanAttributes)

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

        override fun insertRichBlocks(
            index: Int,
            blocks: List<ParsedRichBlock<Block, Span>>,
            splitBeforeFirstBlock: Boolean,
            bias: CaretBias,
        ): Int {
            require(index in 0..length) { "Index $index out of bounds for length $length" }
            editorMethodCallCount++
            if (blocks.isEmpty()) return index
            forceAtomicGroup = true

            val startEntityIdx = workingRope.resolveInsertEntityIndex(index, bias)
            val ts = clock()

            val items = ArrayList<RichTextItem>()
            // Track positions in `items` for `\n` block breaks so we can resolve their FugueIds
            data class PendingBlockSplit(
                val newlineItemOffset: Int,
                val markerItemOffset: Int,
                val attributes: Block,
                val charIndex: Int,
            )
            data class PendingSpan(
                val spanId: SpanId,
                val attributes: Span,
                val charIndex: Int,
            )

            val pendingSplits = ArrayList<PendingBlockSplit>()
            val pendingSpans = ArrayList<PendingSpan>()
            val textItemCharIndices = HashMap<Int, Int>()
            val startAnchorOffsetBySpanId = HashMap<SpanId, Int>()
            val endAnchorOffsetBySpanId = HashMap<SpanId, Int>()

            var cursor = index
            for ((blockIdx, pBlock) in blocks.withIndex()) {
                if (blockIdx > 0 || splitBeforeFirstBlock) {
                    val nlOffset = items.size
                    items.add(RichTextItem.Text('\n'))
                    val markerOffset = items.size
                    items.add(RichTextItem.BlockMarker)
                    pendingSplits.add(
                        PendingBlockSplit(
                            newlineItemOffset = nlOffset,
                            markerItemOffset = markerOffset,
                            attributes = pBlock.block,
                            charIndex = cursor,
                        ),
                    )
                    cursor += 1
                }

                val blockInsertStart = cursor
                val plain = pBlock.plainText
                val plainLen = plain.length

                // Group valid inline spans by start and end offset within `plain`
                val validSpans =
                    if (pBlock.inlineSpans.isEmpty()) {
                        emptyList()
                    } else {
                        pBlock.inlineSpans.mapNotNull { span ->
                            val s = span.start.coerceIn(0, plainLen)
                            val e = span.end.coerceIn(s, plainLen)
                            if (s < e) {
                                ParsedRichSpan(
                                    start = s,
                                    end = e,
                                    attributes = span.attributes,
                                    expand = span.expand,
                                    spanId = span.spanId,
                                )
                            } else {
                                null
                            }
                        }
                    }

                val startsAt =
                    if (validSpans.isEmpty()) emptyMap() else validSpans.groupBy { it.start }
                val endsAt = if (validSpans.isEmpty()) emptyMap() else validSpans.groupBy { it.end }

                for (pos in 0..plainLen) {
                    endsAt[pos]?.forEach { span ->
                        val offset = items.size
                        items.add(RichTextItem.Anchor(span.spanId, AnchorType.End, span.expand))
                        endAnchorOffsetBySpanId[span.spanId] = offset
                    }
                    startsAt[pos]?.forEach { span ->
                        val offset = items.size
                        items.add(RichTextItem.Anchor(span.spanId, AnchorType.Start, span.expand))
                        startAnchorOffsetBySpanId[span.spanId] = offset
                        pendingSpans.add(
                            PendingSpan(
                                spanId = span.spanId,
                                attributes = span.attributes,
                                charIndex = blockInsertStart + span.start,
                            ),
                        )
                    }
                    if (pos < plainLen) {
                        val itemOffset = items.size
                        items.add(RichTextItem.Text(plain[pos]))
                        textItemCharIndices[itemOffset] = blockInsertStart + pos
                    }
                }
                cursor += plainLen
            }

            if (items.isEmpty()) return cursor

            val res = workingState.insertItems(replicaId, startEntityIdx, items)
            val insertedIds = res.value
            var newState = res.state
            var deltaBlockAttrs = AttributeMap.empty<BlockId, Block>()
            var deltaSpanAttrs = AttributeMap.empty<SpanId, Span>()

            val blockAttrMap = LinkedHashMap<BlockId, Block>(pendingSplits.size)
            val splitByNewlineOffset = HashMap<Int, PendingBlockSplit>(pendingSplits.size)
            for (split in pendingSplits) {
                val nlId = insertedIds[split.newlineItemOffset]
                blockAttrMap[BlockId(nlId)] = split.attributes
                splitByNewlineOffset[split.newlineItemOffset] = split
            }
            if (blockAttrMap.isNotEmpty()) {
                val (updatedBlocks, deltaBlocks) = newState.blockAttributes.putAll(blockAttrMap)
                deltaBlockAttrs = deltaBlocks
                newState =
                    RichTextCrdt(
                        fugue = newState.fugue,
                        blockAttributes = updatedBlocks,
                        spanAttributes = newState.spanAttributes,
                    )
            }

            val spanAttrMap = LinkedHashMap<SpanId, Span>(pendingSpans.size)
            val spanByStartAnchorId = HashMap<SpanId, PendingSpan>(pendingSpans.size)
            for (ps in pendingSpans) {
                spanAttrMap[ps.spanId] = ps.attributes
                spanByStartAnchorId[ps.spanId] = ps
            }
            if (spanAttrMap.isNotEmpty()) {
                val (updatedSpans, deltaSpans) = newState.spanAttributes.putAll(spanAttrMap)
                deltaSpanAttrs = deltaSpans
                newState =
                    RichTextCrdt(
                        fugue = newState.fugue,
                        blockAttributes = newState.blockAttributes,
                        spanAttributes = updatedSpans,
                    )
            }

            workingState = newState
            accumulatedDeltaBase = accumulatedDeltaBase.piece(res.patch.delta.baseSequence)
            accumulatedDeltaBlockAttrs = accumulatedDeltaBlockAttrs.piece(deltaBlockAttrs)
            accumulatedDeltaSpanAttrs = accumulatedDeltaSpanAttrs.piece(deltaSpanAttrs)

            val batchEntities = ArrayList<Triple<FugueId, RichTextItem, Boolean>>(items.size)
            for (i in items.indices) {
                val id = insertedIds[i]
                val item = items[i]
                batchEntities.add(Triple(id, item, false))

                val split = splitByNewlineOffset[i]
                if (split != null) {
                    val bId = BlockId(id)
                    val markerId = insertedIds[split.markerItemOffset]
                    recordedEntries.add(
                        RichTextUndoEntry(
                            editType = RichTextEditType.SPLIT_BLOCK,
                            fugueId = id,
                            markerId = markerId,
                            char = '\n',
                            blockId = bId,
                            newBlockAttributes =
                                workingState.blockAttributes[bId] ?: split.attributes,
                            index = split.charIndex,
                            timestamp = ts,
                        ),
                    )
                } else if (item is RichTextItem.Text) {
                    val charIdx = textItemCharIndices[i]
                    if (charIdx != null) {
                        recordedEntries.add(
                            RichTextUndoEntry(
                                editType = RichTextEditType.INSERT_TEXT,
                                fugueId = id,
                                char = item.char,
                                index = charIdx,
                                timestamp = ts,
                            ),
                        )
                    }
                } else if (item is RichTextItem.Anchor && item.type == AnchorType.Start) {
                    val ps = spanByStartAnchorId[item.spanId]
                    if (ps != null) {
                        val startId =
                            startAnchorOffsetBySpanId[ps.spanId]?.let { insertedIds[it] } ?: id
                        val endId = endAnchorOffsetBySpanId[ps.spanId]?.let { insertedIds[it] }
                        recordedEntries.add(
                            RichTextUndoEntry(
                                editType = RichTextEditType.FORMAT_SPAN,
                                spanId = ps.spanId,
                                startAnchorId = startId,
                                endAnchorId = endId,
                                newSpanAttributes =
                                    workingState.spanAttributes[ps.spanId] ?: ps.attributes,
                                index = ps.charIndex,
                                timestamp = ts,
                            ),
                        )
                    }
                }
            }

            workingRope =
                workingRope
                    .insertEntities(startEntityIdx, batchEntities)
                    .withBlockAttributesMap(workingState.blockAttributes.entries)
                    .withSpanAttributesMap(workingState.spanAttributes.entries)

            return cursor
        }

        private fun findActiveBlockMarkerIdForNewline(newlineId: FugueId): FugueId? {
            val blockId = BlockId(newlineId)
            val markerIdx = workingRope.findBlockMarkerEntityIndex(blockId) ?: return null
            if (markerIdx !in 0 until workingRope.tree.size) return null
            val markerEntity = workingRope.tree[markerIdx]
            return if (
                markerEntity.isActiveBlockMarker && markerEntity.precedingNewlineId == newlineId
            ) {
                markerEntity.id
            } else {
                null
            }
        }

        override fun shouldForceAtomicGroupForEntries(): Boolean = recordedEntries.any {
            it.editType != RichTextEditType.INSERT_TEXT &&
                it.editType != RichTextEditType.DELETE_TEXT
        }

        override fun buildPatch(): Patch<RichTextCrdt<Block, Span>> =
            Patch(
                RichTextCrdt(
                    baseSequence = accumulatedDeltaBase,
                    blockAttributes = accumulatedDeltaBlockAttrs,
                    spanAttributes = accumulatedDeltaSpanAttrs,
                    deletions = accumulatedDeltaDeletions,
                ),
            )
    }

    // -------------------------------------------------------------------------
    // Undo & Redo (O(log N) incremental rope updates)
    // -------------------------------------------------------------------------

    @Suppress("UNCHECKED_CAST")
    override fun undo(): Boolean {
        var workingState = currentState
        var workingRope = currentBTreeRope
        var accumulatedBlockAttrs = AttributeMap.empty<BlockId, Block>()
        var accumulatedSpanAttrs = AttributeMap.empty<SpanId, Span>()
        var accumulatedDeletions = ReversibleDeletions.empty<FugueId>()
        var modified = false

        val success = undoManager.undoGroup { entries ->
            val idAction =
                LinkedHashMap<FugueId, Boolean>() // true = was inserted, false = was deleted

            for (entry in entries) {
                when (entry.editType) {
                    RichTextEditType.INSERT_TEXT -> {
                        entry.fugueId?.let { id ->
                            if (!idAction.containsKey(id)) idAction[id] = true
                        }
                    }
                    RichTextEditType.DELETE_TEXT -> {
                        entry.fugueId?.let { id ->
                            if (!idAction.containsKey(id)) idAction[id] = false
                        }
                    }
                    RichTextEditType.SPLIT_BLOCK -> {
                        entry.blockId?.let { b ->
                            if (!idAction.containsKey(b.id)) idAction[b.id] = true
                        }
                        entry.markerId?.let { m ->
                            if (!idAction.containsKey(m)) idAction[m] = true
                        }
                    }
                    RichTextEditType.JOIN_BLOCK -> {
                        entry.blockId?.let { b ->
                            if (!idAction.containsKey(b.id)) idAction[b.id] = false
                        }
                        entry.markerId?.let { m ->
                            if (!idAction.containsKey(m)) idAction[m] = false
                        }
                    }
                    RichTextEditType.FORMAT_SPAN -> {
                        entry.startAnchorId?.let { id ->
                            if (!idAction.containsKey(id)) idAction[id] = true
                        }
                        entry.endAnchorId?.let { id ->
                            if (!idAction.containsKey(id)) idAction[id] = true
                        }
                        if (entry.startAnchorId == null && entry.endAnchorId == null) {
                            entry.spanId?.let { sId ->
                                for (id in workingRope.findSpanAnchorIds(sId)) {
                                    if (!idAction.containsKey(id)) idAction[id] = true
                                }
                            }
                        }
                    }
                    RichTextEditType.UNFORMAT_SPAN -> {
                        entry.startAnchorId?.let { id ->
                            if (!idAction.containsKey(id)) idAction[id] = false
                        }
                        entry.endAnchorId?.let { id ->
                            if (!idAction.containsKey(id)) idAction[id] = false
                        }
                        if (entry.startAnchorId == null && entry.endAnchorId == null) {
                            entry.spanId?.let { sId ->
                                for (id in workingRope.findSpanAnchorIds(sId)) {
                                    if (!idAction.containsKey(id)) idAction[id] = false
                                }
                            }
                        }
                    }
                    else -> {}
                }
            }

            val idsToDelete = ArrayList<FugueId>()
            val idsToUndelete = ArrayList<FugueId>()
            for ((id, inserted) in idAction) {
                if (inserted) {
                    idsToDelete.add(id)
                } else {
                    idsToUndelete.add(id)
                }
                modified = true
            }

            for (i in entries.indices.reversed()) {
                val entry = entries[i]
                when (entry.editType) {
                    RichTextEditType.JOIN_BLOCK -> {
                        val bId = entry.blockId ?: continue
                        if (entry.previousBlockAttributes != null) {
                            val (newBlockAttrs, deltaBlock) =
                                workingState.blockAttributes.put(
                                    bId,
                                    entry.previousBlockAttributes,
                                )
                            workingState =
                                RichTextCrdt(
                                    fugue = workingState.fugue,
                                    blockAttributes = newBlockAttrs,
                                    spanAttributes = workingState.spanAttributes,
                                )
                            accumulatedBlockAttrs = accumulatedBlockAttrs.piece(deltaBlock)
                        }
                        modified = true
                    }
                    RichTextEditType.UPDATE_BLOCK -> {
                        val bId = entry.blockId ?: continue
                        val prevAttr = entry.previousBlockAttributes
                        val restoredAttr: Block? =
                            when (prevAttr) {
                                is BlockAttributes -> {
                                    val currentAttr =
                                        workingState.blockAttributes[bId] as? BlockAttributes
                                    val nextLamp =
                                        maxOf(
                                            workingState.maxLamport(),
                                            currentAttr?.lamport ?: 0L,
                                            prevAttr.lamport,
                                        ) + 1L
                                    BlockAttributes(
                                        kind = prevAttr.kind,
                                        wrappers = prevAttr.wrappers,
                                        lamport = nextLamp,
                                        replicaId = replicaId,
                                    )
                                        as Block
                                }
                                is MdldBlock -> {
                                    val currentAttr =
                                        workingState.blockAttributes[bId] as? MdldBlock
                                    val nextLamp =
                                        maxOf(
                                            workingState.maxLamport(),
                                            currentAttr?.lamport ?: 0L,
                                            prevAttr.lamport,
                                        ) + 1L
                                    MdldBlock(
                                        markdown =
                                            BlockAttributes(
                                                kind = prevAttr.kind,
                                                wrappers = prevAttr.wrappers,
                                                lamport = nextLamp,
                                                replicaId = replicaId,
                                            ),
                                        ldRegister = LWWRegister(prevAttr.ld, nextLamp, replicaId),
                                        prefixRegister =
                                            LWWRegister(
                                                prevAttr.prefixDeclaration,
                                                nextLamp,
                                                replicaId,
                                            ),
                                    )
                                        as Block
                                }
                                else -> prevAttr
                            }
                        val result = workingState.setBlock(bId, restoredAttr)
                        workingState = result.state
                        accumulatedBlockAttrs =
                            accumulatedBlockAttrs.piece(result.patch.delta.blockAttributes)
                        modified = true
                    }
                    RichTextEditType.UNFORMAT_SPAN -> {
                        val sId = entry.spanId ?: continue
                        val prevSpan = entry.previousSpanAttributes
                        if (prevSpan != null) {
                            val (newSpanAttrs, deltaSpan) =
                                workingState.spanAttributes.put(sId, prevSpan)
                            workingState =
                                RichTextCrdt(
                                    fugue = workingState.fugue,
                                    blockAttributes = workingState.blockAttributes,
                                    spanAttributes = newSpanAttrs,
                                )
                            accumulatedSpanAttrs = accumulatedSpanAttrs.piece(deltaSpan)
                        }
                        modified = true
                    }
                    RichTextEditType.UPDATE_SPAN -> {
                        val sId = entry.spanId ?: continue
                        val prevSpan = entry.previousSpanAttributes
                        val result = workingState.setSpan(sId, prevSpan)
                        workingState = result.state
                        accumulatedSpanAttrs =
                            accumulatedSpanAttrs.piece(result.patch.delta.spanAttributes)
                        modified = true
                    }
                    else -> {}
                }
            }

            val deletionsMap = HashMap<FugueId, Boolean>(idsToDelete.size + idsToUndelete.size)
            if (idsToDelete.isNotEmpty()) {
                val delRes = workingState.deleteByIds(replicaId, idsToDelete)
                workingState = delRes.state
                accumulatedDeletions = accumulatedDeletions.piece(delRes.patch.delta.deletions)
                for (id in idsToDelete) {
                    deletionsMap[id] = workingState.isDeleted(id)
                }
            }
            if (idsToUndelete.isNotEmpty()) {
                val undelRes = workingState.undeleteByIds(replicaId, idsToUndelete)
                workingState = undelRes.state
                accumulatedDeletions = accumulatedDeletions.piece(undelRes.patch.delta.deletions)
                for (id in idsToUndelete) {
                    deletionsMap[id] = workingState.isDeleted(id)
                }
            }
            if (deletionsMap.isNotEmpty()) {
                workingRope = workingRope.setEntitiesDeleted(deletionsMap)
            }
            if (modified) {
                workingRope =
                    workingRope
                        .withBlockAttributesMap(workingState.blockAttributes.entries)
                        .withSpanAttributesMap(workingState.spanAttributes.entries)
            }
        }

        if (success && modified) {
            val accumulatedPatch =
                Patch(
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
        var accumulatedBlockAttrs = AttributeMap.empty<BlockId, Block>()
        var accumulatedSpanAttrs = AttributeMap.empty<SpanId, Span>()
        var accumulatedDeletions = ReversibleDeletions.empty<FugueId>()
        var modified = false

        val success = undoManager.redoGroup { entries ->
            val idAction =
                LinkedHashMap<FugueId, Boolean>() // true = was inserted, false = was deleted

            for (entry in entries) {
                when (entry.editType) {
                    RichTextEditType.INSERT_TEXT -> {
                        entry.fugueId?.let { id -> idAction[id] = true }
                    }
                    RichTextEditType.DELETE_TEXT -> {
                        entry.fugueId?.let { id -> idAction[id] = false }
                    }
                    RichTextEditType.SPLIT_BLOCK -> {
                        entry.blockId?.let { b -> idAction[b.id] = true }
                        entry.markerId?.let { m -> idAction[m] = true }
                    }
                    RichTextEditType.JOIN_BLOCK -> {
                        entry.blockId?.let { b -> idAction[b.id] = false }
                        entry.markerId?.let { m -> idAction[m] = false }
                    }
                    RichTextEditType.FORMAT_SPAN -> {
                        entry.startAnchorId?.let { id -> idAction[id] = true }
                        entry.endAnchorId?.let { id -> idAction[id] = true }
                        if (entry.startAnchorId == null && entry.endAnchorId == null) {
                            entry.spanId?.let { sId ->
                                for (id in workingRope.findSpanAnchorIds(sId)) {
                                    idAction[id] = true
                                }
                            }
                        }
                    }
                    RichTextEditType.UNFORMAT_SPAN -> {
                        entry.startAnchorId?.let { id -> idAction[id] = false }
                        entry.endAnchorId?.let { id -> idAction[id] = false }
                        if (entry.startAnchorId == null && entry.endAnchorId == null) {
                            entry.spanId?.let { sId ->
                                for (id in workingRope.findSpanAnchorIds(sId)) {
                                    idAction[id] = false
                                }
                            }
                        }
                    }
                    else -> {}
                }
            }

            val idsToDelete = ArrayList<FugueId>()
            val idsToUndelete = ArrayList<FugueId>()
            for ((id, inserted) in idAction) {
                if (inserted) {
                    idsToUndelete.add(id)
                } else {
                    idsToDelete.add(id)
                }
                modified = true
            }

            for (entry in entries) {
                when (entry.editType) {
                    RichTextEditType.SPLIT_BLOCK -> {
                        val bId = entry.blockId ?: continue
                        if (entry.newBlockAttributes != null) {
                            val (newBlockAttrs, deltaBlock) =
                                workingState.blockAttributes.put(
                                    bId,
                                    entry.newBlockAttributes,
                                )
                            workingState =
                                RichTextCrdt(
                                    fugue = workingState.fugue,
                                    blockAttributes = newBlockAttrs,
                                    spanAttributes = workingState.spanAttributes,
                                )
                            accumulatedBlockAttrs = accumulatedBlockAttrs.piece(deltaBlock)
                        }
                        modified = true
                    }
                    RichTextEditType.UPDATE_BLOCK -> {
                        val bId = entry.blockId ?: continue
                        val newAttr = entry.newBlockAttributes
                        val restoredAttr: Block? =
                            when (newAttr) {
                                is BlockAttributes -> {
                                    val currentAttr =
                                        workingState.blockAttributes[bId] as? BlockAttributes
                                    val nextLamp =
                                        maxOf(
                                            workingState.maxLamport(),
                                            currentAttr?.lamport ?: 0L,
                                            newAttr.lamport,
                                        ) + 1L
                                    BlockAttributes(
                                        kind = newAttr.kind,
                                        wrappers = newAttr.wrappers,
                                        lamport = nextLamp,
                                        replicaId = replicaId,
                                    )
                                        as Block
                                }
                                is MdldBlock -> {
                                    val currentAttr =
                                        workingState.blockAttributes[bId] as? MdldBlock
                                    val nextLamp =
                                        maxOf(
                                            workingState.maxLamport(),
                                            currentAttr?.lamport ?: 0L,
                                            newAttr.lamport,
                                        ) + 1L
                                    MdldBlock(
                                        markdown =
                                            BlockAttributes(
                                                kind = newAttr.kind,
                                                wrappers = newAttr.wrappers,
                                                lamport = nextLamp,
                                                replicaId = replicaId,
                                            ),
                                        ldRegister = LWWRegister(newAttr.ld, nextLamp, replicaId),
                                        prefixRegister =
                                            LWWRegister(
                                                newAttr.prefixDeclaration,
                                                nextLamp,
                                                replicaId,
                                            ),
                                    )
                                        as Block
                                }
                                else -> newAttr
                            }
                        val result = workingState.setBlock(bId, restoredAttr)
                        workingState = result.state
                        accumulatedBlockAttrs =
                            accumulatedBlockAttrs.piece(result.patch.delta.blockAttributes)
                        modified = true
                    }
                    RichTextEditType.FORMAT_SPAN -> {
                        val sId = entry.spanId ?: continue
                        val newSpan = entry.newSpanAttributes
                        if (newSpan != null) {
                            val (newSpanAttrs, deltaSpan) =
                                workingState.spanAttributes.put(sId, newSpan)
                            workingState =
                                RichTextCrdt(
                                    fugue = workingState.fugue,
                                    blockAttributes = workingState.blockAttributes,
                                    spanAttributes = newSpanAttrs,
                                )
                            accumulatedSpanAttrs = accumulatedSpanAttrs.piece(deltaSpan)
                        }
                        modified = true
                    }
                    RichTextEditType.UPDATE_SPAN -> {
                        val sId = entry.spanId ?: continue
                        val newSpan = entry.newSpanAttributes
                        val result = workingState.setSpan(sId, newSpan)
                        workingState = result.state
                        accumulatedSpanAttrs =
                            accumulatedSpanAttrs.piece(result.patch.delta.spanAttributes)
                        modified = true
                    }
                    else -> {}
                }
            }

            val deletionsMap = HashMap<FugueId, Boolean>(idsToDelete.size + idsToUndelete.size)
            if (idsToDelete.isNotEmpty()) {
                val delRes = workingState.deleteByIds(replicaId, idsToDelete)
                workingState = delRes.state
                accumulatedDeletions = accumulatedDeletions.piece(delRes.patch.delta.deletions)
                for (id in idsToDelete) {
                    deletionsMap[id] = workingState.isDeleted(id)
                }
            }
            if (idsToUndelete.isNotEmpty()) {
                val undelRes = workingState.undeleteByIds(replicaId, idsToUndelete)
                workingState = undelRes.state
                accumulatedDeletions = accumulatedDeletions.piece(undelRes.patch.delta.deletions)
                for (id in idsToUndelete) {
                    deletionsMap[id] = workingState.isDeleted(id)
                }
            }
            if (deletionsMap.isNotEmpty()) {
                workingRope = workingRope.setEntitiesDeleted(deletionsMap)
            }
            if (modified) {
                workingRope =
                    workingRope
                        .withBlockAttributesMap(workingState.blockAttributes.entries)
                        .withSpanAttributesMap(workingState.spanAttributes.entries)
            }
        }

        if (success && modified) {
            val accumulatedPatch =
                Patch(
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

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    public fun encode(
        blockSerializer: KSerializer<Block>,
        spanSerializer: KSerializer<Span>,
    ): ByteArray {
        return kotlinx.serialization.cbor
            .Cbor { ignoreUnknownKeys = true }
            .encodeToByteArray(
                RichTextCrdt.serializer(blockSerializer, spanSerializer),
                currentState,
            )
    }

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    public companion object {
        internal val cbor = kotlinx.serialization.cbor.Cbor { ignoreUnknownKeys = true }

        @kotlin.jvm.JvmName("ofNoBlock")
        public operator fun <Span : Quilted<Span>> invoke(
            replicaId: ReplicaId,
            initialState: RichTextCrdt<NoBlock, Span> = RichTextCrdt.empty(),
            initialLamportClock: Long = 0L,
            clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
        ): RichText<NoBlock, Span> =
            RichText(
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
        ): RichText<NoBlock, Span> =
            RichText(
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
            initialAttributes: AttributeMap<SpanId, Span> = AttributeMap.empty(),
            initialLamportClock: Long = 0L,
        ): RichText<NoBlock, Span> =
            RichText(
                replicaId = ReplicaId(replicaId),
                initialState =
                    RichTextCrdt(
                        baseSequence = initialFugue,
                        blockAttributes = AttributeMap.empty(),
                        spanAttributes = initialAttributes,
                    ),
                defaultBlockAttributes = NoBlock,
                initialLamportClock = initialLamportClock,
            )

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
        ): RichText<Block, Span> =
            fromBytes(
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
        ): RichText<NoBlock, Span> =
            fromBytes(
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
