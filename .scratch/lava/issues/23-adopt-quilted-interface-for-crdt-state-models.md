# 23: Adopt Quilted Interface for CRDT State Models

**What to build:** Hierarchical tree structures and rich-text payload models conform to Kuilt's native `Quilted<S>` semilattice interface, replacing ad-hoc merging logic with mathematically sound, commutative, associative, and idempotent composition across all CRDT state models.

**Blocked by:** None (can start immediately)

Status: resolved

- [x] Composite tree state in `kuilt-ext-tree` implements `Quilted`, unifying `MovableTree` topology, `LWWMap` node metadata, and node kind registries into a single composite join-semilattice.
- [x] Tree state merging satisfies semilattice invariants: commutativity (`a.piece(b) == b.piece(a)`), associativity (`(a.piece(b)).piece(c) == a.piece(b.piece(c))`), and idempotence (`a.piece(a) == a`).
- [x] Ad-hoc multi-parameter merge methods on tree structures are replaced with idiomatic `.piece(other)` calls.
- [x] `RichText` span and payload models in `kuilt-ext-rich-text` adopt `Quilted`, removing the standalone untyped `Mergeable` interface while preserving deterministic conflict resolution.
- [x] Multi-peer unit tests verify that concurrent mutations across tree hierarchy, metadata attributes, and rich text spans converge deterministically without data loss.

## Resolution

### Summary of Changes
- Implemented `TreeState<K, M>` in `kuilt-ext-tree` conforming to `Quilted<TreeState<K, M>>`, unifying `MovableTree` topology, `LWWMap` metadata, and node kind registries into a single composite join-semilattice.
- Updated `ReplicatedTree` to support idiomatic `.piece(other)` composition and clock advancing, replacing ad-hoc multi-parameter merge methods.
- Replaced standalone untyped `Mergeable` with Kuilt's native `Quilted` interface across `RichTextSpan`, `RichTextItem.Anchor`, and `RichText`.
- Migrated `MDLDPayload` in `core` to `Quilted<MDLDPayload>`, implementing deterministic and associative predicate/class/IRI merging.
- Modernized tree replication and replication test suites in `core` to use `.piece()`.
- Authored comprehensive test suites validating commutativity, associativity, and idempotence invariants on all models, and added multi-peer convergence tests across hierarchy, metadata, and rich text spans.

### Key Files Touched
- `kuilt-ext/kuilt-ext-tree/src/TreeState.kt`: Implemented composite `Quilted` join-semilattice tree state.
- `kuilt-ext/kuilt-ext-tree/src/ReplicatedTree.kt`: Updated to use `TreeState` and idiomatic `.piece` merging.
- `kuilt-ext/kuilt-ext-tree/test/ReplicatedTreeTest.kt`: Added unit tests verifying semilattice invariants and piece composition.
- `kuilt-ext/kuilt-ext-rich-text/src/RichText.kt`: Removed `Mergeable`, conformed `RichTextSpan` and `Anchor` to `Quilted`, and added `.piece()` merging.
- `kuilt-ext/kuilt-ext-rich-text/test/RichTextTest.kt`: Updated tests to verify `Quilted` semilattice invariants and anchor deduplication.
- `core/src/MDLDParser.kt`: Conformed `MDLDPayload` to `Quilted`.
- `core/src/TreeReplicator.kt`: Migrated replication frame handling to `TreeState` and `.piece()`.
- `core/test/MultiPeerQuiltedConvergenceTest.kt`: Verified 3-peer concurrent convergence across hierarchy, metadata, and rich-text spans without data loss.

### Verification Evidence
- Command: `./kotlin test -p jvm`
- Result: All test suites passed without regressions (including multi-peer convergence, persistence recovery, and semilattice invariant checks).
