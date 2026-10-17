# Kuilt Fabric Topology and Session Room Architecture

Type: grilling
Status: resolved
Blocked by: 

## Question

How should Lava organize Kuilt's networking primitives (`Loom`, `Seam`, and `Room` / `SeamRoom`) to support both background multi-device personal document synchronization and real-time collaborative editing sessions (with shared cursors and viewports) over local-first P2P (mDNS/LAN)?

## Research & Context

- **Research Artifact:** [docs/research/02-kuilt-networking-and-session-primitives.md](../../../docs/research/02-kuilt-networking-and-session-primitives.md)

### Key Findings Summary

1. **Peer-Symmetric Wire & Topologies (`kuilt-core`):**
   - Kuilt collapses all transports into a unified peer-symmetric contract: `Loom` (factory), `Seam` (live connection), and `Swatch` (frame envelope).
   - Topology spectrum: Full Mesh (`kuilt-nw`, `peerMesh`), Star with Relay (`kuilt-websocket`, `RoomHubSeam`, `kuilt-multipeer`), and 2-peer link (`LinkSeam`).
   - Non-direct spoke routing is handled transparently at the `Room` layer via Star Relay Forwarding (`0x72`).

2. **Session Admission & Sub-Channel Multiplexing (`kuilt-session`):**
   - `Room` / `SeamRoom` layer adds admission control (`AdmitMessage`), cryptographic verification, liveness heartbeats (`HeartbeatPartitionDetector`), and frame prefix dispatch.
   - `RoomFramePrefix` registry claims disjoint byte prefixes (`Admit=0x61`, `Channel=0x63`, `Lobby=0x65`, `Heartbeat=0x6b`, `Relay=0x72`).
   - `Room.channel(id)` provides multiplexed sub-seams with 3-byte framing (`0x63` + 2-byte deterministic subId) to keep independent data streams isolated.
   - Zero-ceremony host convergence via `ElectionLobby.electHost` (`min(PeerId)`) following the "Elect Late, Adopt Once" invariant.

3. **CRDT Replication & Presence (`kuilt-quilter` & `kuilt-crdt`):**
   - `Quilter<S>` provides delta-based state replication, causal stability GC via ACKs, gap detection/resend, and Merkle root digest anti-entropy.
   - `RoomReplicator(room, id, initial, stateSerializer, scope)` helper wires `Quilter` directly to an admit-gated `Room.channel(id)`.
   - `EphemeralMap` + `EphemeralMapTracker` implements Yjs-style awareness CRDT (monotonic clocks, null-departures, local receive-time TTL eviction) for high-frequency cursor coordinates and viewports.

4. **Lava Architecture Dual-Mode Synthesis:**
   - **Background Personal Sync:** Direct 2-peer links or star hub sync running `RoomReplicator` over tree (`MovableTree`) and document channels with Merkle `RootDigest` anti-entropy.
   - **Real-Time Collaborative Sessions:** Admitted multi-peer `Room` running concurrent `doc:content` (`RoomReplicator<Fugue>`) and `doc:presence` (`EphemeralMap`) channels, leveraging Star Relay Forwarding on heterogeneous networks.

## Answer

### 1. Architectural Summary

Through structured design interrogation, Lava resolves the organization of Kuilt's transport, session, and replication tiers by adopting a **Unified Multiplexed Room** topology that harmonizes background multi-device synchronization and real-time collaboration:

1. **Universal Collaboration Boundary (`Room` / `SeamRoom`)**:
   Lava standardizes on Kuilt's `Room` abstraction for all inter-peer connectivity. Rather than maintaining independent transports or ad-hoc sockets for separate workflows, connected peers establish a single cryptographically admitted `Room`. All distinct replication flows—workspace tree topology, individual document CRDT streams, and volatile presence awareness—multiplex safely over Kuilt's native 3-byte `RoomChannel` framing (`0x63` + deterministic 2-byte `subId`).

2. **Deterministic Late Host Election & Star Relay Forwarding**:
   Local-first collaborative sessions adhere to Kuilt's "Elect Late, Adopt Once" invariant. Peers discover each other over mDNS/LAN and weave a physical transport `Seam` before converging deterministically via `ElectionLobby.electHost(min(PeerId))` without roundtrip negotiation. Spoke-to-spoke communication over star or heterogeneous physical topologies routes automatically via Kuilt's Star Relay Forwarding (`0x72`), eliminating split-brain risks and custom mesh routing complexity.

3. **Hierarchical Sub-Channel Naming Scheme**:
   Sub-channels are assigned deterministic hierarchical URN identifiers:
   - Root Tree Hierarchy: `"lava:root:<rootId>:tree"`
   - Root Metadata Registry: `"lava:root:<rootId>:meta"`
   - Document CRDT Content: `"lava:doc:<docId>:content"`
   - Document Ephemeral Presence: `"lava:doc:<docId>:presence"`
   Both endpoints compute identical 2-byte `subId` prefixes locally via `channelSubId(id)`, guaranteeing complete channel isolation with zero setup negotiation.

