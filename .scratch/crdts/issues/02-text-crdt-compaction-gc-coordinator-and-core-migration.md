# 02: `TextCrdt` Causal Compaction, `TextGcCoordinator`, and `core` Plain-Text Migration

**What to build:** Peers replicating `TextCrdt` over a Content Channel via `Quilter` can run background causal garbage collection through `TextGcCoordinator` and `TextCrdt.compact(stableCut, frontierMax, delivered)` without corrupting uncompacted undoable deletions or leaking tombstone metadata. Compacted `FugueId`s are automatically purged from `ReversibleDeletions` during both `compact` and `piece` while preserving strict join-semilattice laws across asymmetrically compacted peers, and `core`'s `DocumentSequence` and `DocumentReplicator` migrate to the consolidated `kuilt-ext-rich-text` `TextCrdt`, delta patches, and `TextGcCoordinator`.

**Blocked by:** 01: Shared Reversible Deletions, `UndoableFugue`, and Delta-Mutator `TextCrdt`

**Status:** resolved

- [x] `TextCrdt.causalDots()` and `TextCrdt.causalFloor()` report strictly the underlying `Fugue` op-log's causal dots and floor so `Quilter`'s `CutFrontier` tracks causal stability without dot-space collisions.
- [x] `TextCrdt.compact(stableCut, frontierMax, delivered)` emits a minimal `Patch<TextCrdt>` containing only `FugueOp.Compact` for causally stable tombstones, leaving uncompacted deleted elements in `baseSequence` without permanent `FugueOp.Remove` operations so they remain undoable.
- [x] Both `TextCrdt.compact` and `TextCrdt.piece` deterministically purge `ReversibleDeletions` entries whose `FugueId` is in `compactedIds`, preserving commutativity (`a.piece(b) == b.piece(a)`), associativity (`a.piece(b).piece(c) == a.piece(b.piece(c))`), and idempotence (`a.piece(a) == a`) even when a compacted peer merges with an uncompacted peer.
- [x] `TextGcCoordinator` in `kuilt-ext-rich-text` observes `Quilter.state`, `Quilter.cutFrontier`, and `Quilter.deliveredLocal` and applies compaction delta patches directly to `Quilter<TextCrdt>`.
- [x] `DocumentSequence` and `DocumentReplicator` in `core` delegate to `kuilt-ext-rich-text`'s `TextCrdt`, broadcast minimal delta `Patch<TextCrdt>` mutations over `Quilter` instead of full state snapshots, use `TextGcCoordinator`, and the duplicate `TextCrdt` implementation in `core` is removed.
- [x] TestBalloon suites in `kuilt-ext-rich-text` and regression suites in `core` verify causal compaction, deletion metadata purging, undo preservation for uncompacted deletions, and semilattice convergence between compacted and uncompacted peers.

## Resolution

### Summary of Changes
- Implemented causal compaction in `UndoableFugue` and `TextCrdt` that loops to compact all causally stable tombstones and purges compacted `FugueId`s from `ReversibleDeletions`.
- Implemented deterministic metadata purging in `UndoableFugue.piece` for any IDs no longer in `baseSequence`, guaranteeing commutativity, associativity, and idempotence when compacted and uncompacted peers merge.
- Created `TextGcCoordinator` in `kuilt-ext-rich-text` that observes `Quilter.state`, `Quilter.cutFrontier`, and `Quilter.deliveredLocal` and applies compaction patches to `Quilter<TextCrdt>`.
- Migrated `core`'s `DocumentSequence` and `DocumentReplicator` to delegate to `kuilt-ext-rich-text`'s `TextCrdt` and `TextGcCoordinator`, emitting minimal delta patches for local mutations.
- Removed duplicate `TextCrdt.kt` implementation and redundant test file in `core`.

### Key Files Touched
- `kuilt-ext/kuilt-ext-rich-text/src/UndoableFugue.kt`: Added causal compaction and deterministic deletion metadata purging on compaction and piece.
- `kuilt-ext/kuilt-ext-rich-text/src/TextCrdt.kt`: Added `compact` methods and serialization helpers.
- `kuilt-ext/kuilt-ext-rich-text/src/TextGcCoordinator.kt`: Created reactive GC coordinator for `TextCrdt` over `Quilter`.
- `core/src/DocumentSequence.kt`: Migrated to `kuilt-ext-rich-text`'s `TextCrdt` and added delta patch listeners.
- `core/src/DocumentReplicator.kt`: Migrated to `Quilter<TextCrdt>` and `TextGcCoordinator`.
- `kuilt-ext/kuilt-ext-rich-text/test/TextCrdtTest.kt`: Added TestBalloon suites for compaction, semilattice laws, and metadata purging.

### Verification Evidence
- Command: `./kotlin test -p jvm`
- Result: All test suites passed across all modules without regressions.
