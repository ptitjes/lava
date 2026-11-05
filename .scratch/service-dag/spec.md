# Single-Responsibility Domain Stores, Replication Services, Coordinators, and Entity-Scoped `MuxSeam` Multiplexing

## Overview

Replace the monolithic `Domain Repository` layer and its mutable circular back-references with a strict downward-only Directed Acyclic Graph (DAG) of single-responsibility **Domain Stores**, **Replication Services**, and **Coordinators**, while multiplexing per-entity `Sync Room` channels (`User Channel`, `Root Channel`, `Document Channel`) with 1-byte `MuxSeam` sub-seams as specified in `ADR-0020`.

## Architectural Goals

1. **Strict Downward Dependency DAG**:
   - **Domain Stores & Crypto Services** (`IdentityStore`, `DeviceRegistryStore`, `ContactStore`, `KeyManagementService`, `InviteService`, `AccessPolicyStore`, `TreeStore`, `TreeViewStateStore`, `DocumentStore`, `SearchQueryService`) have zero awareness of network transports, `Sync Room`s, or `Replication Service`s.
   - **Replication Services** (`UserCatalogReplicationService`, `TreeReplicationService`, `AccessPolicyReplicationService`, `DocumentReplicationService`, `PresenceService`) bind a single `MuxSeam` sub-seam to a single `Domain Store` (or ephemeral presence state).
   - **Coordinators & Telemetry** (`SyncCoordinator`, `DevicePairingCoordinator`, `NetworkDiagnosticsService`, `ProjectionPipeline`) observe `Domain Store` state and event streams reactively without mutable back-references (`var syncRepository`).

2. **Entity-Scoped `Room.channel` + 1-Byte `MuxSeam` Topology**:
   - **User Channel** (`lava:user:<userId>` in `Personal Sync Room`):
     - `0x00`: `Personal Root Catalog` (`Quilter<LWWMap<RootId, RootManifest>>`)
     - `0x01`: `Device Registry` (`Quilter<LWWMap<DeviceId, EnrolledDevice>>`)
     - `0x02`: `Peer Keyring` (`Quilter<LWWMap<UserId, ContactCard>>`)
   - **Root Channel** (`lava:root:<rootId>` in `Personal Sync Room` and `Shared Root Sync Room`):
     - `0x00`: `ReplicatedTree` hierarchy (`TreeReplicationService`)
     - `0x01`: `RootAccessPolicy` CRDT (`AccessPolicyReplicationService`, `Shared Root`s only)
   - **Document Channel** (`lava:doc:<docId>` in `Personal Sync Room` and `Shared Root Sync Room`):
     - `0x00`: `Content Sub-Seam` (`DocumentReplicationService`)
     - `0x01`: `Presence Sub-Seam` (`PresenceService`)

3. **Self-Contained `DocumentStore` Leases & Zero-Dependency `PresenceService`**:
   - `DocumentStore` persists document type metadata alongside CRDT state, manages reference-counted leases (with a 30-second eviction grace period) shared by UI `Document Session`s and background `DocumentReplicationService`, and automatically persists and emits `DocumentChangeEvent`s on local `edit` or remote `piece` mutations.
   - `PresenceService` exchanges `PeerPresence` (`CaretAnchor` + fallback character offset) over the `Presence Sub-Seam` with zero dependency on `DocumentStore`; `Document Session` resolves `CaretAnchor`s against the leased document's `Rope`.

4. **Parallel-Weave + Ack-Gated Drain on `Key Epoch` Rotation**:
   - When revoking a collaborator advances a `Shared Root` from Epoch $e$ to Epoch $e + 1$, `AccessPolicyReplicationService` broadcasts the Epoch $e + 1$ `RootAccessPolicy` delta on the Epoch $e$ `Root Channel` while `SyncCoordinator` weaves the Epoch $e + 1$ `Shared Root Sync Room` in parallel, draining the Epoch $e$ room until remaining members acknowledge on `Quilter.universalAckFlow` (or a bounded timeout elapses).

## Ticket Frontier

1. [01: Extract IdentityStore, DeviceRegistryStore, and ContactStore](issues/01-identity-device-registry-and-contact-stores.md) — **Blocked by:** None
2. [02: Extract KeyManagementService, InviteService, and Quilted AccessPolicyStore](issues/02-key-management-invite-and-access-policy-store.md) — **Blocked by:** 01
3. [03: Extract TreeStore, TreeViewStateStore, and Read-Only SearchQueryService](issues/03-tree-store-view-state-and-read-only-search-query.md) — **Blocked by:** None
4. [04: Self-Contained DocumentStore, Zero-Dependency PresenceService, and UI DocumentSession](issues/04-document-store-leases-presence-service-and-session.md) — **Blocked by:** 03
5. [05: NetworkRoomManager and Entity-Scoped MuxSeam Replication Services](issues/05-network-room-manager-and-mux-seam-replication-services.md) — **Blocked by:** 02, 04
6. [06: SyncCoordinator, Parallel-Weave Epoch Rotation, DevicePairingCoordinator, and NetworkDiagnosticsService](issues/06-sync-coordinator-epoch-cutover-pairing-and-diagnostics.md) — **Blocked by:** 05
7. [07: Contract Legacy Repository Shims and Complete Test Suite Migration](issues/07-contract-legacy-repositories-and-complete-test-migration.md) — **Blocked by:** 06
