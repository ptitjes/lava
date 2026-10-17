# 22: Complete SQLite Projection Self-Healing

**What to build:** If the local SQLite projection database is corrupted, lost, or deleted, Lava automatically self-heals by completely rebuilding all relational tables, full-text search indices, and graph quads from authoritative CRDT snapshots with 100% data fidelity.

**Blocked by:** 07: Asynchronous Debounced FTS5 Search Projection, 18: Reactive SQLite Quad Store Projection & Fragment Resolution, 20: Paired Anchor Inversion for Style and Linked Data Spans, 21: CRDT State Compaction and Snapshot Durability

**Status:** ready-for-agent

- [ ] `ProjectionManager.rebuildAll()` drops or clears existing SQLite tables and replays all authoritative CRDT states through their registered projection sinks.
- [ ] `tree_nodes`, `documents`, `fts_documents`, and `ld_quads` are fully repopulated with updated projection watermarks.
- [ ] Full-text search, graph quad queries, and tree path resolution produce identical results before and after rebuilding.
- [ ] End-to-end disaster recovery tests verify that forcefully deleting the SQLite file on disk and triggering engine startup restores complete search and query functionality with zero data loss.
