package io.github.ptitjes.lava.core.crdt.rope

import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.CaretBias
import io.github.ptitjes.lava.core.crdt.NoBlock
import io.github.ptitjes.lava.core.crdt.Position
import io.github.ptitjes.lava.core.crdt.RichBlockRange
import io.github.ptitjes.lava.core.crdt.RichSpanRange
import io.github.ptitjes.lava.core.crdt.RichTextCrdt
import io.github.ptitjes.lava.core.crdt.RichTextRope
import io.github.ptitjes.lava.core.crdt.fugue.ReversibleDeletions
import io.github.ptitjes.lava.core.crdt.fugue.UndoableFugue
import io.github.ptitjes.lava.core.crdt.span.AnchorType
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.crdt.span.RichTextItem
import io.github.ptitjes.lava.core.crdt.span.SpanId
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.Quilted

/**
 * Individual entity stored in a [BTreeRichTextRope], representing one element of
 * `UndoableFugue<RichTextItem>.baseSequence` (including zero-weight tombstones,
 * [RichTextItem.BlockMarker]s, and [RichTextItem.Anchor]s).
 */
internal data class RichTextEntity(
    override val id: FugueId,
    val item: RichTextItem,
    override val deleted: Boolean,
    val precedingNewlineId: FugueId? = null,
    override val tag: Double = 0.0,
) : BaseTextEntity {
    override val visibleChar: Char?
        get() = if (!deleted && item is RichTextItem.Text) item.char else null

    /**
     * `true` iff this entity is a non-deleted [RichTextItem.BlockMarker] immediately following a
     * non-deleted `\n` character.
     */
    val isActiveBlockMarker: Boolean
        get() = !deleted && item is RichTextItem.BlockMarker && precedingNewlineId != null

    override val openedBlockId: BlockId?
        get() =
            if (!deleted && item is RichTextItem.BlockMarker && precedingNewlineId != null) {
                BlockId(precedingNewlineId)
            } else {
                null
            }
}

/** Monoid summary for [BTreeRichTextRope] subtrees. */
internal data class RichTextMetric(
    override val entityCount: Int,
    override val charCount: Int,
    override val newlineCount: Int,
    override val blockCount: Int,
    val startSpanIds: Set<SpanId> = emptySet(),
    val endSpanIds: Set<SpanId> = emptySet(),
    override val openedBlockIds: Set<BlockId> = emptySet(),
    override val maxTag: Double = Double.NEGATIVE_INFINITY,
) : BaseTextMetric {
    val hasAnyAnchors: Boolean
        get() = startSpanIds.isNotEmpty() || endSpanIds.isNotEmpty()

    companion object {
        val ZERO: RichTextMetric =
            RichTextMetric(
                entityCount = 0,
                charCount = 0,
                newlineCount = 0,
                blockCount = 0,
                startSpanIds = emptySet(),
                endSpanIds = emptySet(),
                openedBlockIds = emptySet(),
                maxTag = Double.NEGATIVE_INFINITY,
            )
    }
}

internal object RichTextMetricMonoid : Monoid<RichTextMetric> {
    override val zero: RichTextMetric = RichTextMetric.ZERO

    override fun combine(a: RichTextMetric, b: RichTextMetric): RichTextMetric {
        if (a === zero) return b
        if (b === zero) return a
        val mergedStarts =
            when {
                a.startSpanIds.isEmpty() -> b.startSpanIds
                b.startSpanIds.isEmpty() -> a.startSpanIds
                else -> a.startSpanIds + b.startSpanIds
            }
        val mergedEnds =
            when {
                a.endSpanIds.isEmpty() -> b.endSpanIds
                b.endSpanIds.isEmpty() -> a.endSpanIds
                else -> a.endSpanIds + b.endSpanIds
            }
        val mergedBlocks =
            when {
                a.openedBlockIds.isEmpty() -> b.openedBlockIds
                b.openedBlockIds.isEmpty() -> a.openedBlockIds
                else -> a.openedBlockIds + b.openedBlockIds
            }
        return RichTextMetric(
            entityCount = a.entityCount + b.entityCount,
            charCount = a.charCount + b.charCount,
            newlineCount = a.newlineCount + b.newlineCount,
            blockCount = a.blockCount + b.blockCount,
            startSpanIds = mergedStarts,
            endSpanIds = mergedEnds,
            openedBlockIds = mergedBlocks,
            maxTag = maxOf(a.maxTag, b.maxTag),
        )
    }
}

