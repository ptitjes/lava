# Slack Circuit & Metro UI Architecture Migration (`new-ui`)

Status: ready-for-agent

## Problem Statement

The initial UI implementation of Lava (`lava-ui`) invented a custom, imperative presentation layer instead of adopting Slack Circuit (`com.slack.circuit` 0.39.0) and Metro's built-in Circuit code generation (`dev.zacsweers.metro` 1.4.5):

1. **Fake `StateFlow` Presentation Protocol in Headless `core`**:
   - The headless `core` module defines custom `CircuitScreen`, `CircuitUiState`, `CircuitUiEvent`, and an imperative `Presenter<State>` interface (`fun present(scope: CoroutineScope): StateFlow<State>`) with zero `com.slack.circuit.*` imports anywhere in the codebase.
   - All nine feature `Presenter` implementations allocate a `MutableStateFlow` inside `present(scope)` and mutate it via unmanaged `scope.launch(dispatcher) { stateFlow.update { ... } }` blocks. This bypasses Compose state retention (`retain`, `collectAsRetainedState`, `produceRetainedState`), prevents automatic lifecycle pausing (`presentWithLifecycle`), and forces callers to thread an external `CoroutineScope` across the module seam.
   - Five contract definitions carry over 300 lines of `Dummy*Repository` singletons and secondary constructors solely to work around missing dependency injection and test seams.
   - Placing UI presentation contracts in `core` violates the boundary between the headless CRDT/projection engine (`core`) and the Compose Multiplatform presentation layer (`app/shared`).

2. **Leaky Factory Proliferation Across the `AppGraph` Seam & Missing `Ui.Factory` Registration**:
   - A manual `CircuitPresenterFactory` (`LavaCircuitPresenterFactory`) switches exhaustively over screen types, hardcoding `"self"` as the local user identifier for `RootAccessPolicyScreen` and instantiating a transient `InMemoryWorkspaceGeometryStorage()` for `EditorGridScreen` instead of using injected dependencies.
   - `AppGraph` exposes 10 separate presenter factory properties directly to UI callers (`presenterFactory` plus all nine feature `Presenter.Factory` types) and registers zero `Ui` or `Ui.Factory` bindings.
   - Dependency injection leaks directly into view composables: the `TreeNavigator` view accepts `RootAccessPolicyPresenter.Factory` as a composable parameter and manually hosts a child presenter, while the editor tab pane bypasses `AppGraph` altogether by directly instantiating `DocumentEditorPresenter` with a raw `DocumentRepository`.

3. **Manual Presenter Orchestration, Imperative State Ping-Pong, and Orphaned Screens**:
   - The legacy application root manually remembers five presenters, invokes `present(scope)`, and collects each `StateFlow` with `collectAsState()`, while the new application entry point is an empty stub.
   - Two `LaunchedEffect` loops manually synchronize selection state back and forth between the `TreeNavigator`, `Workbench Shell`, and `Editor Grid` instead of routing navigation intents through a Circuit `Navigator` and `onNavEvent`.
   - `OmnisearchPresenter` and `NetworkDiagnosticsPresenter` are completely orphaned (never mounted in the application), while `WorkbenchPresenter` duplicates their state and actions (`isQuickSwitcherOpen`, `isDiagnosticsDrawerOpen`, anti-entropy resync, and projection rebuilds).

4. **Flaky Polling-Based Presentation Tests**:
   - Existing presenter and UI test suites instantiate `CoroutineScope`s manually and rely on arbitrary `delay(50)` / `delay(100)` sleeps to wait for `MutableStateFlow` emissions instead of driving `@Composable fun present(): UiState` deterministically via Molecule-backed `Presenter.test`, `FakeNavigator`, and `TestEventSink`.

---

## Solution

Migrate Lava's presentation and UI architecture in-place to idiomatic **Slack Circuit 0.39.0** (`circuit-foundation`, `circuit-retained`, `circuit-overlay`, `circuit-codegen-annotations`, `circuit-serialization`, `circuit-test`) and **Metro 1.4.5 Circuit Codegen** (`enableCircuitCodegen`, `enableTopLevelFunctionInjection`, `@CircuitInject`) inside `app/shared`:

