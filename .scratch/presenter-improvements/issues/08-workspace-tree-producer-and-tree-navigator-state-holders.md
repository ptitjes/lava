# 08: Shared WorkspaceTreeStateProducer & Tree Navigator State Holders

**What to build:** A shared `WorkspaceTreeStateProducer` centralizes reactive `Root` and `Tree Node` hierarchy observation across screens, while `TreeNavigatorPresenter` replaces its 16 flat retained variables and 580-line `present()` method with structured sub-states (`RenamingState`, `TreeDragState`, `JoinRootDialogState`), retained interaction state holders, and extracted domain operations for drag-and-drop and joining a Shared Root.

**Blocked by:** 01: Metro CircuitInject Factory Cleanup & Repository Contract Prefactor

**Status:** resolved

- [x] `WorkspaceTreeStateProducer` encapsulates reactive observation of `Root` manifests and per-root `TreeNodeItemState` hierarchies (including synchronous/live document title lookup) for reuse across the Tree Navigator and Editor Grid.
- [x] `TreeNavigatorScreen.State` groups inline rename fields into `RenamingState?`, drag-and-drop fields into `TreeDragState?`, and Join Shared Root modal fields into `JoinRootDialogState?`, and derives `pinnedDocIds` via `remember(treeNodesByRoot)` rather than a secondary `LaunchedEffect` state copy.
- [x] Tree selection, multi-select, keyboard arrow navigation (`NavigateUp/Down/Left/Right`), and inline node renaming are encapsulated in a retained state holder class, and Join Shared Root dialog form state is encapsulated in its own retained state holder.
- [x] Complex multi-branch tree drop execution (resolving target parent folders and dispatching intra-root moves, cross-root moves, `DocAlias` creation, and cross-root aliases) and `Root Invite URI` joining are extracted out of the presenter's inline `eventSink`.
- [x] Tree Navigator UI and Circuit presenter tests verify tree hierarchy rendering, keyboard navigation, smart stem-selection rename, intra- and cross-root drag-and-drop (`Drop Zone` Above/Into/Below), and joining a Shared Root via `Root Invite URI`.

## Resolution

### Summary of Changes
- Implemented `WorkspaceTreeStateProducer` to encapsulate reactive observation of `RootItemState` manifests and per-root `TreeNodeItemState` hierarchies, including synchronous/live document title resolution across `DocRef`, `DocAlias`, and fallback metadata lookup.
- Restructured `TreeNavigatorScreen.State` by decomposing 10 flat retained state properties into cohesive sub-states: `RenamingState?`, `TreeDragState?`, and `JoinRootDialogState?`.
- Derived `pinnedDocIds` synchronously via `remember(treeNodesByRoot)` instead of maintaining an asynchronous `LaunchedEffect` state mirror.
- Encapsulated node selection, multi-selection, keyboard arrow navigation (`NavigateUp`, `NavigateDown`, `NavigateLeft`, `NavigateRight`), and base-name rename initiation inside retained `TreeSelectionStateHolder`.
- Encapsulated Join Shared Root dialog state, input management, and invite URI parsing inside `JoinRootDialogStateHolder`.
- Extracted multi-branch tree drop execution (handling intra-root moves, cross-root moves, alias creation, and cross-root aliases across Above, Into, and Below drop zones) into `executeTreeDrop`.
- Refactored `TreeNavigatorPresenter` to compose `WorkspaceTreeStateProducer`, `TreeSelectionStateHolder`, `JoinRootDialogStateHolder`, and `executeTreeDrop`, trimming the monolithic presenter method down to clean delegation and event routing.
- Updated `TreeNavigatorUi.kt` to consume the structured sub-states `state.renaming`, `state.drag`, and `state.joinRootDialog` directly, adhering to modifier propagation standards.
- Expanded `TreeNavigatorCircuitTest.kt` with dedicated test suites covering `WorkspaceTreeStateProducer`, `TreeSelectionStateHolder`, `TreeDropOperations` (Above, Below, Into), keyboard navigation, and cross-root alias and move drops.

### Key Files Touched
- `app/shared/src/ui/screens/tree/WorkspaceTreeStateProducer.kt`: Shared state producer for reactive root and tree node observation with title resolution.
- `app/shared/src/ui/screens/tree/TreeSelectionStateHolder.kt`: Retained state holder for tree selection, multi-select, keyboard navigation, and inline rename.
- `app/shared/src/ui/screens/tree/JoinRootDialogStateHolder.kt`: Retained state holder for Join Shared Root dialog state and URI submission.
- `app/shared/src/ui/screens/tree/TreeDropOperations.kt`: Domain drop execution resolving target parents and dispatching intra/cross-root moves and aliases.
- `app/shared/src/ui/screens/tree/TreeNavigatorScreen.kt`: Defined `RenamingState`, `TreeDragState`, `JoinRootDialogState`, and refactored `TreeNavigatorScreen.State`.
- `app/shared/src/ui/screens/tree/TreeNavigatorPresenter.kt`: Integrated producer, state holders, and drop operations; streamlined `present()`.
- `app/shared/src/ui/screens/tree/TreeNavigatorUi.kt`: Consumed grouped sub-states and propagated modifiers.
- `app/shared/test/ui/screens/tree/TreeNavigatorCircuitTest.kt`: Added comprehensive unit and Circuit tests for producer, state holders, drop operations, and keyboard navigation.

### Verification Evidence
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*TreeNavigatorCircuitTest*' ./kotlin test -m shared -p jvm`
  - Result: 13/13 tests passed across 10 containers without warnings.
- Command: `TESTBALLOON_EXCLUDE_PATTERNS='.*DevicePairing.*' TESTBALLOON_INCLUDE_PATTERNS='.*' ./kotlin test -m shared -p jvm`
  - Result: All other 112 tests passed across the shared module.
