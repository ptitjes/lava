# 05: Dual-Generic RichTextCrdt<Block, Span>, Transactional RichTextEditor<Block, Span>, and UndoableFugue.activeSequence Removal

**What to build:** Upgrade `RichTextCrdt<Block, Span>` and `RichText<Block, Span>` to dual generic parameters (`Block` and `Span`) backed by `RichTextRope<Block, Span>` and transactional `RichTextEditor<Block, Span>`, support full block and span mutations (including `WrapperId` re-parenting on block splits and `UPDATE_BLOCK` / `UPDATE_SPAN` undo/redo), remove `activeSequence` from `UndoableFugue<V>`, and migrate all existing rich-text callers and tests.

**Blocked by:** 03: Rope-Backed Text, TextEditor, Entity-Index TextCrdt, and Document<S, R, E>, 04: RichTextRope<Block, Span> B-Tree, Block/Span Range Queries, and Peritext Entity-Index Resolution

**Status:** resolved

- [x] `UndoableFugue<V>` removes `activeSequence` completely, retaining only `(baseSequence: Fugue<V>, deletions: ReversibleDeletions<FugueId>)` with `entityIndex`-based `insertAt` and `FugueId`-based `delete` / `undelete`.
- [x] `RichTextCrdt<Block : Quilted<Block>, Span : Quilted<Span>>` speaks exclusively in terms of `entityIndex`, `FugueId`, `BlockId`, and `SpanId` (supporting text insertion, `\n` + `BlockMarker` insertion/deletion, `updateBlock`, paired anchor insertion/deletion, `updateSpan`, and causal GC compaction of both `blockAttributes` and `spanAttributes` in `RichTextGcCoordinator`).
- [x] `RichText<Block, Span> : Document<RichTextCrdt<Block, Span>, RichTextRope<Block, Span>, RichTextEditor<Block, Span>>` implements transactional `edit(coalesce = true) { ... }`, `insert`, `delete`, `replace`, `splitBlock` (including updating contiguous trailing continuation blocks to the new `WrapperId` when splitting a multi-block wrapper container), `joinBlock`, `updateBlock`, `addSpan`, `removeSpan`, and `updateSpan`.
- [x] `RichTextUndoEntry<Block, Span>` records and reverses/reapplies `UPDATE_BLOCK` and `UPDATE_SPAN` alongside text, `BlockMarker`, and `Anchor` operations, coalescing single-char typing within 750ms while grouping multi-operation or structural `edit` lambdas into atomic `UndoGroup`s.
- [x] All rich-text callers and test suites (`MDLDParser`, `MDLDSerializer`, `FragmentResolver`, `RichTextTest`, `RichTextReplicatorTest`, `MultiPeerQuiltedConvergenceTest`, and `CausalTombstoneCompactionGcTest`) are migrated to the new `RichText<Block, Span>` and `RichTextCrdt<Block, Span>` APIs and pass `./kotlin test`.

## Resolution

### Summary of Changes
- Removed `activeSequence` from `UndoableFugue<V>`, retaining only `baseSequence: Fugue<V>` and `deletions: ReversibleDeletions<FugueId>` with `entityIndex`-based `insertAt` and `FugueId`-based `delete` / `undelete`.
- Upgraded `RichTextCrdt<Block : Quilted<Block>, Span : Quilted<Span>>` to dual generic parameters speaking solely in terms of `entityIndex`, `FugueId`, `BlockId`, and `SpanId` (`insertItem`, `insertChar`, `insertText`, `insertBlockBreak`, `deleteBlockBreak`, `undeleteBlockBreak`, `updateBlock`, `deleteById`, `undeleteById`, `insertAnchorPair`, `deleteAnchorPair`, `reviveAnchorPair`, `updateSpan`, and homomorphic `compact` purging both `blockAttributes` and `spanAttributes`), and unified background GC coordination in `DocumentGcCoordinator<S : DocumentCrdt<S>>`.
- Implemented `RichText<Block, Span> : Document<RichTextCrdt<Block, Span>, RichTextRope<Block, Span>, RichTextEditor<Block, Span>>` and transactional `RichTextEditor<Block, Span>` supporting `insert`, `delete`, `replace`, `splitBlock` (including `WrapperId` re-parenting of contiguous trailing continuation blocks via `WrapperProjection.rebindTrailingContiguousWrappers`), `joinBlock`, `updateBlock`, `addSpan`, `removeSpan`, and `updateSpan` with $O(\log N)$ incremental `BTreeRichTextRope` updates.
- Extended `RichTextUndoEntry<Block, Span>` with `SPLIT_BLOCK`, `JOIN_BLOCK`, `UPDATE_BLOCK`, and `UPDATE_SPAN` undo/redo support, coalescing single-character typing within 750ms and grouping multi-operation or structural `edit` blocks into atomic `UndoGroup`s.
- Migrated all rich-text callers (`MDLDParser`, `MDLDSerializer`, `FragmentResolver`, `DocumentReplicator`) and test suites (`RichTextTest`, `RichTextReplicatorTest`, `MultiPeerQuiltedConvergenceTest`, `CausalTombstoneCompactionGcTest`, `BlockMarkerAndSchemaTest`, `MDLDParserTest`, `QuadStoreProjectionTest`) to the dual-generic `RichText<Block, Span>` and `RichTextCrdt<Block, Span>` contracts.

### Key Files Touched
- `core/src/crdt/fugue/UndoableFugue.kt`: Removed `activeSequence` and updated `insertAt` to take `entityIndex: Int`.
- `core/src/crdt/RichTextCrdt.kt`: Upgraded `RichTextCrdt<Block, Span>` to dual generics and entity-index/ID mutators with homomorphic block and span attribute compaction.
- `core/src/crdt/fugue/gc/DocumentGcCoordinator.kt`: Unified reactive causal GC compaction across `DocumentCrdt` implementations (`TextCrdt` and `RichTextCrdt<Block, Span>`).
- `core/src/crdt/RichText.kt`: Implemented `RichText<Block, Span>`, transactional `RichTextEditor<Block, Span>`, `WrapperId` continuation re-parenting on `splitBlock`, and `RichTextUndoEntry<Block, Span>` undo/redo.
- `core/src/crdt/Document.kt` & `core/src/crdt/RopeContracts.kt`: Shared transactional editor base and streamlined `BlockRange` / `RichBlockRange` / `RichSpanRange` contracts.
- `core/src/format/mdld/MDLDParser.kt`, `core/src/format/mdld/MDLDSerializer.kt`, `core/src/format/mdld/FragmentResolver.kt`, `core/src/sync/DocumentReplicator.kt`: Migrated callers to `RichText<Block, Span>` and `RichTextCrdt<Block, Span>`.
- `core/test/crdt/RichTextTest.kt`, `core/test/RichTextReplicatorTest.kt`, `core/test/crdt/MultiPeerQuiltedConvergenceTest.kt`, `core/test/crdt/gc/CausalTombstoneCompactionGcTest.kt`: Migrated and expanded test coverage for dual-generic `RichText` and `RichTextCrdt`.

### Verification Evidence
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -p jvm`
- Result: All test suites passed without regressions (467 `core` tests and 90 `app/shared` tests).