1. **Keep `core` Strictly Headless & Relocate Presentation to `app/shared`**:
   - Remove the custom presentation protocol and all `CircuitScreen` / `CircuitUiState` / `CircuitUiEvent` / `Presenter` contracts from `core` so `core` remains a strictly headless Kotlin Multiplatform module (owning CRDT replicators, SQLDelight `Derived Projection`s, `Document Session Manager`, `WorkspaceGeometryStorage`, and `Domain Repository` implementations) without enabling the Compose compiler.
   - Consolidate each feature's `Circuit Screen`, `UiState`, `UiEvent`, class-based `Presenter`, and function-based `Ui` into unified feature packages in `app/shared` (`workbench`, `tree`, `editor`, `grid`, `search`, `keyring`, `access`, `pairing`, `diagnostics`), while keeping pure non-UI domain/workspace models in `core` where appropriate.

2. **Composable Class-Based `Presenter`s & Top-Level Function `Ui`s with Metro `@CircuitInject`**:
   - Implement `com.slack.circuit.runtime.presenter.Presenter<UiState>` across all nine feature presenters using `@Composable override fun present(): UiState`, managing reactive state with `retain`, `collectAsRetainedState`, and `rememberStableCoroutineScope` without `MutableStateFlow` boilerplate or `Dummy*Repository` fallbacks.
   - Annotate singleton presenters directly with `@CircuitInject(Screen::class, AppScope::class) @Inject` and parameterized/navigating presenters with `@AssistedInject` plus a nested `@CircuitInject(Screen::class, AppScope::class) @AssistedFactory` interface whose factory method accepts only Circuit-provided types (`Screen` and `Navigator`).
   - Inject `WorkspaceGeometryStorage` directly into `EditorGridPresenter` and `IdentityRepository` directly into `RootAccessPolicyPresenter` via Metro instead of passing non-Circuit parameters through `@Assisted`.
   - Declare stateless UI views as top-level `@CircuitInject(Screen::class, AppScope::class) @Inject @Composable` functions accepting `(state: UiState, modifier: Modifier = Modifier)`.

3. **Single Multibound `Circuit` Instance on `AppGraph`**:
   - Let Metro's Circuit codegen generate and contribute all `Presenter.Factory` and `Ui.Factory` implementations into `Set<Presenter.Factory>` and `Set<Ui.Factory>` multibindings in `AppScope`.
   - Replace the 10 presenter factory properties on `AppGraph` with a single `@SingleIn(AppScope::class)` `val circuit: Circuit` binding built from `Circuit.Builder().addPresenterFactories(presenterFactories).addUiFactories(uiFactories).build()`.

4. **Declarative `CircuitCompositionLocals`, `ContentWithOverlays`, and `CircuitContent` Composition**:
   - Mount `CircuitCompositionLocals(graph.circuit)` and `ContentWithOverlays` at the application root (`NewApp` / `App`), rendering `CircuitContent(WorkbenchScreen(...))` and retiring the legacy manual wiring.
   - Coordinate multi-zone navigation inside the `Workbench Shell` (`Primary Sidebar`, `Editor Grid`, and per-tab `DocumentEditorScreen`s keyed by tab ID) via `CircuitContent(screen, onNavEvent = ...)` so child presenters emit navigation intents through `Navigator.goTo(...)` without `LaunchedEffect` synchronization loops or factory parameter leakage.
   - Mount `OmnisearchScreen`, `NetworkDiagnosticsScreen`, and `RootAccessPolicyScreen` through `CircuitContent` and `ContentWithOverlays` (`LocalOverlayHost`) so all nine presenters actively drive their corresponding UI surfaces.

5. **Deterministic Testing via `circuit-test`**:
   - Migrate presenter and UI tests to `app/shared` using `com.slack.circuit.test` (`Presenter.test`, `FakeNavigator`, and `TestEventSink`), verifying state transitions and navigation intents deterministically without `delay(...)` polling.

