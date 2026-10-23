# End-to-End Multi-Instance Shared Root Collaboration & Editor Tab Synchronization (`shared-editing`)

Status: ready-for-agent

## Problem Statement

When launching two isolated desktop instances of Lava (`./kotlin run -m desktopApp -- --data-dir=/tmp/lava-device-1` and `--data-dir=/tmp/lava-device-2`) to share a `Root` and collaboratively edit a `Document`, five end-to-end integration gaps currently prevent real-time multi-instance collaboration:

1. **Client-Only Desktop Transport on Non-macOS JVM & Static Host Peer IDs**:
   - When Apple `Network.framework` (`NwPlatformLoom`) is unavailable (such as on Linux or Windows JVM), `JvmAppGraphs.createDefaultLoom` only registers a client-only `KtorClientLoom` (`ws` ply) because `mdnsFactory` defaults to `null` and no embedded `KtorServerLoom` (`Peer Host Endpoint`) is started. As a result, calling `loom.weave(Rendezvous.New(pattern))` fails immediately with `IllegalStateException: CompositeLoom has no active plies`.
   - Furthermore, `LavaRendezvous.createExistingRendezvous` constructs `WebSocketAdvertisement` with a hardcoded `serverPeerId = PeerId("lava-host")` instead of the host's actual `PeerId`, causing `KtorClientLoom` to reject the WebSocket handshake when dialing a real peer.
   - A single `KtorServerLoom` instance pushes all incoming WebSocket connections into a single FIFO channel and `SeamRoomFactory.host(pattern)` accepts only one connection per call, meaning reconnections, multiple collaborators, or concurrent `Shared Root` and `Device Pairing` sessions collide unless hosted sessions run a continuous accept loop demuxed by session/room key.

2. **Disconnected "Share Root" & "Join Shared Root" UI Workflows**:
   - Opening `RootAccessPolicyScreen` ("Share Root") calls `AccessRepository.getRootInviteUri(rootId)`, which formats a static string pointing to `addr=ws://127.0.0.1:8080` with a zeroed 32-byte key (`0000...`) without starting a `SeamRoom` host, embedding the host's `PeerId`, or copying the `Root Invite URI` to the system `ClipboardManager`.
   - Submitting a `lava:root?...` URI in `TreeNavigatorPresenter` ("Join Shared Root") only calls `treeRepository.createRoot(name, rootId)` to create an empty local root and discards `wsEndpoint`, `hostPeerId`, and `roomKey` without calling `SyncRepository` to join the remote `Sync Room`.
   - `LavaTreeRepository.refreshRoots()` hardcodes `isShared = false` for all roots loaded from `DurableStore`, losing `Shared Root` status and joined `Root Invite URI` metadata across restarts or anti-entropy resyncs.

3. **Missing Replication for Late-Opened & Newly Created Documents in a `Shared Root`**:
   - `LavaSyncRepository.connectSharedRootRoom` only attaches `DocumentReplicator` (`"lava:doc:<docId>:content"`) and `PresenceChannel` (`"lava:doc:<docId>:presence"`) for documents already returned by `engine.getEagerDocIds(rootId)` at the exact instant the `Sync Room` connects.
   - Any document created or opened *after* the room connects—or opened by a collaborator after the original author switched tabs—never binds its `"lava:doc:<docId>:content"` or `"lava:doc:<docId>:presence"` channels, leaving late-opened documents empty and unsynchronized.

4. **Split-Brain Observation Between `DocumentSession` and `LavaDocumentRepository`**:
   - `LavaDocumentRepository.observeDocument` and `observePresence` fall back to standalone `MutableStateFlow`s whenever `DocumentSessionManager.getSession(docId)` has not yet been acquired at the exact moment of subscription.
   - Those fallback flows never register `DocumentSequence.addMutationListener` (dropping all incoming remote `DocumentReplicator` CRDT mutations and never persisting remote merges to `DurableStore`) and only inspect `engine.getPresenceChannel(docId)` once at flow creation time (permanently emitting empty collaborator presence if the `Sync Room` connects after the editor mounts).

