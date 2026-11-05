# 06: SyncCoordinator, Parallel-Weave Epoch Rotation, DevicePairingCoordinator, and NetworkDiagnosticsService

**What to build:** Replace `LavaSyncRepository` orchestration with a reactive `SyncCoordinator` that observes `Domain Store` state and leases downward without mutable back-references, implement parallel-weave + `universalAckFlow`-gated drain on `Key Epoch` rotation, extract `DevicePairingCoordinator` and `NetworkDiagnosticsService`, and wire the complete single-responsibility DAG into the application DI graph.

**Blocked by:** 05: NetworkRoomManager and Entity-Scoped MuxSeam Replication Services

**Status:** ready-for-agent

- [ ] `SyncCoordinator` reactively observes `IdentityStore`, `DeviceRegistryStore`, `ContactStore`, `TreeStore`, `AccessPolicyStore`, and active `DocumentStore` leases/pinned documents to weave `Personal Sync Room`s and `Shared Root Sync Room`s and attach `MuxSeam` sub-seams to the `Replication Service`s without any UI presenter calling `SyncCoordinator` to host or join a `Shared Root`.
- [ ] On collaborator revocation (`AccessPolicyEvent.EpochRotated`), `AccessPolicyReplicationService` broadcasts the Epoch $e + 1$ `RootAccessPolicy` delta on the Epoch $e$ `Root Channel` while `SyncCoordinator` weaves the Epoch $e + 1$ `Shared Root Sync Room` in parallel and drains the Epoch $e$ room once remaining connected members acknowledge on `Quilter.universalAckFlow` (or a bounded timeout expires).
- [ ] `DevicePairingCoordinator` orchestrates interactive `Pairing QR` and `SAS Code` verification sessions over `lava:pairing:<token>` rooms and writes enrolled devices and delegated certificates to `IdentityStore` and `DeviceRegistryStore`, with the Device Pairing presenter migrated to `DevicePairingCoordinator`.
- [ ] `NetworkDiagnosticsService` observes `NetworkRoomManager` and active `Replication Service`s to expose `NetworkSyncState` and `PeerMetricsState`, and the Network Diagnostics presenter is migrated to `NetworkDiagnosticsService` and `ProjectionPipeline.rebuildAll()`.
