# 12: Replicated Root Access Policy CRDT and Key Encapsulation

**What to build:** Root owners can share an entire workspace Root with team members, assigning specific roles (Owner, Editor, Viewer), distributing symmetric Root Content Keys via secure pairwise encrypted key boxes without a central server.

**Blocked by:** 06: Document CRDT Sequence Replication over Kuilt Room, 09: Two-Tier Cryptographic Identity and Device Delegation

**Status:** resolved

- [x] `kuilt-ext-access` implements `RootAccessPolicy` CRDT in the root's metadata channel recording member public keys and assigned roles (`Owner`, `Editor`, `Viewer`).
- [x] Symmetric Root Content Key (ChaCha20-Poly1305) is encrypted for each member into a pairwise X25519 `EncryptedKeyBox`.
- [x] Adding a member updates the access policy and publishes a new key box encrypted to the member's User Master Public Key.
- [x] Authorized members can decrypt the key box and read root content, while non-members cannot decrypt content.
- [x] Multi-peer tests verify policy replication and key box decryption across invited collaborators.

## Resolution

### Summary of Changes
- Created the `kuilt-ext-access` module implementing decentralized root-level access control via a replicated `RootAccessPolicy` CRDT using `LWWMap` for member role resolution, pairwise X25519 ECDH key encapsulation with ChaCha20-Poly1305 AEAD for `EncryptedKeyBox` distribution, and deterministic multi-peer merge semantics.

### Key Files Touched
- `kuilt-ext/kuilt-ext-access/module.yaml`: Module configuration with cryptography, serialization, and Kuilt CRDT dependencies.
- `kuilt-ext/kuilt-ext-access/src/Access.kt`: Core implementation — `AccessRole` enum, `MemberPolicy`, `EncryptedKeyBox`, `RootAccessPolicy` with add/remove/update member operations, key box encryption/decryption, LWWMap-based merge, and JSON serialization.
- `kuilt-ext/kuilt-ext-access/test/RootAccessPolicyTest.kt`: 13 TestBalloon tests covering policy creation, member management, key box encryption/decryption, non-member rejection, serialization round-trip, and multi-peer convergence.
- `project.yaml`: Registered the new `kuilt-ext/kuilt-ext-access` module.

### Verification Evidence
- Command: `./kotlin test -m kuilt-ext-access`
- Result: Compilation successful across all targets (JVM, Android, WasmJs). All 13 JVM tests passed in `RootAccessPolicyTest` covering policy creation, member management, key box crypto, serialization, and multi-peer convergence. WasmJs test failures are due to missing Playwright/Chromium infrastructure (pre-existing environment issue).
