# Deep Domain Modules, Reactive Projection & Sync Flows, and LavaEngine Dissolution

Status: ready-for-agent

## Problem Statement

Developers and maintainers working on Lava's headless `core` and `Workbench Shell` presenters face a shallow, pass-through orchestrator (`LavaEngine`) and a leaky per-root wrapper (`LavaRoot`) that sit between the **Domain Repositories** (`TreeRepository`, `DocumentRepository`, `SyncRepository`, `SearchRepository`, `AccessRepository`) and the underlying CRDTs, **Durable Store**, **Derived Projections**, and **Sync Rooms**.

Because responsibilities are split across `LavaEngine`, `LavaRoot`, `DocumentSession`, and the **Domain Repositories**:
- Every document edit or **Tree Node** rename requires callers to manually repeat a multi-step ceremony (mutate the CRDT, flush the active **Undo Group**, save to the **Durable Store**, re-index the **FTS Index** and **Quad Store**, broadcast to replicators, notify title listeners, and update reactive `StateFlow`s), resulting in low **leverage** and poor **locality**.
- Open document CRDT instances are cached in two places (`LavaEngine` and `DocumentSessionManager`), forcing dual code paths in `DocumentRepository` and leaky direct map reads in `SearchRepository`.
- **Sync Room** lifecycle lives in `SyncRepository` while **Content Channel** and **Presence Channel** multiplexing lives in `LavaEngine`, duplicating **DocRef** discovery loops and scattering thread-synchronized channel maps.
- Renaming a **Root** replaces its in-memory `LavaRoot` instance instead of mutating its manifest in place, silently detaching active replicators and listeners bound to the previous instance.

## Solution

Dissolve `LavaEngine` completely and restructure `core` around five deep **Domain Repositories** (`TreeRepository`, `DocumentRepository` + **Document Session**, `AccessRepository`, `SearchRepository` + **Projection Pipeline**, and `SyncRepository`) plus `IdentityRepository` that depend directly on Category 2 infrastructure seams (**Durable Store**, SQLite driver, and `CompositeLoom` / `Loom`) and coordinate across modules via reactive `Flow`s:

1. **Encapsulate `LavaRoot` Inside `TreeRepository`**: `LavaRoot` becomes an internal implementation detail of `TreeRepository` scoped strictly to a single **Root**'s `MovableTree` CRDT hierarchy, manifest, and **Pinned Node** state. Renaming a **Root** mutates its manifest in place, preserving identity and active observers.
2. **Unify Active Document Ownership in `DocumentSession` and `DocumentRepository`**: **Document Session** (managed by `DocumentSessionManager` and `DocumentRepository`) becomes the sole in-memory owner of active document CRDT sequences. Every mutation on a **Document Session** or `DocumentRepository` internally handles **Undo Group** flushing, atomic persistence to the **Durable Store**, `DocumentState` emission, and reactive `DocumentChangeEvent` publication.
3. **Isolate Cryptographic Access Control in `AccessRepository`**: **Root Access Policy** CRDT persistence, **Root Content Key** generation/storage, and **Key Epoch** ratchets move exclusively into `AccessRepository` backed directly by the **Durable Store**.
4. **Drive the `ProjectionPipeline` Reactively Behind `SearchRepository`**: A unified **Projection Pipeline** owned by `SearchRepository` subscribes reactively to `TreeRepository.treeEvents` and `DocumentRepository.documentEvents` to incrementally update SQLite tree nodes, **Projection Watermarks**, the **FTS Index**, and the **Quad Store**, sharing the exact same projection code path with full index reconstruction (`rebuildAll()`).
5. **Consolidate `Sync Room` Channel Multiplexing in `SyncRepository`**: `SyncRepository` owns all tree, document **Content Channel**, and **Presence Channel** bindings across active **Personal Sync Rooms** and **Shared Root Sync Rooms**, observing `TreeRepository` and `DocumentRepository` flows to attach and detach channels automatically.
6. **Wire Deep Modules Directly in `AppGraph` and Tests**: Production dependency injection (`AppGraph`) and test suites wire the **Domain Repositories** directly over the **Durable Store**, SQLite driver, and `Loom` without an intermediate `LavaEngine` class.

## User Stories

