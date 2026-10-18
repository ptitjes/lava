# 05: Virtualized Multi-Root Tree Navigator and Expansion State

**What to build:** A high-performance sidebar navigator that projects multiple independent Root hierarchies into a linearized, virtualized list with visual indentation guidelines, persistent folder expansion memory, and keyboard-driven tree traversal.

**Blocked by:** 01: Core Domain Repositories and Circuit Presentation Scaffold, 03: Workbench Shell Layout and Multiplatform Design Tokens

**Status:** resolved

- [x] Multiple active Roots project into a single virtualized linearized item stream, measuring only expanded nodes for constant-time scrolling over large hierarchies.
- [x] Visual indentation guidelines render subtle vertical connecting lines between sibling tree nodes and their parent folder.
- [x] Folder expansion states persist across application restarts, preserving exact folder open/close topology.
- [x] Full keyboard navigation supports arrow-key traversal, branch expansion/collapse, selection range shortcuts, and quick preview.

## Resolution

### Summary of Changes
- Implemented multi-root linearized tree projection (`projectLinearizedTree`) measuring only expanded nodes for constant-time scrolling and lazy virtualization.
- Added active vertical indentation guideline computation (`TREE_INDENTATION_STEP = 16.dp` and `activeGuidelineDepths`) rendered via custom Compose canvas `TreeGuidelineCanvas`.
- Implemented SQLite expansion state schema (`tree_expansion_states`), `TreeExpansionStorage` interface, and repository persistence layer to restore open/closed folder topology across application restarts.
- Built `TreeNavigatorView` and `TreeItemRowView` with vector icons, metadata badges, selection highlighting, and full keyboard navigation (arrows, Space preview, Enter activation, Shift range selection).

### Key Files Touched
- `core/src/circuit/TreeNavigatorContract.kt`: Multi-root linearization algorithm, tree item rows, keyboard events, and expansion persistence.
- `core/src/repository/TreeExpansionStorage.kt`: SQLite and in-memory tree expansion storage drivers.
- `core/src/repository/TreeRepository.kt`: Expansion storage bindings on repository interface and implementation.
- `core/src/TreeProjection.kt`: `tree_expansion_states` SQLite schema definition and migration.
- `app/shared/src/ui/tree/TreeGuidelineCanvas.kt`: Canvas rendering connecting guidelines and branch horizontal connectors.
- `app/shared/src/ui/tree/TreeIcons.kt`: Vector canvas icons for roots, open/closed folders, documents, aliases, and pins.
- `app/shared/src/ui/tree/TreeItemRowView.kt`: Single-row composable with indentation, chevrons, icons, names, and badges.
- `app/shared/src/ui/tree/TreeNavigatorView.kt`: LazyColumn virtualized tree list with keyboard event handling and toolbar.
- `app/shared/test/TreeNavigatorUiTest.kt`: TestBalloon test suite verifying all four acceptance criteria.

### Verification Evidence
- Command: `./kotlin test -m shared -p jvm`
- Result: 20/20 tests passed successfully with 0 failures, including all `TreeNavigatorUiTest` suites.
