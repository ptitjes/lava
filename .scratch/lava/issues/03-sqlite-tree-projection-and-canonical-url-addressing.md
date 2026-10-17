# 03: SQLite Tree Projection and Canonical URL Addressing

**What to build:** Users and client applications can navigate folder hierarchies and resolve documents through instant, read-optimized SQLite queries, and access documents via immutable Canonical URLs (`lava:doc:<docId>`) and dynamic human-friendly Path Aliases (`lava:<userId>/<root>/<path>`) that update automatically when folders are moved or renamed.

**Blocked by:** 02: Cycle-Safe Tree Moves, LWW Renames and DocRef Leaves

**Status:** ready-for-agent

- [ ] Structural tree mutations and metadata updates project immediately (0ms debounce) into SQLite `tree_nodes` and `documents` tables via `kuilt-ext-projector`.
- [ ] Canonical URLs in the form `lava:doc:<docId>` resolve directly to the target document regardless of its location or renames across the tree.
- [ ] Dynamic Path Aliases (`lava:<userId>/<root>/<path>`) resolve deterministically to target documents by traversing projected tree paths.
- [ ] Moving or renaming a folder immediately updates all child Path Aliases in the projection without breaking existing Canonical URLs.
- [ ] End-to-end tests verify that querying tree structure and resolving addresses through the engine facade yield sub-millisecond responses.
