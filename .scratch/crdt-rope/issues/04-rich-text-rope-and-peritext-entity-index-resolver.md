# 04: RichTextRope<Block, Span> B-Tree, Block/Span Range Queries, and Peritext Entity-Index Resolution

**What to build:** Implement `RichTextRope<Block, Span>` backed by `MetricBTree` over `RichTextItem` entities (`Text`, `BlockMarker`, and `Anchor`), providing $O(\log N)$ translation between `entityIndex`, `index: Int`, `position: Position`, and `BlockRange<Block>` (distinguishing block-splitting `\n` + `BlockMarker` from intra-block `\n`), $O(\log N + K)$ `spansIn` / `spansAt` queries via subtree span summaries, and Peritext-aware `entityIndex` resolution.

**Blocked by:** 02: BlockMarker, BlockAttributeMap, and Compound WrapperId Block Schema

**Status:** resolved

- [x] `RichTextRope<Block, Span>` is implemented over `MetricBTree` summarizing `(entityCount, charCount, newlineCount, blockCount)` and subtree span-boundary sets so `spans`, `spanById`, `spansAt(index)`, `spansAt(position)`, and `spansIn(range)` execute without full-document scans.
- [x] Block boundary tracking in `RichTextRope<Block, Span>` starts a new `BlockRange<Block>` only when a non-deleted `\n` is immediately followed by a non-deleted `RichTextItem.BlockMarker` (keyed by `BlockId(newlineId)`, with `BlockId.HEAD` for block 0), while bare non-deleted `\n` characters increment `Position.line` inside the enclosing block's `lineRange` without splitting the block.
- [x] The Peritext entity-index resolver maps character `index: Int` and `position: Position` (alongside `CaretBias` and `ExpandBehavior`) to exact `baseSequence` `entityIndex` positions in $O(\log N)$, always stepping past an active `RichTextItem.BlockMarker` after `\n` so characters and span anchors never wedge between `\n` and its `BlockMarker`.
- [x] Unit and randomized tests verify multi-line blocks (bare `\n` vs `\n` + `BlockMarker`), inactive `BlockMarker` handling when `\n` is tombstoned, `Position` <-> `index` round-trips, Peritext boundary expansion (`None`, `Before`, `After`, `Both`), and `spansIn` / `spansAt` accuracy.

## Resolution

### Summary of Changes
- Implemented `BTreeRichTextRope<Block, Span>` over `MetricBTree<RichTextEntity, RichTextMetric>` summarizing `(entityCount, charCount, newlineCount, blockCount)` and subtree span-boundary sets (`startSpanIds`, `endSpanIds`), supporting $O(N)$ bottom-up reconstruction (`fromCrdt`, `fromFugue`, `fromBaseAndDeletions`) and $O(\log N)$ incremental entity insertions, deletion/undeletion toggles, and attribute updates without `Quilted` upper bounds on `Block` or `Span`.
- Implemented active `BlockMarker` adjacency tracking (`isActiveBlockMarker`, `precedingNewlineId`, and incremental reconciliation on insert/delete/undelete) so `BlockRange<Block>` boundaries start only when a non-deleted `\n` is immediately followed by a non-deleted `RichTextItem.BlockMarker`, while bare `\n` characters advance `Position.line` inside the enclosing block's `lineRange`.
- Implemented $O(\log N)$ Peritext entity-index resolution (`resolveInsertEntityIndex`, `resolveSpanStartEntityIndex`, `resolveSpanEndEntityIndex`, `resolveSpanEntityRange`) for both character `index: Int` and `Position`, respecting `CaretBias` and `ExpandBehavior` (`None`, `Before`, `After`, `Both`) while always stepping past active `BlockMarker`s after `\n`.
- Wired `RichText` to use `BTreeRichTextRope.fromCrdt` and added unit and randomized model-based verification tests in `RichTextRopeTest`.

### Key Files Touched
- `core/src/crdt/rope/BTreeRichTextRope.kt`: Implemented `RichTextEntity`, `RichTextMetric`, `RichTextMetricMonoid`, `RichTextEntityMeasurer`, and `BTreeRichTextRope<Block, Span>`.
- `core/src/crdt/RichText.kt`: Replaced temporary `RichTextRopeAdapter` with `BTreeRichTextRope.fromCrdt`.
- `core/test/crdt/rope/RichTextRopeTest.kt`: Added unit and randomized model-based tests for `BTreeRichTextRope` and Peritext entity-index resolution.

### Verification Evidence
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -p jvm`
- Result: All test suites passed without regressions (464 `core` tests and 90 `app/shared` tests).
