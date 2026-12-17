# 30. Kuilt 0.7.9 Persona Identity, Recovery Bundles, Strict Admission, and Agent Delegations

Date: 2026-12-17
Status: Accepted
Related: [0002. Cryptographic Identity, Key Hierarchy, and Device Pairing Architecture](0002-cryptographic-identity-and-pairing.md), [0004. Decentralized Access Control, Group Key Encapsulation, and Revocation Architecture](0004-access-control-and-group-sharing.md), [0014. Identity, Device Pairing, and Access Control UI Flows](0014-identity-device-pairing-and-access-control-flows.md), [0017. Deep Device Pairing](0017-deep-device-pairing.md), [0023. Lazy Bootstrap, Onboarding Lifecycle, and Deterministic Recovery Phrase](0023-bootstrap-and-onboarding-lifecycle.md), [0029. Kuilt 0.7.8 Upgrade, `kuilt-seal` Key Boxes, `kuilt-identity` Device Keys, and Persona-Ready Admission](0029-kuilt-078-identity-seal-and-room-admission.md), [0031. Priority `electLobby` Host Election, Ephemeral Rooms, and TLS Transport](0031-elect-lobby-ephemeral-rooms-and-tls-transport.md)
Amends: [0002. Cryptographic Identity, Key Hierarchy, and Device Pairing Architecture](0002-cryptographic-identity-and-pairing.md), [0004. Decentralized Access Control, Group Key Encapsulation, and Revocation Architecture](0004-access-control-and-group-sharing.md), [0017. Deep Device Pairing](0017-deep-device-pairing.md), [0023. Lazy Bootstrap, Onboarding Lifecycle, and Deterministic Recovery Phrase](0023-bootstrap-and-onboarding-lifecycle.md), [0029. Kuilt 0.7.8 Upgrade, `kuilt-seal` Key Boxes, `kuilt-identity` Device Keys, and Persona-Ready Admission](0029-kuilt-078-identity-seal-and-room-admission.md)

## Context

ADR-0029 introduced `kuilt-identity`, `kuilt-seal`, `kuilt-store`, and three forward-compatibility seams (`RoomAdmissionPolicy`, `DeviceIdentity`, `DeviceSealingKey`) on Kuilt `0.7.8` while explicitly awaiting Kuilt's Persona stack. Kuilt `0.7.9` now ships Personas (`PersonaId`, `PersonaStore`, `PersonaGraph`, `PersonaDeviceKey`, `PersonaCache`, `RecordedRecovery.P256`, `ActAs.Persona`, `AdmissionRequest.persona`, `Member.persona`, `RevocationList` v2 with `PersonaId` support, and one-hop `Delegation` / `DelegationTrust` / `PublishedRevocations`), and bumps `AdmissionProof` / `Challenge` to v2 (rejecting v1 peers).

Maintaining Lava's custom Ed25519 `User Master Identity`, `DeviceCertificate` issuance, read-only secondary-device split, and custom revocation list alongside Kuilt Personas would duplicate trust roots, curves, and verification logic. At the same time, adopting pure Kuilt Personas introduces concrete constraints that must be designed explicitly:

1. **Public `Inception` Required for Recovery**: `PersonaId` hashes the `Inception` statement (which carries the first device key and a random 32-byte `salt`), so a 24-word phrase alone can no longer reconstruct `PersonaId` offline without the non-secret ~200-byte `Inception`.
2. **`PersonaSealingKey` Not Yet Unsealable**: Kuilt `0.7.9` carries 33-byte compressed P-256 `PersonaSealingKey`s in statements, but exposes no unseal API yet and `kuilt-seal` `0.7.9` rejects compressed `0x02`/`0x03` points.
3. **Delegation Unheard Ceiling**: Kuilt's `Delegation.MAX_UNHEARD_LIFETIME_MILLIS` is 7 days; longer-lived delegations fail with `DelegationVerdict.Unrevocable` on peers that have not heard the issuer's `PublishedRevocations` via `PersonaCache.hear`.

Following ADR-0029's pre-release policy, this migration takes a **clean break** with no local vault migration shims or v1 compatibility layers.

## Decisions

