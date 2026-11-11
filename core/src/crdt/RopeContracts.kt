package io.github.ptitjes.lava.core.crdt

import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.crdt.span.SpanId
import io.github.ptitjes.lava.core.editor.model.CaretAnchor
import kotlin.jvm.JvmInline
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.FugueId

/**
 * First-class 0-based `(line, column)` coordinate pair used alongside character `index: Int` across
 * [TextRope], [RichTextRope], [TextEditor], and [RichTextEditor].
 */
@Serializable
public data class Position(
    public val line: Int,
    public val column: Int,
) : Comparable<Position> {
    init {
        require(line >= 0) { "Position line must be non-negative, got $line" }
        require(column >= 0) { "Position column must be non-negative, got $column" }
    }

    override fun compareTo(other: Position): Int {
        val lineCmp = line.compareTo(other.line)
        return if (lineCmp != 0) lineCmp else column.compareTo(other.column)
    }

    override fun toString(): String = "($line:$column)"

    public companion object {
        public val ZERO: Position = Position(0, 0)
    }
}

/**
 * Type-safe identifier for a document block.
 *
 * Every `\n` character has a `BlockId(newlineId)` equal to its [FugueId], and the first block of a
 * document is identified by [BlockId.HEAD].
 */
@Serializable
@JvmInline
public value class BlockId(public val id: FugueId) : Comparable<BlockId> {
    override fun compareTo(other: BlockId): Int = id.compareTo(other.id)

    override fun toString(): String = id.toString()

    public companion object {
        public val HEAD: BlockId = BlockId(FugueId.HEAD)
    }
}

/**
 * Directional affiliation resolving whether an insertion at an anchor boundary falls to the left or
 * right of the boundary.
 */
@Serializable
public enum class CaretBias {
    Left,
    Right,
}

/**
 * A resolved block range within a [TextRope].
 *
 * @property id stable [BlockId] of the block (`BlockId.HEAD` for the first block, or
 *   `BlockId(newlineId)`)
 * @property blockIndex 0-based index of the block in the document
 * @property charRange visible character offsets covered by this block (excluding the leading `\n`)
 * @property lineRange 0-based line numbers covered by this block
 */
public interface BlockRange {
    public val id: BlockId
    public val blockIndex: Int
    public val charRange: IntRange
    public val lineRange: IntRange
}

internal data class BlockRangeImpl(
    override val id: BlockId,
    override val blockIndex: Int,
    override val charRange: IntRange,
    override val lineRange: IntRange,
) : BlockRange {
    override fun toString(): String =
        "BlockRange(id=$id, blockIndex=$blockIndex, charRange=$charRange, lineRange=$lineRange)"
}

internal fun BlockRange(
    id: BlockId,
    blockIndex: Int,
    charRange: IntRange,
    lineRange: IntRange,
): BlockRange =
    BlockRangeImpl(
        id = id,
        blockIndex = blockIndex,
        charRange = charRange,
        lineRange = lineRange,
    )

/** A resolved block range within a [RichTextRope], carrying block-level [attributes]. */
public interface RichBlockRange<out Block> : BlockRange {
    public val attributes: Block
}

internal data class RichBlockRangeImpl<out Block>(
    override val id: BlockId,
    override val blockIndex: Int,
    override val charRange: IntRange,
    override val lineRange: IntRange,
    override val attributes: Block,
) : RichBlockRange<Block> {
    override fun toString(): String =
        "RichBlockRange(id=$id, blockIndex=$blockIndex, charRange=$charRange, " +
            "lineRange=$lineRange, attributes=$attributes)"
}

internal fun <Block> RichBlockRange(
    id: BlockId,
    blockIndex: Int,
    charRange: IntRange,
    lineRange: IntRange,
    attributes: Block,
): RichBlockRange<Block> =
    RichBlockRangeImpl(
        id = id,
        blockIndex = blockIndex,
        charRange = charRange,
        lineRange = lineRange,
        attributes = attributes,
    )

/**
 * A resolved character-offset span within a [RichTextRope] with start and end bounds and attribute
 * [payload].
 */
public interface RichSpanRange<out Span> {
    public val spanId: SpanId
    public val start: Int
    public val end: Int
    public val payload: Span
    public val expand: ExpandBehavior
}

internal data class RichSpanRangeImpl<out Span>(
    override val spanId: SpanId,
    override val start: Int,
    override val end: Int,
    override val payload: Span,
    override val expand: ExpandBehavior = ExpandBehavior.Both,
) : RichSpanRange<Span> {
    override fun toString(): String =
        "RichSpanRange(spanId=$spanId, start=$start, end=$end, payload=$payload, expand=$expand)"
}

internal fun <Span> RichSpanRange(
    spanId: SpanId,
    start: Int,
    end: Int,
    payload: Span,
    expand: ExpandBehavior = ExpandBehavior.Both,
): RichSpanRange<Span> =
    RichSpanRangeImpl(
        spanId = spanId,
        start = start,
        end = end,
        payload = payload,
        expand = expand,
    )

/**
 * Read-only augmented B-tree rope over a plain-text document where every line is a [BlockRange].
 */
public interface TextRope : CharSequence {
    override val length: Int
    public val lineCount: Int
    public val blockCount: Int

    public fun text(range: IntRange = indices): String

    // Index <-> Position (line, column)
    public fun indexToPosition(index: Int): Position

    public fun positionToIndex(position: Position): Int

    public fun lineRange(line: Int): IntRange

    val blocks: List<BlockRange>

    public val blockIds: Set<BlockId>
        get() = blocks.map { it.id }.toSet()

    fun blockById(blockId: BlockId): BlockRange?

