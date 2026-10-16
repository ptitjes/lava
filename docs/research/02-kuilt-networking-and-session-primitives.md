# Research: Kuilt Networking Primitives, Fabric Topologies, and Session Room Architecture

**Date:** 2026-10-16  
**Context:** Lava Headless Core Architecture — Decision Ticket 04 ([Kuilt Fabric Topology and Session Room Architecture](../../.scratch/lava/issues/04-kuilt-fabric-topology-and-session-rooms.md))  
**Authors/Investigators:** Lava Core Team  
**Primary Sources:** Kuilt v0.7.3 (`tractat-us/kuilt`), Kuilt Core & Session contracts, Architecture Decisions, and Test Conformance Suites.

---

## 1. Executive Summary

Lava requires a robust, local-first networking and session topology capable of satisfying two distinct synchronization modes without incurring unnecessary architectural divergence:
1. **Background Multi-Device Personal Sync:** Low-overhead, asynchronous, partition-tolerant synchronization of private documents and tree hierarchies across a single user's laptops, phones, and desktops.
2. **Real-Time Collaborative Editing Sessions:** Interactive multi-user editing over local-first networks (mDNS / LAN) featuring sub-100ms CRDT delta propagation, active presence awareness (cursors and viewports), and admission control.

This research investigates Kuilt's primary sources (`us.tractat.kuilt:*` v0.7.3) to establish the factual baseline for ticket **`lava#4`**. We examine how Kuilt organizes its layered abstractions—from low-level transport fabrics (`Loom`, `Seam`, `Swatch`) through session admission and channel multiplexing (`Room`, `SeamRoom`, `RoomChannel`) to CRDT replication (`Quilter`, `RoomReplicator`) and ephemeral presence (`EphemeralMap`, `EphemeralMapTracker`).

---

## 2. Kuilt Layered Architecture: Primary Source Mapping

Kuilt structures distributed communication into three strictly separated tiers:

```
┌────────────────────────────────────────────────────────────────────────┐
│                        Application & State Tier                        │
│   Quilter<S> / RoomReplicator           EphemeralMap / EphemeralTracker │
│   (Convergent CRDT Sync: Fugue, Trees)  (Real-Time Cursors & Viewports) │
├────────────────────────────────────────────────────────────────────────┤
│                          Session & Framing Tier                        │
│         Room / SeamRoom                 RoomChannel (Multiplexing)     │
│   (Admitted Roster, Liveness/Heartbeats, Star Relay, ElectionLobby)    │
├────────────────────────────────────────────────────────────────────────┤
│                         Transport Fabric Tier                          │
│         Loom (Factory)                  Seam (Peer-Symmetric Wire)     │
│   (NwLoom, WebSocketLoom, InMemoryLoom, Swatch Payload Envelopes)     │
└────────────────────────────────────────────────────────────────────────┘
```

### Primary Source References:
- **Transport Contracts:** `us.tractat.kuilt:kuilt-core` (`Loom.kt`, `Seam.kt`, `Swatch.kt`, `fabric/MeshSeam.kt`, `fabric/LinkSeam.kt`).
- **Session & Membership:** `us.tractat.kuilt:kuilt-session` (`Room.kt`, `SeamRoom.kt`, `RoomChannel.kt`, `RoomFramePrefix.kt`, `election/ElectionLobby.kt`).
- **CRDT Replication Engine:** `us.tractat.kuilt:kuilt-quilter` (`Quilter.kt`, `QuiltMessage.kt`, `RoomReplicator.kt`).
- **Presence & Sequence CRDTs:** `us.tractat.kuilt:kuilt-crdt` (`EphemeralMap.kt`, `EphemeralMapTracker.kt`, `Fugue.kt`, `MovableTree.kt`).
- **Discovery Sources:** `us.tractat.kuilt:kuilt-core` (`discovery/PeerDiscoverySource.kt`, `discovery/DiscoveryRoster.kt`), `kuilt-mdns` (`MDNSServiceType.kt`, `PeerRoster.kt`).

---

## 3. The Transport Fabric Contract (`Loom`, `Seam`, `Swatch`)

### 3.1 The Peer-Symmetric Contract
Unlike legacy networking models that mandate separate `ClientTransport` and `ServerTransport` interfaces, Kuilt collapses all transports into a **peer-symmetric contract**:
- **`Seam`**: One peer's live view of a multi-peer session. Every connected participant holds an identical `Seam` interface regardless of underlying socket topology. A traditional 2-peer client-server link is treated simply as the degenerate `peers.size == 2` case.
- **`Loom`**: The transport factory. Weaves a `Seam` either by hosting (`loom.host(Pattern)`) or by joining an existing session (`loom.join(Rendezvous, Pattern)`).
- **`Swatch`**: The fundamental unit of transmission—an immutable envelope containing the `sender: PeerId` and the payload `ByteArray`.

