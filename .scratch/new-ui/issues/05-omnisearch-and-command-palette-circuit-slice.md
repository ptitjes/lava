# 05: Omnisearch & Command Palette Circuit Slice

**What to build:** Users can search across all workspace documents via SQLite FTS5 or filter and execute workbench commands prefixed with `>` through a Slack Circuit `OmnisearchScreen`, class-based `@Composable` `OmnisearchPresenter`, and top-level `@CircuitInject` `OmnisearchUi` in `app/shared`. Selecting a document search result emits a navigation intent (`navigator.goTo(DocumentEditorScreen(rootId = ..., docId = ...))`) through Circuit's `Navigator` so any hosting container or overlay can open the selected document without custom callback constructor parameters or duplicated search state in the parent shell.

**Blocked by:** 01: Circuit & Metro Foundation, `AppGraph.circuit` Multibindings, and Network Diagnostics Slice, 04: Collaborative Rich-Text Document Editor Circuit Slice

**Status:** ready-for-agent

- [ ] `OmnisearchScreen`, `CommandPaletteItem`, `CommandPaletteCatalog`, `OmnisearchUiState`, `OmnisearchUiEvent`, `OmnisearchPresenter`, and `OmnisearchUi` are colocated in `app/shared`'s `search` feature package and implement Slack Circuit's `Screen`, `CircuitUiState`, `CircuitUiEvent`, class-based `@Composable` `Presenter`, and top-level `@CircuitInject` `@Composable` `Ui` contracts.
- [ ] `OmnisearchPresenter` uses `@AssistedInject` (injecting `SearchRepository` from Metro alongside `@Assisted OmnisearchScreen` and `@Assisted Navigator`) with a nested `@CircuitInject(OmnisearchScreen::class, AppScope::class) @AssistedFactory` interface conforming to Metro's Circuit codegen rules.
- [ ] Query updates, FTS5 search result streaming from `SearchRepository`, `>` command-mode switching and filtering, keyboard selection movement (`MoveSelection`, `ExecuteSelected`), and query clearing are managed inside `@Composable override fun present()` using `retain` and `collectAsRetainedState`.
- [ ] Selecting a document result (`SelectResult` or `ExecuteSelected` on a document item) calls `navigator.goTo(DocumentEditorScreen(rootId = ..., docId = ...))` via Circuit's `Navigator`.
- [ ] `OmnisearchUi` is a top-level `@CircuitInject(OmnisearchScreen::class, AppScope::class) @Inject @Composable` function that renders the search bar, FTS5 snippet results, and command palette items purely from `OmnisearchUiState` and its `eventSink`.
- [ ] TestBalloon suites in `app/shared` deterministically verify FTS5 query results, `>` command palette filtering, keyboard selection wrapping, and `FakeNavigator.awaitNextScreen()` navigation to `DocumentEditorScreen` via `Presenter.test` and `TestEventSink`.