1. As a presenter author, I want `TreeRepository` to be the single interface for all **Root** and **Tree Node** operations, so that I never have to coordinate with a separate engine or per-root handle.
2. As a user renaming a **Root** in the tree navigator, I want the **Root**'s display name to update in place without dropping active **Sync Room** replicators or tree observers, so that live collaboration continues uninterrupted after a rename.
3. As a user creating a new **Root**, I want its manifest and initial `MovableTree` CRDT state to be persisted atomically to the **Durable Store** and emitted on `TreeRepository.roots` and `TreeRepository.treeEvents`, so that both the UI and secondary subscribers react immediately.
4. As a user creating a **Folder**, **DocRef**, or **DocAlias**, I want `TreeRepository` to persist the updated tree CRDT, update the observed tree `StateFlow`, and emit a `TreeChangeEvent`, so that projections and **Sync Rooms** learn about structural changes without manual imperative calls.
5. As a user moving a **Tree Node** within a **Root** or across **Roots**, I want `TreeRepository` to enforce cycle-safe moves, persist both source and target **Roots** to the **Durable Store**, and emit `TreeChangeEvent`s for affected nodes, so that hierarchical reorganization is atomic and reactive.
6. As a user relinking a **DocAlias** to a new target **DocId**, I want `TreeRepository` to update the alias kind and optional name, persist the tree, and emit a `TreeChangeEvent.NodeMutated`, so that **Path Alias** resolution reflects the new target immediately.
7. As a user renaming a **DocRef** or **DocAlias** in the sidebar tree, I want `TreeRepository` to emit a `TreeChangeEvent.NodeMutated` carrying the updated title and **DocId**, so that open **Document Sessions** and the **FTS Index** update the document's title reactively without `TreeRepository` calling into search or editor internals.
8. As a user deleting a **Tree Node**, I want `TreeRepository` to move the node to the trash/root tombstones, persist the tree, update `observeTree`, and emit a `TreeChangeEvent`, so that deleted items disappear cleanly across peers and projections.
9. As a user designating a **Folder** or **Root** as a **Pinned Node**, I want `TreeRepository` to track the pinned state, compute all enclosed **DocId**s (`getEagerDocIds`), and emit `TreeChangeEvent.PinChanged`, so that `SyncRepository` eagerly replicates enclosed documents for offline availability.
10. As a user unpinning a **Folder** or **Root**, I want `TreeRepository` to remove the **Pinned Node** designation and emit `TreeChangeEvent.PinChanged`, so that unopened documents return to lazy on-demand replication.
11. As a user navigating via a **Canonical URL** (`lava:doc:<docId>`) or **Path Alias** (`lava:<userId>/<root>/<path>`), I want `TreeRepository` to resolve the target **Tree Node** directly from its encapsulated tree state, so that link navigation works deterministically without exposing `ReplicatedTree`.
12. As a document editor presenter, I want to acquire a reference-counted **Document Session** via `DocumentRepository.acquireSession(rootId, docId)` that serves as the sole in-memory owner of the document's CRDT state, so that there is never a split-brain between session state and a separate engine cache.
13. As a user typing or formatting prose in a **Document Session**, I want `insertText`, `deleteText`, and `replaceRange` to coalesce edits into an **Undo Group**, persist the CRDT snapshot to the **Durable Store**, update the session's `DocumentState` flow, and emit a `DocumentChangeEvent.ContentChanged`, so that one mutation call handles storage, UI state, indexing, and sync notification.
14. As a user invoking undo or redo in a **Document Session**, I want `undo()` and `redo()` to synthesize the **Inverse Operation** within the **Local Undo Scope**, flush the active **Undo Group**, save to the **Durable Store**, update `DocumentState`, and emit `DocumentChangeEvent.ContentChanged`, so that undone/redone states are immediately durable, searchable, and replicated.
15. As a programmatic caller mutating a document via `DocumentRepository.applyChange(docId, mutation)` when no UI editor tab is open, I want `DocumentRepository` to apply the mutation through a single authoritative code path that persists to the **Durable Store** and emits `DocumentChangeEvent.ContentChanged`, so that background mutations behave identically to interactive session edits.
16. As a caller reading a document's text via `DocumentRepository.readDocumentText(docId)`, I want `DocumentRepository` to return the live text from the active **Document Session** if open or load the snapshot from the **Durable Store** if closed, without leaking raw CRDT instances.
17. As a co-author editing a document concurrently with remote peers, I want remote CRDT state merged via `DocumentRepository.mergeRemoteDocumentState` or `DocumentSession.mergeRemoteState` to persist to the **Durable Store**, update any active **Document Session**'s `DocumentState`, and emit `DocumentChangeEvent.ContentChanged(isLocal = false)`, so that remote edits update the editor UI and local **Derived Projections** seamlessly.
18. As a user closing all editor tabs for a document, I want `DocumentRepository.releaseSession(docId)` to decrement the reference count, flush any pending **Undo Group** to the **Durable Store**, and remove the session from `DocumentRepository.activeSessions` when the count reaches zero, so that `SyncRepository` can detach on-demand document channels that are no longer needed.
19. As a user searching documents via `SearchRepository.search(query)`, I want the **Projection Pipeline** to have automatically queued FTS5 updates from `DocumentRepository.documentEvents` and `TreeRepository.treeEvents` and to flush pending updates before executing the BM25 query, so that search results are always fresh without presenters or repositories manually calling index methods.
20. As a user inspecting Linked Data relationships in the secondary inspector (`observeBacklinks`, `observeForwardLinks`, `observeEntities`, `queryQuads`), I want the **Projection Pipeline** to automatically extract MD-LD quads whenever `DocumentChangeEvent.ContentChanged` is emitted and update the SQLite **Quad Store**, so that semantic graph queries stay in sync with prose edits and span deletions.
21. As a user clicking a sub-document link containing a **Fragment** (`<docId>#<fragment>`), I want `SearchRepository.resolveFragment(docId, fragment)` to resolve Linked Data entity IRIs, CommonMark heading slugs, or CRDT span identifiers via `DocumentRepository` without reaching into internal engine maps.
22. As a user recovering from a corrupted SQLite database or starting fresh over existing **Durable Store** snapshots, I want `SearchRepository.rebuildProjections()` to invoke `ProjectionPipeline.rebuildAll()` using the exact same node, watermark, FTS5, and quad projection logic as incremental event processing, so that reconstructed **Derived Projections** are bit-for-bit consistent with incrementally maintained ones.
23. As a **Shared Root** owner managing collaborators in the **Sharing Dialog**, I want `AccessRepository` to load and persist the **Root Access Policy** CRDT and **Root Content Key** directly in the **Durable Store**, so that access control is self-contained inside `AccessRepository`.
24. As a **Shared Root** owner revoking a collaborator, I want `AccessRepository.revokeAccess(rootId, userId)` to generate a new 32-byte **Root Content Key**, persist it to the **Durable Store**, ratchet the **Root Access Policy** **Key Epoch** with new **Encrypted Key Boxes**, and notify `SyncRepository` to rotate the **Shared Root Sync Room** key, so that forward secrecy is enforced within a single module boundary.
25. As a **Shared Root** owner generating a **Root Invite URI**, I want `AccessRepository.getRootInviteUri(rootId)` to read the **Root**'s name from `TreeRepository`, read or create the **Root Content Key** and active **Key Epoch** inside `AccessRepository`, and derive the capability URI without depending on `LavaEngine`.
26. As a user with multiple paired devices in a **Personal Sync Room**, I want `SyncRepository` to observe `TreeRepository.roots` and `TreeRepository.treeEvents` and automatically bind `TreeReplicator`s for all personal **Roots**, so that tree hierarchy changes replicate across my devices without manual channel wiring.
27. As a user collaborating in a **Shared Root Sync Room**, I want `SyncRepository` to automatically bind `TreeReplicator` and **Document Replicator** channels when a **Shared Root** is created, joined, or opened, and to re-weave the room when the **Key Epoch** rotates, so that multi-peer sync lifecycle is managed in one place.
28. As a user creating a new **DocRef**, pinning a **Folder**, or opening a **Document Session** while connected to a **Sync Room**, I want `SyncRepository` to react to `TreeRepository.treeEvents` and `DocumentRepository.activeSessions` by automatically attaching **Content Channels** (`DocumentReplicator`) and **Presence Channels** (`PresenceChannel`) for newly active or pinned documents, so that replication follows user activity reactively.
29. As a user viewing the **Collaborator Roster** or **Presence Overlay** in an open editor, I want `DocumentRepository.observePresence(docId)` and `DocumentSession.presence` to stream **Frame-Paced Presence Flow** updates from the active **Presence Channels** managed by `SyncRepository`, without persisting volatile cursor data to the **Durable Store**.
30. As a peer participating in long-running collaborative sessions, I want causal garbage collection (`MovableTreeGcCoordinator` and `FugueGcCoordinator`) to compact causally stable history through `TreeRepository.compactRoot` and `DocumentRepository.compactDocument`, so that **Durable Store** snapshots remain bounded without exposing internal CRDT references.
31. As a platform application developer wiring `AppGraph` (`JvmAppGraph`, `AndroidAppGraph`, `IosAppGraph`, `WasmJsAppGraph`), I want Metro DI to inject `DurableStore`, `SqlDriver`, and `Loom` directly into the **Domain Repositories**, so that the application composition graph has no god-object intermediary.
32. As a test author writing unit or multi-peer integration tests in `core` or `app/shared`, I want to exercise behaviour exclusively through the **Domain Repository** interfaces and **Document Session** wired over `InMemoryDurableStore`, in-memory SQLite `SqlDriver`, and `InMemoryMeshLoom` (via `TestLavaWorkspace`), so that tests verify observable behaviour at the module interface rather than internal implementation details.