```mermaid
flowchart TD
    DKS[DeviceKeyStore.platform] -->|PersonaDeviceKey| PS[PersonaStore in SqliteDurableStore]
    RP[24-Word Recovery Phrase + Inception Bundle] -->|RecordedRecovery.P256| PS
    PS -->|ActAs.Persona| Room[Kuilt SeamRoom]
    PC[PersonaCache in SqliteDurableStore] -->|HostAdmission| Admit[RoomAdmissionPolicy]
    Admit -->|verifies PersonaId + DelegationTrust| Room
    SPK[Per-Device SealKeyPair] -->|DeviceSealAnnouncement + kuilt-seal| RAP[RootAccessPolicy keyed by PersonaId]
    AG[Agent Persona] -->|Root-Scoped Delegation| Admit
```

### 1. Pure Kuilt `Persona` Identity & Single P-256 Curve (Clean Break)

- **Replace `User Master Identity` with `Persona`**: Adopt `Persona` (`PersonaId`, `PersonaGraph`) as Lava's canonical user identity in `CONTEXT.md` and `core-identity`, backed by `PersonaStore.open(PrefixedDurableStore(sqliteDurableStore), deviceKeyStore)` and `PersonaCache.open(...)`.
- **Single Curve (P-256 Everywhere)**: Remove Ed25519 (`Ed25519PublicKeyDerivation`, `UserIdentity` Ed25519 keypairs), `DeviceCertificate`s, `SignedDeviceRevocation`, Lava's duplicate `RevocationList`, and `IdentityStore`'s master-vs-read-only secondary device split.
- **All Paired Devices `DeviceRank.Trusted`**: Endorse every paired personal device as `DeviceRank.Trusted` so any of a user's devices can endorse new devices, revoke compromised devices, and issue agent delegations without rank-management friction in the UI.
- **Clean Break**: Drop legacy `0.7.8` `StoredProfileIdentity` and v1 wire formats without migration shims.

### 2. Recovery Phrase + Public `Inception` Bundle (Amends ADR-0023)

- **P-256 Recovery Commitment**: Derive a `RecordedRecovery.P256` key from the 24-word `Recovery Phrase` blinded under `Inception.salt` via `RecoveryKeySource` at `PersonaStore.mint(...)`. Recovery on a replacement device runs `endorseAsRecovery` / `revokeAsRecovery` / `retireAsRecovery`.
- **Exportable & Peer/Hub-Fetchable `Inception` Bundle**: Pair the 24 words with a small, non-secret `Inception` bundle exportable as a file/QR/text during onboarding and settings backup.
- **Lost-Bundle Fallback**: If a user loses the `Inception` file and retains only the 24 words, support both:
  - **"Export Contact's Public Persona"** in a collaborator's `Peer Keyring` (exporting cached `Inception` + latest statements from `PersonaCache` as QR/file), and
  - **Automatic Hub Lookup** from a configured `KtorHubLinkLoom` hub (ADR-0031).

### 3. `DeviceSealAnnouncement` & Slimmed `DeviceRegistryStore`

- **Temporary Sealing Boundary**: Retain per-device `SealKeyPair` (`kuilt-seal` uncompressed P-256) behind `DeviceSealingKey` until `kuilt-seal` supports `PersonaSealingKey` unsealing.
- **Signed Announcements**: Each device signs `(personaId, deviceDidKey, sealPublicKey, friendlyName)` via `PersonaDeviceKey.signApp("lava.seal-key.v1", ...)`, verified against `PersonaGraph.isValid(didKey)` / `PersonaCache`.
- **Thin `DeviceRegistryStore`**: Remove trust and revocation authority from `DeviceRegistryStore`, slimming it to a read-mostly UI metadata projection over `PersonaGraph.validKeys` plus `DeviceSealAnnouncement`s.

### 4. `PersonaGraph` User-Channel Replication & Anomaly Alerts

- **Graph Sub-Seam**: Add a dedicated `PersonaGraph` replication sub-seam on the `Personal Sync Room` `User Channel` (`lava:user:<personaId>`) that exchanges `PersonaStatement.wire` blobs and calls `personaStore.merge(personaId, incoming)`.
- **Persistent Security Banner**: Surface any `PersonaMerge.newForks` or `PersonaMerge.endorsementsNotBy(...)` as a persistent, actionable security alert banner in the workbench routing directly to Device Management (where the user can revoke rogue keys and inspect `hostsToTell`).

### 5. Self-Contained `ContactCard` & Strict `PersonaId` Admission (Amends ADR-0004 & ADR-0029)

