# 05: Reactive Sync Room Channel Multiplexing in SyncRepository

**What to build:** Consolidate all `TreeReplicator`, `DocumentReplicator` (**Content Channel**), and `PresenceChannel` (**Presence Channel**) lifecycle management inside `SyncRepository`. `SyncRepository` reactively observes `TreeRepository.roots`, `TreeRepository.treeEvents`, and `DocumentRepository.activeSessions` / `documentEvents` to automatically bind, broadcast, and unbind channels across active **Personal Sync Rooms** and **Shared Root Sync Rooms**, and streams **Frame-Paced Presence Flow** updates to `DocumentRepository` and active **Document Sessions**.

**Blocked by:** 04: Reactive ProjectionPipeline and Deepened SearchRepository for FTS5, Quad Store, and Watermarks

**Status:** ready-for-agent

- [ ] `SyncRepository` owns all `TreeReplicator`, `DocumentReplicator`, and `PresenceChannel` bindings across active **Personal Sync Rooms** and **Shared Root Sync Rooms**, removing all channel maps (`activeRootRooms`, `replicators`, `docReplicators`, `presenceChannels`, `docPresenceFlows`) and channel connect/disconnect methods from `LavaEngine`.
- [ ] When a **Personal Sync Room** or **Shared Root Sync Room** is active, `SyncRepository` reacts to `TreeRepository.roots` and `TreeRepository.treeEvents` (`RootOpened`, `DocRefCreated`, `PinChanged`, `NodeMutated`) by automatically attaching `TreeReplicator`s and eager `DocumentReplicator`s for enclosed or **Pinned Node** documents (`TreeRepository.getEagerDocIds(rootId)`) and broadcasting local tree mutations.
- [ ] `SyncRepository` observes `DocumentRepository.activeSessions` and `DocumentRepository.documentEvents` to automatically attach on-demand `DocumentReplicator` and `PresenceChannel` instances when a **Document Session** is acquired, broadcast local document mutations, and detach channels when the session is released (unless the document remains pinned for offline sync).
- [ ] **Frame-Paced Presence Flow** updates from active **Presence Channels** route to `DocumentRepository.observePresence(docId)` and active `DocumentSession.presence` flows without persisting ephemeral cursor state to the **Durable Store**.
- [ ] Multiplatform multi-peer convergence tests verify that **Root** creation, **Root** in-place rename, new **DocRef** creation, **Pinned Node** toggling, concurrent document editing, and live presence broadcast converge across peers through `SyncRepository` with `./kotlin test` passing.