## Implementation Decisions

### 1. Dissolve `LavaEngine` into Five Deep Domain Modules + `IdentityRepository`
- `LavaEngine` is deleted completely rather than kept as a pass-through facade.
- The **Domain Repositories** (`LavaTreeRepository`, `LavaDocumentRepository`, `LavaAccessRepository`, `LavaSearchRepository`, `LavaSyncRepository`, and `LavaIdentityRepository`) become the authoritative deep modules in `core`, accepting Category 2 infrastructure dependencies (`DurableStore`, `SqlDriver?`, `Loom`) directly via constructor injection.
- To prevent circular dependencies in Metro DI (`AppGraph`) and test fixtures, repository dependencies form a strict directed acyclic graph (DAG):
  1. `LavaIdentityRepository(store)` and `LavaTreeRepository(store, sqlDriver, peerId, userId)` at the base.
  2. `LavaAccessRepository(store, treeRepository, identityRepository)` and `LavaDocumentRepository(store, treeRepository, peerId)`.
  3. `ProjectionPipeline(store, sqlDriver, treeRepository, documentRepository, peerId)` owned by `LavaSearchRepository(projectionPipeline, treeRepository, documentRepository)`.
  4. `LavaSyncRepository(loom, store, treeRepository, documentRepository, accessRepository, identityRepository)`.

