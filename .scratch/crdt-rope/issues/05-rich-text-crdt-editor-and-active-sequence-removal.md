# 05: Dual-Generic RichTextCrdt<Block, Span>, Transactional RichTextEditor<Block, Span>, and UndoableFugue.activeSequence Removal

**What to build:** Upgrade `RichTextCrdt<Block, Span>` and `RichText<Block, Span>` to dual generic parameters (`Block` and `Span`) backed by `RichTextRope<Block, Span>` and transactional `RichTextEditor<Block, Span>`, support full block and span mutations (including `WrapperId` re-parenting on block splits and `UPDATE_BLOCK` / `UPDATE_SPAN` undo/redo), remove `activeSequence` from `UndoableFugue<V>`, and migrate all existing rich-text callers and tests.

**Blocked by:** 03: Rope-Backed Text, TextEditor, Entity-Index TextCrdt, and Document<S, R, E>, 04: RichTextRope<Block, Span> B-Tree, Block/Span Range Queries, and Peritext Entity-Index Resolution

**Status:** ready-for-agent

- [ ] `UndoableFugue<V>` removes `activeSequence` completely, retaining only `(baseSequence: Fugue<V>, deletions: ReversibleDeletions<FugueId>)` with `entityIndex`-based `insertAt` and `FugueId`-based `delete` / `undelete`.
- [ ] `RichTextCrdt<Block : Quilted<Block>, Span : Quilted<Span>>` speaks exclusively in terms of `entityIndex`, `FugueId`, `BlockId`, and `SpanId` (supporting text insertion, `\n` + `BlockMarker` insertion/deletion, `updateBlock`, paired anchor insertion/deletion, `updateSpan`, and causal GC compaction of both `blockAttributes` and `spanAttributes` in `RichTextGcCoordinator`).
- [ ] `RichText<Block, Span> : Document<RichTextCrdt<Block, Span>, RichTextRope<Block, Span>, RichTextEditor<Block, Span>>` implements transactional `edit(coalesce = true) { ... }`, `insert`, `delete`, `replace`, `splitBlock` (including updating contiguous trailing continuation blocks to the new `WrapperId` when splitting a multi-block wrapper container), `joinBlock`, `updateBlock`, `addSpan`, `removeSpan`, and `updateSpan`.
- [ ] `RichTextUndoEntry<Block, Span>` records and reverses/reapplies `UPDATE_BLOCK` and `UPDATE_SPAN` alongside text, `BlockMarker`, and `Anchor` operations, coalescing single-char typing within 750ms while grouping multi-operation or structural `edit` lambdas into atomic `UndoGroup`s.
- [ ] All rich-text callers and test suites (`MDLDParser`, `MDLDSerializer`, `FragmentResolver`, `RichTextTest`, `RichTextReplicatorTest`, `MultiPeerQuiltedConvergenceTest`, and `CausalTombstoneCompactionGcTest`) are migrated to the new `RichText<Block, Span>` and `RichTextCrdt<Block, Span>` APIs and pass `./kotlin test`.
