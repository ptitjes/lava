# 29. Kuilt 0.7.8 Upgrade, `kuilt-seal` Key Boxes, `kuilt-identity` Device Keys, and Persona-Ready Admission

Date: 2026-12-13
Status: Accepted
Related: [0002. Cryptographic Identity, Key Hierarchy, and Device Pairing Architecture](0002-cryptographic-identity-and-pairing.md), [0003. Kuilt Session Topology, Channel Multiplexing, and Sync Mechanics](0003-kuilt-session-topology-and-sync-channels.md), [0004. Decentralized Access Control, Group Key Encapsulation, and Revocation Architecture](0004-access-control-and-group-sharing.md), [0016. Symmetric CompositeLoom Sync Rooms, Reactive Session Observation, and Workbench Tab Synchronization](0016-direct-p2p-shared-root-sync-and-session-observation.md), [0017. Deep Device Pairing](0017-deep-device-pairing.md), [0023. Lazy Bootstrap, Onboarding Lifecycle, and Deterministic Recovery Phrase](0023-bootstrap-and-onboarding-lifecycle.md), [0027. All-Platform SQLite via AndroidX SQLite, BundledSQLiteDriver, and WasmJS OPFS Worker](0027-all-platform-sqlite-androidx-and-wasm-worker.md)
Amends: [0002. Cryptographic Identity, Key Hierarchy, and Device Pairing Architecture](0002-cryptographic-identity-and-pairing.md), [0003. Kuilt Session Topology, Channel Multiplexing, and Sync Mechanics](0003-kuilt-session-topology-and-sync-channels.md), [0004. Decentralized Access Control, Group Key Encapsulation, and Revocation Architecture](0004-access-control-and-group-sharing.md), [0016. Symmetric CompositeLoom Sync Rooms, Reactive Session Observation, and Workbench Tab Synchronization](0016-direct-p2p-shared-root-sync-and-session-observation.md)

## Context

Lava currently pins Kuilt at `0.7.3`. Upgrading to Kuilt `0.7.8` brings three new core modules—`kuilt-identity`, `kuilt-seal`, and `kuilt-store`—and integrates `DeviceKeyStore` and `HostAdmission` directly into `kuilt-session` (replacing `ResumeToken` with signed key-bound `Hello` proofs, changing `SeamRoomFactory.adopt` to take `AdoptRole`, tightening `MuxSeam` and `DeliveryPolicy` contracts, requiring an owner `CoroutineScope` in `kuilt-nearby`, and introducing a relay CBOR wire break).

At the same time, reviewing `core-identity` and `core-sync` surfaced concrete cryptographic and lifecycle issues that Kuilt `0.7.8` directly addresses:

1. **Duplicated, Unhardened Key-Box Crypto**: `KeyManagementService.kt` and `Access.kt` duplicate raw X25519 ECDH fed directly into AES-256-GCM without HKDF, draw nonces and secrets (including `PersonalSyncSecret`) from non-cryptographic `kotlin.random.Random`, and omit `rootId` and `Key Epoch` from associated data (AAD).
2. **Plaintext Device Signing Keys & Latent Enrollment Bugs**: `IdentityStore` persists `deviceSigningPrivateKeyHex` in plaintext inside `identity/self.json`, `importDelegatedIdentity` regenerates a fresh `DeviceKeyPair` after verifying the incoming `DeviceCertificate` (causing stored keys to mismatch the signed certificate) and writes a dummy 32-zero-byte `masterPrivateKey` on secondary devices, and `AccessPolicyStore.grantAccess` generates placeholder `DeviceKeyPair`s rather than sealing to verified collaborator device keys.
3. **Three Curves Across KMP Targets**: Maintaining Ed25519, X25519, and P-256 (introduced by Kuilt `0.7.8`) adds unnecessary cryptographic surface and browser WebCrypto friction.
4. **Anticipating Kuilt Personas (`main`, post-`0.7.8`)**: Active post-`0.7.8` development on `tractat-us/kuilt` `main` introduces **Personas** (`PersonaId`, `PersonaStore`, `PersonaGraph`, `PersonaDeviceKey`, `PersonaSealingKey`, `RecordedRecovery.P256`, `ActAs.Persona`, `AdmissionRequest.persona`, `Member.persona`, `GrantSubject.Persona`, and `kuilt/revocations v1`). Once released (expected `0.7.9`/`0.8.0`), Kuilt's room handshake itself will cryptographically prove a device's `PersonaId` to hosts, solving cross-user multi-device admission cleanly without custom cert-exchange workarounds.