---

## User Stories

1. As a core engine maintainer, I want `core` to remain strictly headless without Compose compiler or UI runtime dependencies, so that CRDT replication, persistence, and `Domain Repository` logic stay decoupled from UI framework concerns.
2. As a UI developer working in `app/shared`, I want each feature's `Circuit Screen`, `UiState`, `UiEvent`, class-based `Presenter`, and `@Composable` `Ui` colocated in a unified feature package, so that I can understand and modify a feature with high locality without bouncing between `core` and `app/shared`.
3. As a developer defining a `Circuit Screen`, I want every screen to implement `com.slack.circuit.runtime.screen.Screen` (and `@Serializable`), every state to implement `com.slack.circuit.runtime.CircuitUiState`, and every event to implement `com.slack.circuit.runtime.CircuitUiEvent`, so that all screens integrate natively with Slack Circuit's runtime, navigation, and state restoration.
4. As a developer implementing feature presentation logic, I want each `Presenter` to be a class implementing `com.slack.circuit.runtime.presenter.Presenter<UiState>` with `@Composable override fun present(): UiState`, so that state composition is driven by the Compose runtime rather than imperative `MutableStateFlow` updates on unmanaged `CoroutineScope`s.
5. As a user switching activities or navigating across screens and tabs, I want presenters to retain in-memory state across configuration and composition lifecycle changes via `retain` and `collectAsRetainedState`, so that my unsaved filter text, scroll position, and transient form state are preserved automatically.
6. As a developer writing presenters that require only `Domain Repository` dependencies (`PeerKeyringPresenter`, `OmnisearchPresenter`, `NetworkDiagnosticsPresenter` when non-navigating), I want to annotate the presenter class directly with `@CircuitInject(Screen::class, AppScope::class)` and `@Inject`, so that Metro generates its `Presenter.Factory` without manual factory boilerplate.
7. As a developer writing presenters that depend on screen parameters or `Navigator` (`WorkbenchPresenter`, `TreeNavigatorPresenter`, `DocumentEditorPresenter`, `EditorGridPresenter`, `RootAccessPolicyPresenter`, `DevicePairingPresenter`), I want to use `@AssistedInject` with a nested `@CircuitInject(Screen::class, AppScope::class) @AssistedFactory` interface accepting only `@Assisted Screen` and/or `@Assisted Navigator`, so that Metro validates and generates the factory at compile time.
8. As a developer maintaining `EditorGridPresenter`, I want `WorkspaceGeometryStorage` to be injected as a standard Metro binding rather than an `@Assisted` factory argument, so that `EditorGridPresenter.Factory` conforms to Circuit's assisted factory rules and preserves workspace split/tab geometry instead of falling back to a fresh in-memory store.
9. As a developer maintaining `RootAccessPolicyPresenter`, I want the local user identity to be resolved from the Metro-injected `IdentityRepository` rather than passed as a hardcoded `"self"` `@Assisted` string, so that `RootAccessPolicyPresenter.Factory` conforms to `@CircuitInject` rules and always reflects the active profile's cryptographic `UserIdentity`.
10. As a developer authoring Compose UI views, I want each feature's top-level `@Composable` UI function to be annotated with `@CircuitInject(Screen::class, AppScope::class)` and `@Inject`, so that Metro's `enableTopLevelFunctionInjection` and `enableCircuitCodegen` automatically generate and multibind its `Ui.Factory`.
11. As a developer inspecting `AppGraph`, I want `AppGraph` to expose a single `@SingleIn(AppScope::class)` `val circuit: Circuit` property assembled from Metro's `Set<Presenter.Factory>` and `Set<Ui.Factory>` multibindings instead of 10 individual presenter factory accessors, so that the dependency graph interface is deep and minimal.
12. As a codebase maintainer, I want `CircuitContracts.kt`, `CircuitFactories.kt` (`LavaCircuitPresenterFactory`), and all `Dummy*Repository` singletons deleted, so that there is only one presentation framework and zero dead fallback stubs in the repository.
13. As a user launching Lava on Desktop JVM, Android, iOS, or WasmJS, I want the application entry point (`NewApp` / `App`) to mount `LavaTheme`, `CircuitCompositionLocals(graph.circuit)`, `ContentWithOverlays`, and `CircuitContent(WorkbenchScreen(...))`, so that the entire application renders through the real Circuit pipeline across all four targets.
14. As a user launching Lava in a fresh workspace profile, I want default workspace bootstrapping (creating the initial `Shared Root` and welcome `Document` when the workspace is empty) to execute cleanly during `WorkbenchPresenter` / workspace initialization rather than in ad-hoc UI root `LaunchedEffect` hooks, so that startup behavior is deterministic and testable through `Presenter.test`.
15. As a user clicking a `Document` node in the `Primary Sidebar`'s `TreeNavigator`, I want `TreeNavigatorPresenter` to emit `navigator.goTo(DocumentEditorScreen(rootId, docId))` and have the parent `Workbench Shell` intercept that `NavEvent` via `CircuitContent(screen, onNavEvent = ...)` to open or focus the document tab in the `Editor Grid`, so that document selection works without fragile `LaunchedEffect` synchronization loops.
16. As a user switching between `Activity Bar` items (`EXPLORER`, `SEARCH`, `KEYRING`, `SETTINGS`), I want the `Primary Sidebar` slot in `Workbench Shell` to declaratively render the corresponding `Circuit Screen` (`TreeNavigatorScreen`, `OmnisearchScreen`, `PeerKeyringScreen`, `DevicePairingScreen`) via `CircuitContent`, so that each sidebar activity is self-contained and lifecycle-managed by Circuit.
17. As a user working with multiple open tabs and split panes in the `Editor Grid`, I want each open tab leaf to render `CircuitContent(screen = DocumentEditorScreen(tab.rootId, tab.docId), key = tab.id)`, so that Circuit manages an independent `DocumentEditorPresenter` lifecycle and retained state per tab without views manually instantiating `DocumentEditorPresenter` or receiving `DocumentRepository`.
18. As a user typing, formatting text with `Paired Anchor`s, using `Local IME Composition Buffer`, invoking the slash command menu, or inspecting `Semantic Pill`s in a `Document`, I want `DocumentEditorPresenter` and `DocumentEditorUi` to preserve all rich-text editing, `Dual-Coordinate Caret`, `Collaborator Header Roster`, `Follow Mode`, and `Remote Caret Overlay` behaviors under the new `@Composable fun present()` architecture.
19. As a user tearing off an editor tab into a secondary desktop window or docking tabs across BSP split panes in `Editor Grid`, I want `EditorGridPresenter` and `EditorGridUi` to preserve tab docking, quadrant split ratios, detached window state, and `Document Session Manager` lease acquisition/release.
20. As a user pressing `Cmd/Ctrl+K` or clicking the `Omnibar` in the `IntegratedTitleBar`, I want `OmnisearchScreen` to be mounted via `CircuitContent` / `ContentWithOverlays` and driven by `OmnisearchPresenter` (consuming `SearchRepository` and forwarding document/command navigation via `Navigator`), so that full-text search and command execution are powered by the dedicated presenter rather than duplicated state in `WorkbenchUiState`.
21. As a user clicking the sync health pill in the `Status Bar`, I want `NetworkDiagnosticsScreen` to be mounted via `CircuitContent` / `ContentWithOverlays` and driven by `NetworkDiagnosticsPresenter` (consuming `SyncRepository` to display per-peer transport telemetry and trigger anti-entropy resync or `Derived Projection` rebuilds), so that `NetworkDiagnosticsPresenter` is no longer orphaned.
22. As a workspace owner clicking "Share Root" on a `Shared Root` in the `TreeNavigator`, I want `RootAccessPolicyScreen(rootId)` to be presented via `CircuitContent` / `ContentWithOverlays` without passing `RootAccessPolicyPresenter.Factory` through `TreeNavigatorUi`, so that `TreeNavigatorUi` remains a pure, stateless UI function.
23. As a workspace owner revoking a collaborator in `RootAccessPolicyScreen`, I want `RootAccessPolicyPresenter` to drive the `Access Revocation Prompt` and key rotation workflow via `AccessRepository` and `IdentityRepository`, so that access control state is self-contained within its Circuit contract.
24. As a user pairing a device on `DevicePairingScreen` or managing contacts on `PeerKeyringScreen`, I want `DevicePairingPresenter` (including countdown timers and live `Loom` pairing handshakes) and `PeerKeyringPresenter` (contact import/export and trust verification) to run as `@Composable` Circuit presenters using Compose coroutine scopes and retained state.
25. As a user navigating backward and forward across visited documents and fragments (`docId#blockId`), I want `WorkbenchPresenter` and `EditorGridPresenter` to coordinate history navigation and `Secondary Inspector Panel` backlinks/quads cleanly with the active `DocumentEditorScreen`.
26. As a developer writing tests for Lava's presentation layer, I want to test every presenter through `Circuit.presenter(screen, navigator).test { ... }` (or `presenter.test { ... }`) with `FakeNavigator` and in-memory `Domain Repository` implementations, and test stateless UIs with `TestEventSink`, so that all tests run deterministically in milliseconds without `delay(...)` sleeps.