```kotlin
public interface Seam : ScopedCloseable {
    public val peers: StateFlow<Set<PeerId>>
    public val incoming: Flow<Swatch>
    public val state: StateFlow<SeamState>
    public suspend fun broadcast(bytes: ByteArray)
    public suspend fun sendTo(peer: PeerId, bytes: ByteArray)
}
```

### 3.2 Transport Topology Matrix and Spoke Routing
Kuilt classifies physical network bindings into three distinct topologies (`docs/fabric-peer-routing.md`):

| Fabric Module | Topology | Spoke-to-Spoke Direct Route? | Routing Mechanism |
| :--- | :--- | :--- | :--- |
| **`kuilt-nw`** (Apple LAN / WiFi) | Full Mesh | **Yes (Direct)** | Every peer auto-dials every other; direct socket per pair. |
| **`kuilt-core` (`peerMesh`)** | Full Mesh | **Yes (Direct)** | Direct transport link maintained for every peer in `peers`. |
| **`kuilt-websocket` (`KtorClient/Server`)** | Star / 2-Peer | **No (Relayed via Host)** | Point-to-point links; multi-peer requires hub routing. |
| **`kuilt-multipeer` / `kuilt-nearby`** | Star | **No (Relayed via Host)** | Spoke links terminate at advertiser/host. |
| **`kuilt-mdns`** | Discovery | **N/A** | Discovery only; rendezvous feed for WebSocket or TCP fabrics. |

**The Spoke Routing Invariant:** When running over star topologies where non-host members (spokes) lack direct physical sockets to one another, `Seam.sendTo` throws `PeerNotConnected`. Kuilt intentionally does **not** patch physical links at the fabric layer; instead, spoke-to-spoke message delivery is resolved one layer up at the **`Room` layer via Star Relay Forwarding**.

---

## 4. The Session and Membership Layer (`Room`, `SeamRoom`)

A raw `Seam` knows only transport socket reachability (`PeerId`), which is insufficient for application-level collaboration. Kuilt builds `Room` (implemented by `SeamRoom`) on top of a `Seam` to provide admission control, cryptographic identity, liveness detection, multiplexed channels, and message routing.

### 4.1 Admission Handshake and Membership Roster
- **`Room.roster: StateFlow<Set<Member>>`**: Contains only **admitted** participants. A peer appearing in physical `Seam.peers` is not visible to the application until it successfully completes the `AdmitMessage` handshake.
- **Admission Security**: Unadmitted peers attempting to transmit application data have their frames dropped silently. Admission hooks support public-key signature verification, session token checks, and protocol version compatibility (`ProtocolVersion`).
- **Liveness Detection**: `SeamRoom` coordinates `HeartbeatPartitionDetector`. Crucially, heartbeats run **only on direct physical transport edges** to prevent $O(N^2)$ traffic storms over relayed topologies. Non-direct members derive presence from the host's authoritative roster broadcasts.

### 4.2 Room Frame-Prefix Registry (`RoomFramePrefix`)
Every frame processed by `SeamRoom.dispatchIncoming` is classified by its leading byte (`us.tractat.kuilt.session.RoomFramePrefix`):

| Prefix Name | Byte (Hex / ASCII) | Purpose | Classification Rule |
| :--- | :--- | :--- | :--- |
| **`Admit`** | `0x61` (`'a'`) | Admission handshake negotiation (`AdmitMessage`). | Exact `AdmitMessage.isAdmitFrame` match. |
| **`Channel`** | `0x63` (`'c'`) | Multiplexed sub-channel framing (`RoomChannel`). | Matches `0x63` + 2-byte sub-id header. |
| **`Lobby`** | `0x65` (`'e'`) | Pre-room host election coordination (`LobbyMessage`). | Matches `LobbyMessage.isLobbyFrame`. |
| **`Heartbeat`** | `0x6b` (`'k'`) | Direct edge keep-alive ping/pong (`HeartbeatPartitionDetector`). | Matches full `"kuilt.heartbeat.ping"` string. |
| **`Relay`** | `0x72` (`'r'`) | Star-topology spoke-to-spoke forwarded envelopes. | Leading byte `0x72` (`RelayEnvelope`). |

Raw application sends via `Room.broadcast` or `Room.sendTo` that collide with reserved prefix classifiers are rejected with `ReservedRoomPrefix`. Sub-channel framing (`Room.channel`) eliminates this hazard by enveloping arbitrary payloads safely under the `Channel` prefix.

### 4.3 Multiplexed Sub-Channels (`RoomChannel`)
`Room.channel(id: String): Seam` provides lightweight, admit-gated sub-seams over an existing room:
- **Wire Framing:**
  ```
  [0x63 (CHANNEL_PREFIX)] [subId high byte] [subId low byte] [application payload ...]
  ```
