# 04: Binary Space Partitioning Editor Grid, Tab Docking, and Multi-Window Tear-Off

**What to build:** A dynamic split-screen editor grid supporting arbitrary horizontal and vertical pane divisions, tab quadrant drag-and-drop docking, multi-window tab tear-off into independent desktop windows sharing underlying document sessions, and automatic restoration of workspace geometry across application restarts.

**Blocked by:** 02: Reference-Counted Document Session Manager and Tiered State Coalescing, 03: Workbench Shell Layout and Multiplatform Design Tokens

**Status:** resolved

- [x] Editor grid supports arbitrary recursive horizontal and vertical splits using a binary space partitioning layout.
- [x] Document tabs support transient preview states, permanent pinned tabs, and visual quadrant docking (top, bottom, left, right, center) for drag-and-drop reorganization.
- [x] Dragging a document tab outside the window spawns a detached desktop window that shares the active Document Session without duplicate sync connections.
- [x] Window bounds, splitter ratios, and tab hierarchies persist across restarts and restore automatically upon launching the application.

## Resolution

### Summary of Changes
- Implemented pure functional Binary Space Partitioning (BSP) tree operations (`PaneNode.Leaf`, `PaneNode.Split`) supporting recursive horizontal and vertical splits, split ratio resizing, and automatic pruning of empty split branches.
- Built document tab management supporting transient single-click preview tabs, permanent pinned tabs, pin/unpin toggles, and visual quadrant docking (`TOP`, `BOTTOM`, `LEFT`, `RIGHT`, `CENTER`).
- Created `EditorGridPresenter` coordinating with `DocumentSessionManager` for reference-counted document scoping across split panes and detached floating/desktop windows, eliminating redundant CRDT instances or sync channels.
- Added workspace geometry persistence (`WorkspaceGeometry`, `WorkspaceGeometrySerializer`, and `WorkspaceGeometryStorage`) serializing window bounds, splitter ratios, and tab hierarchies across restarts.
- Developed declarative Compose Multiplatform UI components (`EditorGridView`, `EditorPaneView`, `EditorTabBar`, `QuadrantDropOverlay`, and `MultiWindowEditorHost`) integrated into `WorkbenchShell` and `App`.

### Key Files Touched
- `core/src/circuit/EditorGridContract.kt`: Data contracts, pure BSP tree transformations, quadrant docking logic, JSON persistence serializer, and `EditorGridPresenter`.
- `core/test/EditorGridAndDockingTest.kt`: TestBalloon unit test suite verifying recursive splits, preview/pinned tabs, quadrant docking, multi-window session sharing, and geometry persistence.
- `app/shared/src/ui/grid/EditorGridView.kt`: Recursive BSP container rendering split containers and leaf panes.
- `app/shared/src/ui/grid/EditorPaneView.kt`: Leaf pane viewport hosting tab strip, document content, and quadrant drop hit testing.
- `app/shared/src/ui/grid/EditorTabBar.kt`: Tab header bar with drag gesture detection, pin indicators, and split/tear-off actions.
- `app/shared/src/ui/grid/QuadrantDropOverlay.kt`: Visual 5-zone quadrant drop overlay.
- `app/shared/src/ui/grid/MultiWindowEditorHost.kt`: Container managing in-workbench grid and floating detached windows.
- `app/shared/src/ui/workbench/DraggableSplitter.kt`: Dual-orientation draggable splitter handle.
- `app/shared/src/ui/workbench/LavaIcons.kt`: Added `PinIcon`, `SplitHorizontalIcon`, `SplitVerticalIcon`, and `TearOffIcon`.
- `app/shared/src/App.kt`: Integrated `EditorGridPresenter` and `MultiWindowEditorHost` into the main application workbench.
- `app/shared/test/EditorGridUiTest.kt`: Integration tests for editor grid UI state binding, tab lifecycle, splits, and detached windows.

### Verification Evidence
- Command: `./kotlin test -p jvm -m core` — Passed (all 209 tests successful).
- Command: `./kotlin test -p jvm -m shared` — Passed (all 16 tests successful).
- Command: `./kotlin test -p jvm` — Passed (all 209 tests successful without regressions).