---

## Implementation Decisions

### 1. Module Boundary Between `core` and `app/shared`
- **`core` remains strictly headless**:
  - Do not enable the Compose compiler or add `circuit-foundation` to `core`.
  - Remove `core/src/circuit/` from `core`. `core` continues to own CRDT replicators, SQLDelight `Derived Projection`s, `Document Session Manager`, `WorkspaceGeometryStorage` (and `InMemoryWorkspaceGeometryStorage`), `NavigationHistoryManager`, and the six `Domain Repository` contracts and implementations (`TreeRepository`, `DocumentRepository`, `SearchRepository`, `IdentityRepository`, `AccessRepository`, `SyncRepository`).
  - Any pure domain data models that are part of repository interfaces or non-UI workspace persistence stay in `core`; all `Screen`, `UiState`, `UiEvent`, `Presenter`, and `Ui` declarations move to `app/shared`.
- **Unified feature packages in `app/shared`**:
  - Organize `app/shared` presentation and UI code by feature package (`workbench`, `tree`, `editor`, `grid`, `search`, `keyring`, `access`, `pairing`, `diagnostics`, plus shared `theme` and `di` packages).
  - Replace the legacy `OldApp` and empty `NewApp` stub by migrating the views in-place to Circuit `Ui` functions and mounting the application in `NewApp` / `App` across all platform entry points (`desktopApp`, `androidApp`, `iosApp`, `webApp`).