5. **Disconnected `Workbench` ↔ `EditorGrid` Document Selection & Tab Synchronization**:
   - Selecting a document in `TreeNavigator`, `Omnisearch`, or `Backlinks` updates `WorkbenchScreen.State.activeRootId` and `activeDocId`, which `WorkbenchUi` passes into `EditorGridScreen(initialRootId, initialDocId)`.
   - However, `EditorGridPresenter` only reads `screen.initialRootId` and `screen.initialDocId` once inside `retain { ... }` on initial composition (which is also overwritten if `WorkspaceGeometryStorage.loadGeometry()` restores a saved layout), so clicking documents in `TreeNavigator` never opens or switches tabs in `EditorGrid`.
   - Conversely, selecting or closing a tab inside `EditorGrid` does not notify `WorkbenchPresenter`, leaving the top title bar breadcrumbs, status bar, and `SecondaryInspectorPanel` out of sync with the focused editor tab.

---

## Solution

Implement the **Direct Peer-Hosted Shared Root Sync, Reactive Session Observation, and Workbench Tab Synchronization** architecture (`ADR-0016`):

1. **Embedded `Peer Host Endpoint` & Session-Demuxed `DynamicCompositeLoom` on Desktop JVM**:
   - Start an embedded Ktor WebSocket server (`Peer Host Endpoint` via `KtorServerLoom`, plus optional `MDNSPeerLinkFactory` when multicast `JmDNS` is available) on an ephemeral localhost/LAN port (`ws://127.0.0.1:<port>/ws`) inside `JvmAppGraphs.createDefaultLoom` using the profile's persistent `peerId`.
   - Demux incoming WebSocket connections and hosted sessions so concurrent `Shared Root`s, reconnecting peers, and `Device Pairing` handshakes route to their matching `SeamRoomFactory` accept loops without stealing connections from one another.
   - Extend `Root Invite URI` (`lava:root?id=<rootId>&name=<name>&addr=<wsUrl>&peer=<hostPeerId>&key=<roomKey>`) and `LavaRendezvous` to carry the host's `peerId` (`hostPeerId`) and construct `WebSocketAdvertisement` with the real host `PeerId`.

2. **`SyncRepository`-Owned `Shared Root` Hosting, Joining, & Durable Room Metadata**:
   - Expose `hostSharedRoot(rootId: String): String` and `joinSharedRoot(invite: RootInviteState): RootItemState` on `SyncRepository`.
   - When a user opens `RootAccessPolicyScreen` ("Share Root") or copies the invite link, `RootAccessPolicyPresenter` invokes `syncRepository.hostSharedRoot(rootId)` to idempotently start a continuous background `SeamRoomFactory` accept loop, mark the root as `isShared = true` in `DurableStore`, and surface the live `Root Invite URI` (with `CopyInviteUri` copying directly to the system `ClipboardManager`).
   - When a user submits a `lava:root?...` URI in `TreeNavigatorPresenter` ("Join Shared Root"), `TreeNavigatorPresenter` invokes `syncRepository.joinSharedRoot(parsed)` to create or open the local `Root` with `isShared = true`, persist the `RootInviteState` in `DurableStore`, dial the host's `Peer Host Endpoint` via `SeamRoomFactory.join(tag)`, and bind `connectSharedRootRoom(rootId, room)`.
   - On startup and when triggering **"Force Anti-Entropy Resync"** in `Network Diagnostics Drawer`, `SyncRepository` automatically resumes hosting for persisted shared roots and reconnects joined roots.

3. **Active `Shared Root` Content Replication & Session-Scoped Presence across Multiple Rooms**:
   - Upgrade `LavaEngine` to track active `Room`s per `rootId` (supporting multiple connected collaborators and peer reconnections).
   - Eagerly bind `DocumentReplicator` (`"lava:doc:<docId>:content"`) for all existing, newly created, and remotely discovered `DocRef`s in an active `Shared Root` (as well as whenever `openDocument(docId, rootId)` is called), persisting merged remote `DocumentSequence` states to `DurableStore` and queueing FTS5/Quad `Derived Projection` updates.
   - Dynamically bind and unbind `PresenceChannel` (`"lava:doc:<docId>:presence"`) across active rooms for the root as `DocumentSession`s open and close.

