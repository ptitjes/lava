package io.github.ptitjes.lava.core.crdt.rope

import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.BlockRange
import io.github.ptitjes.lava.core.crdt.CaretBias
import io.github.ptitjes.lava.core.crdt.NoBlock
import io.github.ptitjes.lava.core.crdt.Position
import io.github.ptitjes.lava.core.crdt.RichTextCrdt
import io.github.ptitjes.lava.core.crdt.RichTextRope
import io.github.ptitjes.lava.core.crdt.fugue.ReversibleDeletions
import io.github.ptitjes.lava.core.crdt.fugue.UndoableFugue
import io.github.ptitjes.lava.core.crdt.span.AnchorType
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.crdt.span.RichTextItem
import io.github.ptitjes.lava.core.crdt.span.SpanId
import io.github.ptitjes.lava.core.crdt.span.SpanRange
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.Quilted

/**
 * Individual entity stored in a [BTreeRichTextRope], representing one element of
 * `UndoableFugue<RichTextItem>.baseSequence` (including zero-weight tombstones, [RichTextItem.BlockMarker]s,
 * and [RichTextItem.Anchor]s).
 *
 * @param id the [FugueId] of this entity in `baseSequence`
 * @param item the [RichTextItem] payload (`Text`, `BlockMarker`, or `Anchor`)
 * @param deleted `true` if this entity is currently marked deleted in [ReversibleDeletions]
 * @param precedingNewlineId if [item] is an active (non-deleted) [RichTextItem.BlockMarker] immediately
 *   preceded by an active (non-deleted) `\n` character (`RichTextItem.Text('\n')` with no non-deleted
 *   entities in between), holds that `\n` entity's [FugueId]; otherwise `null`.
 */
public data class RichTextEntity(
    public val id: FugueId,
    public val item: RichTextItem,
    public val deleted: Boolean,
    public val precedingNewlineId: FugueId? = null,
) {
    /**
     * `true` iff this entity is a non-deleted [RichTextItem.BlockMarker] immediately following
     * a non-deleted `\n` character.
     */
    public val isActiveBlockMarker: Boolean
        get() = !deleted && item is RichTextItem.BlockMarker && precedingNewlineId != null
}

/**
 * Monoid summary for [BTreeRichTextRope] subtrees.
 *
 * - [entityCount]: total number of `baseSequence` entities (including tombstones, markers, and anchors)
 * - [charCount]: total number of visible (non-deleted) [RichTextItem.Text] characters
 * - [newlineCount]: total number of visible (non-deleted) `\n` characters (both block-splitting and intra-block)
 * - [blockCount]: total number of active block boundaries (non-deleted `\n` immediately followed by non-deleted [RichTextItem.BlockMarker])
 * - [startSpanIds]: set of [SpanId]s that have a non-deleted [AnchorType.Start] anchor in this subtree
 * - [endSpanIds]: set of [SpanId]s that have a non-deleted [AnchorType.End] anchor in this subtree
 */
public data class RichTextMetric(
    public val entityCount: Int,
    public val charCount: Int,
    public val newlineCount: Int,
    public val blockCount: Int,
    public val startSpanIds: Set<SpanId> = emptySet(),
    public val endSpanIds: Set<SpanId> = emptySet(),
) {
    public val hasAnyAnchors: Boolean
        get() = startSpanIds.isNotEmpty() || endSpanIds.isNotEmpty()

    public companion object {
        public val ZERO: RichTextMetric = RichTextMetric(
            entityCount = 0,
            charCount = 0,
            newlineCount = 0,
            blockCount = 0,
            startSpanIds = emptySet(),
            endSpanIds = emptySet(),
        )
    }
}

public object RichTextMetricMonoid : Monoid<RichTextMetric> {
    override val zero: RichTextMetric = RichTextMetric.ZERO

    override fun combine(a: RichTextMetric, b: RichTextMetric): RichTextMetric {
        if (a === zero) return b
        if (b === zero) return a
        val mergedStarts = when {
            a.startSpanIds.isEmpty() -> b.startSpanIds
            b.startSpanIds.isEmpty() -> a.startSpanIds
            else -> a.startSpanIds + b.startSpanIds
        }
        val mergedEnds = when {
            a.endSpanIds.isEmpty() -> b.endSpanIds
            b.endSpanIds.isEmpty() -> a.endSpanIds
            else -> a.endSpanIds + b.endSpanIds
        }
        return RichTextMetric(
            entityCount = a.entityCount + b.entityCount,
            charCount = a.charCount + b.charCount,
            newlineCount = a.newlineCount + b.newlineCount,
            blockCount = a.blockCount + b.blockCount,
            startSpanIds = mergedStarts,
            endSpanIds = mergedEnds,
        )
    }
}

public object RichTextEntityMeasurer : Measurer<RichTextEntity, RichTextMetric> {
    override fun measure(element: RichTextEntity): RichTextMetric {
        if (element.deleted) {
            return RichTextMetric(
                entityCount = 1,
                charCount = 0,
                newlineCount = 0,
                blockCount = 0,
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
                )
            }
            is RichTextItem.BlockMarker -> RichTextMetric(
                entityCount = 1,
                charCount = 0,
                newlineCount = 0,
                blockCount = if (element.precedingNewlineId != null) 1 else 0,
            )
            is RichTextItem.Anchor -> when (item.type) {
                AnchorType.Start -> RichTextMetric(
                    entityCount = 1,
                    charCount = 0,
                    newlineCount = 0,
                    blockCount = 0,
                    startSpanIds = setOf(item.spanId),
                    endSpanIds = emptySet(),
                )
                AnchorType.End -> RichTextMetric(
                    entityCount = 1,
                    charCount = 0,
                    newlineCount = 0,
                    blockCount = 0,
                    startSpanIds = emptySet(),
                    endSpanIds = setOf(item.spanId),
                )
            }
        }
    }
}