### 2. Circuit 0.39.0 & Metro 1.4.5 Dependencies and Compiler Configuration
- Ensure `libs.versions.toml` and `app/shared/module.yaml` configure:
  - `com.slack.circuit:circuit-foundation:0.39.0` (transitively providing `circuit-runtime`, `circuit-runtime-screen`, `circuit-runtime-presenter`, `circuit-runtime-ui`, `circuit-retained`, and `circuit-backstack`).
  - `com.slack.circuit:circuit-codegen-annotations:0.39.0` (required on the `app/shared` compilation classpath for `@CircuitInject`).
  - `com.slack.circuit:circuit-overlay:0.39.0` (for `ContentWithOverlays`, `LocalOverlayHost`, and `OverlayEffect`).
  - `com.slack.circuit:circuit-serialization:0.39.0` (multiplatform `SerializableCircuitSaver` support).
  - `com.slack.circuit:circuit-test:0.39.0` in `app/shared` `test-dependencies` (providing `Presenter.test`, `FakeNavigator`, and `TestEventSink`).
  - Metro compiler options in `app/shared/module.yaml`: `enableCircuitCodegen: true` and `enableTopLevelFunctionInjection: true`.

### 3. Class-Based `@Composable` Presenters with Metro `@CircuitInject`
- Delete `CircuitContracts.kt`, `CircuitFactories.kt` (`LavaCircuitPresenterFactory`), and all `Dummy*Repository` singletons.
- Every `Screen` implements `com.slack.circuit.runtime.screen.Screen` and `@Serializable`. On Android, `Screen` extends `Parcelable`; if needed for multiplatform common code without `@Parcelize` on each screen, provide a single platform or common marker/expect mechanism or configure `app/shared` Android parcelable handling cleanly.
- Every `UiState` implements `com.slack.circuit.runtime.CircuitUiState` and carries `val eventSink: (Event) -> Unit`.
- Every `UiEvent` implements `com.slack.circuit.runtime.CircuitUiEvent`.
- Every `Presenter` is a class implementing `com.slack.circuit.runtime.presenter.Presenter<UiState>` with `@Composable override fun present(): UiState`:
  - Presenters collect `Domain Repository` flows using `collectAsRetainedState` (or `collectAsState` / `produceRetainedState`), keep local presentation state in `retain { mutableStateOf(...) }`, and launch asynchronous repository mutations on `rememberStableCoroutineScope()` (or an injected coroutine dispatcher combined with the composition scope).
  - **Direct `@Inject` Presenters** (screens without parameters that do not require `Navigator`):
    ```kotlin
    // Decision-encoding pattern from architecture review
    @CircuitInject(PeerKeyringScreen::class, AppScope::class)
    @Inject
    public class PeerKeyringPresenter(
        private val identityRepository: IdentityRepository,
    ) : Presenter<PeerKeyringUiState> {
        @Composable
        override fun present(): PeerKeyringUiState { ... }
    }
    ```
  - **Assisted `@AssistedInject` Presenters** (screens with parameters or `Navigator`):
    ```kotlin
    // Decision-encoding pattern from architecture review
    @AssistedInject
    public class DocumentEditorPresenter(
        @Assisted private val screen: DocumentEditorScreen,
        @Assisted private val navigator: Navigator,
        private val repository: DocumentRepository,
    ) : Presenter<DocumentEditorUiState> {

        @CircuitInject(DocumentEditorScreen::class, AppScope::class)
        @AssistedFactory
        public fun interface Factory {
            public fun create(
                screen: DocumentEditorScreen,
                navigator: Navigator,
            ): DocumentEditorPresenter
        }

        @Composable
        override fun present(): DocumentEditorUiState { ... }
    }
    ```
  - **Strict Assisted Parameter Rule**: Metro's `@CircuitInject` compiler validation enforces that `@AssistedFactory` methods accept only Circuit-provided types (`Screen` subtype and `Navigator`). Therefore:
    - `EditorGridPresenter` injects `WorkspaceGeometryStorage` directly from the Metro graph (bound in `AppScope` to a persistent or in-memory implementation) rather than taking `@Assisted storage: WorkspaceGeometryStorage`.
    - `RootAccessPolicyPresenter` injects `IdentityRepository` from the Metro graph to obtain the local user's ID rather than taking `@Assisted localUserId: String`.

