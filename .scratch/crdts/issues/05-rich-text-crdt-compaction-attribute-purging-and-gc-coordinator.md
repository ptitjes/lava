# 05: `RichTextCrdt` Causal Compaction, Paired-Anchor Attribute Purging, and `RichTextGcCoordinator`

**What to build:** Peers replicating `RichTextCrdt<T>` over a Content Channel can run background causal garbage collection via `RichTextGcCoordinator<T>` and `RichTextCrdt.compact(stableCut, frontierMax, delivered)` directly on `Quilter<RichTextCrdt<T>>`. Compaction emits a minimal `FugueOp.Compact` delta patch without baking temporary `FugueOp.Remove` operations into uncompacted elements, automatically purges compacted `FugueId`s from `ReversibleDeletions`, and purges `SpanId` entries from the span attribute map once both `Start` and `End` Paired Anchors of the span are in `compactedIds`, while preserving strict join-semilattice convergence across compacted and uncompacted peers.

**Blocked by:** 02: `TextCrdt` Causal Compaction, `TextGcCoordinator`, and `core` Plain-Text Migration; 04: Pure Character-Coordinate Rich-Text API, Full Peritext Boundary Resolution, and Undo Fix

**Status:** ready-for-agent

- [ ] `RichTextCrdt.causalDots()` and `RichTextCrdt.causalFloor()` delegate strictly to the underlying `Fugue` op-log's causal dots and floor, avoiding dot-space collisions from deletion or attribute maps.
- [ ] `RichTextCrdt.compact(stableCut, frontierMax, delivered)` returns a minimal delta `Patch<RichTextCrdt<T>>` carrying `FugueOp.Compact` for causally stable tombstones while keeping uncompacted deleted characters and anchors undoable.
- [ ] During both `compact` and `piece`, `RichTextCrdt<T>` purges `ReversibleDeletions` entries whose `FugueId` is in `compactedIds` and purges span attributes whose `Start` and `End` anchor `FugueId`s are both in `compactedIds`.
- [ ] `RichTextCrdt.piece` remains strictly commutative (`a.piece(b) == b.piece(a)`), associative (`a.piece(b).piece(c) == a.piece(b.piece(c))`), and idempotent (`a.piece(a) == a`) when merging states or patches between peers where one peer has compacted deleted characters/spans and another peer still holds deletion or attribute entries for those IDs.
- [ ] `RichTextGcCoordinator<T : Quilted<T>>` in `kuilt-ext-rich-text` coordinates causal compaction directly on `Quilter<RichTextCrdt<T>>`, and `RichTextReplicator` in `core` is wired to `RichTextGcCoordinator` instead of projecting `FugueGcCoordinator` onto a derived sequence.
- [ ] TestBalloon suites in `kuilt-ext-rich-text` and `core` verify end-to-end rich-text causal compaction, paired-anchor attribute purging, preservation of undo for uncompacted edits, and semilattice laws under asymmetric compaction.
