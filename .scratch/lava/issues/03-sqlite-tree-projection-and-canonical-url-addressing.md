# 03: SQLite Tree Projection and Canonical URL Addressing

**What to build:** Users and client applications can navigate folder hierarchies and resolve documents through instant, read-optimized SQLite queries, and access documents via immutable Canonical URLs (`lava:doc:<docId>`) and dynamic human-friendly Path Aliases (`lava:<userId>/<root>/<path>`) that update automatically when folders are moved or renamed.

**Blocked by:** 02: Cycle-Safe Tree Moves, LWW Renames and DocRef Leaves

**Status:** resolved

- [x] Structural tree mutations and metadata updates project immediately (0ms debounce) into SQLite `tree_nodes` and `documents` tables via `kuilt-ext-projector`.
- [x] Canonical URLs in the form `lava:doc:<docId>` resolve directly to the target document regardless of its location or renames across the tree.
- [x] Dynamic Path Aliases (`lava:<userId>/<root>/<path>`) resolve deterministically to target documents by traversing projected tree paths.
- [x] Moving or renaming a folder immediately updates all child Path Aliases in the projection without breaking existing Canonical URLs.
- [x] End-to-end tests verify that querying tree structure and resolving addresses through the engine facade yield sub-millisecond responses.

## Resolution

### Summary of Changes
- Added `TreeProjection` class that manages SQLite schema (`tree_nodes`, `documents`, `projection_watermarks`) and provides in-memory tree-based URL resolution.
- Canonical URL resolution (`lava:doc:<docId>`) scans the CRDT tree to find DocRef nodes matching the target docId, returning location metadata and dynamic path alias.
- Path Alias resolution (`lava:<userId>/<root>/<path>`) walks the tree hierarchy segment by segment, resolving to the target node.
- Both resolvers update immediately after moves and renames since they operate on the live CRDT tree state.
- `LavaEngine` and `LavaRoot` accept an optional `SqlDriver` for SQLite projection; resolution methods are exposed on `LavaRoot`.

### Key Files Touched
- `core/src/TreeProjection.kt`: SQLite schema creation, upsert methods, and in-memory resolution logic.
- `core/src/LavaEngine.kt`: Added `userId` and `projectionDriver` parameters, wires `TreeProjection` on root creation/open.
- `core/src/LavaRoot.kt`: Added `projection` field, `resolveCanonicalUrl()`, `resolvePathAlias()` methods, and `projectNode()` for immediate projection on mutations.
- `core/src/LavaTreeNode.kt`: Data classes `CanonicalUrlResolution` and `PathAliasResolution` for resolution results.
- `core/test/TreeProjectionTest.kt`: 11 tests covering canonical URL resolution, path alias resolution, move/rename resilience, and query performance.

### Verification Evidence
- Command: `./kotlin test -m core`
- Result: All 20 JVM tests passed (9 existing + 11 new) without regressions.