### 4. Function-Based UIs with Metro `@CircuitInject`
- Each screen's primary UI entry point is a top-level `@Composable` function annotated with `@CircuitInject(Screen::class, AppScope::class)` and `@Inject`:
  ```kotlin
  // Decision-encoding pattern from architecture review
  @CircuitInject(DocumentEditorScreen::class, AppScope::class)
  @Inject
  @Composable
  public fun DocumentEditorUi(
      state: DocumentEditorUiState,
      modifier: Modifier = Modifier,
  ) { ... }
  ```
- Views must never accept `Presenter.Factory` or `Domain Repository` parameters; any nested child screen is rendered declaratively via `CircuitContent(childScreen, onNavEvent = ...)` or `ContentWithOverlays`.

### 5. `AppGraph` Deepening & `Circuit` Multibinding Provider
- Remove `presenterFactory` and all nine `*.Presenter.Factory` properties from `AppGraph`.
- Expose `val circuit: Circuit` on `AppGraph`, provided in `AppScope` from Metro's generated multibinding sets:
  ```kotlin
  // Decision-encoding pattern from architecture review
  @SingleIn(AppScope::class)
  @Provides
  public fun provideCircuit(
      presenterFactories: Set<Presenter.Factory>,
      uiFactories: Set<Ui.Factory>,
  ): Circuit = Circuit.Builder()
      .addPresenterFactories(presenterFactories)
      .addUiFactories(uiFactories)
      .build()
  ```