internal data class SpanAnchorPair(
    val startIds: List<FugueId> = emptyList(),
    val endIds: List<FugueId> = emptyList(),
)

/**
 * Immutable [RichTextRope]`<Block, Span>` backed by a persistent [MetricBTree] over
 * [RichTextItem] entities (`Text`, `BlockMarker`, and `Anchor`, including zero-weight tombstones).
 *
 * Does not require [Block] or [Span] to implement [Quilted].
 *
 * Provides:
 * - $O(\log N)$ translation between `entityIndex` (in `baseSequence`), visible character `index: Int`,
 *   0-based [Position] `(line, column)`, and [BlockRange]`<Block>`s (distinguishing block-splitting
 *   `\n` + [RichTextItem.BlockMarker] from intra-block bare `\n`).
 * - $O(\log N + K)$ [spans], [spanById], [spansAt], and [spansIn] queries using B-tree subtree
 *   span-boundary summaries without full-document scans.
 * - $O(\log N)$ Peritext entity-index resolution ([resolveInsertEntityIndex], [resolveSpanStartEntityIndex],
 *   [resolveSpanEndEntityIndex], [resolveSpanEntityRange]) that always steps past an active
 *   [RichTextItem.BlockMarker] after `\n`.
 * - $O(\log N)$ incremental updates on local insertion, deletion/undeletion, and block/span attribute changes.
 */
