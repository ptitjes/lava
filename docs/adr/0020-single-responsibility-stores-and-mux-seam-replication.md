# 20. Single-Responsibility Domain Stores, Replication Services, Coordinators, and Entity-Scoped `MuxSeam` Multiplexing

Date: 2026-11-05
Status: Accepted
Amends: [0003. Kuilt Session Topology, Channel Multiplexing, and Sync Mechanics](0003-kuilt-session-topology-and-sync-channels.md), [0004. Access Control and Group Sharing](0004-access-control-and-group-sharing.md), [0016. Symmetric CompositeLoom Sync Rooms, Reactive Session Observation, and Workbench Tab Synchronization](0016-direct-p2p-shared-root-sync-and-session-observation.md), [0018. Deep Domain Modules, Reactive Projection & Sync Flows, and LavaEngine Dissolution](0018-deep-domain-modules-and-lava-engine-dissolution.md)

## Context

Following the dissolution of `LavaEngine` into five `Domain Repository` classes (`ADR-0018`), several structural and dependency defects remained in `core`:

1. **Cyclic References and Post-Construction Property Injection**: `LavaSyncRepository` injected `DocumentRepository` and `AccessRepository`, while `LavaDocumentRepository` and `LavaAccessRepository` held mutable `var syncRepository: SyncRepository? = null` references populated inside `LavaSyncRepository.init`. Similarly, `DocumentSessionManager` queried `SyncRepository.getDocumentReplicators()` and `TreeRepository` directly to resolve document types and titles.
2. **Overloaded Monolithic Repositories**:
   - `LavaSyncRepository` (1,880+ LOC) combined `CompositeLoom` room management, `TreeReplicator` lifecycle, `DocumentReplicator` lifecycle, ephemeral `PresenceChannel` routing, 150ms JSON polling for personal root discovery, shared root epoch rotation, and network diagnostics telemetry.
   - `LavaDocumentRepository` and `DocumentSessionManager` split active `Document` caching, persistence, UI session management, and presence observation across two tightly coupled classes that depended on `TreeRepository` to infer `docTypeId`.
   - `LavaTreeRepository` coupled `ReplicatedTree` CRDT persistence with UI `TreeExpansionStorage` and `SqlDriver`-backed `TreeProjection` queries (`resolveCanonicalUrl`, `resolvePathAlias`).
   - `LavaAccessRepository` mixed `RootAccessPolicy` mutations with symmetric `Root Content Key` storage, X25519 key-box cryptography, and invite URI formatting, while `RootAccessPolicy` itself remained a custom mutable class with no `Quilter` replication channel wired up.
   - `LavaIdentityRepository` combined local cryptographic keys (`UserIdentity`, `DeviceKeyPair`, `DeviceCertificate`), the enrolled `Device Registry`, the `Peer Keyring`, and `DevicePairing` handshakes.
   - `LavaSearchRepository` injected `DocumentRepository` to perform text edits for unlinked-mention conversion, breaking read-only separation between SQLite query services and authoritative CRDT stores.
3. **Fragmented Per-Protocol `Room.channel` Namespaces**: Allocating separate top-level `Room.channel` identifiers per aspect (`:tree`, `:policy`, `:content`, `:presence`) scattered related entity streams across unrelated channel views instead of grouping each logical entity (`user`, `root`, `doc`) onto a single `Room.channel` multiplexed with Kuilt's 1-byte `MuxSeam`.

## Decision

### 1. Strict Directed Acyclic Graph (DAG) of Stores, Replication Services, and Coordinators

The five monolithic `*Repository` interfaces are replaced by three strictly layered architectural roles with downward-only constructor dependencies and zero mutable back-references:

```mermaid
flowchart TD
    subgraph UI Layer
        UI[Circuit Presenters]
        DSess[DocumentSession]
    end

    subgraph Coordination & Telemetry Layer
        SC[SyncCoordinator]
        DPC[DevicePairingCoordinator]
        NDS[NetworkDiagnosticsService]
        PP[ProjectionPipeline]
    end

    subgraph Network & Replication Layer
        NRM[NetworkRoomManager]
        URS[UserCatalogReplicationService]
        TRS[TreeReplicationService]
        APRS[AccessPolicyReplicationService]
        DRS[DocumentReplicationService]
        PS[PresenceService]
    end

    subgraph Domain Store & Crypto Layer
        TS[TreeStore]
        TVS[TreeViewStateStore]
        DS[DocumentStore]
        APS[AccessPolicyStore]
        KMS[KeyManagementService]
        IS[IdentityStore]
        DRS_Store[DeviceRegistryStore]
        CS[ContactStore]
        SQS[SearchQueryService]
        INV[InviteService]
    end

    UI --> TS
    UI --> TVS
    UI --> DSess
    UI --> APS
    UI --> IS
    UI --> DRS_Store
    UI --> CS
    UI --> SQS
    UI --> INV
    UI --> DPC
    UI --> NDS

    DSess --> DS
    DSess --> PS

    SC --> NRM
    SC --> URS
    SC --> TRS
    SC --> APRS
    SC --> DRS
    SC --> PS
    SC --> TS
    SC --> DS
    SC --> APS
    SC --> KMS
    SC --> IS
    SC --> DRS_Store
    SC --> CS

    NDS --> NRM
    DPC --> NRM
    DPC --> IS
    DPC --> DRS_Store

    URS --> TS
    URS --> DRS_Store
    URS --> CS
    TRS --> TS
    APRS --> APS
    DRS --> DS
    APS --> KMS
    KMS --> IS

    PP --> TS
    PP --> DS
```