    fun blockByIndex(blockIndex: Int): BlockRange

    fun blockAt(index: Int): BlockRange

    fun blockAt(position: Position): BlockRange

    public fun caretAnchorAt(index: Int, bias: CaretBias = CaretBias.Right): CaretAnchor

    public fun resolveCaretAnchor(anchor: CaretAnchor): Int = resolveCaretAnchorOrNull(anchor) ?: 0

    public fun resolveCaretAnchorOrNull(anchor: CaretAnchor): Int? = null
}

/**
 * Read-only augmented B-tree rope over a rich-text document with [RichBlockRange] and
 * [RichSpanRange] queries.
 *
 * Does not require [Block] or [Span] to implement `Quilted`.
 */
public interface RichTextRope<out Block, out Span> : TextRope {
    override val blocks: List<RichBlockRange<Block>>

    override fun blockById(blockId: BlockId): RichBlockRange<Block>?

    override fun blockByIndex(blockIndex: Int): RichBlockRange<Block>

    override fun blockAt(index: Int): RichBlockRange<Block>

    override fun blockAt(position: Position): RichBlockRange<Block>

    public val spans: List<RichSpanRange<Span>>

    public fun spanById(spanId: SpanId): RichSpanRange<Span>?

    public fun spansAt(index: Int): List<RichSpanRange<Span>>

    public fun spansAt(position: Position): List<RichSpanRange<Span>>

    public fun spansIn(range: IntRange): List<RichSpanRange<Span>>
}

/** Scoped transactional editing receiver for plain-text documents (`Text.edit { ... }`). */
public interface TextEditor : TextRope {
    public fun insert(index: Int, text: CharSequence)

    public fun insert(position: Position, text: CharSequence)

    public fun delete(range: IntRange)

    public fun delete(position: Position, count: Int = 1)

    public fun replace(range: IntRange, text: CharSequence)
}

/** Generic parsed inline span relative to a single block's plain text. */
public data class ParsedRichSpan<out S>(
    public val start: Int,
    public val end: Int,
    public val attributes: S,
    public val expand: ExpandBehavior = ExpandBehavior.Both,
    public val spanId: SpanId = SpanId.random(),
)

/** Generic parsed block before insertion into a [RichTextEditor]. */
public data class ParsedRichBlock<out B, out S>(
    public val block: B,
    public val plainText: String,
    public val inlineSpans: List<ParsedRichSpan<S>> = emptyList(),
)

/**
 * Scoped transactional editing receiver for rich-text documents (`RichText.edit { ... }`).
 *
 * Does not require [Block] or [Span] to implement `Quilted`.
 */
public interface RichTextEditor<Block, Span> : TextEditor, RichTextRope<Block, Span> {
    public override fun insert(index: Int, text: CharSequence) =
        insert(index, text, CaretBias.Right)

    public override fun insert(position: Position, text: CharSequence) =
        insert(position, text, CaretBias.Right)

    public override fun replace(range: IntRange, text: CharSequence) =
        replace(range, text, CaretBias.Right)

    public fun insert(index: Int, text: CharSequence, bias: CaretBias = CaretBias.Right)

    public fun insert(position: Position, text: CharSequence, bias: CaretBias = CaretBias.Right)

    public fun replace(range: IntRange, text: CharSequence, bias: CaretBias = CaretBias.Right)

    public fun splitBlock(index: Int, newBlockAttributes: Block): BlockId

    public fun splitBlock(position: Position, newBlockAttributes: Block): BlockId

    public fun joinBlock(blockId: BlockId): Boolean

    public fun updateBlock(blockId: BlockId, attributes: Block): Boolean

    public fun addSpan(
        range: IntRange,
        attributes: Span,
        expand: ExpandBehavior = ExpandBehavior.Both,
        spanId: SpanId = SpanId.random(),
    ): SpanId

    public fun removeSpan(spanId: SpanId): Boolean

    public fun updateSpan(spanId: SpanId, attributes: Span): Boolean

    /**
     * Insert a contiguous sequence of pre-parsed blocks and inline spans starting at [index] in a
     * single vectorized batch operation.
     *
     * When [splitBeforeFirstBlock] is `false`, the first block's text and inline spans are inserted
     * directly into the existing block at [index] without a leading block break; all subsequent
     * blocks (or all blocks when [splitBeforeFirstBlock] is `true`) are preceded by a `\n` +
     * `BlockMarker` split carrying that block's attributes.
     *
     * @return the updated visible character cursor after all inserted blocks
     */
    public fun insertRichBlocks(
        index: Int,
        blocks: List<ParsedRichBlock<Block, Span>>,
        splitBeforeFirstBlock: Boolean = false,
        bias: CaretBias = CaretBias.Right,
    ): Int {
        var cursor = index.coerceIn(0, length)
        for ((idx, pBlock) in blocks.withIndex()) {
            if (idx > 0 || splitBeforeFirstBlock) {
                splitBlock(cursor, pBlock.block)
                cursor += 1
            }
            val blockInsertStart = cursor
            if (pBlock.plainText.isNotEmpty()) {
                insert(blockInsertStart, pBlock.plainText, bias)
                cursor += pBlock.plainText.length
            }
            for (span in pBlock.inlineSpans) {
                val s = (blockInsertStart + span.start).coerceIn(blockInsertStart, cursor)
                val e = (blockInsertStart + span.end).coerceIn(s, cursor)
                if (s < e) {
                    addSpan(
                        range = s..<e,
                        attributes = span.attributes,
                        expand = span.expand,
                        spanId = span.spanId,
                    )
                }
            }
        }
        return cursor
    }
}