4. **Unified `DocumentSession` & `LavaDocumentRepository` Reactive Observation**:
   - Unify `LavaDocumentRepository.observeDocument(rootId, docId)` and `observePresence(docId)` with `DocumentSession` so observation always attaches `DocumentSequence.addMutationListener` and reactively switches across `LavaEngine`'s active `PresenceChannel`(s) for `docId`, whether the `Sync Room` connects before or after the editor mounts.

5. **Bidirectional `Workbench` ↔ `EditorGrid` Tab & Selection Synchronization**:
   - Update `EditorGridPresenter` to react to changes in `(screen.initialRootId, screen.initialDocId)` (after `WorkspaceGeometryStorage` restoration completes) by opening or focusing the matching tab in the active leaf pane and resolving human-readable document titles that update live on tree renames.
   - Emit `Navigator.goTo(DocumentEditorScreen(rootId, docId))` from `EditorGridPresenter` whenever the user switches or closes tabs in `EditorGrid` so `WorkbenchPresenter` keeps title bar breadcrumbs, navigation history, status bar indicators, and `SecondaryInspectorPanel` synchronized with the focused editor tab.

---

## User Stories

1. As a desktop user on Linux, Windows, or macOS launching Lava, I want my instance to automatically bind a local `Peer Host Endpoint` (`ws://127.0.0.1:<port>/ws`) on an ephemeral port using my persistent `peerId`, so that I can host `Shared Root` and `Device Pairing` sessions without running an external relay server or requiring macOS-only native frameworks.
2. As a workspace owner opening the `Sharing Dialog` (`RootAccessPolicyScreen`) for a `Root` in `TreeNavigator`, I want `SyncRepository.hostSharedRoot(rootId)` to idempotently start hosting a live `Sync Room` for that root and display a `Root Invite URI` (`lava:root?id=<rootId>&name=<name>&addr=<wsUrl>&peer=<hostPeerId>&key=<roomKey>`) containing my live `Peer Host Endpoint`, my `peerId`, and a valid non-zero `roomKey`, so that collaborators have a working capability link to join my root.
3. As a workspace owner clicking **"Copy Invite Link"** in `RootAccessPolicyUi`, I want the live `Root Invite URI` to be copied directly to my system clipboard (`ClipboardManager`) in addition to showing confirmation feedback, so that I can immediately paste it into another app or Lava instance.
4. As a collaborator clicking **"Join Shared Root"** in `TreeNavigator` and pasting a `lava:root?...` `Root Invite URI`, I want `TreeNavigatorPresenter` to invoke `SyncRepository.joinSharedRoot(invite)` to mount the `Shared Root` locally with `isShared = true`, dial the host's `Peer Host Endpoint` using the host's `peerId` and `roomKey`, and connect the `Sync Room` immediately.
5. As a workspace owner or collaborator, I want `TreeNavigator` to display the shared indicator (`isShared = true`) on any hosted or joined `Shared Root`, and I want that shared status and connection metadata to persist in `DurableStore` across application restarts.
6. As a workspace owner hosting multiple `Shared Root`s (or running `Device Pairing` while hosting a `Shared Root`), I want the embedded `Peer Host Endpoint` to run a continuous accept loop per hosted session and route incoming WebSocket connections to the matching session, so that multiple collaborators, reconnecting peers, and multiple shared roots never steal connections from one another.
7. As a user who restarts Lava or clicks **"Force Anti-Entropy Resync"** in `Network Diagnostics Drawer`, I want `SyncRepository` to automatically resume hosting persisted `Shared Root`s and reconnect joined `Shared Root`s, so that collaboration recovers seamlessly after a disconnect or restart.
8. As a user connected to a `Shared Root`, I want folders and documents created, renamed, or moved by a remote collaborator to appear and update in my `TreeNavigator` in real time over the `"lava:root:<rootId>:tree"` channel.
9. As a user who creates a new `Document` inside an already-connected `Shared Root` and types content into it, I want `LavaEngine` to automatically attach the `"lava:doc:<docId>:content"` `DocumentReplicator` over the active `Sync Room`, so that a collaborator who clicks that document later immediately receives its full `Fugue` content even if I have already switched tabs or closed the document.
10. As a user clicking a `Document` in `TreeNavigator`, `Omnisearch`, or `Backlinks`, I want `EditorGridPresenter` to open a new tab (or focus the existing tab) for that `(rootId, docId)` in the active leaf pane—even after saved workspace geometry has finished loading—and display the document's human-readable title rather than its raw UUID.
11. As a user renaming a `Document` in `TreeNavigator` or in `DocumentEditorUi`, I want any open tab for that document in `EditorGrid` and the breadcrumb in `IntegratedTitleBar` to reflect the updated title immediately.
12. As a user clicking a different tab or closing a tab inside `EditorGrid`, I want `EditorGridPresenter` to notify `WorkbenchPresenter` via `Navigator.goTo(DocumentEditorScreen(rootId, docId))`, so that the `IntegratedTitleBar` breadcrumbs, `StatusBar`, and `SecondaryInspectorPanel` always reflect the currently focused editor tab.
13. As two users viewing the same `Document` in a `Shared Root` across two desktop instances, I want every character insertion, deletion, `Paired Anchor` formatting change, and undo/redo operation to propagate in real time through `DocumentReplicator` -> `DocumentSequence` -> `DocumentSession` / `LavaDocumentRepository.observeDocument` -> `DocumentEditorPresenter`, regardless of whether the document was opened before or after the `Sync Room` connected.
14. As a user receiving remote document edits over `DocumentReplicator`, I want `LavaEngine` to persist the merged `DocumentSequence` snapshot/oplog to `DurableStore` and enqueue FTS5 search and `Document Quad Store` projection updates, so that remote edits survive restarts and are immediately searchable in `Omnisearch` and `SecondaryInspectorPanel`.
15. As two users with the same `Document` open in `DocumentEditorUi`, I want our live cursor offsets, text selections, and peer display names/colors to broadcast over `"lava:doc:<docId>:presence"` (`PresenceChannel`) and render in both the `Collaborator Header Roster` and `Remote Caret Overlay`, even if the `Sync Room` connected after one of the editors was already open.
16. As a user inspecting `Network Diagnostics Drawer` while collaborating on a `Shared Root`, I want to see the connected collaborator peer(s), active transport mode (`Direct P2P` / `LAN`), and replication watermarks for the live `Sync Room`.