1. **Domain Stores & Crypto Services (Zero Network Awareness)**:
   - **`DocumentStore`**: Depends *only* on `DurableStore` (and `ReplicaId`). Persists `docTypeId` in `docs/<docId>/meta.json` alongside `content.crdt`, `content.txt`, and `frontier.clock`. Owns all live `Document<S, R, E>` instances via reference-counted leases (with a 30-second eviction grace period) shared between `DocumentSession` and `DocumentReplicationService`. Automatically persists to `DurableStore` and emits `DocumentChangeEvent`s on any local `edit` or remote `piece` mutation.
   - **`DocumentSession`**: Lightweight UI-facing editing coordinator over a leased `Document<S, R, E>` from `DocumentStore` and `PresenceService`, resolving collaborator `CaretAnchor`s against the document's `Rope`. Document titles and tree node renames live exclusively in `TreeStore`.
   - **`TreeStore`**: Depends *only* on `DurableStore`. Owns `ReplicatedTree` CRDTs, `RootManifest`s (`Personal Root Catalog`), and `Pinned Node` state, emitting `TreeChangeEvent`s.
   - **`TreeViewStateStore`**: Owns local UI `Expansion State` for folders and roots.
   - **`AccessPolicyStore`**: Owns `RootAccessPolicyCrdt` (`Quilted<RootAccessPolicyCrdt>`) persistence and reactive state flows, delegating key boxing/unboxing to `KeyManagementService` and emitting `AccessPolicyEvent`s (including `EpochRotated`).
   - **`KeyManagementService`**: Owns `Root Content Key` storage (`keys/roots/<rootId>.bin`), epoch key history, and X25519 + ChaCha20-Poly1305 `EncryptedKeyBox` sealing and unsealing using keys from `IdentityStore`.
   - **`InviteService`**: Stateless capability URI formatter and parser for `lava:root?...` and `lava:pair?...` URIs.
   - **`IdentityStore`**: Owns the local `User Master Identity`, `Device Key`, `Device Certificate`, and personal sync secret in `DurableStore`.
   - **`DeviceRegistryStore`**: Owns the `Quilted` `LWWMap<DeviceId, EnrolledDevice>` CRDT tracking enrolled devices and revocations.
   - **`ContactStore`**: Owns the `Quilted` `LWWMap<UserId, ContactCard>` CRDT (`Peer Keyring`) tracking verified contacts.
   - **`ProjectionPipeline` & `SearchQueryService`**: `ProjectionPipeline` is the sole writer to SQLite (`TreeProjection`, `FTS5SearchProjection`, `QuadStoreProjection`), subscribing reactively to `TreeStore` and `DocumentStore` events and exposing `rebuildAll()`. `SearchQueryService` is a strictly read-only query service over SQLite (`FTS5`, `QuadStore`, `TreeProjection`, including `resolveCanonicalUrl` and `resolvePathAlias`) with zero dependencies on `DocumentStore` or `TreeStore`; unlinked-mention text replacements are performed via `DocumentSession` / `DocumentStore`.

2. **Network & Replication Services (Seam-Bound)**:
   - **`NetworkRoomManager`**: Manages `CompositeLoom` weaving, non-closing `Seam` views, deterministic `min(PeerId)` host/joiner convergence via `SeamRoomFactory`, and entity-scoped `MuxSeam` lifecycles.
   - **`UserCatalogReplicationService`**: Binds `Quilter` instances for `Personal Root Catalog` (`TreeStore`), `DeviceRegistryStore`, and `ContactStore` to the `User Channel` `MuxSeam`.
   - **`TreeReplicationService`**: Binds `TreeReplicator` (`Quilter<TreeState>`) to a root's `MuxSeam` tree sub-seam (`0x00`) and `TreeStore`.
   - **`AccessPolicyReplicationService`**: Binds `Quilter<RootAccessPolicyCrdt>` to a shared root's `MuxSeam` policy sub-seam (`0x01`) and `AccessPolicyStore`.
   - **`DocumentReplicationService`**: Acquires a document lease from `DocumentStore` and binds `DocumentReplicator` (`Quilter<S>`) to a document's `MuxSeam` content sub-seam (`0x00`).
   - **`PresenceService`**: Zero-dependency ephemeral awareness service that binds `PresenceChannel` (`EphemeralMapTracker<PeerPresence>`) to a document's `MuxSeam` presence sub-seam (`0x01`).