### 2. Encapsulate `LavaRoot` as `internal` Inside `LavaTreeRepository`
- `LavaRoot` visibility is narrowed to `internal` and its constructor/fields are stripped of `TreeProjection`, `TreeReplicator` lists, `RootAccessPolicy`, and `onDocRefCreated` callbacks.
- `LavaRoot` manages only a single **Root**'s in-memory `ReplicatedTree<LavaNodeKind, LavaNodeMetadata>`, its `RootManifest` (`name`, `createdAt`, `isShared`), and its mutation mutex, persisting tree snapshots (`roots/<rootId>`) and manifest JSON (`roots/<rootId>/manifest.json`) to `DurableStore`.
- Renaming a **Root** (`TreeRepository.renameNode(rootId, rootId, newName)` or `renameRoot(rootId, newName)`) mutates the `LavaRoot`'s manifest in place and persists it to `DurableStore` without replacing the `LavaRoot` instance in `openRoots`.
- Offline **Pinned Node** tracking (`setPinned`, `isPinned`, `collectPinnedDocIds`, `getEagerDocIds`) moves into `LavaTreeRepository`.
- `TreeRepository` exposes reactive `treeEvents: SharedFlow<TreeChangeEvent>`, high-level queries (`docIdsForRoot`, `getEagerDocIds`, `findDocTitle`, `resolveCanonicalUrl`, `resolvePathAlias`), and replication/compaction hooks (`openReplicatedTree` internal hook for `TreeReplicator` or state merge hooks, plus `compactRoot`):

```kotlin
// Decision-encoding contract from design: reactive events and queries on TreeRepository
public sealed interface TreeChangeEvent {
    public val rootId: String
    public data class RootOpened(override val rootId: String, val manifest: RootManifest, val nodes: List<LavaTreeNode>) : TreeChangeEvent
    public data class RootRenamed(override val rootId: String, val newName: String) : TreeChangeEvent
    public data class NodeMutated(
        override val rootId: String,
        val nodeId: String,
        val docId: String?,
        val title: String?,
        val causalWatermark: Long,
        val isLocal: Boolean,
    ) : TreeChangeEvent
    public data class DocRefCreated(override val rootId: String, val nodeId: String, val docId: String, val title: String) : TreeChangeEvent
    public data class PinChanged(override val rootId: String, val nodeId: String, val pinned: Boolean) : TreeChangeEvent
}
```

