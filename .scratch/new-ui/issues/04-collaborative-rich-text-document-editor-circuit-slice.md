# 04: Collaborative Rich-Text Document Editor Circuit Slice

**What to build:** Users can author and collaborate on rich-text `Markdown-LD` documents through a Slack Circuit `DocumentEditorScreen`, class-based `@Composable` `DocumentEditorPresenter`, and top-level `@CircuitInject` `DocumentEditorUi` in `app/shared`. All collaborative editing capabilities—virtualized block rendering, `Dual-Coordinate Caret` translation between Unicode grapheme clusters and CRDT entity indices, `Local IME Composition Buffer` isolation, `Paired Anchor` inline formatting, markdown auto-transforms, the `/` slash command palette, `Semantic Pill` and `Document Quad Store` inspection, `Collaborator Header Roster`, `Follow Mode`, `Presence Density` controls, and frame-paced `Remote Caret Overlay`s—run reactively inside `@Composable override fun present()` with retained editor state and zero `DummyDocumentRepository` fallbacks.

**Blocked by:** 01: Circuit & Metro Foundation, `AppGraph.circuit` Multibindings, and Network Diagnostics Slice

**Status:** resolved

- [x] `DocumentEditorScreen`, `DocumentEditorUiState`, `DocumentEditorUiEvent`, `DocumentEditorPresenter`, and `DocumentEditorUi` (along with block views, floating formatting toolbar, slash command menu, quad inspector popover, collaborator header roster, and remote presence overlay views) are colocated in `app/shared`'s `editor` feature package, while pure non-UI editor and presence domain helpers remain in `core`.
- [x] `DocumentEditorPresenter` uses `@AssistedInject` (injecting `DocumentRepository` from Metro plus `@Assisted DocumentEditorScreen` and `@Assisted Navigator`) with a nested `@CircuitInject(DocumentEditorScreen::class, AppScope::class) @AssistedFactory` interface, and removes `DummyDocumentRepository` and secondary fallback constructors.
- [x] `DocumentEditorPresenter.present()` is `@Composable` and manages document text/spans/presence/quads observation, `DualCoordinateTranslator`, `IncrementalTextLayoutCache`, `ImeCompositionState`, `SlashMenuState`, `QuadInspectorState`, `FollowModeCoordinator`, and `PresenceDensity` via `retain`, `collectAsRetainedState`, and `rememberStableCoroutineScope()`.
- [x] `DocumentEditorUi` is a top-level `@CircuitInject(DocumentEditorScreen::class, AppScope::class) @Inject @Composable` function that renders the collaborative editor purely from `DocumentEditorUiState` and dispatches user interactions through `state.eventSink`.
- [x] TestBalloon suites in `app/shared` deterministically verify rich-text insertion/deletion, undo/redo, `Dual-Coordinate Caret` mapping, `Local IME Composition Buffer` commit/cancel, `Paired Anchor` formatting, slash command execution, `Semantic Pill` quad inspection, `Collaborator Header Roster` follow mode, and fragment navigation via `Presenter.test`, `FakeNavigator`, and `TestEventSink`.

## Resolution

### Summary of Changes
- Implemented `DocumentEditorScreen`, `DocumentEditorUiState`, `DocumentEditorUiEvent`, `DocumentEditorPresenter`, and `DocumentEditorUi` under `io.github.ptitjes.lava.ui.screens.editor`.
- Colocated modern rich-text editor composables (`BlockViews`, `CollaboratorHeaderRoster`, `FloatingFormattingToolbar`, `PresenceOverlay`, `QuadInspectorPopover`, `SlashCommandMenuView`) in `app/shared/src/ui/screens/editor/`.
- Configured `DocumentEditorPresenter` with `@AssistedInject` injecting `DocumentRepository` alongside `@Assisted DocumentEditorScreen` and `@Assisted Navigator`, featuring a nested `@CircuitInject(DocumentEditorScreen::class, AppScope::class) @AssistedFactory` interface with zero `DummyDocumentRepository` fallbacks.
- Provided `@Composable override fun present(): DocumentEditorUiState` managing dual-coordinate translations, layout caching, IME composition buffering, slash palettes, RDF quad inspection, follow mode synchronization, and collaborator presence with retained state.
- Integrated `//kuilt-ext/kuilt-ext-rich-text` into `app/shared/module.yaml` for rich text and span models.
- Implemented `@CircuitInject(DocumentEditorScreen::class, AppScope::class) @Inject @Composable fun DocumentEditorUi` for rendering and event routing.
- Authored comprehensive TestBalloon test suite `DocumentEditorCircuitTest` validating rich-text insertion/deletion, undo/redo, dual-coordinate caret mapping, IME buffering, paired anchor formatting, slash commands, quad inspection, collaborator roster follow mode, fragment navigation, and event sink handling.

### Key Files Touched
- `app/shared/module.yaml`: Added `//kuilt-ext/kuilt-ext-rich-text` dependency.
- `app/shared/src/ui/screens/editor/DocumentEditorScreen.kt`: Circuit screen, event hierarchy, and UI state contract.
- `app/shared/src/ui/screens/editor/DocumentEditorPresenter.kt`: Circuit presenter with assisted injection, retained state, and reactive domain orchestration.
- `app/shared/src/ui/screens/editor/DocumentEditorUi.kt`: Top-level `@CircuitInject` UI composable.
- `app/shared/src/ui/screens/editor/BlockViews.kt`: Virtualized block composables and text field synchronization.
- `app/shared/src/ui/screens/editor/CollaboratorHeaderRoster.kt`: Collaborator roster, ping latency, follow mode, and awareness scrollbar track.
- `app/shared/src/ui/screens/editor/FloatingFormattingToolbar.kt`: Floating formatting toolbar for text selection ranges.
- `app/shared/src/ui/screens/editor/PresenceOverlay.kt`: Decoupled presence canvas layer with spring-interpolated carets and badges.
- `app/shared/src/ui/screens/editor/QuadInspectorPopover.kt`: Linked Data RDF quad inspector popover.
- `app/shared/src/ui/screens/editor/SlashCommandMenuView.kt`: Fuzzy-searchable floating command palette.
- `app/shared/test/ui/screens/editor/DocumentEditorCircuitTest.kt`: TestBalloon test suite for collaborative editor Circuit slice.

### Verification Evidence
- Command: `./kotlin test -p jvm`
- Result: All 317 tests across all modules passed without error.