- Also provide a default `@SingleIn(AppScope::class)` binding for `WorkspaceGeometryStorage` in `AppGraph` so `EditorGridPresenter` receives it automatically.

### 6. Declarative Composition in `NewApp` (`App`), Multi-Zone `onNavEvent` Coordination, and Overlays
- Mount `CircuitCompositionLocals(graph.circuit)` and `ContentWithOverlays` at the root composable:
  ```kotlin
  // Decision-encoding pattern from architecture review
  @Composable
  public fun NewApp(graph: AppGraph = remember { getPlatformAppGraph() }) {
      LavaTheme {
          CircuitCompositionLocals(graph.circuit) {
              ContentWithOverlays {
                  CircuitContent(
                      screen = WorkbenchScreen(
                          initialRootId = "MainWorkspace",
                          initialDocId = "Welcome.md",
                      ),
                  )
              }
          }
      }
  }
  ```
- **Multi-Zone `Workbench Shell` Coordination via `CircuitContent` and `onNavEvent`**:
  - **Primary Sidebar Slot**: `WorkbenchUi` renders the active sidebar activity (`TreeNavigatorScreen`, `OmnisearchScreen`, `PeerKeyringScreen`, or `DevicePairingScreen`) using `CircuitContent(screen = activeSidebarScreen, onNavEvent = { navEvent -> ... })`. When `TreeNavigatorPresenter` or `OmnisearchPresenter` activates a document, it calls `navigator.goTo(DocumentEditorScreen(rootId, docId))`, which `WorkbenchUi` intercepts via `onNavEvent` and forwards to the `WorkbenchPresenter` / `EditorGridPresenter` to open or focus the tab.
  - **Editor Grid & Per-Tab Document Editors**: `WorkbenchUi` renders `CircuitContent(EditorGridScreen(...))` in the center workspace slot, and each leaf pane's active tab renders `CircuitContent(screen = DocumentEditorScreen(tab.rootId, tab.docId), key = tab.id)`.
  - **Modals, Popovers, and Drawers via `CircuitContent` / `ContentWithOverlays`**:
    - `OmnisearchScreen` (when opened as the `Omnibar` / quick-switcher modal), `NetworkDiagnosticsScreen` (when opened as the `Network Diagnostics Drawer`), and `RootAccessPolicyScreen(rootId)` (when opened from a `Shared Root` in the `TreeNavigator`) are rendered via `CircuitContent` / `OverlayHost` (`LocalOverlayHost.current.show(...)`), eliminating duplicated state in `WorkbenchUiState` and removing the `RootAccessPolicyPresenter.Factory` leak from `TreeNavigatorUi`.

---

## Testing Decisions

### What Makes a Good Test
- Tests exercise only external behavior through public interfaces—driving `Presenter` instances via `com.slack.circuit.test` (`Presenter.test` / `CircuitReceiveTurbine`) and verifying emitted `UiState` values and `Navigator` intents (`FakeNavigator.awaitNextScreen()`), or invoking `UiState.eventSink` from stateless `Ui`s backed by `TestEventSink<UiEvent>()`.
- Tests must be completely deterministic and event-driven through Molecule + Turbine (`awaitItem()`, `awaitUnchanged()`), eliminating `Thread.sleep` or arbitrary `delay(50)` polling loops.
- Tests must use real in-memory `Domain Repository` implementations (`LavaEngine.createInMemory()`, `LavaTreeRepository`, `LavaDocumentRepository`, `LavaSearchRepository`, `LavaIdentityRepository`, `LavaAccessRepository`, `LavaSyncRepository`) rather than `Dummy*Repository` stubs.

