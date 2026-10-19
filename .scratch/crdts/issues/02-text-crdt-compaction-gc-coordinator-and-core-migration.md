# 02: `TextCrdt` Causal Compaction, `TextGcCoordinator`, and `core` Plain-Text Migration

**What to build:** Peers replicating `TextCrdt` over a Content Channel via `Quilter` can run background causal garbage collection through `TextGcCoordinator` and `TextCrdt.compact(stableCut, frontierMax, delivered)` without corrupting uncompacted undoable deletions or leaking tombstone metadata. Compacted `FugueId`s are automatically purged from `ReversibleDeletions` during both `compact` and `piece` while preserving strict join-semilattice laws across asymmetrically compacted peers, and `core`'s `DocumentSequence` and `DocumentReplicator` migrate to the consolidated `kuilt-ext-rich-text` `TextCrdt`, delta patches, and `TextGcCoordinator`.

**Blocked by:** 01: Shared Reversible Deletions, `UndoableFugue`, and Delta-Mutator `TextCrdt`

**Status:** ready-for-agent

- [ ] `TextCrdt.causalDots()` and `TextCrdt.causalFloor()` report strictly the underlying `Fugue` op-log's causal dots and floor so `Quilter`'s `CutFrontier` tracks causal stability without dot-space collisions.
- [ ] `TextCrdt.compact(stableCut, frontierMax, delivered)` emits a minimal `Patch<TextCrdt>` containing only `FugueOp.Compact` for causally stable tombstones, leaving uncompacted deleted elements in `baseSequence` without permanent `FugueOp.Remove` operations so they remain undoable.
- [ ] Both `TextCrdt.compact` and `TextCrdt.piece` deterministically purge `ReversibleDeletions` entries whose `FugueId` is in `compactedIds`, preserving commutativity (`a.piece(b) == b.piece(a)`), associativity (`a.piece(b).piece(c) == a.piece(b.piece(c))`), and idempotence (`a.piece(a) == a`) even when a compacted peer merges with an uncompacted peer.
- [ ] `TextGcCoordinator` in `kuilt-ext-rich-text` observes `Quilter.state`, `Quilter.cutFrontier`, and `Quilter.deliveredLocal` and applies compaction delta patches directly to `Quilter<TextCrdt>`.
- [ ] `DocumentSequence` and `DocumentReplicator` in `core` delegate to `kuilt-ext-rich-text`'s `TextCrdt`, broadcast minimal delta `Patch<TextCrdt>` mutations over `Quilter` instead of full state snapshots, use `TextGcCoordinator`, and the duplicate `TextCrdt` implementation in `core` is removed.
- [ ] TestBalloon suites in `kuilt-ext-rich-text` and regression suites in `core` verify causal compaction, deletion metadata purging, undo preservation for uncompacted deletions, and semilattice convergence between compacted and uncompacted peers.
