# 05: NetworkRoomManager and Entity-Scoped MuxSeam Replication Services

**What to build:** Introduce `NetworkRoomManager` to weave `Personal Sync Room`s and `Shared Root Sync Room`s and open entity-scoped `Room.channel` `MuxSeam`s (`User Channel`, `Root Channel`, `Document Channel`), alongside single-responsibility `Replication Service`s that synchronize each `Domain Store` (and `PresenceService`) over its assigned 1-byte `MuxSeam` tag.

**Blocked by:** 02: Extract KeyManagementService, InviteService, and Quilted AccessPolicyStore; 04: Self-Contained DocumentStore, Zero-Dependency PresenceService, and UI DocumentSession

**Status:** ready-for-agent

- [ ] `NetworkRoomManager` manages `CompositeLoom` room lifecycles, deterministic `min(PeerId)` host/joiner convergence, and entity-scoped `MuxSeam` creation for `User Channel` (`lava:user:<userId>`), `Root Channel` (`lava:root:<rootId>`), and `Document Channel` (`lava:doc:<docId>`).
- [ ] `UserCatalogReplicationService` binds `Quilter` instances to the `User Channel` `MuxSeam` to replicate the `Personal Root Catalog` (`0x00` with `TreeStore`), `Device Registry` (`0x01` with `DeviceRegistryStore`), and `Peer Keyring` (`0x02` with `ContactStore`) without any polling broadcast loop.
- [ ] `TreeReplicationService` and `AccessPolicyReplicationService` bind `Quilter` instances to a `Root Channel` `MuxSeam` (`0x00` for `TreeStore` and `0x01` for `AccessPolicyStore` on `Shared Root`s), automatically unsealing new `EncryptedKeyBox` epochs via `KeyManagementService` when remote policy updates arrive.
- [ ] `DocumentReplicationService` acquires a reference-counted lease from `DocumentStore` and binds `DocumentReplicator` (`Quilter`) to a `Document Channel` `MuxSeam`'s `Content Sub-Seam` (`0x00`), while `PresenceService` binds `PresenceChannel` (`EphemeralMapTracker`) to the `Presence Sub-Seam` (`0x01`).
- [ ] Multi-peer `InMemoryLoom` convergence tests verify simultaneous multiplexed replication across `User Channel`, `Root Channel` (`Tree` + `RootAccessPolicy`), and `Document Channel` (`Content Sub-Seam` + `Presence Sub-Seam`).
