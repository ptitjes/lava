# UI Architecture, Circuit Presentation, and Reactive CRDT State Binding

Type: grilling
Status: resolved
Blocked by: 

## Question

How should Lava structure its presentation and UI architecture using Slack Circuit with Compose Multiplatform, and how should Circuit Presenters reactively bind to Kuilt's asynchronous CRDT state streams (`Fugue`, `MovableTree`, `EphemeralMap`) and SQLite derived projections without causing UI jank, race conditions, or memory leaks?

## Context & Objectives

To maximize responsiveness and developer velocity while minimizing cognitive friction and UI defects:
1. **Circuit Component Contracts**: Define the separation of concerns across Circuit `Screen`, `UiState`, `Presenter`, and `Ui` in a Kotlin Multiplatform context.
2. **Reactive CRDT State Ingestion**: Determine how asynchronous, high-frequency CRDT mutation events (from `kuilt-store`, `Quilter`, and `EphemeralMapTracker`) and SQLite derived projection queries (via SQLDelight `asFlow()`) are debounced, coalesced, and mapped into immutable Compose UI state models.
3. **Intent Dispatch & Mutation Pipeline**: Establish how user interactions (typing, moving nodes, changing roles) are dispatched from UI events back into Kuilt CRDT stores and projection pipelines without blocking the Compose main UI thread.
4. **Lifecycle & Resource Scoping**: Specify coroutine scope boundaries, cancellation, and resource cleanup across multi-window desktop environments and tabbed editor sessions.

## Notes from human

- Do we need an abstraction layer between Circuit Presenters and Kuilt CRDT stores?

## Answer

### 1. Decision Summary

To maximize end-user responsiveness, eliminate rendering jank, and minimize developer cognitive overhead, Lava establishes a **Domain Repository Abstraction Layer** between Slack Circuit presenters and Kuilt distributed CRDT stores. 

The architecture enforces strict unidirectional data flow (UDF) through four core pillars:
1. **Cohesive Domain Repositories**: Presenters never interact directly with raw Kuilt `Room`, `Quilter`, or `Fugue` data structures. Instead, specialized repositories (`DocumentRepository`, `TreeRepository`, `IdentityRepository`, `SearchRepository`) encapsulate concurrency dispatching, Lamport timestamping, transactional batching, and projection aggregation, exposing high-level, read-optimized `StateFlow` streams and suspending mutation APIs.
2. **Circuit Multiplatform Contracts**: Clean separation of `Screen` (navigation keys), `UiState` (immutable UI value models + event sinks), `Presenter` (composable presentation logic transforming domain flows), and `Ui` (pure declarative Compose rendering).
3. **Dual-Tier State Ingestion & Coalescing**:
   - **Ephemeral Awareness Path**: High-frequency remote cursor and selection broadcasts (`PresenceChannel`) are coalesced via frame-pacing (16ms / 60fps windows) directly into lightweight presence states to avoid full-screen invalidations.
   - **Authoritative CRDT & Projection Path**: Document sequence (`Fugue`) and tree (`MovableTree`) mutations emit immutable snapshot flows on background dispatchers, while secondary SQLite projections (SQLDelight `asFlow()`) are debounced (100–200ms) to ensure queries never contend with disk write locks during bulk sync.
4. **Reference-Counted Session Scoping**: Coroutine scopes and active sync room channels are managed by a centralized, reference-counted `DocumentSessionManager`. Multiple desktop windows or split tabs viewing the same document share a single underlying CRDT session, preventing redundant network connections and memory leaks while enabling graceful 30-second cache retention upon tab closure.

---

### 2. Architectural Boundary: The Domain Repository Layer

#### 2.1 Analysis of the Abstraction Layer
Directly coupling Circuit Presenters to Kuilt stores produces severe architectural degradation:
- **Duplication & Brittleness**: Every presenter would have to manage coroutine dispatchers, transaction locks, Lamport clocks, cryptographic key encryptions, and anti-entropy retries.
- **Testing Impedance**: Testing a presenter would require spinning up full Kuilt distributed network actors and in-memory CRDT topologies, drastically slowing test execution and developer throughput.
- **Uncontrolled Main-Thread Work**: Invoking CRDT mutations or signature verification directly inside composable presenters risks accidental execution on the Compose UI thread, causing dropped frames.