3. **Coordinators & Telemetry**:
   - **`SyncCoordinator`**: Top-level reactive orchestrator that observes `IdentityStore`, `DeviceRegistryStore`, `ContactStore`, `TreeStore`, `AccessPolicyStore`, and `DocumentStore` leases/events to manage `Personal Sync Room` and `Shared Root Sync Room` lifecycles and bind `MuxSeam` sub-seams to the replication services. UI presenters never call `SyncCoordinator` to host or join a shared root; mutating `TreeStore` / `AccessPolicyStore` / `KeyManagementService` triggers `SyncCoordinator` reactively.
   - **`DevicePairingCoordinator`**: Orchestrates ephemeral `lava:pairing:<token>` host and joiner sessions over `NetworkRoomManager` / `Loom`, writing newly enrolled devices and delegated identities to `IdentityStore` and `DeviceRegistryStore`.
   - **`NetworkDiagnosticsService`**: Observes `NetworkRoomManager` and active `ReplicationService`s to expose read-only `NetworkSyncState` and `PeerMetricsState` flows and trigger anti-entropy resyncs.

### 2. Entity-Scoped `Room.channel` + 1-Byte `MuxSeam` Topology

Within any `Sync Room` (`Personal Sync Room` `lava:user:<userId>` or `Shared Root Sync Room` `lava:root:<rootId>`), each logical entity opens a single admit-gated `Room.channel(entityUrn)` `Seam` wrapped in a `MuxSeam(delegate, scope)` that demultiplexes sub-protocols via a 1-byte tag:

| Entity Channel (`Room.channel`) | `MuxSeam` Tag | Sub-Seam Consumer | Payload / Protocol |
|---|---|---|---|
| **User Channel**<br>`"lava:user:<userId>"`<br>*(Personal Sync Room only)* | `0x00` | `UserCatalogReplicationService` | `Quilter<LWWMap<RootId, RootManifest>>` (`Personal Root Catalog`) |
| | `0x01` | `UserCatalogReplicationService` | `Quilter<LWWMap<DeviceId, EnrolledDevice>>` (`Device Registry`) |
| | `0x02` | `UserCatalogReplicationService` | `Quilter<LWWMap<UserId, ContactCard>>` (`Peer Keyring`) |
| **Root Channel**<br>`"lava:root:<rootId>"` | `0x00` | `TreeReplicationService` | `Quilter<TreeState<LavaNodeKind, LavaNodeMetadata>>` |
| | `0x01` | `AccessPolicyReplicationService` | `Quilter<RootAccessPolicyCrdt>` *(Shared Roots only)* |
| **Document Channel**<br>`"lava:doc:<docId>"` | `0x00` | `DocumentReplicationService` | `Quilter<S : DocumentCrdt<S>>` (`Content Sub-Seam`) |
| | `0x01` | `PresenceService` | `EphemeralMap<PeerPresence>` (`Presence Sub-Seam`, active sessions only) |

### 3. Parallel Weave + Ack-Gated Drain on Key Epoch Rotation

When a collaborator is revoked from a `Shared Root` and `AccessPolicyStore` advances the `Key Epoch` ($e \rightarrow e + 1$):
1. `KeyManagementService` generates a new `Root Content Key` for Epoch $e + 1$ and seals fresh `EncryptedKeyBox`es for the remaining authorized members inside the updated `RootAccessPolicyCrdt`.
2. `AccessPolicyReplicationService` immediately broadcasts the Epoch $e + 1$ `RootAccessPolicyCrdt` delta on `rootMux.channel(0x01)` of the active Epoch $e$ room.
3. In parallel, `SyncCoordinator` weaves the new `Shared Root Sync Room` using the Epoch $e + 1$ `roomKey` while keeping the Epoch $e$ room alive until all currently connected non-revoked members acknowledge the policy delta on `Quilter.universalAckFlow` (or a bounded drain timeout elapses), after which the Epoch $e$ room is closed.
4. Remaining collaborators who merge the Epoch $e + 1$ `RootAccessPolicyCrdt` automatically unseal their `EncryptedKeyBox` via `KeyManagementService` and transition their active `Shared Root Sync Room` to Epoch $e + 1$.

## Consequences

- **Positive**: Eliminates all mutable circular references (`var syncRepository: SyncRepository?`) and late-binding race conditions; gives every store and service a single clear responsibility; removes `SqlDriver` and `TreeStore` dependencies from `DocumentStore` and `TreeStore`; replaces the 150ms personal-root JSON broadcast loop with convergent `Quilter` streams over the `User Channel` `MuxSeam`; and guarantees reliable `Key Epoch` transitions without stranding active collaborators.
- **Negative**: Requires migrating existing `*Repository` consumers in `app/shared` presenters and `core` tests to inject the focused `*Store`, `*Service`, and `*Coordinator` interfaces.
