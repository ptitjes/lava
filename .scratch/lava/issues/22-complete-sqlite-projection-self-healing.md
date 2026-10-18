# 22: Complete SQLite Projection Self-Healing

**What to build:** If the local SQLite projection database is corrupted, lost, or deleted, Lava automatically self-heals by completely rebuilding all relational tables, full-text search indices, and graph quads from authoritative CRDT snapshots with 100% data fidelity.

**Blocked by:** 07: Asynchronous Debounced FTS5 Search Projection, 18: Reactive SQLite Quad Store Projection & Fragment Resolution, 20: Paired Anchor Inversion for Style and Linked Data Spans, 21: CRDT State Compaction and Snapshot Durability

**Status:** resolved

- [x] `ProjectionManager.rebuildAll()` drops or clears existing SQLite tables and replays all authoritative CRDT states through their registered projection sinks.
- [x] `tree_nodes`, `documents`, `fts_documents`, and `ld_quads` are fully repopulated with updated projection watermarks.
- [x] Full-text search, graph quad queries, and tree path resolution produce identical results before and after rebuilding.
- [x] End-to-end disaster recovery tests verify that forcefully deleting the SQLite file on disk and triggering engine startup restores complete search and query functionality with zero data loss.

## Resolution

### Summary of Changes
- Implemented `ProjectionManager` with `rebuildAll()` and `clearAllTables()` orchestrating complete reconstruction of the SQLite projection tier from authoritative CRDT snapshots stored in `DurableStore`.
- Enhanced `TreeProjection` to track watermarks for tree nodes and documents, and extended `upsertDocument` with primary semantic attributes.
- Integrated `ProjectionManager` into `LavaEngine` with `engine.projectionManager` and `engine.rebuildAllProjections()`.
- Added end-to-end disaster recovery and parity tests in `ProjectionManagerDisasterRecoveryTest` verifying complete table recovery, query parity, and zero data loss after disk database deletion.

### Key Files Touched
- `core/src/ProjectionManager.kt`: Orchestrates clearing and replaying CRDT snapshots to repopulate `tree_nodes`, `documents`, `fts_documents`, `ld_quads`, and `projection_watermarks`.
- `core/src/TreeProjection.kt`: Extended document upserting and watermark recording during tree rebuilds.
- `core/src/LavaEngine.kt`: Wired `projectionManager` property and `rebuildAllProjections()` method.
- `core/src/LavaRoot.kt`: Updated `projectNode` to populate documents table and watermarks on DocRef mutations.
- `core/test@jvm/ProjectionManagerDisasterRecoveryTest.kt`: Authoritative test suite verifying table clearing, watermark updates, query parity, and disk database deletion recovery.

### Verification Evidence
- Command: `./kotlin test -p jvm`
- Result: All 184 tests passed across all modules without regressions.