Conversely, deep 8-layer Clean Architecture hierarchies (Presenters $\to$ UseCases $\to$ Interactors $\to$ Gateways) introduce massive boilerplate without practical benefit. 

**The Optimal Solution**: A focused suite of **Domain Repositories** residing in `core`:
```
┌────────────────────────────────────────────────────────┐
│                   Compose Multiplatform                │
│                 (Circuit Presenter & Ui)               │
└───────────────────────────▲────────────────────────────┘
                            │ UiState / UiEvent
┌───────────────────────────┴────────────────────────────┐
│                    Domain Repositories                 │
│  (DocumentRepository, TreeRepository, SearchRepository)│
└─────────────▲─────────────────────────────▲────────────┘
              │ StateFlow / suspend         │ Flow (SQLDelight)
┌─────────────┴─────────────┐ ┌─────────────┴────────────┐
│    Kuilt Extension Stores │ │   SQLite Derived Sink    │
│ (kuilt-ext-rich-text/tree)│ │ (FTS5 / Quad Store Index)│
└───────────────────────────┘ └──────────────────────────┘
```

#### 2.2 Repository Responsibilities
- **`DocumentRepository`**: Manages active `DocumentSession` instances, optimistic local keystroke application, collaborative undo/redo stacks, and Kuilt room channel replication.
- **`TreeRepository`**: Manages `kuilt-ext-tree` (`MovableTree` + metadata `LWWMap`), cycle validation, path alias resolution, and pinned offline state.
- **`IdentityRepository`**: Manages device keys, peer keyring contacts, and QR pairing sessions.
- **`SearchRepository`**: Manages reactive SQLite full-text (FTS5) queries, Linked Data quad lookups, and backlink aggregations.

---

### 3. Circuit Component Contracts

Circuit components maintain strict immutability and compile-time type safety across all KMP targets:

#### 3.1 Screen
Screens are immutable, serializable value objects identifying destinations and holding minimal routing parameters:
```kotlin
@Parcelize
data class DocumentEditorScreen(
    val rootId: String,
    val docId: String,
    val initialFragment: String? = null
) : Screen
```

#### 3.2 UiState and UiEvent
UiState is an immutable data class containing state fields and a single `eventSink` lambda. Events are typed sealed interfaces capturing user intents:
```kotlin
data class DocumentEditorUiState(
    val title: String,
    val content: EditorContentState,
    val presence: Map<String, CollaboratorPresence>,
    val canUndo: Boolean,
    val canRedo: Boolean,
    val syncStatus: SyncState,
    val eventSink: (DocumentEditorUiEvent) -> Unit
) : CircuitUiState

sealed interface DocumentEditorUiEvent : CircuitUiEvent {
    data class InsertText(val offset: Int, val text: String) : DocumentEditorUiEvent
    data class DeleteRange(val start: Int, val end: Int) : DocumentEditorUiEvent
    data class FormatRange(val start: Int, val end: Int, val style: String, val value: String?) : DocumentEditorUiEvent
    data class UpdateCaret(val offset: Int, val selectionEnd: Int?) : DocumentEditorUiEvent
    object Undo : DocumentEditorUiEvent
    object Redo : DocumentEditorUiEvent
    object CloseDocument : DocumentEditorUiEvent
}
```

