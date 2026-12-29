package io.github.ptitjes.lava.core.text

import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.CaretBias
import io.github.ptitjes.lava.core.text.base.ExpandBehavior
import io.github.ptitjes.lava.core.text.base.MarkdownBlock
import io.github.ptitjes.lava.core.text.base.NoBlock
import io.github.ptitjes.lava.core.text.base.ParsedRichBlock
import io.github.ptitjes.lava.core.text.base.ParsedRichSpan
import io.github.ptitjes.lava.core.text.base.RichTextItem
import io.github.ptitjes.lava.core.text.base.SpanAnchorType
import io.github.ptitjes.lava.core.text.base.SpanId
import io.github.ptitjes.lava.core.text.base.SpanRange
import io.github.ptitjes.lava.core.text.crdt.AttributeMap
import io.github.ptitjes.lava.core.text.crdt.ReversibleDeletions
import io.github.ptitjes.lava.core.text.crdt.StampedAttribute
import io.github.ptitjes.lava.core.text.internals.BTreeRichTextRope
import io.github.ptitjes.lava.core.text.internals.DelegatedRichTextRope
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId

/**
 * Stateful editing session for a rich-text document with block and inline span attributes, backed
 * by [RichTextCrdt]`<Block, Span>` and a persistent [RichTextRope]`<Block, Span>`, with local
 * undo/redo, 750ms typing coalescing, punctuation boundary breaks, and transactional [edit]
 * lambdas.
 *
 * Extends [Document] and encapsulates all [FugueId] references so only visible character
 * coordinates (`0..length`), [io.github.ptitjes.lava.core.text.base.Position] `(line, column)`,
 * [io.github.ptitjes.lava.core.text.base.BlockId], and [SpanId] are exposed on public signatures.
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
        initialView = BTreeRichTextRope.fromCrdt(initialState, defaultBlockAttributes),
        initialLamportClock = initialLamportClock,
        clock = clock,
    ) {

    public constructor(
        replicaId: String,
        initialState: RichTextCrdt<Block, Span> = RichTextCrdt.empty(),
        defaultBlockAttributes: Block,
        initialLamportClock: Long = 0L,
    ) : this(
        replicaId = ReplicaId(replicaId),
        initialState = initialState,
        defaultBlockAttributes = defaultBlockAttributes,
        initialLamportClock = initialLamportClock,
    )

    override val undoManager: UndoManager<RichTextUndoEntry<Block, Span>, RichTextEditType> =
        UndoManager()

    private val currentBTreeRope: BTreeRichTextRope<Block, Span>
        get() = currentView as BTreeRichTextRope<Block, Span>

    override fun rebuildView(newState: RichTextCrdt<Block, Span>): RichTextRope<Block, Span> =
        BTreeRichTextRope.fromCrdt(newState, defaultBlockAttributes)

    override fun createTransaction(
        forceAtomicGroup: Boolean,
    ): EditorTransaction<*, *, *, RichTextEditor<Block, Span>> =
        RichTextEditorTransaction(
            initialState = currentState,
            initialRope = currentBTreeRope,
            forceAtomicGroup = forceAtomicGroup,
        )

    private inner class RichTextEditorTransaction(
        private val initialState: RichTextCrdt<Block, Span>,
        initialRope: BTreeRichTextRope<Block, Span>,
        forceAtomicGroup: Boolean,
    ) :
        EditorTransaction<
            RichTextCrdt<Block, Span>,
            RichTextRope<Block, Span>,
            RichTextUndoEntry<Block, Span>,
            RichTextEditor<Block, Span>,
        >(
            undoManager = undoManager,
            forceAtomicGroup = forceAtomicGroup,
        ) {
        var workingState: RichTextCrdt<Block, Span> = initialState
        var workingRope: BTreeRichTextRope<Block, Span> = initialRope

        var accumulatedDeltaBase: Fugue<RichTextItem> = Fugue.empty()
        var accumulatedDeltaBlockAttrs: AttributeMap<BlockId, Block> = AttributeMap.empty()
        var accumulatedDeltaSpanAttrs: AttributeMap<SpanId, Span> = AttributeMap.empty()
        var accumulatedDeltaDeletions: ReversibleDeletions<FugueId> = ReversibleDeletions.empty()

        override val editor: RichTextEditor<Block, Span> = RichTextEditorImpl()

        override fun applyTransaction() {
            this@RichText.updateLocalState(
                newState = workingState,
                newView = workingRope,
                patch =
                    Patch(
                        RichTextCrdt(
                            baseSequence = accumulatedDeltaBase,
                            blockAttributes = accumulatedDeltaBlockAttrs,
                            spanAttributes = accumulatedDeltaSpanAttrs,
                            deletions = accumulatedDeltaDeletions,
                        ),
                    ),
                expectedPrior = initialState,
            )
        }

        override fun shouldForceAtomicGroupForEntries(): Boolean = recordedEntries.any {
            it.editType != RichTextEditType.INSERT_TEXT &&
                it.editType != RichTextEditType.DELETE_TEXT
        }

        private inner class RichTextEditorImpl :
            DelegatedRichTextRope<Block, Span>({ workingRope }), RichTextEditor<Block, Span> {

            override val spans: List<SpanRange<Span>>
                get() = workingRope.spans

            override fun spanById(spanId: SpanId): SpanRange<Span>? = workingRope.spanById(spanId)

            override fun spansAt(index: Int): List<SpanRange<Span>> = workingRope.spansAt(index)

            override fun spansIn(range: IntRange): List<SpanRange<Span>> =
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
                    val charIdx = currentVisibleCharIdx++
                    when (item) {
                        is RichTextItem.BlockBreak -> {
                            val blockId = BlockId(entity.id)
                            val prevAttrs = workingState.blockAttributes[blockId]
                            idsToDelete.add(entity.id)
                            undoEntries.add(
                                RichTextUndoEntry(
                                    editType = RichTextEditType.JOIN_BLOCK,
                                    fugueId = entity.id,
                                    char = '\n',
                                    blockId = blockId,
                                    previousBlockAttributes = prevAttrs,
                                    index = charIdx,
                                    timestamp = ts,
                                ),
                            )
                        }

                        is RichTextItem.Text -> {
                            idsToDelete.add(entity.id)
                            undoEntries.add(
                                RichTextUndoEntry(
                                    editType = RichTextEditType.DELETE_TEXT,
                                    fugueId = entity.id,
                                    char = item.char,
                                    index = charIdx,
                                    timestamp = ts,
                                ),
                            )
                        }

                        is RichTextItem.SpanAnchor -> {
                            currentVisibleCharIdx--
                        }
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
                pruneEmptySpans(start)
            }

            private fun pruneEmptySpans(deletedAtChar: Int) {
                val collapsedIndex = deletedAtChar.coerceIn(0, workingRope.length)
                val candidateSpans = workingRope.spansIn(collapsedIndex..collapsedIndex)
                for (span in candidateSpans) {
                    if (span.start >= span.end) {
                        removeSpan(span.spanId)
                    }
                }
            }

            @Suppress("UNCHECKED_CAST")
            override fun splitBlock(index: Int, newBlockAttributes: Block): BlockId {
                require(index in 0..length) { "Index $index out of bounds for length $length" }
                editorMethodCallCount++
                forceAtomicGroup = true

                val sourceBlock = workingRope.blockAt(index)
                val entityIdx = workingRope.resolveInsertEntityIndex(index, CaretBias.Right)
                val ts = clock()

                val res = workingState.insertBlockBreak(replicaId, entityIdx, newBlockAttributes)
                val newBlockId = res.value
                workingState = res.state
                workingRope =
                    workingRope
                        .insertEntity(
                            entityIdx,
                            newBlockId.id,
                            RichTextItem.BlockBreak,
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
                        fugueId = newBlockId.id,
                        char = '\n',
                        blockId = newBlockId,
                        newBlockAttributes =
                            workingState.blockAttributes[newBlockId] ?: newBlockAttributes,
                        index = index,
                        timestamp = ts,
                    ),
                )

                // If Block implements MarkdownBlock and the new block mints a new WrapperId at any
                // depth d (splitting a multi-block wrapper container where sourceBlock had w1 at
                // depth
                // d and newBlockAttributes has w2 != w1 at depth d), update contiguous trailing
                // continuation blocks from w1 to w2 in the same transaction.
                val srcBlockAttrs = sourceBlock.attributes as? MarkdownBlock<Block>
                val newBlockRaw = workingState.blockAttributes[newBlockId] ?: newBlockAttributes
                val newBlockAttrsTyped = newBlockRaw as? MarkdownBlock<Block>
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

            @Suppress("UNCHECKED_CAST")
            private fun rebindTrailingContinuationBlocksOnSplit(
                sourceBlockIndex: Int,
                sourceAttrs: MarkdownBlock<Block>,
                newBlockAttrs: MarkdownBlock<Block>,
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
                        var currentLamport =
                            maxOf(
                                workingState.maxLamport(),
                                sourceAttrs.lamport,
                                newBlockAttrs.lamport,
                            ) + 1L
                        for (i in trailingStartBlockIndex until workingRope.blockCount) {
                            val trailingBlock = workingRope.blockByIndex(i)
                            val existingBlockAttrs =
                                trailingBlock.attributes as? MarkdownBlock<Block> ?: break
                            val wrappers = existingBlockAttrs.wrappers
                            if (depth >= wrappers.size || wrappers[depth].id != oldWrapperId) {
                                break
                            }
                            val updatedAttrs =
                                existingBlockAttrs.withWrapperIdAt(
                                    depth = depth,
                                    newId = newWrapperId,
                                    lamport = currentLamport++,
                                    replicaId = replicaId,
                                )
                            applyBlockAttributeUpdateInternal(
                                blockId = trailingBlock.id,
                                attributes = updatedAttrs,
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

                val prevAttrs = workingState.blockAttributes[blockId] ?: blockRange.attributes
                val newlineCharIdx = (blockRange.charRange.first - 1).coerceAtLeast(0)
                val res = workingState.deleteBlockBreak(replicaId, blockId)
                if (!res.value) return false

                workingState = res.state
                workingRope = workingRope.setEntityDeleted(blockId.id, true)
                accumulatedDeltaDeletions =
                    accumulatedDeltaDeletions.piece(res.patch.delta.deletions)

                recordedEntries.add(
                    RichTextUndoEntry(
                        editType = RichTextEditType.JOIN_BLOCK,
                        fugueId = blockId.id,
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
                val existingAttrs = workingState.blockAttributes[blockId]
                val previousAttrs = existingAttrs ?: defaultBlockAttributes
                val effectiveNewAttrs: Block =
                    if (attributes is StampedAttribute<*>) {
                        val stamped = attributes as StampedAttribute<Block>
                        val prevLamport = (existingAttrs as? StampedAttribute<*>)?.lamport ?: 0L
                        val targetLamport =
                            maxOf(
                                workingState.maxLamport(),
                                prevLamport,
                                stamped.lamport,
                            ) + 1L
                        stamped.stamp(existingAttrs, targetLamport, replicaId)
                    } else {
                        attributes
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

                val [startEntityIdx, endEntityIdx] = workingRope.resolveSpanEntityRange(range)
                val res =
                    workingState.insertAnchorPair(
                        replicaId = replicaId,
                        spanId = spanId,
                        startEntityIndex = startEntityIdx,
                        endEntityIndex = endEntityIdx,
                        payload = attributes,
                        expand = expand,
                    )
                val [startAnchorId, endAnchorId] = res.value
                workingState = res.state
                val mergedPayload = workingState.spanAttributes[spanId] ?: attributes
                // Note: insertAnchorPair inserts End at endEntityIdx first, then Start at
                // startEntityIdx
                workingRope =
                    workingRope
                        .insertEntity(
                            endEntityIdx,
                            endAnchorId,
                            RichTextItem.SpanAnchor(spanId, SpanAnchorType.End, expand),
                            deleted = false,
                        )
                        .insertEntity(
                            startEntityIdx,
                            startAnchorId,
                            RichTextItem.SpanAnchor(spanId, SpanAnchorType.Start, expand),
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
                accumulatedDeltaDeletions =
                    accumulatedDeltaDeletions.piece(res.patch.delta.deletions)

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

            @Suppress("UNCHECKED_CAST")
            override fun updateSpan(spanId: SpanId, attributes: Span): Boolean {
                editorMethodCallCount++
                forceAtomicGroup = true
                val previousPayload = workingState.spanAttributes[spanId]
                val effectiveAttributes: Span =
                    if (attributes is StampedAttribute<*>) {
                        val stamped = attributes as StampedAttribute<Span>
                        val prevLamport = (previousPayload as? StampedAttribute<*>)?.lamport ?: 0L
                        val targetLamport =
                            maxOf(
                                workingState.maxLamport(),
                                prevLamport,
                                stamped.lamport,
                            ) + 1L
                        stamped.stamp(previousPayload, targetLamport, replicaId)
                    } else {
                        attributes
                    }
                val res = workingState.updateSpan(spanId, effectiveAttributes)
                if (!res.value) return false

                workingState = res.state
                val mergedPayload = workingState.spanAttributes[spanId] ?: effectiveAttributes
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

                // Track positions in `items` for `BlockBreak` so we can resolve their FugueIds
                data class PendingBlockSplit(
                    val breakItemOffset: Int,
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
                for ([blockIdx, pBlock] in blocks.withIndex()) {
                    if (blockIdx > 0 || splitBeforeFirstBlock) {
                        val breakOffset = items.size
                        items.add(RichTextItem.BlockBreak)
                        pendingSplits.add(
                            PendingBlockSplit(
                                breakItemOffset = breakOffset,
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
                    val endsAt =
                        if (validSpans.isEmpty()) emptyMap() else validSpans.groupBy { it.end }

                    for (pos in 0..plainLen) {
                        endsAt[pos]?.forEach { span ->
                            val offset = items.size
                            items.add(
                                RichTextItem.SpanAnchor(
                                    span.spanId,
                                    SpanAnchorType.End,
                                    span.expand,
                                ),
                            )
                            endAnchorOffsetBySpanId[span.spanId] = offset
                        }
                        startsAt[pos]?.forEach { span ->
                            val offset = items.size
                            items.add(
                                RichTextItem.SpanAnchor(
                                    span.spanId,
                                    SpanAnchorType.Start,
                                    span.expand,
                                ),
                            )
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

                var attrBaseLamport = newState.maxLamport()
                val blockAttrMap = LinkedHashMap<BlockId, Block>(pendingSplits.size)
                val splitByBreakOffset = HashMap<Int, PendingBlockSplit>(pendingSplits.size)
                for (split in pendingSplits) {
                    val breakId = insertedIds[split.breakItemOffset]
                    val blockId = BlockId(breakId)
                    val attr =
                        if (split.attributes is StampedAttribute<*>) {
                            @Suppress("UNCHECKED_CAST")
                            val stamped = split.attributes as StampedAttribute<Block>
                            attrBaseLamport = maxOf(attrBaseLamport, stamped.lamport) + 1L
                            stamped.stamp(
                                newState.blockAttributes[blockId],
                                attrBaseLamport,
                                replicaId,
                            )
                        } else {
                            split.attributes
                        }
                    blockAttrMap[blockId] = attr
                    splitByBreakOffset[split.breakItemOffset] = split
                }
                if (blockAttrMap.isNotEmpty()) {
                    val [updatedBlocks, deltaBlocks] = newState.blockAttributes.putAll(blockAttrMap)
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
                    val attr =
                        if (ps.attributes is StampedAttribute<*>) {
                            @Suppress("UNCHECKED_CAST")
                            val stamped = ps.attributes as StampedAttribute<Span>
                            attrBaseLamport = maxOf(attrBaseLamport, stamped.lamport) + 1L
                            stamped.stamp(
                                newState.spanAttributes[ps.spanId],
                                attrBaseLamport,
                                replicaId,
                            )
                        } else {
                            ps.attributes
                        }
                    spanAttrMap[ps.spanId] = attr
                    spanByStartAnchorId[ps.spanId] = ps
                }
                if (spanAttrMap.isNotEmpty()) {
                    val [updatedSpans, deltaSpans] = newState.spanAttributes.putAll(spanAttrMap)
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

                    val split = splitByBreakOffset[i]
                    if (split != null) {
                        val bId = BlockId(id)
                        recordedEntries.add(
                            RichTextUndoEntry(
                                editType = RichTextEditType.SPLIT_BLOCK,
                                fugueId = id,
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
                    } else if (
                        item is RichTextItem.SpanAnchor && item.type == SpanAnchorType.Start
                    ) {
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
        }
    }

    // -------------------------------------------------------------------------
    // Undo & Redo (O(log N) incremental rope updates)
    // -------------------------------------------------------------------------

    @Suppress("UNCHECKED_CAST")
    override fun undo(): Boolean {
        val initialState = currentState
        var workingState = initialState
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
                    }

                    RichTextEditType.JOIN_BLOCK -> {
                        entry.blockId?.let { b ->
                            if (!idAction.containsKey(b.id)) idAction[b.id] = false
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
                if (workingRope.compactPositions.containsKey(id)) {
                    continue
                }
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
                        val prevAttr = entry.previousBlockAttributes
                        if (prevAttr != null) {
                            val restoredAttr: Block =
                                if (prevAttr is StampedAttribute<*> && prevAttr.lamport == 0L) {
                                    val stamped = prevAttr as StampedAttribute<Block>
                                    val existing = workingState.blockAttributes[bId]
                                    val existingLamport =
                                        (existing as? StampedAttribute<*>)?.lamport ?: 0L
                                    val nextLamp =
                                        maxOf(
                                            workingState.maxLamport(),
                                            existingLamport,
                                            stamped.lamport,
                                        ) + 1L
                                    stamped.stamp(existing, nextLamp, replicaId)
                                } else {
                                    prevAttr
                                }
                            val [newBlockAttrs, deltaBlock] =
                                workingState.blockAttributes.put(bId, restoredAttr)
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
                            if (prevAttr is StampedAttribute<*>) {
                                val stamped = prevAttr as StampedAttribute<Block>
                                val currentLamport =
                                    (workingState.blockAttributes[bId] as? StampedAttribute<*>)
                                        ?.lamport ?: 0L
                                val nextLamp =
                                    maxOf(
                                        workingState.maxLamport(),
                                        currentLamport,
                                        stamped.lamport,
                                    ) + 1L
                                stamped.stamp(null, nextLamp, replicaId)
                            } else {
                                prevAttr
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
                            val restoredSpan: Span =
                                if (prevSpan is StampedAttribute<*> && prevSpan.lamport == 0L) {
                                    val stamped = prevSpan as StampedAttribute<Span>
                                    val existing = workingState.spanAttributes[sId]
                                    val existingLamport =
                                        (existing as? StampedAttribute<*>)?.lamport ?: 0L
                                    val nextLamp =
                                        maxOf(
                                            workingState.maxLamport(),
                                            existingLamport,
                                            stamped.lamport,
                                        ) + 1L
                                    stamped.stamp(existing, nextLamp, replicaId)
                                } else {
                                    prevSpan
                                }
                            val [newSpanAttrs, deltaSpan] =
                                workingState.spanAttributes.put(sId, restoredSpan)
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
                        val restoredSpan: Span? =
                            if (prevSpan is StampedAttribute<*>) {
                                val stamped = prevSpan as StampedAttribute<Span>
                                val currentLamport =
                                    (workingState.spanAttributes[sId] as? StampedAttribute<*>)
                                        ?.lamport ?: 0L
                                val nextLamp =
                                    maxOf(
                                        workingState.maxLamport(),
                                        currentLamport,
                                        stamped.lamport,
                                    ) + 1L
                                stamped.stamp(null, nextLamp, replicaId)
                            } else {
                                prevSpan
                            }
                        val result = workingState.setSpan(sId, restoredSpan)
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
            updateLocalState(workingState, workingRope, accumulatedPatch, initialState)
        }

        return success
    }

    @Suppress("UNCHECKED_CAST")
    override fun redo(): Boolean {
        val initialState = currentState
        var workingState = initialState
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
                    }

                    RichTextEditType.JOIN_BLOCK -> {
                        entry.blockId?.let { b -> idAction[b.id] = false }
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
                if (workingRope.compactPositions.containsKey(id)) {
                    continue
                }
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
                        val newAttr = entry.newBlockAttributes
                        if (newAttr != null) {
                            val restoredAttr: Block =
                                if (newAttr is StampedAttribute<*> && newAttr.lamport == 0L) {
                                    val stamped = newAttr as StampedAttribute<Block>
                                    val existing = workingState.blockAttributes[bId]
                                    val existingLamport =
                                        (existing as? StampedAttribute<*>)?.lamport ?: 0L
                                    val nextLamp =
                                        maxOf(
                                            workingState.maxLamport(),
                                            existingLamport,
                                            stamped.lamport,
                                        ) + 1L
                                    stamped.stamp(existing, nextLamp, replicaId)
                                } else {
                                    newAttr
                                }
                            val [newBlockAttrs, deltaBlock] =
                                workingState.blockAttributes.put(bId, restoredAttr)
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
                            if (newAttr is StampedAttribute<*>) {
                                val stamped = newAttr as StampedAttribute<Block>
                                val currentLamport =
                                    (workingState.blockAttributes[bId] as? StampedAttribute<*>)
                                        ?.lamport ?: 0L
                                val nextLamp =
                                    maxOf(
                                        workingState.maxLamport(),
                                        currentLamport,
                                        stamped.lamport,
                                    ) + 1L
                                stamped.stamp(null, nextLamp, replicaId)
                            } else {
                                newAttr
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
                            val restoredSpan: Span =
                                if (newSpan is StampedAttribute<*> && newSpan.lamport == 0L) {
                                    val stamped = newSpan as StampedAttribute<Span>
                                    val existing = workingState.spanAttributes[sId]
                                    val existingLamport =
                                        (existing as? StampedAttribute<*>)?.lamport ?: 0L
                                    val nextLamp =
                                        maxOf(
                                            workingState.maxLamport(),
                                            existingLamport,
                                            stamped.lamport,
                                        ) + 1L
                                    stamped.stamp(existing, nextLamp, replicaId)
                                } else {
                                    newSpan
                                }
                            val [newSpanAttrs, deltaSpan] =
                                workingState.spanAttributes.put(sId, restoredSpan)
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
                        val restoredSpan: Span? =
                            if (newSpan is StampedAttribute<*>) {
                                val stamped = newSpan as StampedAttribute<Span>
                                val currentLamport =
                                    (workingState.spanAttributes[sId] as? StampedAttribute<*>)
                                        ?.lamport ?: 0L
                                val nextLamp =
                                    maxOf(
                                        workingState.maxLamport(),
                                        currentLamport,
                                        stamped.lamport,
                                    ) + 1L
                                stamped.stamp(null, nextLamp, replicaId)
                            } else {
                                newSpan
                            }
                        val result = workingState.setSpan(sId, restoredSpan)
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
            updateLocalState(workingState, workingRope, accumulatedPatch, initialState)
        }

        return success
    }

    public fun piece(other: RichText<Block, Span>): Boolean = piece(other.currentState)

    public companion object {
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
    }
}
