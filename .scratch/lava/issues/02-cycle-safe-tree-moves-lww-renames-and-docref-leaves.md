# 02: Cycle-Safe Tree Moves, LWW Renames and DocRef Leaves

**What to build:** Users can freely move folders and document references to new locations in the tree without risking circular folder loops, rename any node instantly without causing heavy move-log churn, and place documents as lightweight reference leaves.

**Blocked by:** 01: Core Module Scaffolding and Local Tree Hierarchy

**Status:** resolved

- [x] Moving a parent folder into one of its own descendants is prevented or rejected deterministically, ensuring tree invariants remain unbroken.
- [x] Node renames are recorded in a companion Last-Write-Wins (LWW) metadata registry rather than recreating tree nodes or flooding the structural move-log.
- [x] Lightweight `DocRef` leaves can be created and attached under folders, pointing to target documents via stable identifiers without embedding full document histories into the tree CRDT.
- [x] Folders and DocRefs maintain user-specified or fractional sort orders within their parent folders.
- [x] End-to-end tests verify that reorganizing deep folder hierarchies and renaming nodes preserve structural integrity across restarts.

## Resolution

### Summary of Changes
- Added `createDocRef()` method to `LavaRoot` for creating lightweight document reference leaves that point to documents via stable DocId and DocTypeId without embedding document content into the tree CRDT.
- Cycle-safe tree moves were already implemented in `ReplicatedTree.move()` via `MovableTree.isAncestor()` checks — verified with dedicated tests.
- LWW renames were already implemented in `LavaRoot.rename()` via `LWWMap` metadata — verified with dedicated tests.
- Sort order preservation was already implemented in `LavaRoot.listChildren()` — verified with mixed Folder/DocRef ordering tests.
- Added comprehensive end-to-end test covering deep reorganization, renaming, DocRef creation, cycle prevention, and full persistence recovery across engine restarts.

### Key Files Touched
- `core/src/LavaRoot.kt`: Added `createDocRef()` method for lightweight document reference leaf creation.
- `core/test/LavaEngineTest.kt`: Added 6 new tests covering cycle-safe moves, LWW renames, DocRef creation and movement, sort order preservation, and full E2E persistence recovery.

### Verification Evidence
- Command: `./kotlin test -m core`
- Result: 9/9 JVM tests passed (including 6 new tests for this ticket).
- Command: `./kotlin test` (full suite)
- Result: 17/17 JVM tests passed across all modules (kuilt-ext-tree: 5, core: 9, shared: 3). WASM failures are pre-existing environment issues (missing Playwright/Chromium).
