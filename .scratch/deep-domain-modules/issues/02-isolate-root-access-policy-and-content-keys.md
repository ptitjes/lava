# 02: Isolate RootAccessPolicy and Root Content Key Management in AccessRepository

**What to build:** Make `AccessRepository` the single authoritative module for **Root Access Policy** CRDT persistence, symmetric **Root Content Key** generation and storage, **Key Epoch** rotation ratchets, **Encrypted Key Box** verification, and **Root Invite URI** derivation, backed directly by the **Durable Store**, `TreeRepository`, and `IdentityRepository`.

**Blocked by:** 01: Encapsulate LavaRoot Inside TreeRepository with Reactive treeEvents and In-Place Root Rename

**Status:** ready-for-agent

- [ ] `AccessRepository` loads and persists **Root Access Policy** CRDT state (`root:<rootId>:access_policy`) and 32-byte symmetric **Root Content Key** material (`root:<rootId>:content_key`) directly in the **Durable Store**, removing `accessPolicy` and `rootContentKeys` storage from `LavaRoot` and `LavaEngine`.
- [ ] `AccessRepository` exposes `getOrCreateRootContentKey(rootId)`, `getRootContentKey(rootId)`, and `setRootContentKey(rootId, key)` so **Shared Root Sync Room** encryption and **Device Pairing** transfers interact solely with `AccessRepository`.
- [ ] Granting a role (`Owner`, `Editor`, `Reader`) via `grantAccess` and revoking access via `revokeAccess` persist the updated **Root Access Policy** CRDT, ratchet the **Key Epoch** with a freshly generated **Root Content Key** and **Encrypted Key Box**es for remaining collaborators on revocation, and emit updated `RootAccessState` snapshots on `observeAccessPolicy(rootId)`.
- [ ] `AccessRepository.getRootInviteUri(rootId)` derives the capability URI (`lava://invite?...`) using the **Root** display name from `TreeRepository` and the active **Key Epoch** and **Root Content Key** managed by `AccessRepository`.
- [ ] Multiplatform tests verify **Root Access Policy** persistence, **Key Epoch** ratcheting on collaborator revocation, and **Root Invite URI** generation through `AccessRepository` with `./kotlin test` passing.
