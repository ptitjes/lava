# Kuilt Session Topology, Channel Multiplexing, and Sync Mechanics

Lava standardizes on Kuilt's `Room` abstraction as a single unified collaboration boundary between connected peers, multiplexing structural tree synchronization, document CRDT streams, and ephemeral presence across isolated `RoomChannel` sub-seams, converging local-first sessions via deterministic late host election (`min(PeerId)`), and combining eager tree synchronization with lazy on-demand document replication and adaptive heartbeats.

## Status

Accepted

## Context

Lava must support two distinct distributed synchronization modes over local-first networks (mDNS/LAN) without introducing parallel networking stacks or redundant socket overhead:
1. **Background Multi-Device Personal Sync**: Low-overhead, battery-efficient, partition-tolerant synchronization of private folder hierarchies and document collections across a user's laptops, phones, and desktops.
2. **Real-Time Collaborative Editing Sessions**: Sub-100ms interactive multi-user editing with live character and style anchor deltas, shared cursors, selections, and viewports.

Kuilt (`us.tractat.kuilt:*` v0.7.3) provides peer-symmetric transports (`Loom`, `Seam`), an admitted session layer (`Room`, `SeamRoom`), sub-channel multiplexing (`RoomChannel`), CRDT replication engines (`Quilter`, `RoomReplicator`), and volatile awareness tracking (`EphemeralMap`, `EphemeralMapTracker`). Architectural decisions are required regarding session boundaries, host convergence, channel namespaces, sync granularity, presence isolation, and partition healing.

## Decisions

1. **Universal Collaboration Boundary (`Room` / `SeamRoom`)**:
   - Rather than maintaining separate transport connections or raw `Seam` instances for background sync and live collaboration, Lava establishes a single admitted `Room` per connected peer relationship.
   - Admission gating verifies Ed25519 `DeviceCertificate`s during the `AdmitMessage` (`0x61`) handshake. Unadmitted peers are dropped prior to application dispatch.
   - All distinct application streams multiplex over Kuilt's native 3-byte `RoomChannel` framing (`0x63` prefix + 2-byte deterministic `subId`).

2. **Deterministic Late Host Election & Star Relay Forwarding**:
   - Local-first collaborative sessions follow Kuilt's "Elect Late, Adopt Once" principle. Peers discover each other over mDNS/LAN and establish transport links before evaluating `ElectionLobby.electHost(min(PeerId))` over connected peers. This guarantees instant consensus with zero negotiation rounds.
   - For non-direct spoke communication over star or heterogeneous transports, `SeamRoom` automatically routes frames through Star Relay Forwarding (`0x72`). Spoke nodes require no custom routing logic.

3. **Hierarchical Sub-Channel Namespaces**:
   - Channel identifiers follow a deterministic URN naming convention:
     - Root Tree Hierarchy: `"lava:root:<rootId>:tree"`
     - Root Metadata Catalog: `"lava:root:<rootId>:meta"`
     - Document CRDT Content: `"lava:doc:<docId>:content"`
     - Document Ephemeral Presence: `"lava:doc:<docId>:presence"`
   - Sub-channel identifiers map locally to identical 2-byte integer tags via `channelSubId(id)`, preventing frame collisions across concurrent workspaces.

4. **Two-Tier Personal Sync: Eager Trees, Lazy Docs with Pinning**:
   - **Eager Tree Sync**: Paired devices immediately replicate `MovableTree` and `LWWMap` metadata over `"lava:root:<rootId>:tree"`, ensuring directory changes and document pointers are instantly visible across all user devices.
   - **Lazy Document Sync with Pinning**: Unopened document CRDT streams (`Fugue`) are not transferred eagerly. Instead, peers verify consistency by exchanging compact Merkle `RootDigest` hashes. Full states or delta logs are fetched on-demand when a user opens a document, or eagerly if the parent Folder or Root is explicitly designated as a **Pinned Node** ("Available Offline").

5. **Decoupled Ephemeral Presence Channels**:
   - Volatile collaborator state (cursor positions, selection ranges, viewport rectangles) streams exclusively over dedicated `"lava:doc:<docId>:presence"` channels backed by `EphemeralMapTracker`.
   - Ephemeral frames use monotonic clocks and local receive-time TTL eviction, avoiding causal ACK logs, tombstones, and garbage collection churn on durable `Fugue` sequence CRDTs.

6. **Adaptive Liveness and Hierarchical Partition Healing**:
   - **Adaptive Dynamic Heartbeats**: Kuilt's direct-edge `HeartbeatPartitionDetector` is dynamically tuned: 15-second pings / 45-second timeouts during quiet background sync to minimize battery drain, ramping up to 1-second pings / 3-second timeouts during active collaborative sessions for immediate cursor cleanup and partition awareness.
   - **Hierarchical Merkle Anti-Entropy**: Following network reconnection, peers exchange `RootDigest` on root tree channels first to reconcile organizational layout. For open or pinned documents, document `RootDigest`s are compared, fetching delta logs or full states only for out-of-sync documents.
