# UI Architecture, Circuit Presentation, and Reactive CRDT State Binding

Lava establishes a Slack Circuit presentation architecture over Compose Multiplatform, mediated by a Domain Repository abstraction layer that decouples UI rendering from Kuilt CRDT stores and SQLite projections, enforcing frame-paced presence ingestion and reference-counted multi-window session scoping.

## Status

Accepted

## Context

Lava combines distributed CRDT synchronization (`Fugue`, `MovableTree`, `EphemeralMap`) with local relational SQLite projections (FTS5 full-text and Linked Data quad store). High-frequency mutations (keystrokes, remote peer sync bursts, cursor updates at up to 60fps) risk causing Compose UI jank, thread contention, or race conditions if UI presenters bind directly to raw CRDT actors or disk databases. Furthermore, supporting desktop multi-window topologies, split-screen editors, and dozens of open tabs requires rigorous lifecycle management to prevent memory leaks and redundant peer connections.

## Decisions

1. **Domain Repository Abstraction Layer**:
   - Circuit Presenters never interact directly with Kuilt's low-level `Room`, `Quilter`, or `Fugue` data structures.
   - Dedicated repositories (`DocumentRepository`, `TreeRepository`, `IdentityRepository`, `SearchRepository`) in `core` encapsulate background dispatching (`Dispatchers.Default` / `Dispatchers.IO`), Lamport timestamp generation, cryptographic signing, and transaction batching.
   - Repositories expose read-optimized `StateFlow` streams and suspending mutation methods, enabling fast presenter unit testing with simple fakes.

2. **Circuit Multiplatform Unidirectional Data Flow (UDF)**:
   - **Module Placement**: `core` remains strictly headless (CRDTs, SQLDelight projections, `DocumentSessionManager`, and Domain Repositories without the Compose compiler), while `app/shared` colocates `Screen`, `UiState`, `UiEvent`, `Presenter`, and `Ui` declarations inside unified feature packages (`workbench`, `tree`, `editor`, `grid`, `search`, `keyring`, `access`, `pairing`, `diagnostics`).
   - **`Screen`**: Immutable, `@Serializable` routing keys implementing `com.slack.circuit.runtime.screen.Screen` (`DocumentEditorScreen(rootId, docId)`).
   - **`UiState`**: Immutable value models implementing `com.slack.circuit.runtime.CircuitUiState`, carrying a single `eventSink: (UiEvent) -> Unit` lambda where `UiEvent` implements `com.slack.circuit.runtime.CircuitUiEvent`.
   - **`Presenter`**: Class-based implementations of `com.slack.circuit.runtime.presenter.Presenter<UiState>` (annotated with `@CircuitInject` on the class or its nested `@AssistedFactory`) whose `@Composable override fun present(): UiState` collects repository flows via `collectAsRetainedState()` / `collectAsStateWithLifecycle()`, retains local state via `retain` / `rememberRetained`, and dispatches UI events to coroutines.
   - **`Ui`**: Pure, side-effect-free top-level `@CircuitInject(Screen::class, AppScope::class) @Inject @Composable` functions accepting `(state: UiState, modifier: Modifier = Modifier)`.
   - **Composite & Overlay Mounting**: `App` wraps the UI in `CircuitCompositionLocals(graph.circuit)` and `ContentWithOverlays`. Multi-zone workbench areas (`TreeNavigatorScreen`, `EditorGridScreen`, per-tab `DocumentEditorScreen(rootId, docId)` with `key = tab.id`) mount via `CircuitContent(screen, onNavEvent = ...)` so child presenters emit standard `Navigator.goTo(...)` intents, while modals and drawers (`OmnisearchScreen`, `NetworkDiagnosticsScreen`, `RootAccessPolicyScreen`) mount via `CircuitContent` / `OverlayHost`.

3. **Dual-Tier State Ingestion & Coalescing**:
   - **Ephemeral Presence Path**: Volatile collaborator awareness (`PresenceChannel` via `EphemeralMap`) is conflated to a 16ms frame-paced flow (matching 60fps vsync), rendering carets and selections as independent sub-layouts to avoid recomposing unchanged text spans.
   - **Authoritative CRDT Path**: Document sequence mutations emit immutable snapshot flows on background dispatchers.
   - **Secondary Projection Path**: Reactive SQLite queries via SQLDelight `asFlow()` are debounced (150ms) to eliminate disk write-lock contention during typing and background sync.

4. **Non-Blocking Intent Dispatch**:
   - User inputs (typing, formatting, tree reorganization) are handled optimistically in UI buffers while dispatching asynchronous mutations to repository worker scopes.
   - The UI never executes disk writes, cryptographic operations, or Merkle tree hashing on the Compose main thread (`Dispatchers.Main`).
   - Mutations integrate seamlessly into local collaborative undo/redo stacks (`UndoGroup`).

5. **Reference-Counted Multi-Window Document Scoping**:
   - Managed by a centralized `DocumentSessionManager`.
   - Multiple tabs, split panes, or separate desktop windows viewing the same document share a single underlying `DocumentSession` (single CRDT instance and sync channel subscription).
   - When the last tab closes, a 30-second graceful eviction timer runs before releasing the session, avoiding reconnection and disk load churn when switching tabs.
