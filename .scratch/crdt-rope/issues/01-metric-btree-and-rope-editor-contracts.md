# 01: Generic MetricBTree and Rope/Editor Coordinate Contracts

**What to build:** Provide a generic, persistent (path-copied) augmented B-tree (`MetricBTree<E, M>`) parameterized by a monoid summary and item measurer, along with the foundational coordinate and contract types (`Position`, `BlockId`, `BlockRange`, `BlockRope`, `TextRope`, `RichTextRope`, `TextEditor`, and `RichTextEditor`) decoupled from `Quilted` bounds so callers can query and mutate documents by both character `index: Int` and 0-based `Position(line, column)`.

**Blocked by:** None (can start immediately)

**Status:** resolved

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

- [x] `MetricBTree<E, M>` implements an immutable, persistent (path-copied) B-tree parameterized by `Monoid<M>` and `Measurer<E, M>` supporting $O(N)$ bottom-up bulk construction (`fromList` / `build`), $O(\log N)$ point and batch insertion, removal, in-place item update (`set`), prefix metric search (`findByMetric`), and range traversal.
- [x] `Position(val line: Int, val column: Int) : Comparable<Position>`, `BlockId(val id: FugueId)` (with `BlockId.HEAD = BlockId(FugueId.HEAD)` and CBOR serialization), and `BlockRange<out B>` are defined and tested.
- [x] `BlockRope<out Block>`, `TextRope = BlockRope<Unit>`, `RichTextRope<out Block, out Span>`, `TextEditor`, and `RichTextEditor<Block, Span>` are defined with overloaded `index: Int` and `position: Position` signatures and without `Quilted` upper bounds on `Block` or `Span`.
- [x] Unit and randomized model-based tests verify `MetricBTree` invariants, node splitting/merging across thousands of edits, and exact prefix metric resolution against a reference list model.

## Resolution

### Summary of Changes
- Implemented generic persistent (path-copied) augmented B-tree `MetricBTree<E, M>` (`Monoid<M>`, `Measurer<E, M>`, `MetricLookup<E, M>`) supporting $O(N)$ bottom-up bulk construction (`fromList` / `build`), $O(\log N)$ point and batch insertion (`insert`, `insertAll`), point and range removal (`removeAt`, `removeRange`), in-place replacement (`set`, `update`), tree `splitAt` and `concat`, prefix metric search (`findByMetric`), prefix/range summaries (`prefixSummary`, `rangeSummary`), and pruned range traversal (`forEachRange`, `queryRange`, `subList`).
- Defined foundational coordinate and contract types (`Position`, `BlockId`, `CaretBias`, `BlockRange<out B>`, `BlockRope<out Block>`, `TextRope`, `RichTextRope<out Block, out Span>`, `TextEditor`, and `RichTextEditor<Block, Span>`) decoupled from `Quilted` bounds, and made `SpanRange<out T>` covariant.
- Added unit and randomized model-based tests in `MetricBTreeTest` verifying B-tree structural and monoid summary invariants across 2,500 random edits and complete tree draining, plus serialization and contract checks.

### Key Files Touched
- `core/src/crdt/rope/MetricBTree.kt`: Generic persistent augmented B-tree parameterized by `Monoid` and `Measurer`.
- `core/src/crdt/RopeContracts.kt`: Coordinate and rope/editor contracts (`Position`, `BlockId`, `CaretBias`, `BlockRange`, `BlockRope`, `TextRope`, `RichTextRope`, `TextEditor`, `RichTextEditor`).
- `core/src/crdt/span/SpanRange.kt`: Made `SpanRange<out T>` covariant in `T` to support `RichTextRope<out Block, out Span>`.
- `core/test/crdt/rope/MetricBTreeTest.kt`: Unit and randomized model-based test suite for `MetricBTree` and rope/editor contracts.

### Verification Evidence
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -p jvm`
- Result: All test suites passed without regressions (441 `core` tests and 90 `app/shared` tests).