- **Self-Contained `ContactCard`**: Encode `(personaId, compactInception, displayName, activeDeviceSealAnnouncements, rendezvousHint)` in `lava:user?...` URIs / QRs so importing a collaborator immediately pre-seeds `PersonaCache` and enables offline initial `EncryptedKeyBox` sealing.
- **Strict `RoomAdmissionPolicy`**:
  - **`Personal Sync Room` (`lava:user:<personaId>`)**: Admit iff `request.persona == localPersonaId` (and not revoked).
  - **`Shared Root Sync Room` (`lava:root:<rootId>`)**: Admit iff `request.persona` is an active member in `RootAccessPolicy` (or a validly delegated `Agent Persona`, see §6) and `revocations.notBefore(request.persona) == null`. Owners must add contacts to `RootAccessPolicy` before sharing the `Root Invite URI`, eliminating ad-hoc anonymous link admission and solving the new-device deadlock cleanly.
  - **Whole-Persona Revocation**: Revoking a collaborator in `RootAccessPolicy` calls `revocations.revoke(personaId, now)` in Kuilt `RevocationList` v2 alongside `Key Epoch` rotation, voiding all of that collaborator's devices atomically.

### 6. Root-Scoped `Agent Delegations`

- **Root-Scoped Vocabulary**: Define one-hop `DelegatedScope`s per Root (`lava:root:<rootId>:read`, `lava:root:<rootId>:edit`), capped by the delegating human's own `AccessRole` in `RootAccessPolicy`.
- **Admission & Key Sealing**: A `Shared Root Sync Room` admits an `Agent Persona` presenting a `DelegationVerdict.Valid` delegation verified via `DelegationTrust`. The delegating human seals the active `Root Content Key` to the agent's `DeviceSealAnnouncement` inside `RootAccessPolicy`. Revoking an agent publishes Kuilt `PublishedRevocations` and triggers a `Key Epoch` ratchet for forward secrecy.
- **Distinct Attribution**: Surface agents with their own `PersonaId` plus an `"acting for <Person>"` badge in presence cursors, collaborator roster (`Member.persona`), and signed commit metadata.
- **Lifetime Policy**: Default new delegations to short-lived presets (24h / 7d, within Kuilt's 7-day `MAX_UNHEARD_LIFETIME_MILLIS` ceiling) so they verify reliably offline, while allowing longer-lived delegations when the issuer gossips `PublishedRevocations` over the Shared Root / Hub.

## Considered Options

- **Hybrid identity stack (keep Ed25519 master alongside Kuilt Persona)**: Rejected because maintaining two curves, two user IDs, and custom device certificates defeats the simplification of adopting Kuilt Personas.
- **Auto-migrating existing `0.7.8` local vaults**: Rejected as unnecessary throwaway code for pre-release software given Kuilt `0.7.9`'s v2 admission wire break.
- **Exposing `DeviceRank.Trusted` vs `Ordinary` in pairing UI**: Rejected to avoid adding a two-tier personal device concept; endorsing all personal devices as `Trusted` matches user expectations while retaining revocation and fork detection.
- **Folding device names into `SettingsStore` and deleting `DeviceRegistryStore`**: Rejected in favor of a thin `DeviceRegistryStore` metadata projection over `PersonaGraph.validKeys` + `DeviceSealAnnouncement`s to keep device listing and sealing-key lookup cohesive.
- **Capability-only `Shared Root Sync Room` admission**: Rejected because `AdmissionRequest.persona` removes the `0.7.8` new-device deadlock, making strict `PersonaId` allowlisting feasible without UX regressions once contacts are added via `Peer Keyring`.
- **Minimal `ContactCard` (sealing first key box only once online)**: Rejected so owners can pre-seed `PersonaCache` and seal initial `EncryptedKeyBox`es offline when inviting a collaborator.
- **Local proxy decryption for agents (no `Root Content Key`)**: Rejected because requiring the delegating human's device to stay online blocks autonomous agent sync; sealing + epoch ratcheting keeps security uniform with human devices.

## Consequences

- **Positive**: Drops Ed25519, `DeviceCertificate`s, custom revocation lists, and primary/read-only device asymmetry; achieves strict `PersonaId` transport admission on both Personal and Shared Root Sync Rooms; enables whole-persona revocation, fork/anomaly detection, and root-scoped AI agent collaboration with clear attribution.
- **Negative**: Existing pre-release `0.7.8` vaults must be wiped/re-onboarded; offline disaster recovery now requires the public `Inception` bundle (or collaborator/hub lookup) in addition to the 24-word phrase; `ContactCard` QR codes are slightly larger (~400–600 bytes) to remain self-contained; `DeviceSealAnnouncement` remains as a lightweight bridge until `kuilt-seal` supports `PersonaSealingKey`.