- **Deterministic Derivation:** The 2-byte `subId` is computed purely from the string name via `channelSubId(id)`. Both sides calculate the exact same identifier without prior negotiation or registration rounds.
- **Safety Guarantee:** Payloads routed through a `RoomChannel` are unwrapped and delivered only to collectors of that specific channel ID, completely isolated from control frames and other channels.

### 4.4 Star Relay Forwarding (Host Relay)
On star-shaped networks (e.g. multi-device setups connecting to a central peer or LAN WebSocket hub):
- A spoke addressing another spoke calls `Room.sendTo(recipient, payload)`.
- Because no direct physical transport link exists, the spoke's `SeamRoom` automatically wraps the payload into a `RelayEnvelope` (`0x72`) and transmits it to the session host.
- The host inspects the destination `recipientId`, verifies admission, and forwards the payload along its established link to the recipient spoke.
- This gives Lava full logical mesh topology over any physical transport graph with zero custom routing code.

---

## 5. Discovery, Rendezvous, and Host Convergence

### 5.1 Discovery Feeds (`PeerDiscoverySource`, `DiscoveryRoster`)
Kuilt decouples discovery from connection:
- `PeerDiscoverySource` provides reactive cold flows of arrivals (`discoveries(): Flow<Tag>`) and departures (`departures(): Flow<Tag.peerKey>`).
- `DiscoveryRoster` folds multiple feeds (e.g., mDNS/Bonjour, Bluetooth/Nearby) into a unified `StateFlow<Set<Tag>>` for UI display.
- **Failure Isolation:** If a specific discovery transport fails, its feed terminates without crashing the unified roster coroutine.

### 5.2 The "Elect Late, Adopt Once" Principle
A core architectural principle in Kuilt (`docs/discovery-bootstrap.md`, `docs/host-election-design.md`) is that **peers must never elect a host over raw discovery rosters**.
- *Why?* Discovery feeds are eventually consistent, exhibit visibility asymmetry (peer A sees peer B before peer B sees peer A), contain ghosts (transports lacking departure signals), and carry transport-scoped identifiers. Attempting pre-connection election causes split-brain divergence.
- *The Solution:* Connect first, elect late.
  1. Peers establish physical transport connectivity via discovery rendezvous, forming a raw `Seam`.
  2. In the pre-room phase (`ElectionLobby`), peers evaluate the pure deterministic function:
     $$\text{host} = \min_{p \in \text{Seam.peers}} (p.\text{value})$$
  3. Every peer running the identical function on the connected set reaches consensus with **zero round-trip negotiation**.
  4. On session activation, the elected host commits, adopting the `Seam` into an authoritative `Room` via `ElectionOutcome.Adopted`.

---

## 6. CRDT Replication and Ephemeral Presence

Kuilt separates durable state replication from real-time ephemeral awareness:

### 6.1 State & Delta Replication: `Quilter` and `RoomReplicator`
`Quilter<S : Quilted<S>>` replicates any CRDT state over a `Seam`:
- **Delta Propagation:** Local mutations invoked via `apply` immediately broadcast `QuiltMessage.Delta` tagged with monotonic sequence numbers (`seq`).
- **Causal Stability GC:** Peers reply with `QuiltMessage.Ack`. Once all known peers acknowledge through sequence $k$, deltas $\le k$ are garbage collected.
- **Anti-Entropy Synchronization:** Background periodic Merkle root digests (`QuiltMessage.RootDigest`) are exchanged. If roots diverge, peers request `QuiltMessage.FullState` to converge immediately after network partitions.
- **Gap Detection:** Sequence tracking buffers out-of-order frames and requests `QuiltMessage.Resend` for dropped packets.
- **`RoomReplicator` Convenience Factory:**
  ```kotlin
  val docReplicator: Quilter<Fugue<SpanElement>> = RoomReplicator(
      room = sessionRoom,
      id = "doc-crdt",
      initial = Fugue.empty(),
      stateSerializer = Fugue.serializer(...),
      scope = sessionScope
  )
  ```
  `RoomReplicator` automatically binds the CRDT replication loop to the specified `Room.channel(id)` and derives the replica ID from `Room.selfId`.

### 6.2 Ephemeral Awareness: `EphemeralMap` and `EphemeralMapTracker`
High-frequency UI presence (remote cursors, active selections, visible scroll viewports) must not pollute durable CRDT logs:
- **Yjs Awareness Architecture:** Kuilt's `EphemeralMap<V>` gives each replica exactly one slot. A replica publishes its current cursor/view state or gracefully vacates it by publishing `null` with an incremented monotonic clock.
- **Clock Skew Immunity:** Clocks are monotonic per-replica and are never compared across different replicas.
- **Local Receive-Time TTL:** `EphemeralMapTracker` evaluates peer staleness strictly against local monotonic receive timestamps. If a peer drops connection without a graceful departure, local TTL expiration purges its cursor automatically.

