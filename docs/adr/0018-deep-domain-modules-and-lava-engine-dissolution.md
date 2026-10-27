# Deep Domain Modules, Reactive Projection & Sync Flows, and LavaEngine Dissolution

Lava dissolves the monolithic `LavaEngine` orchestrator and encapsulates `LavaRoot` inside `LavaTreeRepository`, restructuring `core` around five deep domain modules (`LavaTreeRepository`, `LavaDocumentRepository` + `DocumentSession`, `LavaAccessRepository`, `LavaSearchRepository` + `ProjectionPipeline`, and `LavaSyncRepository`) that depend directly on Category 2 infrastructure seams (`DurableStore`, `SqlDriver`, `Loom`) and coordinate across modules via reactive `Flow`s rather than imperative pass-through ceremonies.

## Status

Accepted

## Context

As Lava's headless `core` grew across phases 1–5, `LavaEngine` accumulated 42 public entry points across six distinct concerns (root manifest/tree lifecycle, open `DocumentSequence` caching, `SeamRoom` channel multiplexing, offline pinning policy, SQLite FTS5/QuadStore projection pass-throughs, and cryptographic `Root Content Key` storage), while `LavaRoot` mixed `ReplicatedTree` mutations with inline SQLite watermark projection (`TreeProjection`), `RootAccessPolicy` serialization, and `TreeReplicator` callbacks.

This shallow orchestration caused three structural defects:
1. **Zero leverage and poor locality on document and tree mutations**: Every text edit or node rename across `LavaDocumentRepository`, `DocumentSession`, and `LavaTreeRepository` had to manually repeat a 7-step ceremony (mutate CRDT, flush active undo group, save to `DurableStore`, re-index FTS5 and RDF-star quads, broadcast to replicators, notify title listeners, and update `StateFlow`s).
2. **Split ownership of open documents and sync channels**: Both `LavaEngine.openDocuments` and `DocumentSessionManager` cached `DocumentSequence` instances in memory, forcing dual code paths in `LavaDocumentRepository` and leaky direct map reads in `LavaSearchRepository`. Similarly, `SeamRoom` lifecycle lived in `LavaSyncRepository` while `TreeReplicator`, `DocumentReplicator`, and `PresenceChannel` multiplexing lived in `LavaEngine`, duplicating `DocRef` discovery loops.
3. **Broken `LavaRoot` identity on rename**: `LavaEngine.renameRoot` instantiated a new `LavaRoot` and overwrote `openRoots[rootId]`, silently detaching active replicators and listeners bound to the previous instance.

Because every external infrastructure dependency in `core` already has a fast, deterministic in-memory adapter (`InMemoryDurableStore` for `DurableStore`, in-memory JDBC SQLite for `SqlDriver`, and `InMemoryMeshLoom` for `Loom`), an extra pass-through engine layer adds interface surface area without adding depth.

## Decisions

```mermaid
flowchart TD
    UI[Circuit Presenters] --> TreeRepo[LavaTreeRepository]
    UI --> DocRepo[LavaDocumentRepository & DocumentSession]
    UI --> SearchRepo[LavaSearchRepository]
    UI --> SyncRepo[LavaSyncRepository]
    UI --> AccessRepo[LavaAccessRepository]

    TreeRepo -->|owns internal| Root[LavaRoot + ReplicatedTree]
    DocRepo -->|owns| DocSeq[DocumentSession + DocumentSequence]

    TreeRepo -->|treeEvents Flow| Proj[ProjectionPipeline]
    DocRepo -->|documentEvents Flow| Proj
    SearchRepo -->|queries| Proj

    TreeRepo -->|roots + treeEvents Flow| SyncRepo
    DocRepo -->|activeSessions + documentEvents Flow| SyncRepo
    AccessRepo -->|Root Content Keys| SyncRepo

    TreeRepo --> Store[DurableStore]
    DocRepo --> Store
    AccessRepo --> Store
    Proj --> Sql[SqlDriver SQLite]
    SyncRepo --> Loom[Kuilt Loom & SeamRooms]
```