### Primary Testing Seam
- **Single `Circuit` + `Presenter.test` Seam in `app/shared`**:
  - Resolve presenters through `graph.circuit.presenter(screen, fakeNavigator)` (or instantiate the presenter with in-memory `Domain Repository` bindings and `FakeNavigator`) and assert state transitions and navigation events via `presenter.test { ... }`.
  - Verify that `AppGraph.circuit` resolves both a non-null `Presenter` and a non-null `Ui` for every registered `Circuit Screen` in Lava (`WorkbenchScreen`, `TreeNavigatorScreen`, `DocumentEditorScreen`, `EditorGridScreen`, `OmnisearchScreen`, `PeerKeyringScreen`, `RootAccessPolicyScreen`, `DevicePairingScreen`, `NetworkDiagnosticsScreen`).
  - Test UI event dispatch and state projection on stateless UI contracts using `TestEventSink`.

### Modules Under Test
- **`app/shared`**: Houses all migrated presenter, UI, and `AppGraph.circuit` integration tests (relocating existing presenter tests from `core/test/` into `app/shared/test/`).
- **`core`**: Retains all headless CRDT, `Derived Projection`, `Document Session Manager`, and `Domain Repository` tests, verifying that `core` compiles and passes its entire suite with zero UI/Circuit classes.

### Prior Art in the Codebase
- `core/test/DomainRepositoriesAndCircuitTest.kt`, `core/test/DevicePairingAndDelegationTest.kt`, `core/test/EditorGridAndDockingTest.kt`, `core/test/NetworkDiagnosticsAndSelfHealingTest.kt`, `core/test/PeerKeyringAndAccessPolicyTest.kt`, and `core/test/CollaborativeHeaderRosterAndFollowModeTest.kt`: Existing TestBalloon suites whose presenter scenarios will be migrated to `app/shared/test/` and upgraded to `Presenter.test` + `FakeNavigator`.
- `app/shared/test/*UiTest.kt` and `app/shared/test@jvm/MetroAppGraphHierarchyTest.kt`: Existing TestBalloon suites in `app/shared` that will be updated to test the real Circuit presenters, UIs, and `AppGraph.circuit` multibindings.

---

## Out of Scope

- Modifying headless CRDT algorithms in `kuilt-ext-rich-text` or `kuilt-ext-tree` (covered by the `crdts` spec).
- Changing P2P network transport plies (`CompositeLoom`, `kuilt-nw`, `MDNSPeerLinkFactory`, `KtorClientLoom`) or `FileSystemDurableStore` wire formats (covered by the `mvp` spec).
- Introducing a remote cloud relay server in `:server`.
- Redesigning the visual styling tokens (`LavaTheme`), custom canvas drawings (`TreeGuidelineCanvas`, `PresenceOverlay`), or keyboard shortcuts beyond wiring them cleanly to Circuit `UiState` and `UiEvent` contracts.

---

## Further Notes

- All domain and architectural terminology adheres to [`CONTEXT.md`](../../CONTEXT.md) (`Circuit Screen`, `Presenter`, `UiState`, `UiEvent`, `Domain Repository`, `Document Session Manager`, `Workbench Shell`, `Activity Bar`, `Primary Sidebar`, `Editor Grid`, `Status Bar`, `Secondary Inspector Panel`, `Omnibar`, `Network Diagnostics Drawer`, `Shared Root`, `Root Access Policy`, `Access Revocation Prompt`, `Contact Card`, `Device Pairing`, `AppGraph`).
- This specification implements the architectural decisions recorded in [`ADR-0008`](../../docs/adr/0008-ui-architecture-circuit-and-crdt-state-binding.md) and [`ADR-0015`](../../docs/adr/0015-metro-di-and-multiplatform-app-graph.md).
