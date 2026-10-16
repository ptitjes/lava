# Kuilt Fabric Topology and Session Room Architecture

Type: grilling
Status: unclaimed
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