Because Lava is pre-release and Kuilt `0.7.8` already breaks room wire compatibility, this upgrade takes a **clean break** (no legacy on-disk vault or wire migration shims).

## Decisions

```mermaid
flowchart TD
    UM[User Master Identity<br/>Ed25519 + BIP-39 Recovery Phrase] -->|signs| Cert[DeviceCertificate<br/>userId + DidKey + SealPublicKey]
    DKS[DeviceKeyStore.platform<br/>OS Keystore / Keychain / WebCrypto / File] -->|holds non-exportable| DK[DeviceKey / DidKey<br/>P-256 ECDSA + signApp]
    DK -->|derives 16-hex SHA-256| RID[CRDT ReplicaId]
    DK -->|authenticates| Room[Kuilt SeamRoom<br/>AdoptRole + HostAdmission]
    SPK[Per-Device SealKeyPair<br/>P-256 ECDH / kuilt-seal] -->|seals with rootId+epoch AAD| EKB[EncryptedKeyBox<br/>epoch + sealedBytes]
    Cert -->|member self-publishes| RAP[RootAccessPolicy<br/>members + deviceCertificates + keyDistribution]
    DB[SqliteDurableStore<br/>lava.db] -->|kuilt-store adapter| Rev[Kuilt RevocationList]
    Rev --> Admit[RoomAdmissionPolicy<br/>Persona-Ready Seam]
    DRS[DeviceRegistryStore] --> Admit
    Admit -->|HostAdmission| Room
```

### 1. Clean Break & Three-Phase Rollout

Drop legacy X25519/Ed25519 device key formats and Kuilt `0.7.3` wire framing with no migration shims, and land the upgrade in three sequential, independently verifiable phases:

1. **Phase 1 — Kuilt `0.7.8` Foundation**: Bump Kuilt `0.7.3 → 0.7.8`, inject native `DeviceKeyStore` into `CoreGraph.Factory`, add the `SqliteDurableStore → kuilt-store DurableStore` adapter for `RevocationList`, introduce the `RoomAdmissionPolicy` seam in `LavaNetworkRoomManager` (using `AdmissionPolicy.open()` as a temporary bridge), and resolve `0.7.8` API breaks (`AdoptRole`, `MuxSeam` eager subscription and send-after-close `IllegalStateException`, `DeliveryPolicy`, `NearbyLoom` owner `CoroutineScope`).
2. **Phase 2 — `kuilt-seal` & P-256 Consolidation**: Replace custom key-box encryption with `kuilt-seal` (`SealedBox` with `rootId` + `Key Epoch` AAD), consolidate `PairingProtocol` onto P-256 + HKDF-SHA-256 (dropping X25519 completely), adopt per-device `SealKeyPair` behind a `DeviceSealingKey` boundary, and add member self-publication of `DeviceCertificate`s to `RootAccessPolicy`.
3. **Phase 3 — `kuilt-identity` Device Key Layer & Strict Personal Admission**: Replace custom device signing keys with Kuilt `DeviceKey` / `DidKey` (`signApp` / `verifyApp`), derive compact `ReplicaId`s from `DidKey`, fix `IdentityStore` delegation/nullable master key storage and `CryptographyRandom` usage, and enable strict `DeviceRegistryStore` + `RevocationList` `HostAdmission` on `Personal Sync Room`s.

### 2. Platform `DeviceKeyStore` Wiring & `SqliteDurableStore` Adapter (`kuilt-store`)

