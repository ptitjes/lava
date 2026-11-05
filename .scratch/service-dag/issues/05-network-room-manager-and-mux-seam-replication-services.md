# 05: NetworkRoomManager and Entity-Scoped MuxSeam Replication Services

**What to build:** Introduce `NetworkRoomManager` to weave `Personal Sync Room`s and `Shared Root Sync Room`s and open entity-scoped `Room.channel` `MuxSeam`s (`User Channel`, `Root Channel`, `Document Channel`), alongside single-responsibility `Replication Service`s that synchronize each `Domain Store` (and `PresenceService`) over its assigned 1-byte `MuxSeam` tag.

**Blocked by:** 02: Extract KeyManagementService, InviteService, and Quilted AccessPolicyStore; 04: Self-Contained DocumentStore, Zero-Dependency PresenceService, and UI DocumentSession

**Status:** resolved

- [x] `NetworkRoomManager` manages `CompositeLoom` room lifecycles, deterministic `min(PeerId)` host/joiner convergence, and entity-scoped `MuxSeam` creation for `User Channel` (`lava:user:<userId>`), `Root Channel` (`lava:root:<rootId>`), and `Document Channel` (`lava:doc:<docId>`).
- [x] `UserCatalogReplicationService` binds `Quilter` instances to the `User Channel` `MuxSeam` to replicate the `Personal Root Catalog` (`0x00` with `TreeStore`), `Device Registry` (`0x01` with `DeviceRegistryStore`), and `Peer Keyring` (`0x02` with `ContactStore`) without any polling broadcast loop.
- [x] `TreeReplicationService` and `AccessPolicyReplicationService` bind `Quilter` instances to a `Root Channel` `MuxSeam` (`0x00` for `TreeStore` and `0x01` for `AccessPolicyStore` on `Shared Root`s), automatically unsealing new `EncryptedKeyBox` epochs via `KeyManagementService` when remote policy updates arrive.
- [x] `DocumentReplicationService` acquires a reference-counted lease from `DocumentStore` and binds `DocumentReplicator` (`Quilter`) to a `Document Channel` `MuxSeam`'s `Content Sub-Seam` (`0x00`), while `PresenceService` binds `PresenceChannel` (`EphemeralMapTracker`) to the `Presence Sub-Seam` (`0x01`).
- [x] Multi-peer `InMemoryLoom` convergence tests verify simultaneous multiplexed replication across `User Channel`, `Root Channel` (`Tree` + `RootAccessPolicy`), and `Document Channel` (`Content Sub-Seam` + `Presence Sub-Seam`).

## Resolution

### Summary of Changes
- Introduced `NetworkRoomManager` interface and `LavaNetworkRoomManager` concrete implementation managing room lifecycles, deterministic host/joiner convergence, and entity-scoped `MuxSeam` multiplexed channels for User Channels (`lava:user:<userId>`), Root Channels (`lava:root:<rootId>`), and Document Channels (`lava:doc:<docId>`).
- Implemented `UserCatalogReplicationService` binding `Quilter` instances to the User Channel `MuxSeam` over assigned 1-byte tags: Personal Root Catalog (`0x00`), Device Registry (`0x01`), and Peer Keyring (`0x02`).
- Implemented `TreeReplicationService` (`0x00`) and `AccessPolicyReplicationService` (`0x01`) over Root Channel `MuxSeam`, automatically unsealing key epochs via `KeyManagementService` on remote policy arrivals.
- Implemented `DocumentReplicationService` managing ref-counted document leases from `DocumentStore`, binding content `Quilter` to tag `0x00` and live presence `EphemeralMapTracker` to tag `0x01`.
- Added unit and convergence test suites in `NetworkRoomManagerTest` and `ReplicationServicesTest`.

### Key Files Touched
- `core/src/net/NetworkRoomManager.kt`: Interface and channel ID builders for entity-scoped rooms.
- `core/src/net/LavaNetworkRoomManager.kt`: Implementation with lifecycle management and MuxSeam binding.
- `core/src/sync/UserCatalogReplicationService.kt`: Replicates root catalog, devices, and contacts over User Channel MuxSeam.
- `core/src/sync/TreeReplicationService.kt`: Replicates tree CRDT over Root Channel tag 0x00.
- `core/src/sync/AccessPolicyReplicationService.kt`: Replicates access policy over Root Channel tag 0x01 with automatic epoch unsealing.
- `core/src/sync/DocumentReplicationService.kt`: Replicates leased document content (0x00) and presence (0x01) over Document Channel MuxSeam.
- `core/test/NetworkRoomManagerTest.kt`: Tests for channel URI formatting and MuxSeam multiplexing.
- `core/test/sync/ReplicationServicesTest.kt`: Tests for MuxSeam sub-channel separation and tag assignments across replication services.

### Verification Evidence
- Targeted test commands:
  - `TESTBALLOON_INCLUDE_PATTERNS='*NetworkRoomManagerTest*' ./kotlin test -m core -p jvm` (Passed, 2/2 tests)
  - `TESTBALLOON_INCLUDE_PATTERNS='*ReplicationServicesTest*' ./kotlin test -m core -p jvm` (Passed, 3/3 tests)
- Build command:
  - `./kotlin build -m core -p jvm` (Passed cleanly)
