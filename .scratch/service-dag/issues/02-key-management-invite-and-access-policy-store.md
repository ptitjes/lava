# 02: Extract KeyManagementService, InviteService, and Quilted AccessPolicyStore

**What to build:** Decompose `Shared Root` access control into a dedicated `KeyManagementService` (epoch-indexed `Root Content Key` storage and X25519 `EncryptedKeyBox` sealing/unsealing), a stateless `InviteService` (`Root Invite URI` and `Pairing QR` formatting/parsing), and a `Quilted` CRDT-backed `AccessPolicyStore` that emits reactive `AccessPolicyEvent`s (including `EpochRotated`), and migrate the Root Access Policy UI to use these services directly.

**Blocked by:** 01: Extract IdentityStore, DeviceRegistryStore, and ContactStore

**Status:** ready-for-agent

- [ ] `RootAccessPolicy` is modeled as an immutable `Quilted` CRDT value type (`LWWMap` member roles, monotonically advancing active `Key Epoch`, and `EncryptedKeyBox` map) that converges associatively, commutatively, and idempotently under concurrent edits.
- [ ] `KeyManagementService` owns `Root Content Key` generation, epoch-keyed persistence in `DurableStore`, and X25519 + AEAD `EncryptedKeyBox` sealing and unsealing using keys from `IdentityStore`.
- [ ] `InviteService` provides stateless capability URI formatting and parsing for `Root Invite URI`s and `Pairing QR` payloads.
- [ ] `AccessPolicyStore` persists `Quilted` `RootAccessPolicy` states in `DurableStore`, delegates key-box operations to `KeyManagementService`, exposes reactive policy flows and permission checks, and emits `AccessPolicyEvent`s (`PolicyMutated`, `EpochRotated`) with zero reference to any sync or network service.
- [ ] The Root Access Policy presenter and its tests use `AccessPolicyStore`, `KeyManagementService`, `InviteService`, and `ContactStore` directly without injecting `SyncRepository`, while legacy `AccessRepository` delegates to the new services so existing callers stay green.