1. **Dissolve `LavaEngine` into Deep Domain Modules**:
   - `LavaEngine` is removed. Production DI (`AppGraph` and platform sub-graphs) and test fixtures (`TestLavaWorkspace`) wire `DurableStore`, `SqlDriver`, and `Loom` directly into `LavaTreeRepository`, `LavaDocumentRepository`, `LavaAccessRepository`, `LavaSearchRepository`, `LavaSyncRepository`, and `LavaIdentityRepository`.

2. **Encapsulate `LavaRoot` as `internal` Inside `LavaTreeRepository`**:
   - `LavaRoot` becomes an `internal` implementation detail of `LavaTreeRepository` scoped strictly to a single root's `ReplicatedTree<LavaNodeKind, LavaNodeMetadata>`, `RootManifest`, and pinned node state.
   - `LavaRoot.renameRoot` mutates the root's `RootManifest` in place, preserving object identity and active observers.
   - External modules never access `LavaRoot` or raw `ReplicatedTree` directly; `TreeRepository` exposes high-level queries (`docIdsForRoot`, `getEagerDocIds`, `resolveCanonicalUrl`, `resolvePathAlias`) and a `mergeRemoteTreeState` entry point for replication.
   - `RootAccessPolicy` and `Root Content Key` management (`getOrCreateRootContentKey`, `setRootContentKey`) move exclusively into `LavaAccessRepository`.

3. **Unify Active Document Ownership in `DocumentSession` and `LavaDocumentRepository`**:
   - `DocumentSession` (managed by `DocumentSessionManager` / `LavaDocumentRepository`) is the sole in-memory owner of `DocumentSequence`.
   - Every mutation on `DocumentSession` (`insertText`, `deleteText`, `replaceRange`, `undo`, `redo`, `mergeRemoteState`) and `LavaDocumentRepository.applyChange` internally handles undo-group flushing, atomic persistence to `DurableStore`, `DocumentState` emission, and reactive `DocumentChangeEvent` publication.

4. **Reactive Cross-Module Coordination via `Flow`s**:
   - `TreeRepository` exposes `treeEvents: SharedFlow<TreeChangeEvent>` and `DocumentRepository` exposes `documentEvents: SharedFlow<DocumentChangeEvent>` plus `activeSessions: StateFlow<Map<String, DocumentSession>>`.
   - `ProjectionPipeline` (owned by `LavaSearchRepository`) subscribes reactively to `treeEvents` and `documentEvents` to maintain SQLite `projected_nodes`, `document_fts` (FTS5), and `semantic_quads` (`QuadStoreProjection`), unifying incremental projection with `rebuildAll()`.
   - `LavaSyncRepository` owns all `TreeReplicator`, `DocumentReplicator`, and `PresenceChannel` bindings, observing `TreeRepository` and `DocumentRepository` flows to automatically attach and detach room channels as roots, `DocRef`s, pins, and active sessions change.

## Consequences

### Positive
- **High Leverage & Single Locality**: Document and tree mutations automatically persist to `DurableStore`, emit reactive domain events, index into SQLite projections, and broadcast over active sync channels without callers repeating multi-step ceremonies.
- **Preserved Root Identity**: In-place `RootManifest` updates during `renameRoot` preserve `LavaRoot` identity and prevent dropped observers or replication channels.
- **Decoupled Reactive Architecture**: `TreeRepository` and `DocumentRepository` have zero knowledge of SQLite indices or Kuilt rooms; `ProjectionPipeline` and `LavaSyncRepository` observe domain event flows independently.

### Negative
- Multi-repository integration tests that previously instantiated `LavaEngine.createInMemory()` now use a dedicated `TestLavaWorkspace` test fixture when exercising cross-repository flows.
