# 04: RichTextRope<Block, Span> B-Tree, Block/Span Range Queries, and Peritext Entity-Index Resolution

**What to build:** Implement `RichTextRope<Block, Span>` backed by `MetricBTree` over `RichTextItem` entities (`Text`, `BlockMarker`, and `Anchor`), providing $O(\log N)$ translation between `entityIndex`, `index: Int`, `position: Position`, and `BlockRange<Block>` (distinguishing block-splitting `\n` + `BlockMarker` from intra-block `\n`), $O(\log N + K)$ `spansIn` / `spansAt` queries via subtree span summaries, and Peritext-aware `entityIndex` resolution.

**Blocked by:** 02: BlockMarker, BlockAttributeMap, and Compound WrapperId Block Schema

**Status:** ready-for-agent

- [ ] `RichTextRope<Block, Span>` is implemented over `MetricBTree` summarizing `(entityCount, charCount, newlineCount, blockCount)` and subtree span-boundary sets so `spans`, `spanById`, `spansAt(index)`, `spansAt(position)`, and `spansIn(range)` execute without full-document scans.
- [ ] Block boundary tracking in `RichTextRope<Block, Span>` starts a new `BlockRange<Block>` only when a non-deleted `\n` is immediately followed by a non-deleted `RichTextItem.BlockMarker` (keyed by `BlockId(newlineId)`, with `BlockId.HEAD` for block 0), while bare non-deleted `\n` characters increment `Position.line` inside the enclosing block's `lineRange` without splitting the block.
- [ ] The Peritext entity-index resolver maps character `index: Int` and `position: Position` (alongside `CaretBias` and `ExpandBehavior`) to exact `baseSequence` `entityIndex` positions in $O(\log N)$, always stepping past an active `RichTextItem.BlockMarker` after `\n` so characters and span anchors never wedge between `\n` and its `BlockMarker`.
- [ ] Unit and randomized tests verify multi-line blocks (bare `\n` vs `\n` + `BlockMarker`), inactive `BlockMarker` handling when `\n` is tombstoned, `Position` <-> `index` round-trips, Peritext boundary expansion (`None`, `Before`, `After`, `Both`), and `spansIn` / `spansAt` accuracy.
