# 09: Editor Grid State Holder & Decomposed Observation Effects

**What to build:** `EditorGridPresenter` adopts `WorkspaceTreeStateProducer`, groups tab drag fields into a cohesive sub-state, and extracts its 300+ lines of binary space partitioning (BSP) pane mutations, geometry persistence, and reference-counted `DocumentSession` lifecycle management into a retained `EditorGridStateHolder` alongside decomposed composable observation effects.

**Blocked by:** 08: Shared WorkspaceTreeStateProducer & Tree Navigator State Holders

**Status:** ready-for-agent

- [ ] `EditorGridPresenter` uses `WorkspaceTreeStateProducer` for reactive `Root` and `Tree Node` title resolution instead of duplicating dynamic `combine` flow wiring.
- [ ] `EditorGridScreen.State` replaces flat `draggedTab`, `draggedTabQuadrant`, and `hoveredLeafId` properties with a single `tabDrag: TabDragState?` sub-state.
- [ ] A retained `EditorGridStateHolder` encapsulates `rootPane`, `detachedWindows`, `activeLeafId`, `activeTab`, geometry persistence, and `DocumentSessionManager` reference-counted handle synchronization (`acquireSession` / `releaseSession`), exposing clean methods for all split, tab, drag-and-drop, and detached-window events.
- [ ] Initial geometry hydration, external screen document selection synchronization, and live document title/deletion listeners are decomposed into focused `@Composable` effect helpers.
- [ ] Editor Grid UI and Circuit presenter tests verify BSP pane splitting/closing, tab docking and reordering, detached window lifecycle, live title synchronization on tree node rename, and reference-counted `DocumentSession` cleanup.
