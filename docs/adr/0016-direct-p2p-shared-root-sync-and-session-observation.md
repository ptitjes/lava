# Symmetric CompositeLoom Sync Rooms, Reactive Session Observation, and Workbench Tab Synchronization

Lava's `SyncRepository` and `IdentityRepository` establish symmetric, discovery-driven `SeamRoom` sessions (`Personal Sync Room` `lava:user:<userId>`, `Shared Root Sync Room` `lava:root:<rootId>`, and ephemeral `Device Pairing` `lava:pairing:<token>`) over a unified `CompositeLoom` using optimistic-host-then-defer (`electHost(seam.peers)` + `SeamRoomFactory.adopt`), eagerly bind `DocumentReplicator` content channels for all documents in an active `Shared Root` while keeping `PresenceChannel` scoped to open `DocumentSession`s, unify `LavaDocumentRepository` and `DocumentSession` reactive observation flows, and bidirectionally synchronize active documents between `WorkbenchScreen` and `EditorGridScreen`.

## Status

Accepted

## Context

While `ADR-0003`, `ADR-0008`, `ADR-0014`, and `ADR-0015` established the high-level architecture for Kuilt `SeamRoom` channels, `DocumentSession` reference counting, and Metro `AppGraph` composition, five concrete architectural and integration gaps remained for end-to-end multi-instance collaboration:
1. On JVM/Android, `kuilt-mdns` separates advertising/hosting (`MDNSMultiAcceptHost`) from browsing/dialing (`MDNSServiceDiscoverer` + `KtorClientLoom`), whereas `kuilt-nw` (`appleNwLoom`) provides a symmetric mesh on `weave(Rendezvous.New(pattern))`. Previous workarounds leaked sticky `HOST` vs. `JOINER` roles and manual `ws://` IP/port endpoints into `DurableStore`, `Root Invite URI`s, and `DevicePairingPresenter`.
2. Personal multi-device sync, per-`Shared Root` collaboration, and 180-second `Device Pairing` handshakes needed clean, non-overlapping `Sync Room` boundaries without spawning redundant `SeamRoom`s per opened document or calling `Loom` primitives directly from UI presenters.
3. `SyncRepository.connectSharedRootRoom` only attached `DocumentReplicator` for documents already open at room-connection time, meaning documents created or opened after the room connected—or opened by a collaborator after the original author switched tabs—never synced their `Fugue` content.
4. `LavaDocumentRepository.observeDocument` and `observePresence` maintained fallback `MutableStateFlow`s separate from `DocumentSession` that never attached `DocumentSequence.addMutationListener` and never re-bound when a `PresenceChannel` connected after editor mount.
5. `EditorGridPresenter` ignored updates to `EditorGridScreen(initialRootId, initialDocId)` after initial composition, and tab changes inside `EditorGrid` did not propagate back to `WorkbenchPresenter`.

## Decisions

1. **Symmetric Discovery-to-Mesh `CompositeLoom` (No Sticky Host Roles or Endpoint URLs)**:
   - Transport discovery and connection multiplexing are encapsulated inside a single `CompositeLoom` per platform (`mdns` + WebSocket mesh on JVM/Android, `appleNwLoom` on macOS/iOS, `nearby` on Android, `in-memory` in tests).
   - The `mdns` ply (`MdnsWebSocketMeshLoom`) makes `kuilt-mdns` + `kuilt-websocket` symmetric on `weave(Rendezvous.New(pattern))`: it simultaneously advertises `(pattern.sessionName, pattern.roomKey)` via `MDNSMultiAcceptHost` and browses `MDNSServiceDiscoverer` for matching `roomKey` advertisements from other peers, dialing discovered peers via `KtorClientLoom` and deduplicating pairwise links deterministically by `PeerId`.
   - `Root Invite URI`s (`lava:root?id=<rootId>&name=<name>&key=<roomKey>`) and `Pairing QR`s (`lava:pair?r=<token>&k=<pubKey>&exp=<ttl>`) are purely capability/identity URIs with no sticky `addr=` or `peer=` fields, and `DurableStore` persists only symmetric shared root capabilities `(rootId, roomKey)` without `HOST`/`JOINER` role splits.

