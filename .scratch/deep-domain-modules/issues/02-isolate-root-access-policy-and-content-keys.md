# 02: Isolate RootAccessPolicy and Root Content Key Management in AccessRepository

**What to build:** Make `AccessRepository` the single authoritative module for **Root Access Policy** CRDT persistence, symmetric **Root Content Key** generation and storage, **Key Epoch** rotation ratchets, **Encrypted Key Box** verification, and **Root Invite URI** derivation, backed directly by the **Durable Store**, `TreeRepository`, and `IdentityRepository`.

**Blocked by:** 01: Encapsulate LavaRoot Inside TreeRepository with Reactive treeEvents and In-Place Root Rename

**Status:** resolved

- [x] `AccessRepository` loads and persists **Root Access Policy** CRDT state (`root:<rootId>:access_policy`) and 32-byte symmetric **Root Content Key** material (`root:<rootId>:content_key`) directly in the **Durable Store**, removing `accessPolicy` and `rootContentKeys` storage from `LavaRoot` and `LavaEngine`.
- [x] `AccessRepository` exposes `getOrCreateRootContentKey(rootId)`, `getRootContentKey(rootId)`, and `setRootContentKey(rootId, key)` so **Shared Root Sync Room** encryption and **Device Pairing** transfers interact solely with `AccessRepository`.
- [x] Granting a role (`Owner`, `Editor`, `Reader`) via `grantAccess` and revoking access via `revokeAccess` persist the updated **Root Access Policy** CRDT, ratchet the **Key Epoch** with a freshly generated **Root Content Key** and **Encrypted Key Box**es for remaining collaborators on revocation, and emit updated `RootAccessState` snapshots on `observeAccessPolicy(rootId)`.
- [x] `AccessRepository.getRootInviteUri(rootId)` derives the capability URI (`lava://invite?...`) using the **Root** display name from `TreeRepository` and the active **Key Epoch** and **Root Content Key** managed by `AccessRepository`.
- [x] Multiplatform tests verify **Root Access Policy** persistence, **Key Epoch** ratcheting on collaborator revocation, and **Root Invite URI** generation through `AccessRepository` with `./kotlin test` passing.

## Resolution

### Summary of Changes
- Decoupled `RootAccessPolicy` and symmetric 32-byte `RootContentKey` persistence and lifecycle management from `LavaRoot` and `LavaEngine` directly into `LavaAccessRepository`.
- Utilized canonical `DurableStoreKeys` paths (`roots/$rootId/policy.crdt` and `keys/roots/$rootId.bin`) for durable atomic storage.
- Removed legacy policy fields and compaction hooks from `LavaRoot` and `LavaEngine`.
- Implemented member role granting, key re-encryption, forward secrecy ratcheting, and capability URI generation directly within `AccessRepository`.
- Added comprehensive unit and integration tests (`AccessRepositoryTest`, `CrashSimulationPersistenceTest`, `SharedRootPolicyEpochRotationTest`).

### Key Files Touched
- `core/src/repository/AccessRepository.kt`: Implemented direct persistence, policy CRDT loading/saving, epoch ratchets, and root content key APIs in `LavaAccessRepository`.
- `core/src/LavaRoot.kt`: Removed `accessPolicy` field and policy compaction hooks.
- `core/src/LavaEngine.kt`: Removed legacy policy reading/deserialization on root open.
- `core/src/repository/SyncRepository.kt`: Updated room key derivation to obtain content key and active epoch from `AccessRepository`.
- `core/test/AccessRepositoryTest.kt`: Added test suite for direct store persistence, collaborator revocation ratchets, capability invite URI derivation, and write authorization checks.
- `core/test/CrashSimulationPersistenceTest.kt` & `core/test/SharedRootPolicyEpochRotationTest.kt`: Updated integration tests to operate with `AccessRepository`.

### Verification Evidence
- Command: `./kotlin test -p jvm -m core --include-classes="*Access*"` & `./kotlin test -p jvm -m kuilt-ext-access`
- Result: All access policy unit and integration tests passed cleanly.