---

## Implementation Decisions

### 1. Embedded `Peer Host Endpoint` & Multi-Session WebSocket Routing on Desktop JVM
- In `app/shared/src@jvm/di/JvmAppGraph.kt` (`JvmAppGraphs.createDefaultLoom`), always start an embedded Ktor CIO/Netty WebSocket server (`Peer Host Endpoint`) bound to `127.0.0.1` (or `0.0.0.0`) on an ephemeral port (`port = 0`) using the profile's persistent `peerId`.
- When multicast `JmDNS` is available, also register `MDNSPeerLinkFactory`; when unavailable or when hosting via `WebSocketAdvertisement`, use the embedded WebSocket server ply (`ws-host` / `mdns`) so `DynamicCompositeLoom.weave(Rendezvous.New(pattern))` always has a hosting-capable ply on Linux, Windows, and macOS JVM.
- Support multiple concurrent hosted sessions (`Shared Root`s and `Device Pairing`) and multiple incoming peer connections on the embedded `Peer Host Endpoint` by routing incoming WebSocket connections per session/room (or continuously accepting `SeamRoom` connections and dispatching them to the matching hosted session's handler) so hosting a second root or reconnecting never stalls or steals a connection from another session.
- Extend `LavaRendezvous` (`formatRootInviteUri` / `parseRootInviteUri` and `RootInviteState`) to include `hostPeerId: String` (`peer=<hostPeerId>` query parameter in `lava:root?id=<rootId>&name=<name>&addr=<wsUrl>&peer=<hostPeerId>&key=<roomKey>`).
- In `LavaRendezvous.createExistingRendezvous`, construct `WebSocketAdvertisement(urls = listOf(endpoint), serverPeerId = PeerId(hostPeerId), roomKey = roomKeyBytes)` using the parsed `hostPeerId` (falling back to `"lava-host"` only for legacy URIs that omit `peer=`).

### 2. `SyncRepository`-Owned `Shared Root` Hosting, Joining, & Durable Room Metadata
- Extend `SyncRepository` (`core/src/repository/SyncRepository.kt`) with:
  ```kotlin
  // Decision-encoding interface additions
  public interface SyncRepository {
      public suspend fun hostSharedRoot(rootId: String): String
      public suspend fun joinSharedRoot(invite: RootInviteState): RootItemState
      public suspend fun connectSharedRootRoom(rootId: String, room: Room)
      // ...existing methods...
  }
  ```
- Inject `Loom` (and local `PeerId` / `AccessRepository` / `TreeRepository` / `DurableStore`) into `LavaSyncRepository`:
  - `hostSharedRoot(rootId)` ensures a `RootAccessPolicy` (or deterministic non-zero 32-byte `roomKey`) exists for `rootId`, persists `isShared = true` in `RootManifest` (`DurableStore`), idempotently launches a continuous background accept loop that weaves `SeamRoom`s for incoming peers and attaches `connectSharedRootRoom(rootId, room)`, and returns the formatted `lava:root?...` `Root Invite URI` containing the live `Peer Host Endpoint` URL and `selfPeerId`.
  - `joinSharedRoot(invite)` creates or updates the local `Root` in `TreeRepository` with `invite.rootId`, `invite.name`, and `isShared = true`, persists the `RootInviteState` in `DurableStore`, weaves a client `SeamRoom` via `SeamRoomFactory.systemClock(loom, scope).join(tag)` using `LavaRendezvous.createExistingRendezvous(...)`, and attaches `connectSharedRootRoom(invite.rootId, room)`.
  - On startup (or when `triggerAntiEntropyResync()` is invoked), `LavaSyncRepository` inspects persisted shared/joined root metadata in `DurableStore` to resume hosting for owned shared roots and re-dial any disconnected joined roots.
- Update `RootAccessPolicyPresenter` and `RootAccessPolicyUi`:
  - Call `syncRepository.hostSharedRoot(screen.rootId)` when loading the policy screen and on `CopyInviteUri` so the displayed and copied `inviteUri` is always backed by a live hosted `Sync Room`.
  - In `RootAccessPolicyUi`, copy `state.inviteUri` to `LocalClipboardManager` when the user triggers `CopyInviteUri`.
- Update `TreeNavigatorPresenter`:
  - On `TreeNavigatorScreen.Event.SubmitJoinRoot`, parse the `lava:root?...` URI via `LavaRendezvous.parseRootInviteUri(uri)` and invoke `syncRepository.joinSharedRoot(parsed)` instead of only creating an unlinked local root.
- Update `LavaTreeRepository` and `RootManifest`:
  - Persist `isShared: Boolean` (and optional `RootInviteState` for joined roots) in `RootManifest` (`DurableStore`) and propagate `isShared` in `refreshRoots()` so `TreeNavigator` displays the shared root state across restarts.

### 3. Multi-Room `LavaEngine` Support, Eager `Shared Root` Document Content Binding, & Session-Scoped Presence
- Refactor `LavaEngine` to support multiple connected `Room`s per `rootId` and `docId` (e.g., when multiple collaborators join a hosted `Shared Root` or a peer reconnects) rather than overwriting a single `TreeReplicator` / `DocumentReplicator` / `PresenceChannel` map entry.
- When a `Room` is connected to a `Shared Root` via `connectSharedRootRoom(rootId, room)`:
  - Connect `TreeReplicator` on `"lava:root:$rootId:tree"`.
  - Eagerly connect `DocumentReplicator` on `"lava:doc:$docId:content"` for **all** documents currently in `rootId`'s tree (`getAllDocIdsInRoot(rootId)`), not only documents with an open UI tab.
  - Whenever `openDocument(docId, rootId)` is called locally, or whenever a new `DocRef` is created locally or discovered remotely via `MovableTree` replication in a `rootId` that has active `Room`(s), automatically connect `DocumentReplicator` (`"lava:doc:$docId:content"`) on those active `Room`(s).
  - Register a mutation listener on each `DocumentSequence` in `LavaEngine` so remote `DocumentReplicator` merges automatically persist to `DurableStore` (`saveDocument(docId)`) and queue FTS5 and Quad `Derived Projection` updates (`projectionManager.queueDocumentUpdate(docId, rootId, text)`).
  - Scope `PresenceChannel` (`"lava:doc:$docId:presence"`) to open `DocumentSession`s: when a `DocumentSession` is acquired for `(rootId, docId)` (or when a `Room` joins while a `DocumentSession` is already active), connect `PresenceChannel` and wire local cursor/selection updates and remote presence state flows.

### 4. Unifying `DocumentSession` and `LavaDocumentRepository` Observation
- Eliminate the disconnected fallback `documentFlows` and one-shot `presenceFlows` in `LavaDocumentRepository`:
  - `LavaDocumentRepository.observeDocument(rootId, docId)` must always attach a `DocumentSequence.addMutationListener` (or delegate through a shared per-document reactive state holder in `DocumentSessionManager` / `LavaDocumentRepository`) so both local mutations (`insertText`, `deleteText`, `replaceRange`, `setFormatting`, `removeFormatting`, `undo`, `redo`) and incoming remote `DocumentReplicator` CRDT merges immediately emit updated `DocumentState` snapshots to all collectors (including `DocumentEditorPresenter`).
  - `LavaDocumentRepository.observePresence(docId)` must reactively observe `LavaEngine`'s active `PresenceChannel`(s) for `docId` (via a `StateFlow` of active presence channels on `LavaEngine`), automatically emitting remote collaborator presence as soon as a `Sync Room` connects—even if `DocumentEditorPresenter` subscribed before the room was established.

### 5. Bidirectional `Workbench` ↔ `EditorGrid` Document Selection & Tab Synchronization
- In `EditorGridPresenter`:
  - Track whether initial `WorkspaceGeometryStorage.loadGeometry()` restoration has completed.
  - React to changes in `(screen.initialRootId, screen.initialDocId)` via `LaunchedEffect(isLoaded, screen.initialRootId, screen.initialDocId)`: when both are non-blank and do not match the currently active tab in the active leaf pane, open a new tab (or focus an existing tab for `(initialRootId, initialDocId)` in the grid) and update the active pane/tab selection.
  - Resolve human-readable document titles from `TreeRepository.observeRoots()` / `TreeRepository.observeTree(rootId)` (instead of setting `title = docId` raw UUIDs), and reactively update open tab titles whenever a document is renamed locally or remotely.
  - When the user switches tabs (`SelectTab`), closes a tab (`CloseTab`), or focuses a different pane (`FocusPane`) inside `EditorGrid`, invoke `navigator.goTo(DocumentEditorScreen(activeTab.rootId, activeTab.docId))` so `WorkbenchUi`'s `onNavEvent` forwards `SelectDocument(rootId, docId)` to `WorkbenchPresenter`, keeping breadcrumbs, navigation history, status bar, and `SecondaryInspectorPanel` synchronized.

---

## Testing Decisions

### What Makes a Good Test
- Tests verify observable external behavior across public boundaries (`AppGraph`, `Domain Repository` interfaces, and Circuit `Presenter.test` / `FakeNavigator`) rather than internal implementation details.
- Multi-peer collaboration tests run two independent peer stacks (separate `peerId`s, separate `DurableStore` / `SqlDriver` instances, and real `DynamicCompositeLoom` / `SeamRoom` connections) and assert deterministic CRDT convergence for tree hierarchy, rich-text document content, and ephemeral collaborator presence.

### Primary Testing Seams
1. **Multi-Instance `AppGraph` / `SyncRepository` P2P Seam (`core` & `app/shared`)**:
   - Instantiate two independent peer instances (using `JvmAppGraph` or `LavaEngine` + `LavaSyncRepository` + `LavaTreeRepository` + `LavaDocumentRepository` over `DynamicCompositeLoom` with embedded `Peer Host Endpoint` WebSockets).
   - Verify end-to-end: Peer 1 calls `hostSharedRoot(rootId)` to produce a `lava:root?...` `Root Invite URI`; Peer 2 parses the URI and calls `joinSharedRoot(invite)`; both peers synchronize existing and newly created documents, converge on concurrent `Fugue` text and `Peritext` formatting edits, exchange live `PresenceChannel` cursor/selection states, and persist `isShared` and merged document content across restarts.
2. **Circuit `Presenter.test` Seam (`app/shared`)**:
   - Verify `EditorGridPresenter`, `WorkbenchPresenter`, `TreeNavigatorPresenter`, and `RootAccessPolicyPresenter` via `com.slack.circuit.test` (`Presenter.test` and `FakeNavigator`):
     - Selecting a document in `TreeNavigator` updates `WorkbenchPresenter` and dynamically opens/focuses the tab with its human-readable title in `EditorGridPresenter` even after geometry restoration.
     - Switching or closing tabs in `EditorGridPresenter` emits `DocumentEditorScreen(rootId, docId)` navigation events to `WorkbenchPresenter`.
     - Opening `RootAccessPolicyPresenter` triggers `SyncRepository.hostSharedRoot(rootId)` and surfaces a live `lava:root?...` URI; submitting `SubmitJoinRoot` in `TreeNavigatorPresenter` triggers `SyncRepository.joinSharedRoot(invite)`.

### Modules Under Test
- **`core`**: Multi-room `LavaEngine` replication, `LavaSyncRepository` (`hostSharedRoot` / `joinSharedRoot` / reconnects), `LavaDocumentRepository` + `DocumentSession` unified observation, and `LavaTreeRepository` shared-root persistence.
- **`app/shared`**: Desktop JVM `Peer Host Endpoint` (`JvmAppGraphs.createDefaultLoom` + `DynamicCompositeLoom`), `RootAccessPolicyPresenter` / `TreeNavigatorPresenter` sharing flows, and `WorkbenchPresenter` ↔ `EditorGridPresenter` bidirectional tab synchronization.

### Prior Art in the Codebase
- `core/test/P2PTreeReplicationTest.kt`, `core/test/P2PDocumentReplicationTest.kt`, and `core/test/EphemeralPresenceChannelsTest.kt`: Headless multi-peer CRDT and presence convergence suites.
- `app/shared/test@jvm/PlatformCompositeLoomTest.kt` and `app/shared/test@jvm/MetroAppGraphHierarchyTest.kt`: Desktop JVM `CompositeLoom` and `JvmAppGraph` integration suites.
- `app/shared/test/ui/screens/grid/EditorGridCircuitTest.kt`, `app/shared/test/ui/screens/workbench/WorkbenchCircuitTest.kt`, `app/shared/test/ui/screens/tree/TreeNavigatorCircuitTest.kt`, and `app/shared/test/ui/screens/access/RootAccessPolicyCircuitTest.kt`: Deterministic Circuit presenter and UI test suites.

---

## Out of Scope

- External cloud relay server (`MuxServerLoom`) deployment in `:server` (Desktop collaboration uses direct peer-hosted WebSockets and optional LAN mDNS via each peer's embedded `Peer Host Endpoint`).
- Production camera QR code capture on Desktop JVM (Desktop uses the `Root Invite URI` copy/paste workflow and QR display).
- End-to-end ciphertext payload framing inside Kuilt `Room` channels beyond `Pattern.roomKey` / `Tag.roomKey` bearer authentication and `RootAccessPolicy` key-box wrapping.

---

## Further Notes

- All domain terminology adheres strictly to [`CONTEXT.md`](../../CONTEXT.md) (`Shared Root`, `Sync Room`, `Peer Host Endpoint`, `Root Invite URI`, `Root Access Policy`, `Document Session Manager`, `Document Replicator`, `Tree Replicator`, `Presence Channel`, `CompositeLoom`, `Durable Store`, `Derived Projection`, `Workbench Shell`, `Editor Grid`).
- Architectural decisions are governed by [`ADR-0003`](../../docs/adr/0003-kuilt-session-topology-and-sync-channels.md), [`ADR-0008`](../../docs/adr/0008-ui-architecture-circuit-and-crdt-state-binding.md), [`ADR-0014`](../../docs/adr/0014-identity-device-pairing-and-access-control-flows.md), [`ADR-0015`](../../docs/adr/0015-metro-di-and-multiplatform-app-graph.md), and [`ADR-0016`](../../docs/adr/0016-direct-p2p-shared-root-sync-and-session-observation.md).
