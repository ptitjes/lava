# 09: Editor Grid State Holder & Decomposed Observation Effects

**What to build:** `EditorGridPresenter` adopts `WorkspaceTreeStateProducer`, groups tab drag fields into a cohesive sub-state, and extracts its 300+ lines of binary space partitioning (BSP) pane mutations, geometry persistence, and reference-counted `DocumentSession` lifecycle management into a retained `EditorGridStateHolder` alongside decomposed composable observation effects.

**Blocked by:** 08: Shared WorkspaceTreeStateProducer & Tree Navigator State Holders

**Status:** resolved

- [x] `EditorGridPresenter` uses `WorkspaceTreeStateProducer` for reactive `Root` and `Tree Node` title resolution instead of duplicating dynamic `combine` flow wiring.
- [x] `EditorGridScreen.State` replaces flat `draggedTab`, `draggedTabQuadrant`, and `hoveredLeafId` properties with a single `tabDrag: TabDragState?` sub-state.
- [x] A retained `EditorGridStateHolder` encapsulates `rootPane`, `detachedWindows`, `activeLeafId`, `activeTab`, geometry persistence, and `DocumentSessionManager` reference-counted handle synchronization (`acquireSession` / `releaseSession`), exposing clean methods for all split, tab, drag-and-drop, and detached-window events.
- [x] Initial geometry hydration, external screen document selection synchronization, and live document title/deletion listeners are decomposed into focused `@Composable` effect helpers.
- [x] Editor Grid UI and Circuit presenter tests verify BSP pane splitting/closing, tab docking and reordering, detached window lifecycle, live title synchronization on tree node rename, and reference-counted `DocumentSession` cleanup.

## Resolution

### Summary of Changes
- Integrated `WorkspaceTreeStateProducer` in `EditorGridPresenter` to reactively observe root manifests and tree node hierarchies for title resolution without dynamic `combine` flow wiring.
- Refactored `EditorGridScreen.State` to replace flat `draggedTab`, `draggedTabQuadrant`, and `hoveredLeafId` properties with a structured `tabDrag: TabDragState?` sub-state.
- Added overload for `EditorGridView` accepting `tabDrag: TabDragState?` while maintaining compatibility with leaf rendering.
- Extracted `EditorGridStateHolder` to encapsulate all BSP mutations (`openTab`, `closeTab`, `selectTab`, `focusPane`, `pinTab`, `unpinTab`, `splitPane`, `setSplitRatio`), drag-and-drop docking (`startTabDrag`, `updateTabDrag`, `endTabDrag`), detached window management (`tearOffTab`, `closeDetachedWindow`, `dockDetachedWindow`), geometry persistence via `WorkspaceGeometryStorage`, and reference-counted document lease handle synchronization (`acquireSession`, `releaseSession`, `syncSessionHandles`, `releaseAllSessions`).
- Decomposed observation effects in `EditorGridPresenter` into focused `@Composable` effect helpers: `HydrateGeometryEffect`, `SyncScreenSelectionEffect`, `SyncLiveDocumentTitlesEffect`, `ListenTreeEventsEffect`, and `DisposeSessionHandlesEffect`.
- Expanded `EditorGridCircuitTest.kt` with assertions for `tabDrag: TabDragState?` and an `EditorGridStateHolder` test suite covering pane splits, tab docking, detached windows, and reference-counted session lifecycle.

### Key Files Touched
- `app/shared/src/ui/screens/grid/EditorGridScreen.kt`: Defined `TabDragState` and refactored `EditorGridScreen.State`.
- `app/shared/src/ui/screens/grid/EditorGridStateHolder.kt`: Created retained state holder encapsulating BSP tree mutations, detached windows, geometry persistence, and document lease reference counting.
- `app/shared/src/ui/screens/grid/EditorGridPresenter.kt`: Streamlined presenter to compose `WorkspaceTreeStateProducer`, retained `EditorGridStateHolder`, and decomposed effect helpers.
- `app/shared/src/ui/screens/grid/EditorGridView.kt`: Added overload accepting `TabDragState`.
- `app/shared/src/ui/screens/grid/MultiWindowEditorHost.kt`: Updated to pass `state.tabDrag` to `EditorGridView`.
- `app/shared/test/ui/screens/grid/EditorGridCircuitTest.kt`: Updated assertions for `tabDrag` and added dedicated `EditorGridStateHolder` test suite.

### Verification Evidence
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*EditorGridCircuitTest*' ./kotlin test -m shared -p jvm`
  - Result: 9/9 tests passed across 13 containers.
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -m shared -p jvm`
  - Result: 117/117 tests passed across 69 containers.
