# 01: Workbench ↔ EditorGrid Bidirectional Tab Synchronization & Unified Document Session Observation

**What to build:** Users clicking any `Document` in `TreeNavigator`, `Omnisearch`, or `Backlinks` immediately see that document open (or focus if already open) as a tab in the active leaf pane of `EditorGrid` with its human-readable document title (even after saved workspace geometry has loaded), and switching or closing tabs inside `EditorGrid` updates the `Workbench Shell` breadcrumbs, navigation history, status bar, and `Secondary Inspector Panel` to match the focused tab. Simultaneously, `DocumentEditorPresenter` observes document content and collaborator presence through a unified reactive pipeline (`DocumentSequence.addMutationListener` and dynamic `PresenceChannel` tracking in `LavaDocumentRepository` and `DocumentSession`) so both local edits and incoming remote CRDT/presence updates immediately propagate to the active editor and persist to `DurableStore` regardless of whether a `Sync Room` connects before or after the document is opened.

**Blocked by:** None (can start immediately)

**Status:** resolved

- [x] `EditorGridPresenter` reacts to changes in `(screen.initialRootId, screen.initialDocId)` after `WorkspaceGeometryStorage.loadGeometry()` finishes by opening a new tab or focusing an existing tab for that document in the active leaf pane.
- [x] `EditorGridPresenter` resolves human-readable document titles from `TreeRepository` (rather than displaying raw document UUIDs) and reactively updates open tab titles whenever a document is renamed locally or remotely.
- [x] Switching tabs (`SelectTab`), closing a tab (`CloseTab`), or changing the focused pane (`FocusPane`) in `EditorGridPresenter` emits `Navigator.goTo(DocumentEditorScreen(rootId, docId))` so `WorkbenchUi` / `WorkbenchPresenter` updates `activeRootId`, `activeDocId`, title bar breadcrumbs, navigation history, and `SecondaryInspectorPanel`.
- [x] `LavaDocumentRepository.observeDocument(rootId, docId)` and `DocumentSession` share a unified `DocumentSequence.addMutationListener` binding so both local mutations (`insertText`, `deleteText`, `replaceRange`, `setFormatting`, `removeFormatting`, `undo`, `redo`) and remote `DocumentReplicator` CRDT merges immediately emit updated `DocumentState` snapshots to `DocumentEditorPresenter`, persist to `DurableStore`, and enqueue FTS5/Quad `Derived Projection` updates.
- [x] `LavaDocumentRepository.observePresence(docId)` reactively tracks `LavaEngine`'s active `PresenceChannel`(s) for `docId` so `DocumentEditorPresenter` receives live remote collaborator cursors and selections even when a `Sync Room` connects after the editor tab is already mounted.
- [x] TestBalloon suites in `core` and `app/shared` deterministically verify bidirectional `Workbench` ↔ `EditorGrid` tab selection, live tab title updates on document rename, and real-time `DocumentEditorPresenter` content and presence updates when remote `DocumentReplicator` and `PresenceChannel` frames arrive after editor mount.

## Resolution
- **Summary**: Implemented bidirectional tab and title synchronization between `Workbench` and `EditorGrid`, plus a unified reactive observation pipeline across `DocumentSequence`, `LavaEngine`, `DocumentSession`, and `LavaDocumentRepository` for local/remote CRDT edits and late-connecting `PresenceChannel` streams.
- **Files Modified**:
  - `core/src/DocumentSequence.kt`
  - `core/src/DocumentReplicator.kt`
  - `core/src/LavaEngine.kt`
  - `core/src/session/DocumentSessionManager.kt`
  - `core/src/session/DocumentSession.kt`
  - `core/src/repository/DocumentRepository.kt`
  - `core/src/workspace/WorkspaceGeometry.kt`
  - `app/shared/src/ui/di/AppGraph.kt`
  - `app/shared/src/ui/screens/grid/EditorGridScreen.kt`
  - `app/shared/src/ui/screens/grid/EditorGridPresenter.kt`
  - `app/shared/src/ui/screens/workbench/WorkbenchUi.kt`
  - `core/test/DocumentSessionManagerAndCoalescingTest.kt`
  - `app/shared/test/ui/screens/grid/EditorGridCircuitTest.kt`
  - `app/shared/test/ui/screens/editor/DocumentEditorCircuitTest.kt`
- **Verification**: `./kotlin test -m core -p jvm` and `./kotlin test -m shared -p jvm` passed with 0 failures.
