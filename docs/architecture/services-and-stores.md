# Services and Domain Stores Architecture

Lava separates headless core state, network replication, and UI-facing coordination into a strict three-layer Directed Acyclic Graph (DAG) with downward-only constructor dependencies (see [ADR-0020](../adr/0020-single-responsibility-stores-and-mux-seam-replication.md)).

## 1. Domain Stores & Crypto Services (Zero Network Awareness)

Domain Stores own local durable state, CRDT instances, and in-memory reactive `StateFlow` / `SharedFlow` projections. They have zero knowledge of network rooms, seams, or peers.

- **`DocumentStore`**: Owns live `Document<S, R, E>` instances via reference-counted leases and persists document metadata, CRDT state, and frontiers via `DurableStore`.
- **`TreeStore`**: Owns the `Personal Root Catalog` and per-root `ReplicatedTree` hierarchies, including node moves, renames, and tombstone deletions.
- **`TreeViewStateStore`**: Persists local-only UI tree expansion state.
- **`AccessPolicyStore` & `KeyBoxCryptoService`**: Manages `RootAccessPolicy` CRDTs, symmetric `Root Content Key` ratcheting, X25519 key-box sealing, and invite ticket formatting.
- **`IdentityStore`, `DeviceRegistryStore`, & `ContactStore`**: Manages local cryptographic keys (`UserIdentity`, `DeviceKeyPair`, `DeviceCertificate`), enrolled devices, and trusted peer contacts.
- **`ProjectionPipeline` & `SearchQueryService`**: `ProjectionPipeline` is the sole writer to SQLite projections (`TreeProjection`, `FTS5SearchProjection`, `QuadStoreProjection`), reacting to `TreeStore` and `DocumentStore` events. `SearchQueryService` is a read-only query service over those projections.

## 2. Network & Replication Services (Seam-Bound)

Replication Services bind `Quilter` instances and ephemeral protocols to entity-scoped `MuxSeam` channels managed by `NetworkRoomManager`:

- **`NetworkRoomManager`**: Manages `CompositeLoom` weaving, non-closing `Seam` views, deterministic host/joiner convergence, and entity-scoped `MuxSeam` lifecycles.
- **`UserCatalogReplicationService`**: Binds `Quilter` instances for `TreeStore` (personal catalog), `DeviceRegistryStore`, and `ContactStore` to the `User Channel` `MuxSeam`.
- **`SharedRootReplicationService`**: Manages hosting and joining shared roots, binding `TreeStore` and `AccessPolicyStore` to `Root Channel` `MuxSeam`s.
- **`DocumentReplicationService`**: Binds `DocumentStore` leases to `Document Channel` `MuxSeam`s (`0x00` for `KeyedQuilter<K>`, `0x01` for `RoomPresenceReplicator`).

## 3. UI-Facing Coordinators

- **`DocumentSession` & `DocumentSessionManager`**: Lightweight editing coordinators over a leased `Document<S, R, E>` from `DocumentStore` and `PresenceService`, resolving collaborator `CaretAnchor`s against the document's `Rope`.