- **Native Platform Keystores**: Production platform graph builders provision Kuilt's native `DeviceKeyStore.platform(...)` and pass it into `CoreGraph.Factory`:
  - **JVM (`JvmAppGraphs`)**: `FileDeviceKeyStore` rooted inside the resolved profile directory (`<dataDir>/kuilt-identity/`), keeping multi-profile vaults isolated.
  - **Android (`AndroidAppGraphs`)**: Android Keystore via `DeviceKeyStore.platform(context, appId)`, updating `AndroidAppGraphs` to accept Android `Context` from `MainActivity`.
  - **iOS (`IosAppGraphs`)**: Apple Keychain via `DeviceKeyStore.platform(appId)`.
  - **Web (`WasmJsAppGraphs`)**: Browser WebCrypto / IndexedDB via `DeviceKeyStore.platform(appId)`.
  - **Tests**: Inject `InMemoryDeviceKeyStore` (or `kuilt-identity-test`'s `FakeKeyScheme` for fast virtual-time / `wasmJs` room tests).
- **ADR-0023 Lazy Onboarding Preservation**: `DeviceKeyStore.deviceKey()` is strictly device-scoped and independent of `User Master Identity` creation; first-launch onboarding continues to be gated solely by the absence of a persisted `User Master Identity` in `DurableStore`.
- **SQLite Adapter for `kuilt-store`**: Implement a thin (~15-line) adapter mapping Lava's `SqliteDurableStore` to `us.tractat.kuilt.store.DurableStore` so Kuilt's host-local `RevocationList.open(store)` persists crash-safely inside `lava.db` across all five KMP targets per ADR-0027—and can directly back `PersonaStore.open(durable, keys)` when Kuilt Personas ships.

### 3. Cryptographic Consolidation on Ed25519 + P-256 & `kuilt-seal` Key Boxes (Amends ADR-0002 & ADR-0004)

- **Two-Curve Standard (Drop X25519)**:
  - **Ed25519**: Used exclusively for the long-lived `User Master Identity` and deterministic 24-word BIP-39 `Recovery Phrase` derivation.
  - **P-256**: Used for all device signing (`kuilt-identity`), key encapsulation (`kuilt-seal`), and interactive pairing (`PairingProtocol` ephemeral P-256 ECDH + HKDF-SHA-256). X25519 is removed completely from `core-identity`.
- **`kuilt-seal` as Single Source of Truth**:
  - Remove duplicated `encryptKeyBox`/`decryptKeyBox` methods from `Access.kt` and route all `Encrypted Key Box` sealing/unsealing through `KeyManagementService` backed by `kuilt-seal`'s `SealedBox.seal` / `SealedBox.open` (ephemeral P-256 ECDH + HKDF-SHA-256 + CSPRNG nonces + AES-256-GCM).
  - Bind canonical associated data `associatedData = "lava:root-key:${rootId.value}:$epoch".encodeToByteArray()` on every seal/open call, preventing cross-root and cross-epoch ciphertext substitution.
  - Collapse `EncryptedKeyBox` to `(epoch: Long, sealedBytes: ByteArray)`.
- **CSPRNG Everywhere**: Replace all `kotlin.random.Random` key/secret generation (including `PersonalSyncSecret`) with `CryptographyRandom`.

### 4. Per-Device `SealKeyPair` & Member Self-Publication in `RootAccessPolicy` (Amends ADR-0004)

- **Per-Device `SealKeyPair` (Strict Compromise Isolation)**:
  - Each physical device generates and keeps its own P-256 `SealKeyPair` (`SealPrivateKey` persisted locally in PKCS #8, never exported across devices). Compromise of a single device exposes only that device's sealing key; revoking the device and rotating the `Key Epoch` immediately locks it out of all future epochs without disrupting the user's other devices.
  - Encapsulate local sealing key access behind a `DeviceSealingKey` boundary so `PersonaSealingKey` can slot in once supported by `kuilt-seal`.
- **`ContactCard` & `RootAccessPolicy` Structure**:
  - `ContactCard` carries `(userId, masterPublicKey, displayName, activeDeviceCertificates)` so inviting a collaborator supplies their verified `DeviceCertificate`s (`deviceDidKey` + `deviceSealPublicKey`) immediately.
  - `RootAccessPolicy` maintains `members` (by `userId`), `deviceCertificates` (verified `DeviceCertificate`s keyed by `DidKey`), and `keyDistribution` (keyed by `deviceDidKey`, storing one `EncryptedKeyBox` per authorized device).
  - **Member Self-Publication**: Any member in `RootAccessPolicy.members` (`Owner`, `Editor`, or `Viewer`) may publish their own `User Master Identity`-signed `DeviceCertificate`s and `SignedDeviceRevocation`s into `RootAccessPolicy` (subject to a per-user active-device cap, e.g., 32). Honest peers verify the `User Master Identity` signature on merge before accepting; role mutations and member addition/eviction remain strictly `Owner`-only.
  - When a collaborator enrolls a new personal device, an existing device forwards active `Root Content Key`s over the `Personal Sync Room`, and the new device self-publishes its `DeviceCertificate` into each `Shared Root`'s `RootAccessPolicy` so subsequent epoch rotations seal to it automatically.

### 5. `kuilt-identity` Device Key Layer, Compact Derived `ReplicaId`, & `IdentityStore` Hardening (Amends ADR-0002)

- **Kuilt `DeviceKey` / `DidKey` as Device Signing Identity**:
  - Replace `DeviceKeyPair`'s Ed25519 signing half with Kuilt's `DeviceKey` from `DeviceKeyStore.deviceKey()`, identified by its W3C `DidKey` (`did:key:zDn…`, realizing ADR-0002's Stage 2 `did:key` trajectory).
  - Sign and verify device-authored payloads exclusively via `DeviceKey.signApp(context, data)` and `DidKey.verifyApp(context, data, signature)` using versioned domain contexts (e.g., `"lava.commit.v1"`, `"lava.pairing.v1"`), preventing cross-protocol signature confusion with Kuilt session handshakes.
  - Update `DeviceCertificatePayload` to bind `(userId, deviceDidKey: String, deviceSealPublicKey: ByteArray, issuedAt: Long)` signed by the `User Master Identity`.
- **Compact Derived `ReplicaId` vs Ephemeral `PeerId`**:
  - Derive the device's CRDT `ReplicaId` deterministically from the first 16 lowercase hex characters of `SHA-256(didKey.value)` (64-bit collision resistance without repeating 58-byte `did:key` strings in every `Fugue` CRDT dot).
  - Keep transport `PeerId` ephemeral / session-suffixed for mDNS and mesh deduplication, aligning cleanly with Kuilt's upcoming per-room / per-hub derived `PeerId` model.
- **`IdentityStore` Hardening**:
  - Remove `deviceSigningPrivateKeyHex` from `StoredProfileIdentity` (the private signing key now lives exclusively in `DeviceKeyStore`).
  - Make `StoredProfileIdentity.masterPrivateKeyHex: String?` nullable (`null` on paired secondary devices, removing the 32-zero-byte placeholder).
  - Fix `importDelegatedIdentity` to verify that the received `DeviceCertificate` binds this device's existing `DeviceKey.didKey` and pre-generated local `SealPublicKey` rather than regenerating keys post-enrollment.

### 6. Tiered `HostAdmission` via Persona-Ready `RoomAdmissionPolicy` Seam (Amends ADR-0003 & ADR-0016)

- Encapsulate `HostAdmission` construction behind a `RoomAdmissionPolicy` seam injected into `LavaNetworkRoomManager`, isolating room lifecycle code from `DeviceRegistryStore` and `RootAccessPolicy` details:
  - **`Personal Sync Room` (`lava:user:<userId>`)**: Enforce a strict `DidKey` allowlist against `DeviceRegistryStore` (admitting only enrolled, non-revoked `DidKey`s). When a device is revoked in `DeviceRegistryStore`, immediately record its `DidKey` in Kuilt's persisted `RevocationList` so cached return `Grant`s are voided and the device falls back to `AdmissionPolicy` rejection.
  - **`Shared Root Sync Room` (`lava:root:<rootId>`)**: Use capability-gated `AdmissionPolicy.open()` backed by the epoch-rotated 256-bit `roomKey` plus host `RevocationList` for known revoked `DidKey`s, enforcing collaborator authorization at the `RootAccessPolicy` / CRDT layer. This avoids deadlocking a collaborator's newly paired device before its `DeviceCertificate` replicates to other peers on `0.7.8`.
  - **`Device Pairing` (`lava:pairing:<token>`)**: Continues to operate over an ephemeral raw `Seam` (not `SeamRoom`) and is unaffected by `HostAdmission`.

### 7. Lean `0.7.8` Scope & Forward-Compatibility Seams for Kuilt Personas (`0.7.9`/`0.8.0`)

Keep Phase 3 intentionally lean behind three explicit boundaries—`RoomAdmissionPolicy`, `DeviceIdentity`, and `DeviceSealingKey`—plus the shared `SqliteDurableStore → kuilt-store DurableStore` adapter, explicitly deferring heavier custom multi-device cert-sync and cross-user room allowlisting until Kuilt releases **Personas**:

- **`RoomAdmissionPolicy` → `ActAs.Persona` + `AdmissionRequest.persona`**: Once Kuilt exposes `ActAs.Persona(personaId, personaStore)` and proven `AdmissionRequest.persona: PersonaId?`, `Personal Sync Room` admission simplifies to `request.persona == localPersonaId` and `Shared Root Sync Room` upgrades to strict transport admission (`request.persona in rootAccessPolicy.members`) with zero new-device deadlock.
- **`DeviceRegistry` / `DeviceCertificate` / `SignedDeviceRevocation` → `PersonaStore` / `PersonaGraph`**: Kuilt's causal `PersonaGraph` (`Inception`, `Endorsement`, `Revocation`, `Retirement`, `DeviceRank`, `RecordedRecovery.P256`) and `kuilt/revocations v1` can replace Lava's custom delegation and revocation plumbing over the already-wired `kuilt-store` SQLite adapter.
- **`DeviceSealingKey` → `PersonaSealingKey`**: When `kuilt-seal` adds compressed P-256 point (`0x02`/`0x03`) support matching `PersonaSealingKey`, `KeyManagementService` can seal directly to endorsed persona device sealing keys.

## Considered Options

- **On-disk vault migration shims**: Rejected because Lava is pre-release and Kuilt `0.7.8` already introduces a breaking relay CBOR wire change; clean-slate regeneration avoids carrying dead legacy X25519/Ed25519 decoders.
- **Rotatable user-level `SealKeyPair` shared across a user's devices**: Rejected despite simpler `ContactCard` and `RootAccessPolicy` storage because stealing a single device would expose the shared decryption key across all `Shared Root`s until rotated everywhere, weakening ADR-0002's device-compromise isolation.
- **Keeping X25519 in `PairingProtocol`**: Rejected to avoid maintaining three curves across KMP/WebCrypto targets when P-256 + HKDF-SHA-256 provides equivalent security with cleaner platform uniformity.
- **Custom SQLite-backed `DeviceKeyStore`**: Rejected because it sacrifices hardware/OS keystore protection (Android Keystore, Apple Keychain, WebCrypto/IndexedDB) just to avoid passing Android `Context` into `AndroidAppGraphs`.
- **Kuilt native file/IndexedDB `DurableStore` or in-memory `RevocationList`**: Rejected because native stores split persistence outside `lava.db` (contrary to ADR-0027), while an in-memory `RevocationList` risks accepting stale `Grant`s across restarts if device clocks shift.
- **Strict `DidKey` allowlist on `Shared Root Sync Room`s in `0.7.8`**: Rejected because `0.7.8` `AdmissionRequest` lacks a proven user/persona identity, causing newly paired collaborator devices to deadlock until another device replicates their `DeviceCertificate`; Kuilt Personas (`AdmissionRequest.persona`) solves this natively.
- **Owner-only `DeviceCertificate` updates in `RootAccessPolicy`**: Rejected because replacing or adding a personal device would lock a collaborator out of future epochs across every `Shared Root` until each Root's `Owner` manually re-imported their `ContactCard`.
- **Decoupled random `ReplicaId` or raw 58-byte `DidKey` as `ReplicaId`**: Rejected—random IDs weaken traceability to device keys, while raw 58-byte `did:key` strings bloat every `Fugue` CRDT dot; a 16-hex `SHA-256(DidKey)` prefix balances determinism and compactness.
- **Full custom `0.7.8` delegation stack ignoring Kuilt Personas, or single atomic PR**: Rejected to avoid building throwaway machinery right before Kuilt Personas lands and to keep each upgrade phase small, reviewable, and bisect-friendly.

## Consequences

- **Positive**: Eliminates unhardened raw-ECDH/non-CSPRNG key-box crypto and duplicate sealing implementations; moves device signing keys out of plaintext JSON into OS/hardware keystores across all platforms; fixes the `importDelegatedIdentity` key-mismatch and dummy master-key bugs; preserves strict single-device compromise isolation via per-device `SealKeyPair`s; consolidates `core-identity` onto Ed25519 + P-256; keeps all durable Kuilt metadata inside `lava.db`; establishes clean, low-churn seams for Kuilt's upcoming Personas release.
- **Negative**: Existing pre-release `lava.db` vaults and `0.7.3` peers are incompatible and must be wiped/re-onboarded; `AndroidAppGraphs` signature expands to accept Android `Context` for Keystore access; `Shared Root Sync Room` transport admission remains capability-gated (`roomKey` + `RevocationList`) until Kuilt Personas lands; `RootAccessPolicy` grows slightly to store per-user verified `DeviceCertificate`s (mitigated by a per-user device cap) and per-device `EncryptedKeyBox`es.