### 3. Isolate `RootAccessPolicy` and `Root Content Key` in `LavaAccessRepository`
- `LavaAccessRepository` owns loading and saving `RootAccessPolicy` CRDT bytes (`DurableStoreKeys.rootPolicy(rootId)`) and 32-byte **Root Content Keys** (`DurableStoreKeys.rootContentKey(rootId)`) in `DurableStore`.
- `AccessRepository` exposes `getOrCreateRootContentKey(rootId: String): ByteArray` and `setRootContentKey(rootId: String, key: ByteArray)` so `SyncRepository` and **Key Epoch** ratchets interact with cryptographic root keys through `AccessRepository`.

### 4. Make `DocumentSession` and `LavaDocumentRepository` the Sole Owner of `DocumentSequence`
- `LavaEngine.openDocuments` and `LavaEngine.docRootIds` are eliminated. `DocumentSessionManager` and `LavaDocumentRepository` are unified so that `DocumentSession` is the single in-memory owner of an open `DocumentSequence`.
- Every mutation on `DocumentSession` (`insertText`, `deleteText`, `replaceRange`, `applyChange`, `undo`, `redo`, `mergeRemoteState`) internally:
  1. Applies the operation to `DocumentSequence` (and flushes the active **Undo Group** when appropriate).
  2. Saves the updated `DocumentSequence` snapshot to `DurableStore`.
  3. Updates the session's `StateFlow<DocumentState>`.
  4. Emits `DocumentChangeEvent.ContentChanged` on `DocumentRepository.documentEvents`.
- `LavaDocumentRepository` subscribes to `TreeRepository.treeEvents` so that when a `DocRef` is renamed (`TreeChangeEvent.NodeMutated`), any open `DocumentSession` updates its `title` state and `DocumentRepository` emits `DocumentChangeEvent.TitleChanged`.
- `DocumentRepository` exposes `documentEvents: SharedFlow<DocumentChangeEvent>` and `activeSessions: StateFlow<Map<String, DocumentSession>>`:

```kotlin
// Decision-encoding contract from design: reactive events on DocumentRepository
public sealed interface DocumentChangeEvent {
    public val docId: String
    public val rootId: String
    public data class ContentChanged(
        override val docId: String,
        override val rootId: String,
        val title: String,
        val markdownText: String,
        val causalWatermark: Long,
        val isLocal: Boolean,
    ) : DocumentChangeEvent
    public data class TitleChanged(
        override val docId: String,
        override val rootId: String,
        val newTitle: String,
        val markdownText: String,
    ) : DocumentChangeEvent
}
```

### 5. Extract a Unified Reactive `ProjectionPipeline` Behind `LavaSearchRepository`
- `ProjectionPipeline` combines the responsibilities of `TreeProjection`, `ProjectionManager`, `FTS5SearchProjection`, and `QuadStoreProjection` behind `LavaSearchRepository`.
- `ProjectionPipeline` subscribes to `TreeRepository.treeEvents` and `DocumentRepository.documentEvents` using `CoroutineStart.UNDISPATCHED` so synchronous in-memory mutations immediately enqueue updates into the debounced `FTS5SearchProjection` and `QuadStoreProjection` sinks and update SQLite `tree_nodes`, `documents`, and `projection_watermarks`.
- `ProjectionPipeline.rebuildAll()` and incremental event handlers share the same internal node, watermark, FTS5, and MD-LD quad extraction logic.
- Before executing queries (`search`, `observeBacklinks`, `observeForwardLinks`, `observeEntities`, `queryQuads`), `LavaSearchRepository` flushes pending debounced updates on `ProjectionPipeline` so queries always observe causal consistency.

### 6. Consolidate Room & Replicator Multiplexing in `LavaSyncRepository`
- `TreeReplicator`, `DocumentReplicator`, and `PresenceChannel` lifecycle maps move out of `LavaEngine` and into `LavaSyncRepository`.
- `LavaSyncRepository` observes `TreeRepository.roots`, `TreeRepository.treeEvents`, `DocumentRepository.activeSessions`, and `DocumentRepository.documentEvents`:
  - When a `DocRefCreated` or `PinChanged` event arrives, or a new `DocumentSession` becomes active in `activeSessions`, `LavaSyncRepository` automatically attaches `DocumentReplicator` and `PresenceChannel` instances across the owning **Root**'s active **Personal Sync Room** and/or **Shared Root Sync Room**.
  - When `DocumentChangeEvent.ContentChanged(isLocal = true)` or `TreeChangeEvent.NodeMutated(isLocal = true)` arrives, `LavaSyncRepository` broadcasts the local patch on the corresponding active replicator(s).
  - Active `PresenceChannel` flows are exposed to `DocumentRepository` / `DocumentSession` so collaborator cursors and selections stream into `DocumentSession.presence`.