public class BTreeRichTextRope<out Block, out Span> internal constructor(
    public val tree: MetricBTree<RichTextEntity, RichTextMetric>,
    public val blockAttributes: Map<BlockId, Block>,
    public val defaultBlockAttributes: Block,
    public val spanAttributes: Map<SpanId, Span>,
    internal val entityIndexById: Map<FugueId, Int>,
    internal val blockMarkerEntityIndexByBlockId: Map<BlockId, Int>,
    internal val spanAnchorsById: Map<SpanId, SpanAnchorPair>,
) : RichTextRope<Block, Span> {

    /** Total number of `baseSequence` entities (including tombstones, markers, and anchors). */
    public val entityCount: Int get() = tree.size

    override val length: Int get() = tree.summary.charCount

    override val lineCount: Int get() = tree.summary.newlineCount + 1

    override val blockCount: Int get() = tree.summary.blockCount + 1

    private fun blockAttrFor(blockId: BlockId): Block =
        blockAttributes[blockId] ?: defaultBlockAttributes

    override fun get(index: Int): Char {
        if (index < 0 || index >= length) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        }
        val lookup = tree.findByMetric { it.charCount > index }
        val element = lookup.element
            ?: throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        val textItem = element.item as? RichTextItem.Text
            ?: throw IndexOutOfBoundsException("Entity at index $index is not a Text item")
        return textItem.char
    }

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence {
        if (startIndex < 0 || endIndex > length || startIndex > endIndex) {
            throw IndexOutOfBoundsException("startIndex=$startIndex, endIndex=$endIndex, length=$length")
        }
        return text(startIndex..<endIndex)
    }

    override fun text(range: IntRange): String {
        if (range.isEmpty()) {
            require(range.first in 0..length) {
                "Range $range out of bounds for length $length"
            }
            return ""
        }
        val start = range.first
        val endExclusive = range.last + 1
        if (start < 0 || endExclusive > length || start > endExclusive) {
            throw IndexOutOfBoundsException("Range $range out of bounds for length $length")
        }
        val count = endExclusive - start
        if (count == 0) return ""
        val startEntityIdx = tree.findByMetric { it.charCount > start }.index
        val endEntityIdx = if (endExclusive == length) {
            tree.size
        } else {
            tree.findByMetric { it.charCount >= endExclusive }.index + 1
        }
        val sb = StringBuilder(count)
        tree.forEachRange(startEntityIdx, endEntityIdx) { entity ->
            if (!entity.deleted && entity.item is RichTextItem.Text && sb.length < count) {
                sb.append(entity.item.char)
            }
        }
        return sb.toString()
    }

    override fun toString(): String = text(0..<length)

    // -------------------------------------------------------------------------
    // Entity <-> Character / Position Coordinate Lookups
    // -------------------------------------------------------------------------

    /**
     * Resolve the [RichTextEntity] of the visible character at [index] (in `0 until length`) in $O(\log N)$ time.
     */
    public fun entityAtCharIndex(index: Int): RichTextEntity {
        if (index < 0 || index >= length) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        }
        val lookup = tree.findByMetric { it.charCount > index }
        return lookup.element
            ?: throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
    }

    /**
     * Resolve the [FugueId] of the visible character at [index] (in `0 until length`) in $O(\log N)$ time.
     */
    public fun idAtCharIndex(index: Int): FugueId = entityAtCharIndex(index).id

    /**
     * Resolve the `baseSequence` `entityIndex` of the visible character at [index] (in `0 until length`) in $O(\log N)$ time.
     */
    public fun charIndexToEntityIndex(index: Int): Int {
        if (index < 0 || index >= length) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        }
        return tree.findByMetric { it.charCount > index }.index
    }

    /**
     * Convert a `baseSequence` `entityIndex` (in `0..entityCount`) to the number of visible characters preceding it in $O(\log N)$ time.
     */
    public fun entityIndexToCharIndex(entityIndex: Int): Int {
        if (entityIndex < 0 || entityIndex > entityCount) {
            throw IndexOutOfBoundsException("Entity index $entityIndex out of bounds for entityCount $entityCount")
        }
        return tree.prefixSummary(entityIndex).charCount
    }

    /**
     * Lookup the `baseSequence` `entityIndex` for [id], or `-1` if [id] is not in the rope.
     */
    public fun entityIndexOf(id: FugueId): Int {
        val cached = entityIndexById[id]
        if (cached != null && cached in 0 until tree.size && tree[cached].id == id) {
            return cached
        }
        var found = -1
        tree.forEachIndexedRange(0, tree.size) { idx, entity, _ ->
            if (found == -1 && entity.id == id) {
                found = idx
            }
        }
        return found
    }

    // -------------------------------------------------------------------------
    // Peritext Entity-Index Resolution (O(log N))
    // -------------------------------------------------------------------------

    /**
     * Resolve the `baseSequence` `entityIndex` (in `0..entityCount`) where a new character at
     * visible character [index] (in `0..length`) should be inserted in $O(\log N)$ time.
     *
     * Rules (`ADR 0019`):
     * 1. Starts immediately after the `(index - 1)`-th visible character (or `0` when `index == 0`).
     * 2. Always steps past an active [RichTextItem.BlockMarker] following a `\n` at `index - 1`,
     *    so characters never wedge between `\n` and its [RichTextItem.BlockMarker].
     * 3. Steps through the zero-length run of [RichTextItem.Anchor]s between `index - 1` and `index`:
     *    - Under [CaretBias.Right] (default): steps past [AnchorType.Start] anchors with
     *      `ExpandBehavior.Before` or `ExpandBehavior.Both`, and [AnchorType.End] anchors with
     *      `ExpandBehavior.None` or `ExpandBehavior.Before`.
     *    - Under [CaretBias.Left]: steps only past [AnchorType.End] anchors with
     *      `ExpandBehavior.None` or `ExpandBehavior.Before` (and any tombstones before them),
     *      staying to the left of [AnchorType.Start] anchors and expanding [AnchorType.End] anchors.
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

        // Now walk the zero-char-weight run of anchors and tombstones between (index - 1) and index.
        // We track `lastSteppedIdx` so trailing tombstones after the last stepped-past anchor are not
        // unnecessarily skipped if no anchor after them is stepped past.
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
                        // Inactive orphan BlockMarker: stop before or step past?
                        // Stepping past an orphan deleted-newline marker is harmless, but stopping is safe too.
                        break
                    }
                }
                is RichTextItem.Anchor -> {
                    val shouldStepPast = when (item.type) {
                        AnchorType.Start -> when (bias) {
                            CaretBias.Right ->
                                item.expand == ExpandBehavior.Before || item.expand == ExpandBehavior.Both
                            CaretBias.Left -> false
                        }
                        AnchorType.End ->
                            item.expand == ExpandBehavior.None || item.expand == ExpandBehavior.Before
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

    /**
     * Overload of [resolveInsertEntityIndex] accepting a 0-based [position] `(line, column)`.
     */
    public fun resolveInsertEntityIndex(
        position: Position,
        bias: CaretBias = CaretBias.Right,
    ): Int = resolveInsertEntityIndex(positionToIndex(position), bias)

    /**
     * Resolve the `baseSequence` `entityIndex` (in `0..entityCount`) where a new [AnchorType.Start]
     * anchor at visible character [startIndex] (in `0..length`) should be inserted in $O(\log N)$ time.
     *
     * Always steps past an active [RichTextItem.BlockMarker] after `\n` so span start anchors never
     * wedge between `\n` and its [RichTextItem.BlockMarker].
     */
    public fun resolveSpanStartEntityIndex(
        startIndex: Int,
        expand: ExpandBehavior = ExpandBehavior.Both,
    ): Int {
        if (startIndex < 0 || startIndex > length) {
            throw IndexOutOfBoundsException("Start index $startIndex out of bounds for length $length")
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
     * anchor at exclusive visible character [endIndex] (in `0..length`) should be inserted in $O(\log N)$ time.
     *
     * Always steps past an active [RichTextItem.BlockMarker] after `\n` so span end anchors never
     * wedge between `\n` and its [RichTextItem.BlockMarker].
     */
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

    /**
     * Overload of [resolveSpanEndEntityIndex] accepting a 0-based [position] `(line, column)`.
     */
    public fun resolveSpanEndEntityIndex(
        position: Position,
        expand: ExpandBehavior = ExpandBehavior.Both,
    ): Int = resolveSpanEndEntityIndex(positionToIndex(position), expand)

    /**
     * Resolve the `(startEntityIndex, endEntityIndex)` pair for a span covering `range`
     * (`range.first..range.last` inclusive, or an empty range `idx..<idx` for a collapsed span at `idx`).
     */
    public fun resolveSpanEntityRange(
        range: IntRange,
        expand: ExpandBehavior = ExpandBehavior.Both,
    ): Pair<Int, Int> {
        val startCharIdx = range.first
        val endExclusiveCharIdx = if (range.isEmpty()) range.first else range.last + 1
        require(startCharIdx in 0..length && endExclusiveCharIdx in startCharIdx..length) {
            "Span range $range out of bounds for length $length"
        }
        val startEntityIdx = resolveSpanStartEntityIndex(startCharIdx, expand)
        val endEntityIdx = resolveSpanEndEntityIndex(endExclusiveCharIdx, expand)
        return startEntityIdx to endEntityIdx
    }

    private fun rawEntityIndexAfterPrecedingChar(index: Int): Int {
        if (index == 0) return 0
        val prevLookup = tree.findByMetric { it.charCount >= index }
        return prevLookup.index + 1
    }

    private fun stepPastActiveBlockMarker(startEntityIndex: Int): Int {
        var scan = startEntityIndex
        while (scan < tree.size) {
            val entity = tree[scan]
            if (entity.deleted) {
                scan++
                continue
            }
            return if (entity.isActiveBlockMarker) {
                scan + 1
            } else {
                startEntityIndex
            }
        }
        return startEntityIndex
    }

    // -------------------------------------------------------------------------
    // Index <-> Position (line, column) and Line Queries (O(log N))
    // -------------------------------------------------------------------------

    override fun indexToPosition(index: Int): Position {
        if (index < 0 || index > length) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        }
        if (index == 0) return Position.ZERO
        val prevCharLookup = tree.findByMetric { it.charCount >= index }
        val prefixWithPrev = RichTextMetricMonoid.combine(prevCharLookup.prefixMetric, prevCharLookup.elementMetric)
        val line = prefixWithPrev.newlineCount
        if (line == 0) {
            return Position(line = 0, column = index)
        }
        val newlineLookup = tree.findByMetric { it.newlineCount >= line }
        val lineStartCharIndex = newlineLookup.prefixMetric.charCount + 1
        return Position(line = line, column = index - lineStartCharIndex)
    }

    override fun positionToIndex(position: Position): Int {
        val line = position.line
        if (line < 0 || line >= lineCount) {
            throw IndexOutOfBoundsException("Line $line out of bounds for lineCount $lineCount")
        }
        val range = lineRange(line)
        val lineLength = if (range.isEmpty()) 0 else (range.last - range.first + 1)
        if (position.column < 0 || position.column > lineLength) {
            throw IndexOutOfBoundsException(
                "Column ${position.column} out of bounds for line $line of length $lineLength",
            )
        }
        return range.first + position.column
    }

    override fun lineRange(line: Int): IntRange {
        if (line < 0 || line >= lineCount) {
            throw IndexOutOfBoundsException("Line $line out of bounds for lineCount $lineCount")
        }
        val startCharIdx = if (line == 0) {
            0
        } else {
            val prevNewline = tree.findByMetric { it.newlineCount >= line }
            prevNewline.prefixMetric.charCount + 1
        }
        val endExclusiveCharIdx = if (line == lineCount - 1) {
            length
        } else {
            val nextNewline = tree.findByMetric { it.newlineCount >= line + 1 }
            nextNewline.prefixMetric.charCount
        }
        return startCharIdx..<endExclusiveCharIdx
    }

    // -------------------------------------------------------------------------
    // Block Range Queries (O(log N) point queries, O(B log N) all blocks)
    // -------------------------------------------------------------------------

    override val blocks: List<BlockRange<Block>>
        get() {
            val count = blockCount
            val result = ArrayList<BlockRange<Block>>(count)
            var currentBlockId = BlockId.HEAD
            var currentBlockIndex = 0
            var currentStartChar = 0
            var currentStartLine = 0

            tree.queryRange(
                startIndex = 0,
                endExclusive = tree.size,
                shouldVisitSubtree = { _, _, summary -> summary.blockCount > 0 },
                visitor = { entityIdx, entity, _ ->
                    val newlineId = entity.precedingNewlineId
                    if (entity.isActiveBlockMarker && newlineId != null) {
                        val prefix = tree.prefixSummary(entityIdx)
                        // prefix includes the preceding '\n' (which contributed +1 to charCount and +1 to newlineCount)
                        val endExclusiveChar = prefix.charCount - 1
                        val endInclusiveLine = prefix.newlineCount - 1
                        result.add(
                            BlockRange(
                                id = currentBlockId,
                                blockIndex = currentBlockIndex,
                                charRange = currentStartChar..<endExclusiveChar,
                                lineRange = currentStartLine..endInclusiveLine,
                                attributes = blockAttrFor(currentBlockId),
                            ),
                        )
                        currentBlockId = BlockId(newlineId)
                        currentBlockIndex++
                        currentStartChar = prefix.charCount
                        currentStartLine = prefix.newlineCount
                    }
                },
            )
            result.add(
                BlockRange(
                    id = currentBlockId,
                    blockIndex = currentBlockIndex,
                    charRange = currentStartChar..<length,
                    lineRange = currentStartLine..(lineCount - 1),
                    attributes = blockAttrFor(currentBlockId),
                ),
            )
            return result
        }

    override fun blockAt(blockIndex: Int): BlockRange<Block> {
        if (blockIndex < 0 || blockIndex >= blockCount) {
            throw IndexOutOfBoundsException("Block index $blockIndex out of bounds for blockCount $blockCount")
        }
        val blockId: BlockId
        val startCharIdx: Int
        val startLineIdx: Int
        if (blockIndex == 0) {
            blockId = BlockId.HEAD
            startCharIdx = 0
            startLineIdx = 0
        } else {
            val markerLookup = tree.findByMetric { it.blockCount >= blockIndex }
            val markerEntity = markerLookup.element
                ?: throw IndexOutOfBoundsException("Block index $blockIndex out of bounds")
            val newlineId = markerEntity.precedingNewlineId
                ?: throw IllegalStateException("Active BlockMarker at index ${markerLookup.index} missing precedingNewlineId")
            blockId = BlockId(newlineId)
            // markerLookup.prefixMetric includes the preceding '\n', so charCount and newlineCount
            // are already the start char index and start line index of this block!
            startCharIdx = markerLookup.prefixMetric.charCount
            startLineIdx = markerLookup.prefixMetric.newlineCount
        }

        val endExclusiveCharIdx: Int
        val endInclusiveLineIdx: Int
        if (blockIndex == blockCount - 1) {
            endExclusiveCharIdx = length
            endInclusiveLineIdx = lineCount - 1
        } else {
            val nextMarkerLookup = tree.findByMetric { it.blockCount >= blockIndex + 1 }
            // nextMarkerLookup.prefixMetric includes the block-splitting '\n' that terminates this block
            endExclusiveCharIdx = nextMarkerLookup.prefixMetric.charCount - 1
            endInclusiveLineIdx = nextMarkerLookup.prefixMetric.newlineCount - 1
        }

        return BlockRange(
            id = blockId,
            blockIndex = blockIndex,
            charRange = startCharIdx..<endExclusiveCharIdx,
            lineRange = startLineIdx..endInclusiveLineIdx,
            attributes = blockAttrFor(blockId),
        )
    }

    override fun blockAtIndex(index: Int): BlockRange<Block> {
        if (index < 0 || index > length) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        }
        if (index == 0) return blockAt(0)
        // Find the index-th visible character (at visible offset index - 1).
        // If that character is a block-splitting '\n', its active BlockMarker follows it before the
        // character at `index`, so `index` belongs to the block opened by that BlockMarker.
        val prevCharLookup = tree.findByMetric { it.charCount >= index }
        val afterPrevCharEntityIdx = stepPastActiveBlockMarker(prevCharLookup.index + 1)
        val blockIndex = tree.prefixSummary(afterPrevCharEntityIdx).blockCount
        return blockAt(blockIndex)
    }

    override fun blockAtPosition(position: Position): BlockRange<Block> {
        val index = positionToIndex(position)
        return blockAtIndex(index)
    }

    override fun blockById(blockId: BlockId): BlockRange<Block>? {
        if (blockId == BlockId.HEAD) {
            return blockAt(0)
        }
        val markerIdx = blockMarkerEntityIndexByBlockId[blockId] ?: return null
        if (markerIdx !in 0 until tree.size) return null
        val markerEntity = tree[markerIdx]
        if (!markerEntity.isActiveBlockMarker || markerEntity.precedingNewlineId != blockId.id) {
            return null
        }
        val prefix = tree.prefixSummary(markerIdx)
        val blockIndex = prefix.blockCount + 1
        val startCharIdx = prefix.charCount
        val startLineIdx = prefix.newlineCount
        val endExclusiveCharIdx: Int
        val endInclusiveLineIdx: Int
        if (blockIndex == blockCount - 1) {
            endExclusiveCharIdx = length
            endInclusiveLineIdx = lineCount - 1
        } else {
            val nextMarkerLookup = tree.findByMetric { it.blockCount >= blockIndex + 1 }
            endExclusiveCharIdx = nextMarkerLookup.prefixMetric.charCount - 1
            endInclusiveLineIdx = nextMarkerLookup.prefixMetric.newlineCount - 1
        }
        return BlockRange(
            id = blockId,
            blockIndex = blockIndex,
            charRange = startCharIdx..<endExclusiveCharIdx,
            lineRange = startLineIdx..endInclusiveLineIdx,
            attributes = blockAttrFor(blockId),
        )
    }

    // -------------------------------------------------------------------------
    // Span Queries via Subtree Span-Boundary Summaries (O(log N + K))
    // -------------------------------------------------------------------------

    override val spans: List<SpanRange<Span>>
        get() {
            val rootSummary = tree.summary
            val candidateIds = rootSummary.startSpanIds.intersect(rootSummary.endSpanIds)
            if (candidateIds.isEmpty()) return emptyList()
            return resolveCandidateSpans(candidateIds)
        }

    override fun spanById(spanId: SpanId): SpanRange<Span>? {
        val rootSummary = tree.summary
        if (spanId !in rootSummary.startSpanIds || spanId !in rootSummary.endSpanIds) {
            return null
        }
        return resolveSpanByIdInternal(spanId)
    }

    override fun spansAt(index: Int): List<SpanRange<Span>> {
        if (index < 0 || index >= length) return emptyList()
        val firstEntityAtChar = if (index == 0) {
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

    override fun spansAt(position: Position): List<SpanRange<Span>> {
        val index = positionToIndex(position)
        return spansAt(index)
    }

    override fun spansIn(range: IntRange): List<SpanRange<Span>> {
        if (range.isEmpty()) return emptyList()
        val startChar = range.first.coerceAtLeast(0)
        val endInclusiveChar = range.last.coerceAtMost(length)
        if (startChar > endInclusiveChar) return emptyList()

        // Any span overlapping [startChar, endInclusiveChar] must have:
        // - Start anchor at charOffset <= endInclusiveChar -> entityIndex < firstCharAfterEnd
        // - End anchor at charOffset >= startChar -> entityIndex >= firstEntityAtStartChar
        val firstCharAfterEndEntityIdx = if (endInclusiveChar + 1 < length) {
            charIndexToEntityIndex(endInclusiveChar + 1)
        } else {
            tree.size
        }
        val firstEntityAtStartChar = if (startChar == 0) {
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
            span.start <= range.last && span.end >= range.first
        }
    }

    private fun resolveSpanByIdInternal(spanId: SpanId): SpanRange<Span>? {
        return resolveSpanByIdWithOrder(spanId)?.second
    }

    private fun resolveSpanByIdWithOrder(spanId: SpanId): Pair<Int, SpanRange<Span>>? {
        val payload = spanAttributes[spanId] ?: return null
        val pair = spanAnchorsById[spanId] ?: return null
        if (pair.startIds.isEmpty() || pair.endIds.isEmpty()) return null

        var startEntityIdx = -1
        var startId: FugueId? = null
        var startAnchor: RichTextItem.Anchor? = null
        for (id in pair.startIds) {
            val idx = entityIndexOf(id)
            if (idx !in 0 until tree.size) continue
            val entity = tree[idx]
            if (entity.deleted) continue
            val anchor = entity.item as? RichTextItem.Anchor ?: continue
            if (anchor.type == AnchorType.Start && idx >= startEntityIdx) {
                startEntityIdx = idx
                startId = id
                startAnchor = anchor
            }
        }
        if (startEntityIdx < 0 || startId == null || startAnchor == null) return null

        var endEntityIdx = -1
        var endId: FugueId? = null
        for (id in pair.endIds) {
            val idx = entityIndexOf(id)
            if (idx !in 0 until tree.size) continue
            val entity = tree[idx]
            if (entity.deleted) continue
            val anchor = entity.item as? RichTextItem.Anchor ?: continue
            if (anchor.type == AnchorType.End && idx >= endEntityIdx) {
                endEntityIdx = idx
                endId = id
            }
        }
        if (endEntityIdx < 0 || endId == null || startEntityIdx > endEntityIdx) return null

        val startChar = tree.prefixSummary(startEntityIdx).charCount
        val endChar = tree.prefixSummary(endEntityIdx).charCount
        if (startChar > endChar) return null

        return startEntityIdx to SpanRange(
            spanId = spanId,
            start = startChar,
            end = endChar,
            payload = payload,
            expand = startAnchor.expand,
            startAnchorId = startId,
            endAnchorId = endId,
        )
    }

    private fun resolveCandidateSpans(candidateIds: Set<SpanId>): List<SpanRange<Span>> {
        if (candidateIds.isEmpty()) return emptyList()
        val resolvedWithOrder = ArrayList<Pair<Int, SpanRange<Span>>>(candidateIds.size)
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
    public fun insertEntity(
        entityIndex: Int,
        id: FugueId,
        item: RichTextItem,
        deleted: Boolean = false,
    ): BTreeRichTextRope<Block, Span> {
        val rawEntity = RichTextEntity(id = id, item = item, deleted = deleted, precedingNewlineId = null)
        var newTree = tree.insert(entityIndex, rawEntity)

        val newIndexMap = if (entityIndex == tree.size) {
            entityIndexById + (id to entityIndex)
        } else {
            val updated = HashMap<FugueId, Int>(entityIndexById.size + 1)
            for ((k, v) in entityIndexById) {
                updated[k] = if (v >= entityIndex) v + 1 else v
            }
            updated[id] = entityIndex
            updated
        }

        val shiftedMarkerMap = HashMap<BlockId, Int>(blockMarkerEntityIndexByBlockId.size + 1)
        for ((bId, mIdx) in blockMarkerEntityIndexByBlockId) {
            shiftedMarkerMap[bId] = if (mIdx >= entityIndex) mIdx + 1 else mIdx
        }

        val newSpanAnchors = updateSpanAnchorsOnInsert(spanAnchorsById, id, item)

        // Reconcile active BlockMarker status at `entityIndex` (if the inserted entity is a BlockMarker)
        // and at the next non-deleted entity at or after `entityIndex + 1` (whose preceding non-deleted
        // item may have changed due to inserting a non-deleted entity).
        newTree = reconcileBlockMarkersAround(newTree, entityIndex, shiftedMarkerMap)

        return BTreeRichTextRope(
            tree = newTree,
            blockAttributes = blockAttributes,
            defaultBlockAttributes = defaultBlockAttributes,
            spanAttributes = spanAttributes,
            entityIndexById = newIndexMap,
            blockMarkerEntityIndexByBlockId = shiftedMarkerMap,
            spanAnchorsById = newSpanAnchors,
        )
    }

    /**
     * Insert a batch of `(id, item, deleted)` entities starting at [entityIndex].
     */
    public fun insertEntities(
        entityIndex: Int,
        entities: List<Triple<FugueId, RichTextItem, Boolean>>,
    ): BTreeRichTextRope<Block, Span> {
        if (entities.isEmpty()) return this
        var cur = this
        for ((offset, triple) in entities.withIndex()) {
            cur = cur.insertEntity(entityIndex + offset, triple.first, triple.second, triple.third)
        }
        return cur
    }

    /**
     * Update the deletion status of the entity at [entityIndex] in $O(\log N)$ time,
     * maintaining active [RichTextItem.BlockMarker] adjacency invariants automatically.
     */
    public fun setEntityDeletedAt(entityIndex: Int, deleted: Boolean): BTreeRichTextRope<Block, Span> {
        val existing = tree[entityIndex]
        if (existing.deleted == deleted) return this
        val updatedEntity = existing.copy(
            deleted = deleted,
            precedingNewlineId = if (deleted) null else existing.precedingNewlineId,
        )
        var newTree = tree.set(entityIndex, updatedEntity)
        val updatedMarkerMap = HashMap<BlockId, Int>(blockMarkerEntityIndexByBlockId)
        if (deleted && existing.precedingNewlineId != null) {
            updatedMarkerMap.remove(BlockId(existing.precedingNewlineId))
        }
        newTree = reconcileBlockMarkersAround(newTree, entityIndex, updatedMarkerMap)

        return BTreeRichTextRope(
            tree = newTree,
            blockAttributes = blockAttributes,
            defaultBlockAttributes = defaultBlockAttributes,
            spanAttributes = spanAttributes,
            entityIndexById = entityIndexById,
            blockMarkerEntityIndexByBlockId = updatedMarkerMap,
            spanAnchorsById = spanAnchorsById,
        )
    }

    /**
     * Update the deletion status of the entity with [id] in $O(\log N)$ time.
     */
    public fun setEntityDeleted(id: FugueId, deleted: Boolean): BTreeRichTextRope<Block, Span> {
        val entityIndex = entityIndexOf(id)
        if (entityIndex < 0) return this
        return setEntityDeletedAt(entityIndex, deleted)
    }

    /**
     * Return a copy of this rope with updated [blockAttributes] for [blockId] in $O(1)$ time.
     */
    public fun withBlockAttributes(
        blockId: BlockId,
        attributes: @UnsafeVariance Block,
    ): BTreeRichTextRope<Block, Span> = BTreeRichTextRope(
        tree = tree,
        blockAttributes = blockAttributes + (blockId to attributes),
        defaultBlockAttributes = defaultBlockAttributes,
        spanAttributes = spanAttributes,
        entityIndexById = entityIndexById,
        blockMarkerEntityIndexByBlockId = blockMarkerEntityIndexByBlockId,
        spanAnchorsById = spanAnchorsById,
    )

    /**
     * Return a copy of this rope replacing the full [newBlockAttributes] map in $O(1)$ time.
     */
    public fun withBlockAttributesMap(
        newBlockAttributes: Map<BlockId, @UnsafeVariance Block>,
    ): BTreeRichTextRope<Block, Span> = BTreeRichTextRope(
        tree = tree,
        blockAttributes = newBlockAttributes,
        defaultBlockAttributes = defaultBlockAttributes,
        spanAttributes = spanAttributes,
        entityIndexById = entityIndexById,
        blockMarkerEntityIndexByBlockId = blockMarkerEntityIndexByBlockId,
        spanAnchorsById = spanAnchorsById,
    )

    /**
     * Return a copy of this rope with updated [spanAttributes] for [spanId] in $O(1)$ time.
     */
    public fun withSpanAttributes(
        spanId: SpanId,
        attributes: @UnsafeVariance Span,
    ): BTreeRichTextRope<Block, Span> = BTreeRichTextRope(
        tree = tree,
        blockAttributes = blockAttributes,
        defaultBlockAttributes = defaultBlockAttributes,
        spanAttributes = spanAttributes + (spanId to attributes),
        entityIndexById = entityIndexById,
        blockMarkerEntityIndexByBlockId = blockMarkerEntityIndexByBlockId,
        spanAnchorsById = spanAnchorsById,
    )

    /**
     * Return a copy of this rope replacing the full [newSpanAttributes] map in $O(1)$ time.
     */
    public fun withSpanAttributesMap(
        newSpanAttributes: Map<SpanId, @UnsafeVariance Span>,
    ): BTreeRichTextRope<Block, Span> = BTreeRichTextRope(
        tree = tree,
        blockAttributes = blockAttributes,
        defaultBlockAttributes = defaultBlockAttributes,
        spanAttributes = newSpanAttributes,
        entityIndexById = entityIndexById,
        blockMarkerEntityIndexByBlockId = blockMarkerEntityIndexByBlockId,
        spanAnchorsById = spanAnchorsById,
    )

    private fun reconcileBlockMarkersAround(
        currentTree: MetricBTree<RichTextEntity, RichTextMetric>,
        changedEntityIndex: Int,
        markerMap: MutableMap<BlockId, Int>,
    ): MetricBTree<RichTextEntity, RichTextMetric> {
        var updatedTree = currentTree
        // 1. Check the entity at changedEntityIndex itself
        updatedTree = reconcileSingleEntityMarker(updatedTree, changedEntityIndex, markerMap)
        // 2. Find the first non-deleted entity strictly after changedEntityIndex and reconcile it
        val nextNonDeletedIdx = findNextNonDeletedEntityIndex(updatedTree, changedEntityIndex + 1)
        if (nextNonDeletedIdx >= 0) {
            updatedTree = reconcileSingleEntityMarker(updatedTree, nextNonDeletedIdx, markerMap)
        }
        return updatedTree
    }

    private fun reconcileSingleEntityMarker(
        currentTree: MetricBTree<RichTextEntity, RichTextMetric>,
        entityIndex: Int,
        markerMap: MutableMap<BlockId, Int>,
    ): MetricBTree<RichTextEntity, RichTextMetric> {
        if (entityIndex !in 0 until currentTree.size) return currentTree
        val entity = currentTree[entityIndex]
        if (entity.item !is RichTextItem.BlockMarker) return currentTree

        val oldNewlineId = entity.precedingNewlineId
        if (entity.deleted) {
            if (oldNewlineId != null) {
                markerMap.remove(BlockId(oldNewlineId))
                return currentTree.set(entityIndex, entity.copy(precedingNewlineId = null))
            }
            return currentTree
        }

        val prevNonDeletedIdx = findPrevNonDeletedEntityIndex(currentTree, entityIndex - 1)
        val expectedNewlineId = if (prevNonDeletedIdx >= 0) {
            val prevEntity = currentTree[prevNonDeletedIdx]
            if (prevEntity.item == RichTextItem.Text('\n')) prevEntity.id else null
        } else {
            null
        }

        if (oldNewlineId != null && oldNewlineId != expectedNewlineId) {
            markerMap.remove(BlockId(oldNewlineId))
        }
        if (expectedNewlineId != null) {
            markerMap[BlockId(expectedNewlineId)] = entityIndex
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
        private fun updateSpanAnchorsOnInsert(
            existing: Map<SpanId, SpanAnchorPair>,
            id: FugueId,
            item: RichTextItem,
        ): Map<SpanId, SpanAnchorPair> {
            if (item !is RichTextItem.Anchor) return existing
            val current = existing[item.spanId] ?: SpanAnchorPair()
            val updated = when (item.type) {
                AnchorType.Start -> if (id in current.startIds) current else current.copy(startIds = current.startIds + id)
                AnchorType.End -> if (id in current.endIds) current else current.copy(endIds = current.endIds + id)
            }
            return existing + (item.spanId to updated)
        }

        /**
         * Create an empty [BTreeRichTextRope] with [defaultBlockAttributes].
         */
        public fun <Block, Span> empty(
            defaultBlockAttributes: Block,
            blockAttributes: Map<BlockId, Block> = emptyMap(),
            spanAttributes: Map<SpanId, Span> = emptyMap(),
            minDegree: Int = MetricBTree.DEFAULT_MIN_DEGREE,
        ): BTreeRichTextRope<Block, Span> = BTreeRichTextRope(
            tree = MetricBTree.empty(RichTextMetricMonoid, RichTextEntityMeasurer, minDegree),
            blockAttributes = blockAttributes,
            defaultBlockAttributes = defaultBlockAttributes,
            spanAttributes = spanAttributes,
            entityIndexById = emptyMap(),
            blockMarkerEntityIndexByBlockId = emptyMap(),
            spanAnchorsById = emptyMap(),
        )

        /**
         * Reconstruct a [BTreeRichTextRope] in $O(N)$ bottom-up from a [RichTextCrdt]`<Block, Span>`
         * and [defaultBlockAttributes].
         */
        public fun <Block : Quilted<Block>, Span : Quilted<Span>> fromCrdt(
            crdt: RichTextCrdt<Block, Span>,
            defaultBlockAttributes: Block,
            minDegree: Int = MetricBTree.DEFAULT_MIN_DEGREE,
        ): BTreeRichTextRope<Block, Span> = fromFugue(
            fugue = crdt.fugue,
            defaultBlockAttributes = defaultBlockAttributes,
            blockAttributes = crdt.blockAttributes.entries,
            spanAttributes = crdt.spanAttributes.entries,
            minDegree = minDegree,
        )

        /**
         * Reconstruct a [BTreeRichTextRope] in $O(N)$ bottom-up from a [RichTextCrdt]`<NoBlock, Span>`
         * with `NoBlock` block attributes.
         */
        public fun <Span : Quilted<Span>> fromCrdt(
            crdt: RichTextCrdt<NoBlock, Span>,
            minDegree: Int = MetricBTree.DEFAULT_MIN_DEGREE,
        ): BTreeRichTextRope<NoBlock, Span> = fromCrdt(
            crdt = crdt,
            defaultBlockAttributes = NoBlock,
            minDegree = minDegree,
        )

        /**
         * Reconstruct a [BTreeRichTextRope] in $O(N)$ bottom-up from an [UndoableFugue]`<RichTextItem>`
         * and attribute maps.
         */
        public fun <Block, Span> fromFugue(
            fugue: UndoableFugue<RichTextItem>,
            defaultBlockAttributes: Block,
            blockAttributes: Map<BlockId, Block> = emptyMap(),
            spanAttributes: Map<SpanId, Span> = emptyMap(),
            minDegree: Int = MetricBTree.DEFAULT_MIN_DEGREE,
        ): BTreeRichTextRope<Block, Span> = fromBaseAndDeletions(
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
            if (size == 0) {
                return empty(
                    defaultBlockAttributes = defaultBlockAttributes,
                    blockAttributes = blockAttributes,
                    spanAttributes = spanAttributes,
                    minDegree = minDegree,
                )
            }
            val orderedIds = BTreeTextRope.extractOrderedBaseIds(baseSequence)
            val insertsById = HashMap<FugueId, RichTextItem>(size)
            for (op in baseSequence.operations()) {
                if (op is FugueOp.Insert<RichTextItem>) {
                    insertsById[op.id] = op.value
                }
            }

            val entities = ArrayList<RichTextEntity>(orderedIds.size)
            val indexMap = HashMap<FugueId, Int>(orderedIds.size)
            val markerMap = HashMap<BlockId, Int>()
            val spanAnchors = HashMap<SpanId, SpanAnchorPair>()

            var lastNonDeletedEntity: RichTextEntity? = null

            for (id in orderedIds) {
                val item = insertsById[id] ?: continue
                val isDel = deletions.isDeleted(id)
                val entityIdx = entities.size
                indexMap[id] = entityIdx

                if (item is RichTextItem.Anchor) {
                    val prevPair = spanAnchors[item.spanId] ?: SpanAnchorPair()
                    spanAnchors[item.spanId] = when (item.type) {
                        AnchorType.Start -> prevPair.copy(startIds = prevPair.startIds + id)
                        AnchorType.End -> prevPair.copy(endIds = prevPair.endIds + id)
                    }
                }

                val precedingNewlineId = if (
                    !isDel &&
                    item is RichTextItem.BlockMarker &&
                    lastNonDeletedEntity != null &&
                    lastNonDeletedEntity.item == RichTextItem.Text('\n')
                ) {
                    lastNonDeletedEntity.id
                } else {
                    null
                }

                if (precedingNewlineId != null) {
                    markerMap[BlockId(precedingNewlineId)] = entityIdx
                }

                val entity = RichTextEntity(
                    id = id,
                    item = item,
                    deleted = isDel,
                    precedingNewlineId = precedingNewlineId,
                )
                entities.add(entity)
                if (!isDel) {
                    lastNonDeletedEntity = entity
                }
            }

            val btree = MetricBTree.fromList(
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
                entityIndexById = indexMap,
                blockMarkerEntityIndexByBlockId = markerMap,
                spanAnchorsById = spanAnchors,
            )
        }
    }
}
