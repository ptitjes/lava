package io.github.ptitjes.lava.core.crdt

import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.crdt.span.SpanId
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.FugueId
import kotlin.jvm.JvmInline

/**
 * First-class 0-based `(line, column)` coordinate pair used alongside character `index: Int`
 * across [TextRope], [RichTextRope], [TextEditor], and [RichTextEditor].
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
 * Every `\n` character has a `BlockId(newlineId)` equal to its [FugueId],
 * and the first block of a document is identified by [BlockId.HEAD].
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
 * Directional affiliation resolving whether an insertion at an anchor boundary
 * falls to the left or right of the boundary.
 */
@Serializable
public enum class CaretBias {
    Left,
    Right,
}

/**
 * A resolved block range within a [TextRope].
 *
 * @param id stable [BlockId] of the block (`BlockId.HEAD` for the first block, or `BlockId(newlineId)`)
 * @param blockIndex 0-based index of the block in the document
 * @param charRange visible character offsets covered by this block (excluding the leading `\n`)
 * @param lineRange 0-based line numbers covered by this block
 */
public open class BlockRange(
    public val id: BlockId,
    public val blockIndex: Int,
    public val charRange: IntRange,
    public val lineRange: IntRange,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        other as BlockRange
        return id == other.id &&
                blockIndex == other.blockIndex &&
                charRange == other.charRange &&
                lineRange == other.lineRange
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + blockIndex
        result = 31 * result + charRange.hashCode()
        result = 31 * result + lineRange.hashCode()
        return result
    }

    override fun toString(): String =
        "BlockRange(id=$id, blockIndex=$blockIndex, charRange=$charRange, lineRange=$lineRange)"
}

/**
 * A resolved block range within a [RichTextRope], carrying block-level [attributes].
 */
public class RichBlockRange<out Block>(
    id: BlockId,
    blockIndex: Int,
    charRange: IntRange,
    lineRange: IntRange,
    public val attributes: Block,
) : BlockRange(
    id = id,
    blockIndex = blockIndex,
    charRange = charRange,
    lineRange = lineRange,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        other as RichBlockRange<*>
        return id == other.id &&
                blockIndex == other.blockIndex &&
                charRange == other.charRange &&
                lineRange == other.lineRange &&
                attributes == other.attributes
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + (attributes?.hashCode() ?: 0)
        return result
    }

    override fun toString(): String =
        "RichBlockRange(id=$id, blockIndex=$blockIndex, charRange=$charRange, lineRange=$lineRange, attributes=$attributes)"
}

/**
 * A resolved character-offset span within a [RichTextRope] with start and end bounds and attribute [payload].
 */
@Serializable
public data class RichSpanRange<out Span>(
    public val spanId: SpanId,
    public val start: Int,
    public val end: Int,
    public val payload: Span,
    public val expand: ExpandBehavior = ExpandBehavior.Both,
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
    fun blockAt(blockIndex: Int): BlockRange
    fun blockAtIndex(index: Int): BlockRange
    fun blockAtPosition(position: Position): BlockRange
    fun blockById(blockId: BlockId): BlockRange?
}

/**
 * Read-only augmented B-tree rope over a rich-text document with [RichBlockRange] and [RichSpanRange] queries.
 *
 * Does not require [Block] or [Span] to implement `Quilted`.
 */
public interface RichTextRope<out Block, out Span> : TextRope {
    override val blocks: List<RichBlockRange<Block>>
    override fun blockAt(blockIndex: Int): RichBlockRange<Block>
    override fun blockAtIndex(index: Int): RichBlockRange<Block>
    override fun blockAtPosition(position: Position): RichBlockRange<Block>
    override fun blockById(blockId: BlockId): RichBlockRange<Block>?

    public val spans: List<RichSpanRange<Span>>
    public fun spanById(spanId: SpanId): RichSpanRange<Span>?
    public fun spansAt(index: Int): List<RichSpanRange<Span>>
    public fun spansAt(position: Position): List<RichSpanRange<Span>>
    public fun spansIn(range: IntRange): List<RichSpanRange<Span>>
}

/**
 * Scoped transactional editing receiver for plain-text documents (`Text.edit { ... }`).
 */
public interface TextEditor : TextRope {
    public fun insert(index: Int, text: CharSequence)
    public fun insert(position: Position, text: CharSequence)
    public fun delete(range: IntRange)
    public fun delete(position: Position, count: Int = 1)
    public fun replace(range: IntRange, text: CharSequence)
}

/**
 * Scoped transactional editing receiver for rich-text documents (`RichText.edit { ... }`).
 *
 * Does not require [Block] or [Span] to implement `Quilted`.
 */
public interface RichTextEditor<Block, Span> : TextEditor, RichTextRope<Block, Span> {
    public override fun insert(index: Int, text: CharSequence) = insert(index, text, CaretBias.Right)
    public override fun insert(position: Position, text: CharSequence) = insert(position, text, CaretBias.Right)
    public override fun replace(range: IntRange, text: CharSequence) = replace(range, text, CaretBias.Right)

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
}
