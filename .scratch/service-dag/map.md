# Effort Map: Single-Responsibility Service DAG & `MuxSeam` Multiplexing (`service-dag`)

## Notes

- Authoritative architecture decision: `ADR-0020` (`Single-Responsibility Domain Stores, Replication Services, Coordinators, and Entity-Scoped MuxSeam Multiplexing`).
- Authoritative domain vocabulary: `CONTEXT.md`.
- The migration follows an **expand–contract** strategy across two parallel store frontiers (`01 -> 02` and `03 -> 04`) converging into the multiplexed replication layer (`05`), reactive coordinators (`06`), and legacy repository contraction (`07`).

## Decisions so far

- **Entity-Scoped `Room.channel` + `MuxSeam`**: Each entity (`lava:user:<userId>`, `lava:root:<rootId>`, `lava:doc:<docId>`) opens one `Room.channel` wrapped in a 1-byte `MuxSeam`.
- **Role Taxonomy**: Replaced `Domain Repository` with `Domain Store`, `Replication Service`, and `Coordinator`.
- **Reference-Counted `DocumentStore` Leases**: `DocumentStore` owns all active `Document` instances for both UI `Document Session`s and background `DocumentReplicationService`, persisting `docTypeId` in document metadata so it has zero dependency on `TreeStore`.
- **Zero-Dependency `PresenceService`**: `PresenceService` exchanges `PeerPresence` payloads over the `Presence Sub-Seam` (`0x01`); `Document Session` resolves `CaretAnchor`s against the leased document's `Rope`.
- **`Quilted` `RootAccessPolicy` & Ack-Gated Epoch Cutover**: `RootAccessPolicy` is a `Quilted` CRDT replicated via `Quilter` on `Root Channel` `MuxSeam` tag `0x01`, with parallel room weaving and `universalAckFlow`-gated drain on `Key Epoch` rotation.
- **Strictly Read-Only `SearchQueryService`**: SQLite projections are written exclusively by `ProjectionPipeline` and queried read-only by `SearchQueryService`.
- [04: Self-Contained DocumentStore, Zero-Dependency PresenceService, and UI DocumentSession](issues/04-document-store-leases-presence-service-and-session.md): Extracted self-contained `DocumentStore` managing reference-counted leases and `docTypeId` metadata persistence, zero-dependency `PresenceService` with frame-paced flows, and UI `DocumentSession` with anchor resolution and mention conversion; verified across unit tests and Circuit presenters.
- [05: NetworkRoomManager and Entity-Scoped MuxSeam Replication Services](issues/05-network-room-manager-and-mux-seam-replication-services.md): Introduced `NetworkRoomManager` and entity-scoped `MuxSeam` replication services (`UserCatalogReplicationService`, `TreeReplicationService`, `AccessPolicyReplicationService`, and `DocumentReplicationService`) with assigned 1-byte tags and automatic unsealing; verified across targeted TestBalloon test suites.
- [06: SyncCoordinator, Parallel-Weave Epoch Rotation, DevicePairingCoordinator, and NetworkDiagnosticsService](issues/06-sync-coordinator-epoch-cutover-pairing-and-diagnostics.md): Implemented reactive `SyncCoordinator` observing stores and leases, parallel-weave epoch cutover with `universalAckFlow` drain, `DevicePairingCoordinator`, and `NetworkDiagnosticsService`.
- [07: Contract Legacy Repository Shims and Complete Test Suite Migration](issues/07-contract-legacy-repositories-and-complete-test-migration.md): Completed contraction of legacy repository shims, verified assisted injection in UI presenters, resolved CRDT Lamport clock update bugs, fixed rope half-open interval indexing, and eliminated document store mutex deadlocks, passing all 622 tests across core and shared.

## Fog

- All architectural branches resolved during `grill-with-docs` and recorded in `ADR-0020`.
