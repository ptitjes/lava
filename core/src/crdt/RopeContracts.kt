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
 * A resolved block range within a [BlockRope], carrying block-level [attributes] (`Unit` for
 * [TextRope]).
 *
 * @property id stable [BlockId] of the block (`BlockId.HEAD` for the first block, or
 *   `BlockId(newlineId)`)
 * @property blockIndex 0-based index of the block in the document
 * @property charRange visible character offsets covered by this block (excluding the leading `\n`)
 * @property lineRange 0-based line numbers covered by this block
 * @property attributes block-level attributes (`Unit` for plain-text ropes)
 */
public data class BlockRange<out Block>(
    public val id: BlockId,
    public val blockIndex: Int,
    public val charRange: IntRange,
    public val lineRange: IntRange,
    public val attributes: Block,
) {
    public companion object {
        public operator fun invoke(
            id: BlockId,
            blockIndex: Int,
            charRange: IntRange,
            lineRange: IntRange,
        ): BlockRange<Unit> =
            BlockRange(
                id = id,
                blockIndex = blockIndex,
                charRange = charRange,
                lineRange = lineRange,
                attributes = Unit,
            )
    }
}

public typealias RichBlockRange<Block> = BlockRange<Block>

/**
 * A resolved character-offset span within a [RichTextRope] with start and end bounds and attribute
 * [payload].
 */
public data class RichSpanRange<out Span>(
    public val spanId: SpanId,
    public val start: Int,
    public val end: Int,
    public val payload: Span,
    public val expand: ExpandBehavior = ExpandBehavior.Both,
)

/**
 * Read-only augmented B-tree rope over a document partitioned into [BlockRange] blocks.
 *
 * Does not require [Block] to implement `Quilted`.
 */
public interface BlockRope<out Block> : CharSequence {
    override val length: Int
    public val lineCount: Int
    public val blockCount: Int

    public fun text(range: IntRange = indices): String

    // Index <-> Position (line, column)
    public fun indexToPosition(index: Int): Position

    public fun positionToIndex(position: Position): Int

    public fun lineRange(line: Int): IntRange

    public val blocks: List<BlockRange<Block>>

    public val blockIds: Set<BlockId>
        get() = blocks.map { it.id }.toSet()

    public fun blockById(blockId: BlockId): BlockRange<Block>?

    public fun blockByIndex(blockIndex: Int): BlockRange<Block>

    public fun blockAt(index: Int): BlockRange<Block>

    public fun caretAnchorAt(index: Int, bias: CaretBias = CaretBias.Right): CaretAnchor

    public fun resolveCaretAnchor(anchor: CaretAnchor): Int = resolveCaretAnchorOrNull(anchor) ?: 0

    public fun resolveCaretAnchorOrNull(anchor: CaretAnchor): Int?
}

/**
 * Read-only augmented B-tree rope over a plain-text document where every line is a
 * `BlockRange<Unit>`.
 */
public typealias TextRope = BlockRope<Unit>

/** Resolve the [BlockRange] containing 0-based [position] `(line, column)`. */
public fun <Block> BlockRope<Block>.blockAt(position: Position): BlockRange<Block> =
    blockAt(positionToIndex(position))

/**
 * Read-only augmented B-tree rope over a rich-text document with [BlockRange] and [RichSpanRange]
 * queries.
 *
 * Does not require [Block] or [Span] to implement `Quilted`.
 */
public interface RichTextRope<out Block, out Span> : BlockRope<Block> {
    public val spans: List<RichSpanRange<Span>>

    public fun spanById(spanId: SpanId): RichSpanRange<Span>?

    public fun spansAt(index: Int): List<RichSpanRange<Span>>

    public fun spansIn(range: IntRange): List<RichSpanRange<Span>>
}

/** Return all active spans covering 0-based [position] `(line, column)`. */
public fun <Span> RichTextRope<*, Span>.spansAt(position: Position): List<RichSpanRange<Span>> =
    spansAt(positionToIndex(position))

/**
 * Scoped transactional editing receiver for block-partitioned documents (`Document.edit { ... }`).
 */
public interface BlockEditor<out Block> : BlockRope<Block> {
    public fun insert(index: Int, text: CharSequence)

    public fun delete(range: IntRange)

    public fun replace(range: IntRange, text: CharSequence) {
        delete(range)
        insert(range.first, text)
    }
}

/** Scoped transactional editing receiver for plain-text documents (`Text.edit { ... }`). */
public typealias TextEditor = BlockEditor<Unit>

/** Insert [text] at 0-based [position] `(line, column)`. */
public fun BlockEditor<*>.insert(position: Position, text: CharSequence) {
    insert(positionToIndex(position), text)
}

/** Delete [count] visible characters starting at 0-based [position] `(line, column)`. */
public fun BlockEditor<*>.delete(position: Position, count: Int = 1) {
    require(count >= 0) { "Delete count must be non-negative, got $count" }
    val start = positionToIndex(position)
    require(start + count <= length) {
        "Delete count $count at $position (index $start) exceeds length $length"
    }
    delete(start..<(start + count))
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
public interface RichTextEditor<Block, Span> : BlockEditor<Block>, RichTextRope<Block, Span> {
    public override fun insert(index: Int, text: CharSequence) =
        insert(index, text, CaretBias.Right)

    public override fun replace(range: IntRange, text: CharSequence) =
        replace(range, text, CaretBias.Right)

    public fun insert(index: Int, text: CharSequence, bias: CaretBias = CaretBias.Right)

    public fun replace(range: IntRange, text: CharSequence, bias: CaretBias = CaretBias.Right) {
        delete(range)
        insert(range.first, text, bias)
    }

    public fun splitBlock(index: Int, newBlockAttributes: Block): BlockId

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
     * blocks (or all blocks when [splitBeforeFirstBlock] is `true`) are preceded by a `BlockBreak`
     * split carrying that block's attributes.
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

/** Insert [text] at 0-based [position] `(line, column)` with [bias]. */
public fun RichTextEditor<*, *>.insert(
    position: Position,
    text: CharSequence,
    bias: CaretBias = CaretBias.Right,
) {
    insert(positionToIndex(position), text, bias)
}

/** Split the block at 0-based [position] `(line, column)` with [newBlockAttributes]. */
public fun <Block> RichTextEditor<Block, *>.splitBlock(
    position: Position,
    newBlockAttributes: Block,
): BlockId = splitBlock(positionToIndex(position), newBlockAttributes)
