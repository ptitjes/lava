# 23: Adopt Quilted Interface for CRDT State Models

**What to build:** Hierarchical tree structures and rich-text payload models conform to Kuilt's native `Quilted<S>` semilattice interface, replacing ad-hoc merging logic with mathematically sound, commutative, associative, and idempotent composition across all CRDT state models.

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] Composite tree state in `kuilt-ext-tree` implements `Quilted`, unifying `MovableTree` topology, `LWWMap` node metadata, and node kind registries into a single composite join-semilattice.
- [ ] Tree state merging satisfies semilattice invariants: commutativity (`a.piece(b) == b.piece(a)`), associativity (`(a.piece(b)).piece(c) == a.piece(b.piece(c))`), and idempotence (`a.piece(a) == a`).
- [ ] Ad-hoc multi-parameter merge methods on tree structures are replaced with idiomatic `.piece(other)` calls.
- [ ] `RichText` span and payload models in `kuilt-ext-rich-text` adopt `Quilted`, removing the standalone untyped `Mergeable` interface while preserving deterministic conflict resolution.
- [ ] Multi-peer unit tests verify that concurrent mutations across tree hierarchy, metadata attributes, and rich text spans converge deterministically without data loss.
