# 01: Generic MetricBTree and Rope/Editor Coordinate Contracts

**What to build:** Provide a generic, persistent (path-copied) augmented B-tree (`MetricBTree<E, M>`) parameterized by a monoid summary and item measurer, along with the foundational coordinate and contract types (`Position`, `BlockId`, `BlockRange`, `BlockRope`, `TextRope`, `RichTextRope`, `TextEditor`, and `RichTextEditor`) decoupled from `Quilted` bounds so callers can query and mutate documents by both character `index: Int` and 0-based `Position(line, column)`.

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

Type shapes from design specification (`ADR 0019`):

```kotlin
public data class Position(val line: Int, val column: Int) : Comparable<Position>

public value class BlockId(public val id: FugueId) {
    public companion object {
        public val HEAD: BlockId = BlockId(FugueId.HEAD)
    }
}

public data class BlockRange<out B>(
    val id: BlockId,
    val blockIndex: Int,
    val charRange: IntRange,
    val lineRange: IntRange,
    val attributes: B,
)

public interface BlockRope<out Block> : CharSequence {
    override val length: Int
    public val lineCount: Int
    public val blockCount: Int

    public fun text(range: IntRange = 0..<length): String

    public fun indexToPosition(index: Int): Position
    public fun positionToIndex(position: Position): Int
    public fun lineRange(line: Int): IntRange

    public val blocks: List<BlockRange<Block>>
    public fun blockAt(blockIndex: Int): BlockRange<Block>
    public fun blockAtIndex(index: Int): BlockRange<Block>
    public fun blockAtPosition(position: Position): BlockRange<Block>
    public fun blockById(blockId: BlockId): BlockRange<Block>?
}

public typealias TextRope = BlockRope<Unit>

public interface RichTextRope<out Block, out Span> : BlockRope<Block> {
    public val spans: List<SpanRange<Span>>
    public fun spanById(spanId: SpanId): SpanRange<Span>?
    public fun spansAt(index: Int): List<SpanRange<Span>>
    public fun spansAt(position: Position): List<SpanRange<Span>>
    public fun spansIn(range: IntRange): List<SpanRange<Span>>
}
```

- [ ] `MetricBTree<E, M>` implements an immutable, persistent (path-copied) B-tree parameterized by `Monoid<M>` and `Measurer<E, M>` supporting $O(N)$ bottom-up bulk construction (`fromList` / `build`), $O(\log N)$ point and batch insertion, removal, in-place item update (`set`), prefix metric search (`findByMetric`), and range traversal.
- [ ] `Position(val line: Int, val column: Int) : Comparable<Position>`, `BlockId(val id: FugueId)` (with `BlockId.HEAD = BlockId(FugueId.HEAD)` and CBOR serialization), and `BlockRange<out B>` are defined and tested.
- [ ] `BlockRope<out Block>`, `TextRope = BlockRope<Unit>`, `RichTextRope<out Block, out Span>`, `TextEditor`, and `RichTextEditor<Block, Span>` are defined with overloaded `index: Int` and `position: Position` signatures and without `Quilted` upper bounds on `Block` or `Span`.
- [ ] Unit and randomized model-based tests verify `MetricBTree` invariants, node splitting/merging across thousands of edits, and exact prefix metric resolution against a reference list model.