#### 3.3 Presenter
Presenters implement Circuit's `Presenter<UiState>` interface where `present()` is `@Composable`. They collect repository flows, manage local UI transient state (such as format popovers or IME buffers), and route events to background workers:
```kotlin
class DocumentEditorPresenter(
    private val screen: DocumentEditorScreen,
    private val documentRepository: DocumentRepository,
    private val navigator: Navigator
) : Presenter<DocumentEditorUiState> {

    @Composable
    override fun present(): DocumentEditorUiState {
        val session = remember(screen.docId) { 
            documentRepository.acquireSession(screen.rootId, screen.docId) 
        }
        DisposableEffect(session) {
            onDispose { session.release() }
        }

        val coroutineScope = rememberCoroutineScope()
        val documentSnapshot by session.snapshotFlow.collectAsStateWithLifecycle()
        val presenceMap by session.presenceFlow.collectAsStateWithLifecycle()
        val undoState by session.undoStateFlow.collectAsStateWithLifecycle()
        val syncStatus by session.syncStatusFlow.collectAsStateWithLifecycle()

        return DocumentEditorUiState(
            title = documentSnapshot.title,
            content = documentSnapshot.toEditorContent(),
            presence = presenceMap,
            canUndo = undoState.canUndo,
            canRedo = undoState.canRedo,
            syncStatus = syncStatus,
            eventSink = { event ->
                when (event) {
                    is DocumentEditorUiEvent.InsertText -> coroutineScope.launch {
                        session.insertText(event.offset, event.text)
                    }
                    is DocumentEditorUiEvent.DeleteRange -> coroutineScope.launch {
                        session.deleteRange(event.start, event.end)
                    }
                    is DocumentEditorUiEvent.FormatRange -> coroutineScope.launch {
                        session.formatRange(event.start, event.end, event.style, event.value)
                    }
                    is DocumentEditorUiEvent.UpdateCaret -> {
                        session.broadcastCaret(event.offset, event.selectionEnd)
                    }
                    DocumentEditorUiEvent.Undo -> coroutineScope.launch { session.undo() }
                    DocumentEditorUiEvent.Redo -> coroutineScope.launch { session.redo() }
                    DocumentEditorUiEvent.CloseDocument -> navigator.pop()
                }
            }
        )
    }
}
```

#### 3.4 Declarative UI
The UI is a pure composable function devoid of side-effects or business logic:
```kotlin
@Composable
fun DocumentEditorUi(state: DocumentEditorUiState, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxSize()) {
        EditorToolbar(
            title = state.title,
            canUndo = state.canUndo,
            canRedo = state.canRedo,
            syncStatus = state.syncStatus,
            onUndo = { state.eventSink(DocumentEditorUiEvent.Undo) },
            onRedo = { state.eventSink(DocumentEditorUiEvent.Redo) }
        )
        CollaboratorAvatarRoster(collaborators = state.presence.values)
        RichTextEditorSurface(
            content = state.content,
            remotePresence = state.presence,
            onTextChange = { offset, text -> 
                state.eventSink(DocumentEditorUiEvent.InsertText(offset, text)) 
            },
            onCaretMove = { offset, selEnd -> 
                state.eventSink(DocumentEditorUiEvent.UpdateCaret(offset, selEnd)) 
            }
        )
    }
}
```

---

### 4. Reactive State Ingestion & Coalescing Pipeline

Distributed peer-to-peer editing produces heterogeneous event frequencies:
- User typing & remote document edits: 10–50 events/sec.
- Remote collaborator presence (mouse movements, carets): up to 60 events/sec per active peer.
- SQLite derived projections: bulk batch updates during initial sync.

To guarantee steady 60/120 fps UI rendering and prevent recomposition thrashing, state ingestion is decoupled into three distinct pipelines:

```
[Kuilt Network / Room] ──► PresenceChannel ──► Conflated/Frame-Paced (16ms) ──► presenceFlow (StateFlow)
                       ──► ContentChannel  ──► Fugue Tree Merge (Default)   ──► snapshotFlow (StateFlow)
                                                    │
                                            Projector Pipeline
                                                    │
                                                    ▼
                                            SQLite / SQLDelight ──► Debounced (150ms) ──► projectionFlow
```

#### 4.1 Ephemeral Presence Frame-Pacing
`EphemeralMapTracker` broadcasts volatile presence events. Instead of triggering a recomposition on every raw packet:
- Remote updates are received on `Dispatchers.Default` and written to an internal thread-safe map.
- A frame-paced flow samples or conflates updates every 16ms (aligning with display vsync).
- Individual remote carets are rendered as independent Compose sub-layouts or drawing overlays to avoid recomposing unchanged text spans.

#### 4.2 Authoritative Document Snapshots
Incoming `Fugue` operations from remote peers are causally merged inside `kuilt-ext-rich-text` on background threads. When an operation batch completes:
- The updated sequence and anchor topology are converted to an immutable `DocumentSnapshot`.
- The snapshot is emitted via `MutableStateFlow.value = newSnapshot`.
- `collectAsStateWithLifecycle()` ensures that inactive windows or backgrounded tabs pause flow collection, eliminating wasted CPU cycles.

#### 4.3 SQLite Projection Query Ingestion
Secondary projections (FTS5 search results, backlinks, and graph quads) emit via SQLDelight's reactive query extensions:
- Queries use `.asFlow().mapToList(Dispatchers.IO)`.
- Global search queries are throttled with `.debounce(150.milliseconds)` and `.distinctUntilChanged()`, ensuring the UI does not trigger disk query churn while the user is rapidly typing in the search bar.