4. **Two-Tier Personal Sync: Eager Trees, Lazy Docs with Pinning**:
   Background multi-device synchronization optimizes network and battery consumption:
   - **Eager Catalog Sync**: Connected personal devices immediately replicate the `MovableTree` hierarchy and `LWWMap` metadata over `"lava:root:<rootId>:tree"`, ensuring immediate visibility of directory reorganizations, renames, and new document pointers.
   - **Lazy Document Sync with Pinning**: Heavy document CRDT streams (`Fugue`) are not replicated eagerly. Instead, peers verify consistency by exchanging compact Merkle `RootDigest` values. Document contents and delta logs download on-demand when opened by the user, or eagerly if the parent Folder/Root is explicitly marked as a **Pinned Node** ("Available Offline").

5. **Decoupled Ephemeral Presence Architecture**:
   Collaborative cursor positions, selections, and visible viewports stream over dedicated `"lava:doc:<docId>:presence"` channels backed by Kuilt's `EphemeralMapTracker`. Presence updates operate with monotonic clocks and are evicted purely via local receive-time TTL. This guarantees that high-frequency UI cursor movements never cause head-of-line blocking against durable `Fugue` CRDT logs and generate zero tombstone or garbage collection overhead.

6. **Adaptive Liveness and Hierarchical Partition Healing**:
   - **Adaptive Dynamic Heartbeats**: Direct-edge `HeartbeatPartitionDetector` operates at a relaxed 15-second ping / 45-second timeout during quiet background sync to conserve battery, ramping up to a 1-second ping / 3-second timeout during active collaborative editing for rapid cursor cleanup and partition detection.
   - **Hierarchical Merkle Verification**: Reconnecting peers reconcile state by comparing tree `RootDigest`s first. Only if tree digests mismatch are tree deltas exchanged; subsequently, for open and pinned documents, document `RootDigest`s are compared, fetching delta logs or full states only for diverged documents.

---

### 2. Concrete Architectural Blueprint

```
┌──────────────────────────────────────────────────────────────────────────────┐
│                            LAVA UNIFIED SYNC ROOM                            │
│                 (Admitted via Ed25519 Device Certificates)                   │
├──────────────────────────────────────────────────────────────────────────────┤
│ ┌──────────────────────────────────────────────────────────────────────────┐ │
│ │             CHANNEL 0: "lava:root:<rootId>:tree" (Tree Sync)             │ │
│ │  • Payload Prefix: 0x63 [subId: 2B]                                      │ │
│ │  • Engine: RoomReplicator<MovableTree> (Quilter delta replication)       │ │
│ │  • Strategy: EAGER. Replicates immediately upon peer connection.         │ │
│ └──────────────────────────────────────────────────────────────────────────┘ │
│ ┌──────────────────────────────────────────────────────────────────────────┐ │
│ │            CHANNEL 1: "lava:doc:<docId>:content" (Document CRDT)         │ │
│ │  • Payload Prefix: 0x63 [subId: 2B]                                      │ │
│ │  • Engine: RoomReplicator<Fugue<LavaElement>> (Fugue + Anchors)          │ │
│ │  • Strategy: LAZY / ON-DEMAND. Merkle RootDigest check on open/pin.      │ │
│ └──────────────────────────────────────────────────────────────────────────┘ │
│ ┌──────────────────────────────────────────────────────────────────────────┐ │
│ │           CHANNEL 2: "lava:doc:<docId>:presence" (Collaborator UI)       │ │
│ │  • Payload Prefix: 0x63 [subId: 2B]                                      │ │
│ │  • Engine: EphemeralMapTracker (UserPresence: cursor, selection, view)   │ │
│ │  • Strategy: HIGH-FREQUENCY STREAM. Local TTL eviction, no durable GC.   │ │
│ └──────────────────────────────────────────────────────────────────────────┘ │
├──────────────────────────────────────────────────────────────────────────────┤
│ CONTROL & TRANSPORT UNDERPINNINGS (kuilt-session & kuilt-core)               │
│  • Admission: AdmitMessage (0x61) with Ed25519 Device Certificates          │
│  • Liveness: HeartbeatPartitionDetector (0x6b) - Adaptive 15s/1s             │
│  • Forwarding: Star Relay Forwarding (0x72) via elected host (min(PeerId))   │
│  • Transports: kuilt-nw (macOS/iOS direct mesh) / Ktor WebSocket (LAN hub)   │
└──────────────────────────────────────────────────────────────────────────────┘
```

---

### 3. Trade-Off and Utility Evaluation

- **Net Resource Welfare**: Reusing a single physical `Seam` and admitted `Room` per peer cluster eliminates duplicate socket allocations, redundant TLS/cryptographic handshakes, and transport thread contention, minimizing memory footprint and CPU wakeups.
- **Battery & Bandwidth Conservation**: Combining eager structural tree synchronization with lazy document CRDT downloading ensures mobile devices remain up-to-date with workspace organization without wasting cellular/Wi-Fi bandwidth or storage downloading unread documents.
- **Resilient Zero-Ceremony Convergence**: Adopting deterministic host election (`min(PeerId)`) and host relaying ensures zero-configuration ad-hoc local collaboration across heterogeneous mobile and desktop platforms without single-point-of-failure fragility.

Domain concepts and architectural decisions are formalized in `CONTEXT.md` and `docs/adr/0003-kuilt-session-topology-and-sync-channels.md`.
