# 04: Live `Root Access Policy` Replication & `Key Epoch` Rotation (`rotateSharedRootEpoch`)

**What to build:** Multiplex a `"lava:root:<rootId>:policy"` `RoomChannel` on every `Shared Root Sync Room` and implement live `Key Epoch` rotation (`AccessRepository.revokeAccess` / `SyncRepository.rotateSharedRootEpoch`) so revoking a collaborator rotates the room's capability key and transitions remaining collaborators into a new `Shared Root Sync Room` while excluding the revoked peer.

When a workspace owner modifies collaborators or revokes a member from a `Shared Root`, `AccessRepository` and `SyncRepository` increment the `Key Epoch` ($e \rightarrow e+1$), generate a fresh `Root Content Key` and new `roomKey`, and broadcast the updated `Root Access Policy` (containing the new epoch's `Encrypted Key Box`es for remaining authorized members) over `"lava:root:<rootId>:policy"` in the currently active room. After broadcasting on the current room, the owner and remaining authorized collaborators tear down the old `Shared Root Sync Room` and weave a new `Shared Root Sync Room` under the new epoch's `roomKey`.

**Blocked by:** 02: Transport-Agnostic `Root Invite URI` & Optimistic-Host-Then-Defer `Shared Root Sync Room`

**Status:** ready-for-agent

- [ ] Every `Shared Root Sync Room` attaches a `"lava:root:<rootId>:policy"` `RoomChannel` that replicates `RootAccessPolicy` state (collaborator grants, role updates, and epoch ratchets) across connected peers.
- [ ] Calling `AccessRepository.revokeAccess(rootId, revokedUserId)` (or `SyncRepository.rotateSharedRootEpoch`) increments `activeEpoch` ($e \rightarrow e+1$), derives a new epoch-bound `roomKey`, broadcasts the updated `RootAccessPolicy` over `"lava:root:<rootId>:policy"` on the current room, and then re-weaves the local `Shared Root Sync Room` under the new `roomKey`.
- [ ] In a 3-peer `Shared Root Sync Room` (`Owner`, `Remaining Collaborator`, `Revoked Collaborator`), revoking `Revoked Collaborator` causes `Owner` and `Remaining Collaborator` to receive the policy update, transition to the new epoch's `Shared Root Sync Room`, and continue syncing tree and document mutations while `Revoked Collaborator` is excluded from subsequent edits.
