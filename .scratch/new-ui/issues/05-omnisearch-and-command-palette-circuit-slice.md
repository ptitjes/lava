# 05: Omnisearch & Command Palette Circuit Slice

**What to build:** Users can search across all workspace documents via SQLite FTS5 or filter and execute workbench commands prefixed with `>` through a Slack Circuit `OmnisearchScreen`, class-based `@Composable` `OmnisearchPresenter`, and top-level `@CircuitInject` `OmnisearchUi` in `app/shared`. Selecting a document search result emits a navigation intent (`navigator.goTo(DocumentEditorScreen(rootId = ..., docId = ...))`) through Circuit's `Navigator` so any hosting container or overlay can open the selected document without custom callback constructor parameters or duplicated search state in the parent shell.

**Blocked by:** 01: Circuit & Metro Foundation, `AppGraph.circuit` Multibindings, and Network Diagnostics Slice, 04: Collaborative Rich-Text Document Editor Circuit Slice

**Status:** resolved

- [x] `OmnisearchScreen`, `CommandPaletteItem`, `CommandPaletteCatalog`, `OmnisearchUiState`, `OmnisearchUiEvent`, `OmnisearchPresenter`, and `OmnisearchUi` are colocated in `app/shared`'s `search` feature package and implement Slack Circuit's `Screen`, `CircuitUiState`, `CircuitUiEvent`, class-based `@Composable` `Presenter`, and top-level `@CircuitInject` `@Composable` `Ui` contracts.
- [x] `OmnisearchPresenter` uses `@AssistedInject` (injecting `SearchRepository` from Metro alongside `@Assisted OmnisearchScreen` and `@Assisted Navigator`) with a nested `@CircuitInject(OmnisearchScreen::class, AppScope::class) @AssistedFactory` interface conforming to Metro's Circuit codegen rules.
- [x] Query updates, FTS5 search result streaming from `SearchRepository`, `>` command-mode switching and filtering, keyboard selection movement (`MoveSelection`, `ExecuteSelected`), and query clearing are managed inside `@Composable override fun present()` using `retain` and `collectAsRetainedState`.
- [x] Selecting a document result (`SelectResult` or `ExecuteSelected` on a document item) calls `navigator.goTo(DocumentEditorScreen(rootId = ..., docId = ...))` via Circuit's `Navigator`.
- [x] `OmnisearchUi` is a top-level `@CircuitInject(OmnisearchScreen::class, AppScope::class) @Inject @Composable` function that renders the search bar, FTS5 snippet results, and command palette items purely from `OmnisearchUiState` and its `eventSink`.
- [x] TestBalloon suites in `app/shared` deterministically verify FTS5 query results, `>` command palette filtering, keyboard selection wrapping, and `FakeNavigator.awaitNextScreen()` navigation to `DocumentEditorScreen` via `Presenter.test` and `TestEventSink`.

## Resolution

### Summary of Changes
- Implemented `OmnisearchScreen`, `CommandPaletteItem`, `CommandPaletteCatalog`, `OmnisearchUiState`, `OmnisearchUiEvent`, `OmnisearchPresenter`, and `OmnisearchUi` under `io.github.ptitjes.lava.ui.screens.search`.
- Built `OmnisearchPresenter` with class-level `@AssistedInject` injecting `SearchRepository` alongside `@Assisted OmnisearchScreen` and `@Assisted Navigator`, featuring a nested `@CircuitInject(OmnisearchScreen::class, AppScope::class) @AssistedFactory` interface.
- Implemented `@Composable override fun present(): OmnisearchScreen.State` managing search query updates, FTS5 results streaming via `SearchRepository.observeSearch()`, command mode (`>`) prefix switching and catalog filtering, cyclic selection wrapping with modulo arithmetic, and circuit navigation to `DocumentEditorScreen`.
- Created `@CircuitInject(OmnisearchScreen::class, AppScope::class) @Composable fun OmnisearchUi` rendering the quick switcher / command palette dialog with `LavaTheme` token styling, text highlighting (`buildHighlightedAnnotatedString`), shortcut badges, accessibility semantics, and keyboard navigation handling.
- Authored comprehensive TestBalloon test suite `OmnisearchCircuitTest` validating reactive query streaming, command filtering, keyboard selection wrapping, `FakeNavigator` navigation to `DocumentEditorScreen`, palette dismissal, and Compose UI interactions.

### Key Files Touched
- `app/shared/src/ui/screens/search/OmnisearchScreen.kt`: Circuit Screen, UI state, UI event hierarchy, and command palette catalog.
- `app/shared/src/ui/screens/search/OmnisearchPresenter.kt`: Circuit presenter with assisted injection, retained state, and reactive search streaming.
- `app/shared/src/ui/screens/search/OmnisearchUi.kt`: Top-level `@CircuitInject` UI composable with highlighted snippet rendering.
- `app/shared/test/ui/screens/search/OmnisearchCircuitTest.kt`: TestBalloon test suite for Omnisearch & Command Palette Circuit slice.

### Verification Evidence
- Command: `./kotlin test -m shared -p jvm`
- Result: All 106 tests in the `shared` module passed without error.
