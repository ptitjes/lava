# 03: Live Shared Root Hosting, Joining, & Durable Room Persistence

**What to build:** Workspace owners can share any `Root` from `TreeNavigator` by opening the `Sharing Dialog` (`RootAccessPolicyScreen`), which idempotently starts hosting a live `Sync Room` via `SyncRepository.hostSharedRoot(rootId)`, marks the root as `isShared = true` in `DurableStore`, displays the live `Root Invite URI` (`lava:root?...`), and copies it to the system clipboard when clicking **"Copy Invite Link"**. Collaborators on another instance can click **"Join Shared Root"** in `TreeNavigator` and submit the `Root Invite URI`, which invokes `SyncRepository.joinSharedRoot(invite)` to mount the `Shared Root` locally with `isShared = true`, persist the `RootInviteState` in `DurableStore`, dial the host's `Peer Host Endpoint`, and immediately synchronize the folder and document hierarchy over the live `Sync Room`—automatically resuming hosted and joined `Shared Root` rooms across restarts and **"Force Anti-Entropy Resync"**.

**Blocked by:** 01: Workbench ↔ EditorGrid Bidirectional Tab Synchronization & Unified Document Session Observation, 02: Embedded Desktop Peer Host Endpoint, Multi-Session WebSocket Routing, & Root Invite URIs

**Status:** resolved

- [x] `SyncRepository` exposes `hostSharedRoot(rootId: String): String` and `joinSharedRoot(invite: RootInviteState): RootItemState`, implemented in `LavaSyncRepository` using the injected `Loom`, `AccessRepository`, `TreeRepository`, and `DurableStore`.
- [x] `LavaSyncRepository.hostSharedRoot(rootId)` ensures a valid non-zero 32-byte `roomKey` (derived from the root's `RootAccessPolicy` epoch key or generated root key), marks the root as `isShared = true` in `DurableStore`, launches an idempotent background accept loop that attaches incoming peer `SeamRoom`s via `connectSharedRootRoom(rootId, room)`, and returns the live `lava:root?...` `Root Invite URI`.
- [x] `LavaSyncRepository.joinSharedRoot(invite)` creates or updates the local `Root` with `invite.rootId`, `invite.name`, and `isShared = true`, persists the `RootInviteState` in `DurableStore`, dials the host's `Peer Host Endpoint` to open a `SeamRoom`, and attaches `connectSharedRootRoom(invite.rootId, room)`.
- [x] `RootAccessPolicyPresenter` and `RootAccessPolicyUi` obtain the live `Root Invite URI` via `syncRepository.hostSharedRoot(rootId)` and write `state.inviteUri` to `LocalClipboardManager` when the user clicks **"Copy Invite Link"** (`CopyInviteUri`).
- [x] `TreeNavigatorPresenter` handles `SubmitJoinRoot` by invoking `syncRepository.joinSharedRoot(parsed)` and reflects `isShared = true` on both hosted and joined roots loaded from `DurableStore`.
- [x] On initialization and on `triggerAntiEntropyResync()` ("Force Anti-Entropy Resync" in `Network Diagnostics Drawer`), `LavaSyncRepository` automatically resumes hosting for persisted shared roots and reconnects any disconnected joined roots.
- [x] TestBalloon suites in `core` and `app/shared` verify the complete "Share Root" -> "Copy Invite Link" -> "Join Shared Root" presenter and repository workflows, `isShared` persistence across restarts, and live `MovableTree` hierarchy convergence between two peer instances.

## Resolution
- **Summary**: Implemented `LavaSyncRepository.hostSharedRoot`, `joinSharedRoot`, and `restorePersistedSharedRoots` with `SharedRootConnectionMetadata` and `isShared` manifest persistence in `DurableStore`. Wired `RootAccessPolicyPresenter`, `RootAccessPolicyUi` (with `LocalClipboardManager`), `TreeNavigatorPresenter`, and `WorkbenchPresenter` to host and join live `SeamRoom`s over `Loom` and synchronize `MovableTree` hierarchy in real time.
- **Files Modified**:
  - `kuilt-ext/kuilt-ext-tree/src/DurableStore.kt`
  - `core/src/LavaEngine.kt`
  - `core/src/LavaRoot.kt`
  - `core/src/TreeReplicator.kt`
  - `core/src/PresenceChannel.kt`
  - `core/src/session/DocumentSessionManager.kt`
  - `core/src/repository/TreeRepository.kt`
  - `core/src/repository/AccessRepository.kt`
  - `core/src/repository/SyncRepository.kt`
  - `app/shared/src/ui/screens/access/RootAccessPolicyPresenter.kt`
  - `app/shared/src/ui/screens/access/RootAccessPolicyUi.kt`
  - `app/shared/src/ui/screens/tree/TreeNavigatorPresenter.kt`
  - `app/shared/src/ui/screens/workbench/WorkbenchPresenter.kt`
  - `core/test/SharedRootSyncRepositoryTest.kt`
  - `app/shared/test/ui/screens/access/RootAccessPolicyCircuitTest.kt`
- **Verification**: `SharedRootSyncRepositoryTest` and `RootAccessPolicyCircuitTest` passed with 0 failures.