internal object RichTextEntityMeasurer : Measurer<RichTextEntity, RichTextMetric> {
    override fun measure(element: RichTextEntity): RichTextMetric {
        if (element.deleted) {
            return RichTextMetric(
                entityCount = 1,
                charCount = 0,
                newlineCount = 0,
                blockCount = 0,
                startSpanIds = emptySet(),
                endSpanIds = emptySet(),
                openedBlockIds = emptySet(),
                maxTag = element.tag,
            )
        }
        return when (val item = element.item) {
            is RichTextItem.Text -> {
                val isNewline = if (item.char == '\n') 1 else 0
                RichTextMetric(
                    entityCount = 1,
                    charCount = 1,
                    newlineCount = isNewline,
                    blockCount = 0,
                    startSpanIds = emptySet(),
                    endSpanIds = emptySet(),
                    openedBlockIds = emptySet(),
                    maxTag = element.tag,
                )
            }
            is RichTextItem.BlockMarker ->
                RichTextMetric(
                    entityCount = 1,
                    charCount = 0,
                    newlineCount = 0,
                    blockCount = if (element.precedingNewlineId != null) 1 else 0,
                    startSpanIds = emptySet(),
                    endSpanIds = emptySet(),
                    openedBlockIds =
                        if (element.precedingNewlineId != null) {
                            setOf(BlockId(element.precedingNewlineId))
                        } else {
                            emptySet()
                        },
                    maxTag = element.tag,
                )
            is RichTextItem.Anchor ->
                when (item.type) {
                    AnchorType.Start ->
                        RichTextMetric(
                            entityCount = 1,
                            charCount = 0,
                            newlineCount = 0,
                            blockCount = 0,
                            startSpanIds = setOf(item.spanId),
                            endSpanIds = emptySet(),
                            openedBlockIds = emptySet(),
                            maxTag = element.tag,
                        )
                    AnchorType.End ->
                        RichTextMetric(
                            entityCount = 1,
                            charCount = 0,
                            newlineCount = 0,
                            blockCount = 0,
                            startSpanIds = emptySet(),
                            endSpanIds = setOf(item.spanId),
                            openedBlockIds = emptySet(),
                            maxTag = element.tag,
                        )
                }
        }
    }
}

/**
 * Immutable [RichTextRope]`<Block, Span>` backed by a persistent [MetricBTree] over [RichTextItem]
 * entities (`Text`, `BlockMarker`, and `Anchor`, including zero-weight tombstones).
 */