---

### 5. Intent Dispatch & Mutation Engine

All mutations follow a non-blocking, optimistic dispatch path:

1. **Optimistic Local Reflection**:
   When the user types a character:
   - The local editor UI immediately advances its internal caret and updates the visual buffer.
   - Concurrently, `eventSink(InsertText)` dispatches the operation to the session's background coroutine scope.
2. **Off-Main-Thread Execution**:
   - `DocumentSession.insertText()` executes on `Dispatchers.Default`.
   - The operation generates a Lamport timestamp, inserts the character into the local `Fugue` tree, records an inverse operation into the local `UndoStack` (`UndoGroup`), and writes the mutation to `kuilt-store`.
   - The operation is framed into a Kuilt packet and enqueued for broadcast across the `ContentChannel`.
3. **No Rollback Conflicts**:
   Because Kuilt's `Fugue` and `MovableTree` are deterministic CRDTs, local operations are never rolled back or rejected. If concurrent remote operations arrive, Fugue's non-interleaving merge mechanics integrate them deterministically, updating the snapshot without disruptive UI flicker.

---

### 6. Multi-Window Lifecycle and Resource Scoping

Desktop power users routinely operate with multiple windows, split editors, and dozens of open tabs. Unmanaged coroutines or duplicate CRDT subscriptions create severe memory and connection leaks.

Lava implements a hierarchical, reference-counted scoping architecture:

```
ApplicationScope (Singleton)
 ├── Kuilt Node, Peer Keyring, SQLite Connection Pool
 └── DocumentSessionManager (Reference-Counted Session Registry)
      │
      ├── WindowScope (Desktop Window A)
      │    └── Circuit Navigator & Shell State
      │         ├── Tab 1: DocumentSession(docId="X") [Ref count = 2]
      │         └── Tab 2: DocumentSession(docId="Y") [Ref count = 1]
      │
      └── WindowScope (Desktop Window B)
           └── Circuit Navigator & Shell State
                └── Tab 1: DocumentSession(docId="X") [Ref count = 2]
```

#### 6.1 Scoping Hierarchy
1. **`ApplicationScope`**:
   - Outlives all windows; hosts global database connections, background peer discovery, and the active peer keyring.
2. **`WindowScope`**:
   - Created per OS desktop window; tracks window geometry, active tool windows, and the window-level Circuit navigator stack.
3. **`DocumentSession` (Managed by `DocumentSessionManager`)**:
   - Centralized registry maintaining live `DocumentSession` instances.
   - **Reference Counting**: When Tab 1 in Window A opens `docId="X"`, it calls `acquireSession("X")` (ref count = 1). When Window B opens `docId="X"` in a split view, it acquires the same session (ref count = 2). Both presenters collect the same underlying `snapshotFlow` and `presenceFlow`.
   - **Graceful Eviction**: When a tab is closed, `release()` decrements the ref count. When ref count reaches 0, the session enters an eviction grace period (30 seconds). If re-opened within 30 seconds (e.g., user re-opening a tab or undoing a close), the session resumes instantaneously without re-reading the CRDT snapshot from disk or re-authenticating the Kuilt sync channel. After 30 seconds, the channel disconnects and in-memory caches are garbage collected.

---

### 7. Trade-Off and Utility Evaluation

| Criterion | Direct Presenter-to-Store (Rejected) | Domain Repository + Circuit UDF (Selected) | Net Utility Gain |
| :--- | :--- | :--- | :--- |
| **UI Frame Stability** | High risk of main-thread disk I/O and crypto pauses | Complete off-main-thread execution; frame-paced presence | Eliminates frame drops; consistent 60/120fps authoring |
| **Developer Velocity** | High boilerplate; presenters handle distributed mechanics | Clean separation; presenters focus purely on UI state mapping | Accelerates feature delivery; simplifies unit testing with fakes |
| **Memory & Concurrency** | Redundant CRDT instances in split panes / multi-windows | Reference-counted singletons per open document | Minimizes RAM usage; eliminates split-view synchronization anomalies |
| **Architectural Purity** | Tight coupling to Kuilt library internals | Decoupled contracts; Kuilt internals isolated in repositories | Low-cost future evolution; seamless support for mobile/desktop |
