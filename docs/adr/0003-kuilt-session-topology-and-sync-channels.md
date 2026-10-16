# Kuilt Session Topology, Channel Multiplexing, and Sync Mechanics

Lava standardizes on Kuilt's `Room` abstraction as a single unified collaboration boundary between connected peers, multiplexing structural tree synchronization, document CRDT streams, and ephemeral presence across isolated `RoomChannel` sub-seams, converging local-first sessions via deterministic late host election (`min(PeerId)`), and combining eager tree synchronization with lazy on-demand document replication and adaptive heartbeats.

## Status

Accepted

## Context

Lava must support two distinct distributed synchronization modes over local-first networks (mDNS/LAN) without introducing parallel networking stacks or redundant socket overhead:
1. **Background Multi-Device Personal Sync**: Low-overhead, battery-efficient, partition-tolerant synchronization of private folder hierarchies and document collections across a user's laptops, phones, and desktops.
2. **Real-Time Collaborative Editing Sessions**: Sub-100ms interactive multi-user editing with live character and anchor deltas, shared cursors, selections, and viewports.

Kuilt (`us.tractat.kuilt:*` v0.7.3) provides peer-symmetric transports (`Loom`, `Seam`), an admitted session layer (`Room`, `SeamRoom`), sub-channel multiplexing (`RoomChannel`), CRDT replication engines (`Quilter`, `RoomReplicator`), and volatile awareness tracking (`EphemeralMap`, `EphemeralMapTracker`). Architectural decisions are required regarding session boundaries, host convergence, channel namespaces, sync granularity, presence isolation, and partition healing.

## Decisions

1. **Scoped Collaboration Boundaries (`Personal Sync Room` & `Shared Root Sync Room`)**:
   - Rather than maintaining raw `Seam` instances or per-document network rooms, Lava establishes two persistent `SeamRoom` scopes (plus ephemeral 180-second `lava:pairing:<token>` rooms during device enrollment):
     - **Personal Sync Room (`lava:user:<userId>`)**: A single room shared across all of a user's paired devices (`roomKey` derived from the user's personal sync secret), multiplexing trees and documents across all personal `Root`s.
     - **Shared Root Sync Room (`lava:root:<rootId>`)**: One dedicated room per `Shared Root` (`roomKey` derived from the root's epoch-bound `Root Content Key`), isolating membership, admission, and transport bearer secrets to that root's collaborators.
   - Admission gating verifies Ed25519 `DeviceCertificate`s during the `AdmitMessage` (`0x61`) handshake. Unadmitted peers are dropped prior to application dispatch.
   - All distinct application streams within a room multiplex over Kuilt's native 3-byte `RoomChannel` framing (`0x63` prefix + 2-byte deterministic `subId`).

2. **Symmetric Mesh `Loom`, Optimistic-Host-Then-Defer, & Star Relay Forwarding**:
   - Transport discovery and connection establishment are fully encapsulated inside a symmetric `CompositeLoom` where `weave(Rendezvous.New(pattern))` simultaneously advertises and discovers peers matching `(pattern.sessionName, pattern.roomKey)` across active platform plies (`mdns` + WebSocket mesh on JVM/Android, `kuilt-nw` on macOS/iOS, `nearby` on Android, `in-memory` in tests).
   - Over each room's long-lived `CompositeSeam` (wrapped in a non-closing `Seam` view), `SyncRepository` continuously evaluates `ElectionLobby.electHost(seam.peers)` (`min(PeerId)`): a solo or lowest-`PeerId` peer immediately adopts the `Seam` as `SessionRole.Host` (`SeamRoomFactory.adopt`), and if a peer with a lower `PeerId` joins the mesh, the higher-`PeerId` peer cleanly steps down and re-adopts the same underlying `Seam` as `SessionRole.Joiner` without tearing down transport links or blocking on a 2PC pre-session lobby barrier.
   - For non-direct spoke communication over star or heterogeneous transports, `SeamRoom` automatically routes frames through Star Relay Forwarding (`0x72`). Spoke nodes require no custom routing logic.

3. **Consolidated `MuxSeam` Tag Layout (`0x00` / `0x01`), `KeyedQuilter<K>`, and `RoomPresenceReplicator`**:
   - Each `Personal Sync Room` (`lava:user:<userId>`) and `Shared Root Sync Room` (`lava:root:<rootId>`) opens a single `MuxSeam` over its room `Seam` with two 1-byte sub-seam tags:
     - `0x00`: `KeyedQuilter<K>` (`KeyedQuilter<UserSyncKey>` for Personal Sync Rooms; `KeyedQuilter<RootSyncKey>` for Shared Root Sync Rooms), performing collection-level and per-key anti-entropy via `CausalWatermark` slicing and cold `sync-summary.cbor` indexes.
     - `0x01`: `RoomPresenceReplicator`, multiplexing ephemeral `PeerPresence` updates across all documents in the room.

4. **Two-Tier Personal Sync: Eager Trees, Lazy Docs with Pinning**:
   - **Eager Tree Sync**: Paired devices immediately replicate `MovableTree` and `LWWMap` metadata over `"lava:root:<rootId>:tree"`, ensuring directory changes and document pointers are instantly visible across all user devices.
   - **Lazy Document Sync with Pinning**: Unopened document CRDT streams (`Fugue`) are not transferred eagerly. Instead, peers verify consistency by exchanging compact Merkle `RootDigest` hashes. Full states or delta logs are fetched on-demand when a user opens a document, or eagerly if the parent Folder or Root is explicitly designated as a **Pinned Node** ("Available Offline").

5. **Decoupled Ephemeral Presence (`RoomPresenceReplicator`)**:
   - Volatile collaborator state (cursor positions, selection ranges, viewport rectangles) streams exclusively over `MuxSeam` tag `0x01` via `RoomPresenceReplicator` backed by `EphemeralMapTracker`.
   - Ephemeral frames use monotonic clocks and local receive-time TTL eviction, avoiding causal ACK logs, tombstones, and garbage collection churn on durable `Fugue` sequence CRDTs.

6. **Adaptive Liveness and Hierarchical Partition Healing**:
   - **Adaptive Dynamic Heartbeats**: Kuilt's direct-edge `HeartbeatPartitionDetector` is dynamically tuned: 15-second pings / 45-second timeouts during quiet background sync to minimize battery drain, ramping up to 1-second pings / 3-second timeouts during active collaborative sessions for immediate cursor cleanup and partition awareness.
   - **Hierarchical Merkle Anti-Entropy**: Following network reconnection, peers exchange `RootDigest` on root tree channels first to reconcile organizational layout. For open or pinned documents, document `RootDigest`s are compared, fetching delta logs or full states only for out-of-sync documents.
