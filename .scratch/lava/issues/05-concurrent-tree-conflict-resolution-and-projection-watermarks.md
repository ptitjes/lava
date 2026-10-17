# 05: Concurrent Tree Conflict Resolution and Projection Watermarks

**What to build:** When co-authors concurrently reorganize the folder tree (e.g., swapping parent folders or concurrently renaming the same folder), the system resolves conflicts deterministically without creating circular tree loops or orphaned nodes, and updates secondary database projections with guaranteed idempotency.

**Blocked by:** 03: SQLite Tree Projection and Canonical URL Addressing, 04: P2P Tree Channel Replication over Kuilt Room

**Status:** resolved

- [x] Concurrent cross-moves between peers (e.g., Peer A moves Folder 1 into Folder 2 while Peer B moves Folder 2 into Folder 1) resolve cycle-safely via `MovableTree` total ordering without creating detached loops.
- [x] Concurrent renames of the same node resolve deterministically via the companion `LWWMap` using Lamport timestamps and peer ID tie-breaking.
- [x] `projection_watermarks` in SQLite tracks highest Lamport timestamps and state hashes per entity, preventing duplicate or out-of-order projection writes during multi-peer sync.
- [x] End-to-end tests verify that simulated concurrent reorganization storms converge to identical tree topologies and identical SQLite projections across all peers.

## Resolution

### Summary of Changes
- Added `isAlreadyProjected()` and `upsertWatermark()` methods to `TreeProjection` for Lamport timestamp-based idempotency guards on SQLite projection writes.
- Wired watermark tracking into `LavaRoot.projectNode()` — each node projection checks its watermark before writing and records a new watermark after, using the tree's Lamport clock and a computed state hash.
- The `MovableTree` CRDT (via `kuilt-ext-tree`) already handles concurrent cross-moves cycle-safely via total ordering, and the `LWWMap` resolves concurrent renames deterministically — verified empirically.
- Added comprehensive test suite (`ConcurrentTreeConflictResolutionTest`) with 9 tests covering cross-moves, concurrent renames, watermark idempotency, and multi-peer convergence.

### Key Files Touched
- `core/src/TreeProjection.kt`: Added `isAlreadyProjected()` and `upsertWatermark()` methods, `SqlCursor` and `Clock` imports.
- `core/src/LavaRoot.kt`: Updated `projectNode()` to check watermarks before projecting and record watermarks after, using `tree.lamportClock` and state hash.
- `core/test/ConcurrentTreeConflictResolutionTest.kt`: New test file with 9 tests across 4 suites (cross-moves, renames, watermarks, convergence).

### Verification Evidence
- Command: `./kotlin test -m core`
- Result: All 34 JVM tests passed (25 existing + 9 new) without regressions.
- Command: `./kotlin test -m kuilt-ext-tree`
- Result: All 5 JVM tests passed without regressions.