internal class BTreeRichTextRope<out Block, out Span>
internal constructor(
    tree: MetricBTree<RichTextEntity, RichTextMetric>,
    val blockAttributes: Map<BlockId, Block>,
    val defaultBlockAttributes: Block,
    val spanAttributes: Map<SpanId, Span>,
    idToTag: Map<FugueId, Double> = emptyMap(),
    compactPositions: Map<FugueId, FugueId> = emptyMap(),
) :
    BTreeBaseTextRope<RichTextEntity, RichTextMetric, RichBlockRange<Block>>(
        tree,
        idToTag,
        compactPositions,
    ),
    RichTextRope<Block, Span> {

    private fun blockAttrFor(blockId: BlockId): Block =
        blockAttributes[blockId] ?: defaultBlockAttributes

    override fun createBlockRange(
        id: BlockId,
        blockIndex: Int,
        charRange: IntRange,
        lineRange: IntRange,
    ): RichBlockRange<Block> =
        RichBlockRange(
            id = id,
            blockIndex = blockIndex,
            charRange = charRange,
            lineRange = lineRange,
            attributes = blockAttrFor(id),
        )

    fun findBlockMarkerEntityIndex(blockId: BlockId): Int? =
        findBlockSplitterEntityIndex(blockId).takeIf { it >= 0 }

    override fun prefixMetricAfterBlockNewline(
        splitterEntityIndex: Int,
        prefixBeforeSplitter: RichTextMetric,
    ): RichTextMetric = prefixBeforeSplitter

    override fun stepPastAdjacentBlockSplitter(entityIndex: Int): Int =
        stepPastActiveBlockMarker(entityIndex)

    // -------------------------------------------------------------------------
    // Peritext Entity-Index Resolution (O(log N))
    // -------------------------------------------------------------------------

    /**
     * Resolve the `baseSequence` `entityIndex` (in `0..entityCount`) where a new character at
     * visible character [index] (in `0..length`) should be inserted in $O(\log N)$ time.
     *
     * Rules (`ADR 0019`):
     * 1. Starts immediately after the `(index - 1)`-th visible character (or `0` when `index ==
     *    0`).
     * 2. Steps past any active [RichTextItem.BlockMarker] (and any intervening tombstones)
     *    associated with `\n` at `(index - 1)` so newly inserted text is never trapped between `\n`
     *    and its [RichTextItem.BlockMarker].
     * 3. Steps past any span anchors at the boundary according to [bias] and each anchor's
     *    [ExpandBehavior]:
     *     - [CaretBias.Right] (default forward typing): steps past [AnchorType.Start] anchors with
     *       `ExpandBehavior.Before` or `ExpandBehavior.Both` (and any tombstones before them),
     *       inserting text *inside* expanding start anchors. Does NOT step past [AnchorType.End]
     *       anchors.
     *     - [CaretBias.Left] (backward typing / prepending at boundary): steps past
     *       [AnchorType.End] anchors with `ExpandBehavior.None` or `ExpandBehavior.Before` (and any
     *       tombstones before them), staying to the left of [AnchorType.Start] anchors and
     *       expanding [AnchorType.End] anchors.
     */
    public fun resolveInsertEntityIndex(
        index: Int,
        bias: CaretBias = CaretBias.Right,
    ): Int {
        if (index < 0 || index > length) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        }
        var cur = rawEntityIndexAfterPrecedingChar(index)

        // Step past an active BlockMarker (and any tombstones preceding that active BlockMarker)
        cur = stepPastActiveBlockMarker(cur)

        // Now walk the zero-char-weight run of anchors and tombstones between (index - 1) and
        // index.
        var scanIdx = cur
        while (scanIdx < tree.size) {
            val entity = tree[scanIdx]
            if (entity.deleted) {
                scanIdx++
                continue
            }
            when (val item = entity.item) {
                is RichTextItem.Text -> break
                is RichTextItem.BlockMarker -> {
                    if (entity.isActiveBlockMarker) {
                        scanIdx++
                        cur = scanIdx
                    } else {
                        break
                    }
                }
                is RichTextItem.Anchor -> {
                    val shouldStepPast =
                        when (item.type) {
                            AnchorType.Start ->
                                when (bias) {
                                    CaretBias.Right ->
                                        item.expand == ExpandBehavior.Before ||
                                            item.expand == ExpandBehavior.Both
                                    CaretBias.Left -> false
                                }
                            AnchorType.End ->
                                item.expand == ExpandBehavior.None ||
                                    item.expand == ExpandBehavior.Before
                        }
                    if (shouldStepPast) {
                        scanIdx++
                        cur = scanIdx
                    } else {
                        break
                    }
                }
            }
        }
        return cur
    }

    /** Overload of [resolveInsertEntityIndex] accepting a 0-based [position] `(line, column)`. */
    public fun resolveInsertEntityIndex(
        position: Position,
        bias: CaretBias = CaretBias.Right,
    ): Int = resolveInsertEntityIndex(positionToIndex(position), bias)

    /**
     * Resolve the `baseSequence` `entityIndex` (in `0..entityCount`) where a new [AnchorType.Start]
     * anchor at visible character [startIndex] (in `0..length`) should be inserted in $O(\log N)$
     * time.
     *
     * Always steps past an active [RichTextItem.BlockMarker] after `\n` so span start anchors never
     * wedge between `\n` and its [RichTextItem.BlockMarker].
     */
    @Suppress("UnusedParameter")
    public fun resolveSpanStartEntityIndex(
        startIndex: Int,
        expand: ExpandBehavior = ExpandBehavior.Both,
    ): Int {
        if (startIndex < 0 || startIndex > length) {
            throw IndexOutOfBoundsException(
                "Start index $startIndex out of bounds for length $length",
            )
        }
        val raw = rawEntityIndexAfterPrecedingChar(startIndex)
        return stepPastActiveBlockMarker(raw)
    }

    /**
     * Overload of [resolveSpanStartEntityIndex] accepting a 0-based [position] `(line, column)`.
     */
    public fun resolveSpanStartEntityIndex(
        position: Position,
        expand: ExpandBehavior = ExpandBehavior.Both,
    ): Int = resolveSpanStartEntityIndex(positionToIndex(position), expand)

    /**
     * Resolve the `baseSequence` `entityIndex` (in `0..entityCount`) where a new [AnchorType.End]
     * anchor at exclusive visible character [endIndex] (in `0..length`) should be inserted in
     * $O(\log N)$ time.
     *
     * Always steps past an active [RichTextItem.BlockMarker] after `\n` so span end anchors never
     * wedge between `\n` and its [RichTextItem.BlockMarker].
     */
    @Suppress("UnusedParameter")
    public fun resolveSpanEndEntityIndex(
        endIndex: Int,
        expand: ExpandBehavior = ExpandBehavior.Both,
    ): Int {
        if (endIndex < 0 || endIndex > length) {
            throw IndexOutOfBoundsException("End index $endIndex out of bounds for length $length")
        }
        val raw = rawEntityIndexAfterPrecedingChar(endIndex)
        return stepPastActiveBlockMarker(raw)
    }

    /** Overload of [resolveSpanEndEntityIndex] accepting a 0-based [position] `(line, column)`. */
    public fun resolveSpanEndEntityIndex(
        position: Position,
        expand: ExpandBehavior = ExpandBehavior.Both,
    ): Int = resolveSpanEndEntityIndex(positionToIndex(position), expand)

    /** Resolve the `(startEntityIndex, endEntityIndex)` pair for formatting a span over [range]. */
    public fun resolveSpanEntityRange(
        range: IntRange,
        expand: ExpandBehavior = ExpandBehavior.Both,
    ): Pair<Int, Int> {
        val startChar = range.first
        val endExclusiveChar = if (range.isEmpty()) range.first else range.last + 1
        val startEntityIdx = resolveSpanStartEntityIndex(startChar, expand)
        val endEntityIdx = resolveSpanEndEntityIndex(endExclusiveChar, expand)
        return startEntityIdx to endEntityIdx
    }

    /**
     * Advance [entityIndex] past an active [RichTextItem.BlockMarker] (and any intervening
     * tombstones) if present.
     */
    private fun stepPastActiveBlockMarker(entityIndex: Int): Int {
        if (entityIndex >= tree.size) return entityIndex
        var idx = entityIndex
        while (idx < tree.size) {
            val entity = tree[idx]
            if (entity.deleted) {
                idx++
                continue
            }
            if (entity.isActiveBlockMarker) {
                return idx + 1
            }
            break
        }
        return entityIndex
    }

    // -------------------------------------------------------------------------
    // Span Queries (O(log N + K))
    // -------------------------------------------------------------------------

    override val spans: List<RichSpanRange<Span>>
        get() {
            val rootSummary = tree.summary
            val candidateIds = rootSummary.startSpanIds.intersect(rootSummary.endSpanIds)
            if (candidateIds.isEmpty()) return emptyList()
            return resolveCandidateSpans(candidateIds)
        }

    override fun spanById(spanId: SpanId): RichSpanRange<Span>? {
        val rootSummary = tree.summary
        if (spanId !in rootSummary.startSpanIds || spanId !in rootSummary.endSpanIds) {
            return null
        }
        return resolveSpanByIdInternal(spanId)
    }

    override fun spansAt(index: Int): List<RichSpanRange<Span>> {
        if (index < 0 || index >= length) return emptyList()
        val firstEntityAtChar =
            if (index == 0) {
                0
            } else {
                rawEntityIndexAfterPrecedingChar(index)
            }
        val nextCharEntityIdx = charIndexToEntityIndex(index) + 1
        val startsBeforeOrAt = tree.prefixSummary(nextCharEntityIdx).startSpanIds
        if (startsBeforeOrAt.isEmpty()) return emptyList()
        val endsAtOrAfter = tree.rangeSummary(firstEntityAtChar, tree.size).endSpanIds
        val candidates = startsBeforeOrAt.intersect(endsAtOrAfter)
        if (candidates.isEmpty()) return emptyList()

        val resolved = resolveCandidateSpans(candidates)
        return resolved.filter { span ->
            if (span.start == span.end) {
                index == span.start
            } else {
                index in span.start until span.end
            }
        }
    }

    override fun spansAt(position: Position): List<RichSpanRange<Span>> {
        val index = positionToIndex(position)
        return spansAt(index)
    }

    override fun spansIn(range: IntRange): List<RichSpanRange<Span>> {
        if (range.isEmpty()) return emptyList()
        val startChar = range.first.coerceAtLeast(0)
        val endInclusiveChar = range.last.coerceAtMost(length)
        if (startChar > endInclusiveChar) return emptyList()

        val firstCharAfterEndEntityIdx =
            if (endInclusiveChar + 1 < length) {
                charIndexToEntityIndex(endInclusiveChar + 1)
            } else {
                tree.size
            }
        val firstEntityAtStartChar =
            if (startChar == 0) {
                0
            } else {
                rawEntityIndexAfterPrecedingChar(startChar)
            }

        val startsBeforeEnd = tree.prefixSummary(firstCharAfterEndEntityIdx).startSpanIds
        if (startsBeforeEnd.isEmpty()) return emptyList()
        val endsAfterStart = tree.rangeSummary(firstEntityAtStartChar, tree.size).endSpanIds
        val candidates = startsBeforeEnd.intersect(endsAfterStart)
        if (candidates.isEmpty()) return emptyList()

        return resolveCandidateSpans(candidates).filter { span ->
            if (span.start == span.end) {
                span.start in range
            } else {
                span.start <= range.last && span.end > range.first
            }
        }
    }

    fun findSpanAnchorIds(spanId: SpanId): List<FugueId> {
        if (tree.isEmpty()) return emptyList()
        val inRoot = spanId in tree.summary.startSpanIds || spanId in tree.summary.endSpanIds
        if (!inRoot) return emptyList()
        val result = ArrayList<FugueId>()
        collectSpanAnchorIdsInNode(tree.root, spanId, result)
        return result
    }

    private fun collectSpanAnchorIdsInNode(
        node: MetricBTree.Node<RichTextEntity, RichTextMetric>,
        spanId: SpanId,
        out: MutableList<FugueId>,
    ) {
        when (node) {
            is MetricBTree.Node.Leaf -> {
                for (entity in node.items) {
                    if (!entity.deleted) {
                        val item = entity.item
                        if (item is RichTextItem.Anchor && item.spanId == spanId) {
                            out.add(entity.id)
                        }
                    }
                }
            }
            is MetricBTree.Node.Internal -> {
                for (child in node.children) {
                    if (
                        spanId in child.summary.startSpanIds || spanId in child.summary.endSpanIds
                    ) {
                        collectSpanAnchorIdsInNode(child, spanId, out)
                    }
                }
            }
        }
    }

    private fun findSpanAnchor(
        spanId: SpanId,
        type: AnchorType,
    ): Triple<Int, RichTextItem.Anchor, Int>? {
        if (tree.isEmpty()) return null
        val inRoot =
            if (type == AnchorType.Start) {
                spanId in tree.summary.startSpanIds
            } else {
                spanId in tree.summary.endSpanIds
            }
        if (!inRoot) return null
        return findSpanAnchorInNode(tree.root, spanId, type, 0, 0)
    }

    private fun findSpanAnchorInNode(
        node: MetricBTree.Node<RichTextEntity, RichTextMetric>,
        spanId: SpanId,
        type: AnchorType,
        prefixEntities: Int,
        prefixChars: Int,
    ): Triple<Int, RichTextItem.Anchor, Int>? {
        when (node) {
            is MetricBTree.Node.Leaf -> {
                var runningChars = prefixChars
                var latest: Triple<Int, RichTextItem.Anchor, Int>? = null
                for (i in node.items.indices) {
                    val entity = node.items[i]
                    if (!entity.deleted) {
                        val item = entity.item
                        if (
                            item is RichTextItem.Anchor &&
                                item.spanId == spanId &&
                                item.type == type
                        ) {
                            latest = Triple(prefixEntities + i, item, runningChars)
                        }
                        if (item is RichTextItem.Text) {
                            runningChars += 1
                        }
                    }
                }
                return latest
            }
            is MetricBTree.Node.Internal -> {
                var runningEntities = prefixEntities
                var runningChars = prefixChars
                var latest: Triple<Int, RichTextItem.Anchor, Int>? = null
                for (child in node.children) {
                    val inChild =
                        if (type == AnchorType.Start) {
                            spanId in child.summary.startSpanIds
                        } else {
                            spanId in child.summary.endSpanIds
                        }
                    if (inChild) {
                        val res =
                            findSpanAnchorInNode(child, spanId, type, runningEntities, runningChars)
                        if (res != null) {
                            latest = res
                        }
                    }
                    runningEntities += child.size
                    runningChars += child.summary.charCount
                }
                return latest
            }
        }
    }

    private fun resolveSpanByIdInternal(spanId: SpanId): RichSpanRange<Span>? {
        return resolveSpanByIdWithOrder(spanId)?.second
    }

    private fun resolveSpanByIdWithOrder(spanId: SpanId): Pair<Int, RichSpanRange<Span>>? {
        val payload = spanAttributes[spanId] ?: return null
        val startAnchor = findSpanAnchor(spanId, AnchorType.Start) ?: return null
        val endAnchor = findSpanAnchor(spanId, AnchorType.End) ?: return null
        val (startEntityIdx, startAnchorItem, startChar) = startAnchor
        val (endEntityIdx, _, endChar) = endAnchor
        if (startEntityIdx > endEntityIdx || startChar > endChar) return null

        return startEntityIdx to
            RichSpanRange(
                spanId = spanId,
                start = startChar,
                end = endChar,
                payload = payload,
                expand = startAnchorItem.expand,
            )
    }

    private fun resolveCandidateSpans(candidateIds: Set<SpanId>): List<RichSpanRange<Span>> {
        if (candidateIds.isEmpty()) return emptyList()
        val resolvedWithOrder = ArrayList<Pair<Int, RichSpanRange<Span>>>(candidateIds.size)
        for (spanId in candidateIds) {
            val resolved = resolveSpanByIdWithOrder(spanId) ?: continue
            resolvedWithOrder.add(resolved)
        }
        resolvedWithOrder.sortBy { it.first }
        return resolvedWithOrder.map { it.second }
    }

    // -------------------------------------------------------------------------
    // Incremental O(log N) Rope Updates (Entities, Deletions, Block/Span Attrs)
    // -------------------------------------------------------------------------

    /**
     * Insert a single `(id, item, deleted)` entity at [entityIndex] in $O(\log N)$ time,
     * maintaining active [RichTextItem.BlockMarker] adjacency invariants automatically.
     */
    fun insertEntity(
        entityIndex: Int,
        id: FugueId,
        item: RichTextItem,
        deleted: Boolean = false,
    ): BTreeRichTextRope<Block, Span> {
        val tag = computeInsertTag(entityIndex)
        val rawEntity =
            RichTextEntity(
                id = id,
                item = item,
                deleted = deleted,
                precedingNewlineId = null,
                tag = tag,
            )
        var newTree = tree.insert(entityIndex, rawEntity)
        val newIdToTag = idToTag + (id to tag)
        newTree = reconcileBlockMarkersAround(newTree, entityIndex)

        return BTreeRichTextRope(
            tree = newTree,
            blockAttributes = blockAttributes,
            defaultBlockAttributes = defaultBlockAttributes,
            spanAttributes = spanAttributes,
            idToTag = newIdToTag,
            compactPositions = compactPositions,
        )
    }

    /** Insert a batch of `(id, item, deleted)` entities starting at [entityIndex]. */
    public fun insertEntities(
        entityIndex: Int,
        entities: List<Triple<FugueId, RichTextItem, Boolean>>,
    ): BTreeRichTextRope<Block, Span> {
        if (entities.isEmpty()) return this
        if (entities.size == 1) {
            val (id, item, deleted) = entities[0]
            return insertEntity(entityIndex, id, item, deleted)
        }
        val tags = computeBatchInsertTags(entityIndex, entities.size)
        val rawEntities = ArrayList<RichTextEntity>(entities.size)
        val newIdToTag = HashMap<FugueId, Double>(idToTag.size + entities.size)
        newIdToTag.putAll(idToTag)
        for (i in entities.indices) {
            val (id, item, deleted) = entities[i]
            val tag = tags[i]
            rawEntities.add(
                RichTextEntity(
                    id = id,
                    item = item,
                    deleted = deleted,
                    precedingNewlineId = null,
                    tag = tag,
                ),
            )
            newIdToTag[id] = tag
        }
        var newTree = tree.insertAll(entityIndex, rawEntities)
        val k = entities.size

        for (offset in entities.indices) {
            val item = entities[offset].second
            if (
                item is RichTextItem.BlockMarker ||
                    (offset + 1 < entities.size &&
                        entities[offset + 1].second is RichTextItem.BlockMarker)
            ) {
                newTree = reconcileBlockMarkersAround(newTree, entityIndex + offset)
            }
        }
        newTree = reconcileBlockMarkersAround(newTree, entityIndex)
        newTree = reconcileBlockMarkersAround(newTree, entityIndex + k - 1)

        return BTreeRichTextRope(
            tree = newTree,
            blockAttributes = blockAttributes,
            defaultBlockAttributes = defaultBlockAttributes,
            spanAttributes = spanAttributes,
            idToTag = newIdToTag,
            compactPositions = compactPositions,
        )
    }

    /**
     * Update the deletion status of the entity at [entityIndex] in $O(\log N)$ time, maintaining
     * active [RichTextItem.BlockMarker] adjacency invariants automatically.
     */
    public fun setEntityDeletedAt(
        entityIndex: Int,
        deleted: Boolean,
    ): BTreeRichTextRope<Block, Span> {
        val existing = tree[entityIndex]
        if (existing.deleted == deleted) return this
        val updatedEntity =
            existing.copy(
                deleted = deleted,
                precedingNewlineId = if (deleted) null else existing.precedingNewlineId,
            )
        var newTree = tree.set(entityIndex, updatedEntity)
        newTree = reconcileBlockMarkersAround(newTree, entityIndex)

        return BTreeRichTextRope(
            tree = newTree,
            blockAttributes = blockAttributes,
            defaultBlockAttributes = defaultBlockAttributes,
            spanAttributes = spanAttributes,
            idToTag = idToTag,
            compactPositions = compactPositions,
        )
    }

    /** Update the deletion status of the entity with [id] in $O(\log N)$ time. */
    public fun setEntityDeleted(id: FugueId, deleted: Boolean): BTreeRichTextRope<Block, Span> {
        val entityIndex = entityIndexOf(id)
        if (entityIndex < 0) return this
        return setEntityDeletedAt(entityIndex, deleted)
    }

    /** Update the deletion status of a collection of entities in $O(K \log N)$ time. */
    public fun setEntitiesDeleted(
        deletions: Map<FugueId, Boolean>,
    ): BTreeRichTextRope<Block, Span> {
        if (deletions.isEmpty()) return this
        var currentTree = tree
        val reconcileIndices = ArrayList<Int>()
        var modified = false

        for ((id, deleted) in deletions) {
            val entityIndex = entityIndexOf(id)
            if (entityIndex < 0 || entityIndex >= currentTree.size) continue
            val existing = currentTree[entityIndex]
            if (existing.deleted == deleted) continue
            val updatedEntity =
                existing.copy(
                    deleted = deleted,
                    precedingNewlineId = if (deleted) null else existing.precedingNewlineId,
                )
            currentTree = currentTree.set(entityIndex, updatedEntity)
            modified = true
            if (
                existing.item is RichTextItem.BlockMarker ||
                    existing.item == RichTextItem.Text('\n')
            ) {
                reconcileIndices.add(entityIndex)
            }
        }

        if (!modified) return this

        for (idx in reconcileIndices) {
            currentTree = reconcileBlockMarkersAround(currentTree, idx)
        }

        return BTreeRichTextRope(
            tree = currentTree,
            blockAttributes = blockAttributes,
            defaultBlockAttributes = defaultBlockAttributes,
            spanAttributes = spanAttributes,
            idToTag = idToTag,
            compactPositions = compactPositions,
        )
    }

    /** Return a copy of this rope with updated [blockAttributes] for [blockId] in $O(1)$ time. */
    public fun withBlockAttributes(
        blockId: BlockId,
        attributes: @UnsafeVariance Block,
    ): BTreeRichTextRope<Block, Span> =
        BTreeRichTextRope(
            tree = tree,
            blockAttributes = blockAttributes + (blockId to attributes),
            defaultBlockAttributes = defaultBlockAttributes,
            spanAttributes = spanAttributes,
            idToTag = idToTag,
            compactPositions = compactPositions,
        )

    /** Return a copy of this rope replacing the full [newBlockAttributes] map in $O(1)$ time. */
    public fun withBlockAttributesMap(
        newBlockAttributes: Map<BlockId, @UnsafeVariance Block>,
    ): BTreeRichTextRope<Block, Span> =
        BTreeRichTextRope(
            tree = tree,
            blockAttributes = newBlockAttributes,
            defaultBlockAttributes = defaultBlockAttributes,
            spanAttributes = spanAttributes,
            idToTag = idToTag,
            compactPositions = compactPositions,
        )

    /** Return a copy of this rope with updated [spanAttributes] for [spanId] in $O(1)$ time. */
    public fun withSpanAttributes(
        spanId: SpanId,
        attributes: @UnsafeVariance Span,
    ): BTreeRichTextRope<Block, Span> =
        BTreeRichTextRope(
            tree = tree,
            blockAttributes = blockAttributes,
            defaultBlockAttributes = defaultBlockAttributes,
            spanAttributes = spanAttributes + (spanId to attributes),
            idToTag = idToTag,
            compactPositions = compactPositions,
        )

    /** Return a copy of this rope replacing the full [newSpanAttributes] map in $O(1)$ time. */
    public fun withSpanAttributesMap(
        newSpanAttributes: Map<SpanId, @UnsafeVariance Span>,
    ): BTreeRichTextRope<Block, Span> =
        BTreeRichTextRope(
            tree = tree,
            blockAttributes = blockAttributes,
            defaultBlockAttributes = defaultBlockAttributes,
            spanAttributes = newSpanAttributes,
            idToTag = idToTag,
            compactPositions = compactPositions,
        )

    private fun reconcileBlockMarkersAround(
        currentTree: MetricBTree<RichTextEntity, RichTextMetric>,
        changedEntityIndex: Int,
    ): MetricBTree<RichTextEntity, RichTextMetric> {
        var updatedTree = currentTree
        // 1. Check the entity at changedEntityIndex itself
        updatedTree = reconcileSingleEntityMarker(updatedTree, changedEntityIndex)
        // 2. Find the first non-deleted entity strictly after changedEntityIndex and reconcile it
        val nextNonDeletedIdx = findNextNonDeletedEntityIndex(updatedTree, changedEntityIndex + 1)
        if (nextNonDeletedIdx >= 0) {
            updatedTree = reconcileSingleEntityMarker(updatedTree, nextNonDeletedIdx)
        }
        return updatedTree
    }

    private fun reconcileSingleEntityMarker(
        currentTree: MetricBTree<RichTextEntity, RichTextMetric>,
        entityIndex: Int,
    ): MetricBTree<RichTextEntity, RichTextMetric> {
        if (entityIndex !in 0 until currentTree.size) return currentTree
        val entity = currentTree[entityIndex]
        if (entity.item !is RichTextItem.BlockMarker) return currentTree

        val oldNewlineId = entity.precedingNewlineId
        if (entity.deleted) {
            return if (oldNewlineId != null) {
                currentTree.set(entityIndex, entity.copy(precedingNewlineId = null))
            } else {
                currentTree
            }
        }

        val prevNonDeletedIdx = findPrevNonDeletedEntityIndex(currentTree, entityIndex - 1)
        val expectedNewlineId =
            if (prevNonDeletedIdx >= 0) {
                val prevEntity = currentTree[prevNonDeletedIdx]
                if (prevEntity.item == RichTextItem.Text('\n')) prevEntity.id else null
            } else {
                null
            }

        return if (oldNewlineId != expectedNewlineId) {
            currentTree.set(entityIndex, entity.copy(precedingNewlineId = expectedNewlineId))
        } else {
            currentTree
        }
    }

    private fun findPrevNonDeletedEntityIndex(
        currentTree: MetricBTree<RichTextEntity, RichTextMetric>,
        fromIndexInclusive: Int,
    ): Int {
        var idx = fromIndexInclusive
        while (idx >= 0) {
            val e = currentTree[idx]
            if (!e.deleted) return idx
            idx--
        }
        return -1
    }

    private fun findNextNonDeletedEntityIndex(
        currentTree: MetricBTree<RichTextEntity, RichTextMetric>,
        fromIndexInclusive: Int,
    ): Int {
        var idx = fromIndexInclusive
        val size = currentTree.size
        while (idx < size) {
            val e = currentTree[idx]
            if (!e.deleted) return idx
            idx++
        }
        return -1
    }

    public companion object {
        /** Create an empty [BTreeRichTextRope] with [defaultBlockAttributes]. */
        public fun <Block, Span> empty(
            defaultBlockAttributes: Block,
            blockAttributes: Map<BlockId, Block> = emptyMap(),
            spanAttributes: Map<SpanId, Span> = emptyMap(),
            minDegree: Int = MetricBTree.DEFAULT_MIN_DEGREE,
        ): BTreeRichTextRope<Block, Span> =
            BTreeRichTextRope(
                tree = MetricBTree.empty(RichTextMetricMonoid, RichTextEntityMeasurer, minDegree),
                blockAttributes = blockAttributes,
                defaultBlockAttributes = defaultBlockAttributes,
                spanAttributes = spanAttributes,
                idToTag = emptyMap(),
            )

        /**
         * Reconstruct a [BTreeRichTextRope] in $O(N)$ bottom-up from a [RichTextCrdt]`<Block,
         * Span>` and [defaultBlockAttributes].
         */
        public fun <Block : Quilted<Block>, Span : Quilted<Span>> fromCrdt(
            crdt: RichTextCrdt<Block, Span>,
            defaultBlockAttributes: Block,
            minDegree: Int = MetricBTree.DEFAULT_MIN_DEGREE,
        ): BTreeRichTextRope<Block, Span> =
            fromFugue(
                fugue = crdt.fugue,
                defaultBlockAttributes = defaultBlockAttributes,
                blockAttributes = crdt.blockAttributes.entries,
                spanAttributes = crdt.spanAttributes.entries,
                minDegree = minDegree,
            )

        /**
         * Reconstruct a [BTreeRichTextRope] in $O(N)$ bottom-up from a [RichTextCrdt]`<NoBlock,
         * Span>` with `NoBlock` block attributes.
         */
        public fun <Span : Quilted<Span>> fromCrdt(
            crdt: RichTextCrdt<NoBlock, Span>,
            minDegree: Int = MetricBTree.DEFAULT_MIN_DEGREE,
        ): BTreeRichTextRope<NoBlock, Span> =
            fromCrdt(
                crdt = crdt,
                defaultBlockAttributes = NoBlock,
                minDegree = minDegree,
            )

        /**
         * Reconstruct a [BTreeRichTextRope] in $O(N)$ bottom-up from an
         * [UndoableFugue]`<RichTextItem>` and attribute maps.
         */
        public fun <Block, Span> fromFugue(
            fugue: UndoableFugue<RichTextItem>,
            defaultBlockAttributes: Block,
            blockAttributes: Map<BlockId, Block> = emptyMap(),
            spanAttributes: Map<SpanId, Span> = emptyMap(),
            minDegree: Int = MetricBTree.DEFAULT_MIN_DEGREE,
        ): BTreeRichTextRope<Block, Span> =
            fromBaseAndDeletions(
                baseSequence = fugue.baseSequence,
                deletions = fugue.deletions,
                defaultBlockAttributes = defaultBlockAttributes,
                blockAttributes = blockAttributes,
                spanAttributes = spanAttributes,
                minDegree = minDegree,
            )

        /**
         * Reconstruct a [BTreeRichTextRope] in $O(N)$ bottom-up from [baseSequence], [deletions],
         * [blockAttributes], and [spanAttributes].
         */
        public fun <Block, Span> fromBaseAndDeletions(
            baseSequence: Fugue<RichTextItem>,
            deletions: ReversibleDeletions<FugueId>,
            defaultBlockAttributes: Block,
            blockAttributes: Map<BlockId, Block> = emptyMap(),
            spanAttributes: Map<SpanId, Span> = emptyMap(),
            minDegree: Int = MetricBTree.DEFAULT_MIN_DEGREE,
        ): BTreeRichTextRope<Block, Span> {
            val size = baseSequence.size
            val compactPos = extractCompactPositions(baseSequence)
            if (size == 0) {
                return BTreeRichTextRope(
                    tree =
                        MetricBTree.empty(RichTextMetricMonoid, RichTextEntityMeasurer, minDegree),
                    blockAttributes = blockAttributes,
                    defaultBlockAttributes = defaultBlockAttributes,
                    spanAttributes = spanAttributes,
                    idToTag = emptyMap(),
                    compactPositions = compactPos,
                )
            }
            val orderedIds = extractOrderedBaseIds(baseSequence)
            val insertsById = HashMap<FugueId, RichTextItem>(size)
            for (op in baseSequence.operations()) {
                if (op is FugueOp.Insert<RichTextItem>) {
                    insertsById[op.id] = op.value
                }
            }

            val entities = ArrayList<RichTextEntity>(orderedIds.size)
            val idToTag = HashMap<FugueId, Double>(orderedIds.size)
            var lastNonDeletedEntity: RichTextEntity? = null

            for (i in orderedIds.indices) {
                val id = orderedIds[i]
                val item = insertsById[id] ?: continue
                val isDel = deletions.isDeleted(id)
                val tag = (i + 1).toDouble()
                idToTag[id] = tag

                val precedingNewlineId =
                    if (
                        !isDel &&
                            item is RichTextItem.BlockMarker &&
                            lastNonDeletedEntity != null &&
                            lastNonDeletedEntity.item == RichTextItem.Text('\n')
                    ) {
                        lastNonDeletedEntity.id
                    } else {
                        null
                    }

                val entity =
                    RichTextEntity(
                        id = id,
                        item = item,
                        deleted = isDel,
                        precedingNewlineId = precedingNewlineId,
                        tag = tag,
                    )
                entities.add(entity)
                if (!isDel) {
                    lastNonDeletedEntity = entity
                }
            }

            val btree =
                MetricBTree.fromList(
                    elements = entities,
                    monoid = RichTextMetricMonoid,
                    measurer = RichTextEntityMeasurer,
                    minDegree = minDegree,
                )
            return BTreeRichTextRope(
                tree = btree,
                blockAttributes = blockAttributes,
                defaultBlockAttributes = defaultBlockAttributes,
                spanAttributes = spanAttributes,
                idToTag = idToTag,
                compactPositions = compactPos,
            )
        }
    }
}
