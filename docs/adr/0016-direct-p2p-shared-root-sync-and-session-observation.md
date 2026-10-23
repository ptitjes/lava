# Direct Peer-Hosted Shared Root Sync, Reactive Session Observation, and Workbench Tab Synchronization

Lava's desktop JVM runtime embeds a direct Peer Host Endpoint (`KtorServerLoom` + optional `MDNSPeerLinkFactory` on an ephemeral port) paired with `KtorClientLoom`, delegates live `SeamRoom` hosting and joining to `SyncRepository`, eagerly binds `DocumentReplicator` content channels for all documents in an active `Shared Root` while keeping `PresenceChannel` scoped to open `DocumentSession`s, unifies `LavaDocumentRepository` and `DocumentSession` reactive observation flows, and bidirectionally synchronizes active documents between `WorkbenchScreen` and `EditorGridScreen`.

## Status

Accepted

## Context

While `ADR-0003`, `ADR-0008`, `ADR-0014`, and `ADR-0015` established the high-level architecture for Kuilt `SeamRoom` channels, `DocumentSession` reference counting, and Metro `AppGraph` composition, five concrete integration gaps remained for end-to-end multi-instance desktop collaboration:
1. On non-macOS JVM platforms where `NwPlatformLoom` is unavailable, `JvmAppGraphs.createDefaultLoom` only registered a client-only `KtorClientLoom` (`ws` ply) without an embedded WebSocket server (`KtorServerLoom` / `MDNSPeerLinkFactory`), preventing any desktop instance from hosting a `Sync Room` without an external server process.
2. `RootAccessPolicyScreen` ("Share Root") only formatted a static `lava:root?...` string without weaving a `SeamRoom` or embedding the host's `PeerId`, and `TreeNavigatorPresenter` ("Join Shared Root") only created an empty local `Root` without dialing the remote endpoint via `SyncRepository`.
3. `SyncRepository.connectSharedRootRoom` only attached `DocumentReplicator` for documents already open at room-connection time, meaning documents created or opened after the room connected—or opened by a collaborator after the original author switched tabs—never synced their `Fugue` content.
4. `LavaDocumentRepository.observeDocument` and `observePresence` maintained fallback `MutableStateFlow`s separate from `DocumentSession` that never attached `DocumentSequence.addMutationListener` and never re-bound when a `PresenceChannel` connected after editor mount.
5. `EditorGridPresenter` ignored updates to `EditorGridScreen(initialRootId, initialDocId)` after initial composition, and tab changes inside `EditorGrid` did not propagate back to `WorkbenchPresenter`.

## Decisions

1. **Direct Peer-Hosted WebSocket & mDNS Topology on Desktop JVM**:
   - Each JVM desktop instance starts an embedded Ktor WebSocket server (`KtorServerLoom`, optionally wrapped by `MDNSPeerLinkFactory` when `JmDNS` multicast is available) on an ephemeral local port (`ws://127.0.0.1:<port>/ws`) using the instance's persistent `peerId`.
   - `LavaRendezvous` encodes the host's `peerId` (`peer=<hostPeerId>`) alongside `id`, `name`, `addr`, and `key` in the `Root Invite URI` (`lava:root?id=<rootId>&name=<name>&addr=<wsUrl>&peer=<hostPeerId>&key=<roomKey>`) so the joining peer's `DynamicCompositeLoom` can construct a `WebSocketAdvertisement` whose `serverPeerId` matches the host's `KtorServerLoom.selfPeerId` without requiring an external `MuxServerLoom` relay hub.

2. **`SyncRepository`-Owned Shared Root Room Lifecycle, Multi-Accept Routing, & Durable Metadata**:
   - `SyncRepository` owns live `SeamRoom` hosting and joining for `Shared Root`s:
     - `hostSharedRoot(rootId)` idempotently marks the root as shared in `DurableStore`, registers the root for hosting on the local `Peer Host Endpoint`, launches a continuous background `SeamRoomFactory` accept loop (demuxed by session/room key so concurrent `Shared Root`s and `Device Pairing` sessions never steal connections from one another) that attaches `connectSharedRootRoom(rootId, room)` as peers connect or reconnect, and returns the live `Root Invite URI`.
     - `joinSharedRoot(invite)` creates or opens the local `Root` with `invite.rootId` and `invite.name`, persists the `RootInviteState` and `isShared = true` metadata in `DurableStore`, dials the host via `SeamRoomFactory.join(tag)`, and attaches `connectSharedRootRoom(rootId, room)`.
     - On startup and when **"Force Anti-Entropy Resync"** is triggered in `Network Diagnostics Drawer`, `SyncRepository` automatically resumes hosting for persisted shared roots and re-dials disconnected joined roots.

3. **Active Shared Root Content Binding vs Session-Scoped Presence**:
   - `LavaEngine` supports multiple active `Room`s per `rootId` and `docId` so multiple collaborators or reconnecting peers can sync concurrently.
   - Within an active `Shared Root` `Sync Room`, `LavaEngine` eagerly attaches `DocumentReplicator` (`"lava:doc:<docId>:content"`) for all existing, newly created, and remotely discovered `DocRef`s in that root (as well as on `openDocument(docId, rootId)`), persisting merged remote `DocumentSequence` states to `DurableStore` and queueing FTS5/Quad projections.
   - `PresenceChannel` (`"lava:doc:<docId>:presence"`) remains scoped to documents with an active `DocumentSession`, avoiding unnecessary ephemeral heartbeat traffic for closed documents.

4. **Unified `DocumentSession` & `LavaDocumentRepository` Observation**:
   - `LavaDocumentRepository.observeDocument(rootId, docId)` and `observePresence(docId)` bind directly to `DocumentSequence.addMutationListener` and reactively track `PresenceChannel` connection/disconnection events on `LavaEngine`, ensuring both local mutations and remote CRDT/presence frames always update `DocumentEditorPresenter` regardless of whether the `Sync Room` connects before or after the document is opened.

5. **Bidirectional `Workbench` ↔ `EditorGrid` Synchronization**:
   - `EditorGridPresenter` reacts to changes in `(screen.initialRootId, screen.initialDocId)` by opening or focusing the corresponding tab in the active leaf pane after workspace geometry restoration and resolving human-readable document titles (updating on tree renames).
   - Switching or closing tabs in `EditorGrid` emits navigation updates back to `WorkbenchPresenter` so breadcrumbs, status bar indicators, and the `SecondaryInspectorPanel` remain synchronized with the active editor tab.