## Testing Decisions

### What Makes a Good Test
- **Test exclusively at the Domain Repository & Document Session seam**: All tests interact with `TreeRepository`, `DocumentRepository`, `DocumentSession`, `SearchRepository`, `SyncRepository`, `AccessRepository`, and `IdentityRepository` over real local Category 2 adapters (`InMemoryDurableStore`, in-memory JDBC SQLite `SqlDriver`, and `InMemoryMeshLoom`).
- **Verify observable external behaviour, never internal state**: Assert on emitted `StateFlow` values (`TreeRepository.roots`, `TreeRepository.observeTree`, `DocumentSession.state`, `SearchRepository.search`, `AccessRepository.observePolicy`, `SyncRepository.rooms`), persisted `DurableStore` recoverability across fresh repository instances, and multi-peer convergence over `InMemoryMeshLoom`.
- **Replace-don't-layer**: Do not mock repositories when testing other repositories or Circuit presenters; wire the real deep repositories over in-memory infrastructure via a lightweight `TestLavaWorkspace` fixture.

### Modules Under Test
- `TreeRepository` (`LavaTreeRepository` encapsulating `LavaRoot`, manifest persistence, in-place root rename, cross-root moves/aliases, **Pinned Nodes**, **Canonical URL** / **Path Alias** resolution, and causal tree compaction).
- `DocumentRepository` & `DocumentSession` (`LavaDocumentRepository`, `DocumentSessionManager`, reference-counted session lifecycle, **Undo Group** coalescing, **Local Undo Scope** inverse operations, atomic persistence, and title propagation).
- `AccessRepository` (`LavaAccessRepository`, **Root Access Policy** CRDT persistence, **Root Content Key** management, **Key Epoch** rotation, and **Root Invite URI** generation).
- `SearchRepository` & `ProjectionPipeline` (`LavaSearchRepository`, incremental reactive projection vs. `rebuildAll()` parity for SQLite `tree_nodes`, **Projection Watermarks**, **FTS Index** BM25 search, **Quad Store** Linked Data queries, and **Fragment** resolution).
- `SyncRepository` (`LavaSyncRepository`, **Personal Sync Room** and **Shared Root Sync Room** weaving, reactive `TreeReplicator` / `DocumentReplicator` / `PresenceChannel` multiplexing on `DocRef` creation, pinning, and session activation).
- `AppGraph` & Circuit Presenters in `app/shared` (confirming DI graph compilation and presenter behavior without `LavaEngine`).

### Prior Art in the Codebase
- `core/test/DocumentSessionManagerAndCoalescingTest.kt` — Tests reference-counted `DocumentSession` acquisition, coalesced undo groups, and persistence.
- `core/test/SharedRootSyncRepositoryTest.kt` and `core/test/SharedRootPolicyEpochRotationTest.kt` — Multi-peer sync room convergence and epoch rotation tests over `InMemoryMeshLoom`.
- `core/test/CrashSimulationPersistenceTest.kt` and `core/test/SelfHealingIndexReconstructionTest.kt` — Verifies crash recovery and SQLite projection reconstruction from `DurableStore` snapshots.
- `app/shared/test@jvm/MetroAppGraphHierarchyTest.kt` — Verifies Metro DI graph bindings and singleton scoping.

## Out of Scope

- Changing wire protocol framing or message schemas for `TreeReplicator`, `DocumentReplicator`, `PresenceChannel`, or `RootAccessPolicy`.
- Modifying `kuilt-ext-*` CRDT algorithms (`ReplicatedTree`, `Fugue`, `CausalTree`, `RootAccessPolicy`).
- Altering Circuit UI `Screen`, `State`, or `Event` contracts in `app/shared` (presenters already consume the **Domain Repository** interfaces).

## Further Notes

- Architectural Decision Record: [`docs/adr/0018-deep-domain-modules-and-lava-engine-dissolution.md`](../../docs/adr/0018-deep-domain-modules-and-lava-engine-dissolution.md) records the context, module dependency DAG, and consequences of this refactoring.