2. **`SyncRepository` Room Scopes, Reusable-Seam `adopt` Convergence, & Epoch Rotation**:
   - `SyncRepository` manages two persistent `SeamRoom` scopes over `SeamRoomFactory`:
     - **Personal Sync Room (`lava:user:<userId>`)**: One shared room across all of a user's enrolled devices, multiplexing `"lava:root:<rootId>:tree"` and pinned/open `"lava:doc:<docId>:content"` + `":presence"` channels across all personal roots.
     - **Shared Root Sync Room (`lava:root:<rootId>`)**: One dedicated room per `Shared Root` using `roomKey` derived from the active epoch's `Root Content Key`, multiplexing `"lava:root:<rootId>:tree"`, `"lava:root:<rootId>:policy"`, `"lava:doc:<docId>:content"`, and session-scoped `"lava:doc:<docId>:presence"`.
   - **Optimistic-Host-Then-Defer over a Non-Closing `Seam` View**: For each active room pattern, `SyncRepository` weaves a long-lived `CompositeSeam` via `loom.weave(Rendezvous.New(pattern))`, wraps it in a non-closing `Seam` view, and observes `seam.peers`. Whenever `ElectionLobby.electHost(seam.peers)` (`min(PeerId)`) changes, `SyncRepository` adopts (or re-adopts on role change) a `SeamRoom` via `SeamRoomFactory.adopt(seamView, role = if (electedHost == selfId) Host else Joiner)` and binds the room's channels without tearing down underlying transport links.
   - **Ephemeral Device Pairing via `IdentityRepository` / `SyncRepository`**: The 180-second `lava:pairing:<token>` transport lifecycle lives in `IdentityRepository` / `SyncRepository` over the unified `Loom`, keeping `DevicePairingPresenter` free of direct `Loom`/`Seam` orchestration.
   - **Key Epoch Rotation (`rotateSharedRootEpoch`)**: When a collaborator is revoked and the `Key Epoch` advances ($e \rightarrow e+1$), `SyncRepository` broadcasts the updated `Root Access Policy` (containing the new epoch's `Encrypted Key Box`es for remaining members) on `"lava:root:<rootId>:policy"` in the current room before tearing down that room and weaving a new `Shared Root Sync Room` with the new epoch's `roomKey`.

3. **Active Shared Root Content Binding vs Session-Scoped Presence**:
   - `LavaEngine` supports multiple active `Room`s per `rootId` and `docId` so multiple collaborators or reconnecting peers can sync concurrently.
   - Within an active `Shared Root` `Sync Room`, `LavaEngine` eagerly attaches `DocumentReplicator` (`"lava:doc:<docId>:content"`) for all existing, newly created, and remotely discovered `DocRef`s in that root (as well as on `openDocument(docId, rootId)`), persisting merged remote `DocumentSequence` states to `DurableStore` and queueing FTS5/Quad projections.
   - `PresenceChannel` (`"lava:doc:<docId>:presence"`) remains scoped to documents with an active `DocumentSession`, avoiding unnecessary ephemeral heartbeat traffic for closed documents.

4. **Unified `DocumentSession` & `LavaDocumentRepository` Observation**:
   - `LavaDocumentRepository.observeDocument(rootId, docId)` and `observePresence(docId)` bind directly to `DocumentSequence.addMutationListener` and reactively track `PresenceChannel` connection/disconnection events on `LavaEngine`, ensuring both local mutations and remote CRDT/presence frames always update `DocumentEditorPresenter` regardless of whether the `Sync Room` connects before or after the document is opened.

5. **Bidirectional `Workbench` ↔ `EditorGrid` Synchronization**:
   - `EditorGridPresenter` reacts to changes in `(screen.initialRootId, screen.initialDocId)` by opening or focusing the corresponding tab in the active leaf pane after workspace geometry restoration and resolving human-readable document titles (updating on tree renames).
   - Switching or closing tabs in `EditorGrid` emits navigation updates back to `WorkbenchPresenter` so breadcrumbs, status bar indicators, and the `SecondaryInspectorPanel` remain synchronized with the active editor tab.
