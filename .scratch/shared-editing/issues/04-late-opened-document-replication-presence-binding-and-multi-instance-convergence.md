# 04: Late-Opened Document Replication, Presence Binding, & Multi-Instance Convergence

**What to build:** Two or more collaborators connected to a `Shared Root` across separate desktop instances can create, rename, open, and concurrently edit documents at any point before or after the `Sync Room` connects—and see each other's real-time character insertions/deletions, `Paired Anchor` rich-text formatting, and live `PresenceChannel` carets/Collaborator Roster avatars converge seamlessly. `LavaEngine` supports multiple active `Room`s per root and document, eagerly binds `DocumentReplicator` (`"lava:doc:<docId>:content"`) for all existing, newly created, and remotely discovered `DocRef`s in an active `Shared Root` (so a collaborator opening a document created by another peer always receives its content even if the author switched tabs), and dynamically binds/unbinds `PresenceChannel` (`"lava:doc:<docId>:presence"`) as `DocumentSession`s open and close.

**Blocked by:** 01: Workbench ↔ EditorGrid Bidirectional Tab Synchronization & Unified Document Session Observation, 03: Live Shared Root Hosting, Joining, & Durable Room Persistence

**Status:** resolved

- [x] `LavaEngine` supports multiple active `Room`s per `rootId` and `docId` so multiple collaborators or reconnecting peers can replicate tree hierarchy, document content, and presence concurrently without overwriting existing peer channel bindings.
- [x] When a `Shared Root` has one or more active `Room`s, `LavaEngine` eagerly attaches `DocumentReplicator` (`"lava:doc:<docId>:content"`) for all `DocRef`s in that root—including existing documents at room-connection time, documents created locally after room connection, documents discovered via remote `MovableTree` replication, and documents opened via `openDocument(docId, rootId)`.
- [x] Whenever a `DocumentSession` is acquired or released for a document in an active `Shared Root` (or when a `Room` connects while a `DocumentSession` is already active), `LavaEngine` dynamically binds and unbinds `PresenceChannel` (`"lava:doc:<docId>:presence"`) and wires local cursor/selection broadcasts and remote collaborator presence updates.
- [x] Remote document mutations merged via `DocumentReplicator` are automatically persisted to `DurableStore` and queued in `ProjectionManager` for FTS5 search and `Document Quad Store` indexing.
- [x] An end-to-end multi-instance TestBalloon integration test instantiates two independent `JvmAppGraph` instances backed by separate profile directories (`FileSystemDurableStore` + `JdbcSqliteDriver`) over live localhost WebSockets and verifies the complete handoff scenario: Device 1 shares a root and copies the `lava:root?...` URI, Device 2 joins the root, either peer creates and renames a document after joining, both peers select the document in `TreeNavigator` to open it in `EditorGrid`, type rich text and move cursors concurrently, and observe real-time document content convergence, collaborator presence updates, and disk persistence across restarts.

## Resolution
- **Summary**: Updated `LavaEngine`, `DocumentSession`, `DocumentSessionManager`, `PresenceChannel`, and `LavaSyncRepository` so `LavaEngine` supports multiple active `Room`s per root and document, eagerly attaches `DocumentReplicator` for existing, newly created, and remotely discovered `DocRef`s in an active `Shared Root` (retaining `DocumentReplicator` when tabs close), dynamically binds/unbinds `PresenceChannel` as `DocumentSession`s open and close, and persists/projects remote `DocumentReplicator` merges to `DurableStore`, FTS5, and the `Document Quad Store`.
- **Files Modified**:
  - `core/src/LavaEngine.kt`
  - `core/src/PresenceChannel.kt`
  - `core/src/session/DocumentSession.kt`
  - `core/src/session/DocumentSessionManager.kt`
  - `core/test/SharedRootSyncRepositoryTest.kt`
  - `app/shared/test@jvm/PlatformCompositeLoomTest.kt`
- **Verification**: `SharedRootSyncRepositoryTest` (2/2) and `PlatformCompositeLoomTest` (7/7) passed with 0 failures.