---

## 7. Synthesized Architecture for Lava (`lava#4`)

Applying Kuilt's capabilities to Lava yields an elegant, dual-mode architectural blueprint:

```
┌─────────────────────────────────────────────────────────────────────────────────┐
│                              LAVA NETWORKING ENGINE                             │
├────────────────────────────────────────┬────────────────────────────────────────┤
│   MODE A: Background Personal Sync     │   MODE B: Real-Time Collaborative Room │
│   (Multi-Device Document & Tree Sync)  │   (Interactive Multi-User Editing)     │
├────────────────────────────────────────┼────────────────────────────────────────┤
│ • Transport: Direct LAN (mDNS + TCP /  │ • Transport: Local P2P Mesh (kuilt-nw) │
│   WebSocket) or P2P LinkSeam.          │   or Star with Relay (RoomHubSeam).    │
│ • Topology: 2-peer link or hub-and-    │ • Topology: N-peer Admitted Room       │
│   spoke star.                          │   (SeamRoom + ElectionLobby).          │
│ • Channels:                            │ • Channels:                            │
│   - "lava:sync:tree" (MovableTree)     │   - "doc:crdt" (Fugue<SpanElement>)    │
│   - "lava:sync:doc:<id>" (Fugue)       │   - "doc:presence" (EphemeralMap)      │
│ • Sync Strategy: Merkle RootDigest     │ • Sync Strategy: Low-latency live      │
│   anti-entropy + batch delta catch-up. │   deltas + active cursor broadcast.    │
└────────────────────────────────────────┴────────────────────────────────────────┘
```

### 7.1 Architecture for Background Personal Sync
1. **Device Pairing & Discovery:** Paired user devices discover each other over mDNS (`_lava-sync._tcp`).
2. **Session Model:** Each connected device pair forms a point-to-point `LinkSeam` or joins a private personal `Room`.
3. **Workspace Tree Sync:** Uses `RoomChannel("lava:sync:tree")` running `RoomReplicator<MovableTree>` to replicate folder structures and document catalog metadata.
4. **Document Sync:** When documents are updated offline, `Quilter` exchanges `RootDigest`. Only documents with mismatched root hashes request full state or delta catch-up, conserving battery and network bandwidth.

### 7.2 Architecture for Real-Time Collaborative Sessions
1. **Session Formation:** A host creates a collaboration session for a document or workspace, or peers discover each other on LAN and converge via `ElectionLobby.electHost`.
2. **Channel Layout:**
   - **`Room.channel("doc:content")`**: Replicates the primary `Fugue` sequence CRDT containing text and formatting spans via `RoomReplicator`.
   - **`Room.channel("doc:presence")`**: Replicates user presence (`UserPresence(cursorPosition, selectionRange, viewportRect)`) via `EphemeralMapTracker` broadcasting over raw channel frames.
3. **Topology Resilience:** If peers are on Apple platforms supporting `kuilt-nw`, Kuilt forms a hardware-accelerated full mesh. If peers are on heterogeneous devices connecting through an elected host, `SeamRoom` automatically routes frames through **Star Relay Forwarding** (`0x72`). In both scenarios, application code remains completely invariant.

---

## 8. Recommendations for Decision Ticket `lava#4`

When claiming and resolving ticket **`lava#4`** (`04-kuilt-fabric-topology-and-session-rooms.md`), the following architectural decisions should be codified:

1. **Adopt `Room` as the Universal Collaboration Boundary:** Do not build custom session or framing abstractions over raw `Seam`. Rely on `SeamRoom` for admission gating, heartbeats, and prefix multiplexing.
2. **Use `RoomChannel` Multiplexing:** Isolate durable CRDT operations (`Fugue`, `MovableTree`) from ephemeral awareness traffic (`EphemeralMap`) using Kuilt's native 3-byte sub-channel framing.
3. **Embrace "Elect Late, Adopt Once":** Use `ElectionLobby` (`min(PeerId)`) for zero-ceremony local P2P session hosting, eliminating split-brain host divergence.
4. **Leverage Star Relay Forwarding:** Depend on Kuilt's built-in `RelayEnvelope` (`0x72`) to handle heterogeneous networks transparently without writing custom mesh forwarding logic.
5. **Separate Storage Sync from Active Presence:** Personal background synchronization should leverage `Quilter`'s Merkle digest anti-entropy over quiet channels, while active editing sessions bind `EphemeralMapTracker` for fluid cursor rendering.
