# 03: Extract TreeStore, TreeViewStateStore, and Read-Only SearchQueryService

**What to build:** Decouple `TreeStore` from SQLite and UI view state so `TreeStore` depends solely on `DurableStore` (owning `ReplicatedTree` hierarchies, the `Personal Root Catalog`, and `Pinned Node` state), extract `TreeViewStateStore` for folder/root `Expansion State`, move canonical URL and path alias queries to a strictly read-only `SearchQueryService` over SQLite projections, and migrate the Tree Navigator and Omnisearch UIs to these services.

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] `TreeStore` depends only on `DurableStore` (with no `SqlDriver` parameter) and owns `ReplicatedTree` CRDT mutations, `Personal Root Catalog` manifests (`Quilted` `LWWMap` support), document title/node renames, and `Pinned Node` state, emitting reactive `TreeChangeEvent`s.
- [ ] `TreeViewStateStore` owns local UI `Expansion State` persistence and queries for roots and folders independently of `TreeStore`.
- [ ] `ProjectionPipeline` is the sole writer to SQLite projections (`FTS Index`, `Quad Store`, and `TreeProjection`) and exposes `rebuildAll()`, while `SearchQueryService` is a strictly read-only query service over SQLite (`observeSearch`, `queryQuads`, `resolveCanonicalUrl`, `resolvePathAlias`) with zero dependency on `DocumentStore` or `TreeStore`.
- [ ] The Tree Navigator and Omnisearch presenters and their tests use `TreeStore`, `TreeViewStateStore`, and `SearchQueryService`, while legacy `TreeRepository` and `SearchRepository` delegate to the new services so existing callers stay green.
