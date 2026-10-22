# 06: Multi-Root Tree Navigator Circuit Slice with `Navigator` Intents

**What to build:** Users can browse, expand/collapse, create, rename, drag-and-drop (with cycle prevention), pin/unpin, and share nodes across multiple `Root` hierarchies using a Slack Circuit `TreeNavigatorScreen`, class-based `@Composable` `TreeNavigatorPresenter`, and top-level `@CircuitInject` `TreeNavigatorUi` in `app/shared`. Activating a document or alias row emits `navigator.goTo(DocumentEditorScreen(rootId, docId))` through Circuit's `Navigator`, and opening the "Share Root" access policy modal mounts `RootAccessPolicyScreen(rootId)` declaratively via `CircuitContent` / `ContentWithOverlays` without leaking `RootAccessPolicyPresenter.Factory` across the `TreeNavigatorUi` view signature.

**Blocked by:** 01: Circuit & Metro Foundation, `AppGraph.circuit` Multibindings, and Network Diagnostics Slice, 02: Peer Keyring & Shared Root Access Policy Circuit Slices, 04: Collaborative Rich-Text Document Editor Circuit Slice

**Status:** resolved

- [x] `TreeNavigatorScreen`, `TreeItemRow`, `TreeNavigatorUiState`, `TreeNavigatorUiEvent`, `TreeNavigatorPresenter`, and `TreeNavigatorUi` (along with tree row, icon, and guideline canvas composables) are colocated in `app/shared`'s `tree` feature package, without `DummyTreeRepository` fallback singletons.
- [x] `TreeNavigatorPresenter` uses `@AssistedInject` (injecting `TreeRepository` from Metro alongside `@Assisted TreeNavigatorScreen` and `@Assisted Navigator`) with a nested `@CircuitInject(TreeNavigatorScreen::class, AppScope::class) @AssistedFactory` interface.
- [x] `TreeNavigatorPresenter.present()` is `@Composable`, retaining expansion state (`TreeExpansionStore`), active selection, inline rename buffers (with base-name selection), drag-and-drop cycle validation, and pin/unpin actions via `retain`, `collectAsRetainedState`, and `rememberStableCoroutineScope()`.
- [x] Selecting or activating a document node (`SelectNode` / document row activation) emits `navigator.goTo(DocumentEditorScreen(rootId = ..., docId = ...))` so parent containers can intercept document navigation via `onNavEvent` instead of external `LaunchedEffect` synchronization loops.
- [x] `TreeNavigatorUi` is a top-level `@CircuitInject(TreeNavigatorScreen::class, AppScope::class) @Inject @Composable` function with signature `(state: TreeNavigatorUiState, modifier: Modifier = Modifier)`—it does not accept `RootAccessPolicyPresenter.Factory`, and instead renders `RootAccessPolicyScreen(rootId)` declaratively via `CircuitContent` / `ContentWithOverlays` when sharing a `Root`.
- [x] TestBalloon suites in `app/shared` deterministically verify multi-root tree projection flattening, folder expansion persistence, inline rename base-name selection, drag-and-drop cycle rejection, pin inheritance, and `FakeNavigator.awaitNextScreen()` emission of `DocumentEditorScreen` via `Presenter.test` and `TestEventSink`.

## Resolution

### Summary of Changes
- Implemented `TreeNavigatorScreen`, class-based `@Composable` `TreeNavigatorPresenter`, and top-level `@CircuitInject` `TreeNavigatorUi` in `app/shared/src/ui/screens/tree/`.
- Authored custom canvas vector icons (`TreeRootIcon`, `TreeFolderOpenIcon`, `TreeFolderClosedIcon`, `TreeDocumentIcon`, `TreeDocumentAliasIcon`, `TreeBrokenAliasWarningIcon`, `TreePinIcon`, `TreeInheritedPinIcon`, `TreeNewDocumentIcon`, `TreeNewFolderIcon`, `TreeShareIcon`, `TreeMoreActionsIcon`, `ChevronRightIcon`, `ChevronDownIcon`) in `TreeIcons.kt`.
- Authored `TreeGuidelineCanvas.kt` for visual ancestor guideline indentation drawing.
- Implemented `TreeItemRowView.kt` with inline renaming preselection (F2/Enter/Escape), visual guidelines, drop targets, sharing, and broken alias repair actions.
- Integrated Circuit `Navigator.goTo(DocumentEditorScreen(rootId, docId))` on document selection/creation and `Navigator.goTo(RootAccessPolicyScreen(rootId))` on root sharing.
- Added comprehensive unit, presenter, and Compose UI tests in `TreeNavigatorCircuitTest.kt`.

### Key Files Touched
- `app/shared/src/ui/screens/tree/TreeNavigatorScreen.kt`: Screen model, circuit events, and state definitions.
- `app/shared/src/ui/screens/tree/TreeNavigatorPresenter.kt`: Metro `@AssistedInject` Presenter managing expansion, selection, renaming, and navigation.
- `app/shared/src/ui/screens/tree/TreeNavigatorUi.kt`: Top-level `@CircuitInject` UI composable with workspace toolbar, search filter, and tree list.
- `app/shared/src/ui/screens/tree/TreeItemRowView.kt`: Item row composable with guidelines, drag-and-drop feedback, badges, and inline renaming.
- `app/shared/src/ui/screens/tree/TreeIcons.kt`: Vector canvas icons for tree nodes and quick actions.
- `app/shared/src/ui/screens/tree/TreeGuidelineCanvas.kt`: Canvas drawing tree indentation guidelines.
- `app/shared/test/ui/screens/tree/TreeNavigatorCircuitTest.kt`: TestBalloon test suite verifying pure algorithms, presenter state emissions, and UI interactions.

### Verification Evidence
- Command: `./kotlin test -p jvm`
- Result: All test suites passed cleanly (13/13, 317/317, 114/114).
