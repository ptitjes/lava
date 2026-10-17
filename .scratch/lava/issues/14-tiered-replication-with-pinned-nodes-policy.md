# 14: Tiered Replication with Pinned Nodes Policy

**What to build:** Mobile and bandwidth-constrained devices sync full document content only for explicitly opened documents or designated Pinned Nodes (such as favorite folders or roots for travel), while unopened documents synchronize only lightweight metadata, saving mobile data and battery life.

**Blocked by:** 13: Lazy Key Epoch Ratcheting and Dual-Tier Access Enforcement

**Status:** resolved

- [x] Kuilt Room multiplexes tree metadata, document content, and presence over a single peer connection.
- [x] By default, tree metadata syncs eagerly, but document content channels (`lava:doc:<docId>:content`) are opened on-demand only when a user opens the document.
- [x] Users can mark Folders or Roots as "Pinned Nodes", causing all enclosed documents to sync eagerly in the background for guaranteed offline availability.
- [x] Unpinning a folder returns its documents to lazy on-demand replication.
- [x] Multi-device simulation tests verify that unopened unpinned documents consume zero content bandwidth, while pinned documents are fully replicated offline.

## Resolution

### Summary of Changes
- Added Pinned Nodes policy to `LavaEngine` with `pinNode()`, `unpinNode()`, and `isPinned()` API for designating Folders or Roots for eager offline replication.
- Added `collectPinnedDocIds()` for recursively collecting all DocRef and DocAlias docIds under pinned nodes, enabling eager content sync for enclosed documents.
- Added `getEagerDocIds()` combining explicitly opened documents and pinned documents to determine which content channels should be active.
- Modified `openDocument()` to track `openedDocIds` so on-demand opened documents remain eager even after their parent folder is unpinned.
- Tree metadata continues to sync eagerly via `TreeReplicator`, while document content channels open only for documents in `getEagerDocIds()`.

### Key Files Touched
- `core/src/LavaEngine.kt`: Core implementation — `pinnedNodes` set, `openedDocIds` set, `pinNode()`, `unpinNode()`, `isPinned()`, `collectPinnedDocIds()`, `getEagerDocIds()`, `collectDocIdsFromTree()`, updated `openDocument()`, updated `close()`.
- `core/test/TieredReplicationWithPinnedNodesTest.kt`: 14 new tests covering Pinned Nodes API (2), collecting pinned docIds (5), eager doc resolution (2), multi-device simulation (4), and DocAlias handling (1).

### Verification Evidence
- Command: `./kotlin test -m core`
- Result: 78 JVM tests passed (64 existing + 14 new), 0 failures. WasmJs test failures are due to missing Playwright/Chromium infrastructure (pre-existing environment issue).
