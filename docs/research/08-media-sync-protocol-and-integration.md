# Research: Media Sync Protocol Extensions for `KeyedQuilter` and Integration Topology

**Date:** 2026-12-12  
**Branch:** `media-support`  
**Context:** Lava Core Synchronization Architecture — Primary-Source Investigation on Extending `KeyedQuilter` / Sync Rooms to Support Media Blobs (Images, Documents, Audio/Video) and Evaluating Channel/Seam Integration Topologies  
**Primary Sources:** Lava `core-sync` / `core-foundation` / `core-identity` / `core-tree` / `ui-app` sources, Lava ADRs (`0003`, `0004`, `0005`, `0020`, `0027`), Kuilt v0.7.3 & v0.7.8 (`us.tractat.kuilt:*`), Ktor `ktor-websockets` v3.5.2, `cryptography-core` v0.6.0, `iroh-blobs` & Bao specs, IPFS Bitswap 1.2.0 spec, Automerge docs, Matrix E2EE spec, and `age` / STREAM AEAD spec.

---

## 1. Executive Summary

Lava's current synchronization engine, `KeyedQuilter<K>`, replicates mutable CRDT entities (`Catalog`, `Devices`, `Contacts`, `Settings`, `RootAccessPolicy`, `MovableTree`, and `Document`s) over a single `MuxSeam` sub-seam (Tag `0x00`) inside each `Personal Sync Room` (`lava:user:<userId>`) and `Shared Root Sync Room` (`lava:root:<rootId>`), alongside ephemeral awareness (`RoomPresenceReplicator`) on Tag `0x01`.

This research investigates two core questions against primary sources in Lava, Kuilt, and P2P blob-sync specifications:
1. **Protocol Design**: How can Lava's synchronization architecture be extended to replicate binary media (images, PDFs, audio, video) reliably across LAN WebSocket, Apple Network.framework, Android Nearby Connections, and WasmJS?
2. **Integration Topology**: Should media transfer live directly inside `KeyedQuilter` (`MuxSeam` Tag `0x00`), on a separate `MuxSeam` tag (`0x02`) or `RoomChannel` within the existing `Sync Room`, or on an entirely separate `Seam` / `Room`?

### Key Findings

1. **Do NOT put raw media bytes inside CRDTs or `KeyedQuilter` (`0x00`)**:
   - `KeyedQuilter` assumes single-frame `SyncResponse(payload: ByteArray)` transfers, eager anti-entropy pulls for every divergent key in `listSummaries()`, a `4 MiB` `pendingDeltas` cap, inline receive-loop merging, and CRDT causal mechanics (`VersionVector` gossip, `CutFrontier` compaction, `CausalWatermark` slicing) that do not apply to immutable content-addressed blobs (`core-sync/src/KeyedQuilter.kt`, `KeyedQuiltMessage.kt`, `KeyedQuilterConfig.kt`).
   - Pushing a single multi-megabyte image through `KeyedQuilter` evicts active document CRDT deltas, stalls incoming CRDT message processing, and risks exceeding transport payload limits or triggering false `HeartbeatPartitionDetector` 15-second timeouts.
   - Instead, **CRDTs synced via `KeyedQuilter` (`0x00`) should carry only lightweight, immutable media metadata/references** (content hash, size, media type, optional tiny inline placeholder/thumbnail, and encryption descriptor), while raw media bytes move over a pull-based, chunked, resumable content-addressed transfer protocol.

2. **Kuilt v0.7.3 (and v0.7.8) provides NO blob, chunking, or streaming primitive**:
   - Primary-source inspection of `kuilt-core`, `kuilt-session`, `kuilt-quilter`, and `kuilt-bolt` in both v0.7.3 and v0.7.8 confirms that the only chunking in Kuilt is internal to `kuilt-nearby` (`ChunkCodec.kt:31`, `32 KiB - header`). Chunking, resumable range requests, integrity verification, and flow control must live in Lava.
   - Kuilt's transport architecture introduces **two critical head-of-line (HoL) blocking hazards** whenever bulk data shares a `Seam` with interactive CRDT/presence traffic:
     - `LinkSeam` uses a single FIFO outbox (`Channel(256, SUSPEND)`) drained by one `writeLoop` shared across all channels *and* `HeartbeatPartitionDetector` (`LinkSeam.kt:100-110`).
     - `MuxBase` feeds every channel's `Spool(256, SUSPEND)` from a single shared incoming collector coroutine (`MuxBase.kt:52-86`); if a bulk media consumer blocks on disk I/O and fills its spool, it freezes CRDT (`0x00`) and presence (`0x01`) delivery on the entire `MuxSeam`.

3. **Recommended Integration Topology — Phased Hybrid (`MuxSeam` Tag `0x02` behind a Priority-Scheduled Seam, with a Pluggable Out-of-Band Seam Boundary)**:
   - **Phase 1 (Recommended Default)**: Mount a dedicated, pull-based **`MediaReplicator`** on **`MuxSeam` Tag `0x02`** inside existing `Personal Sync Room`s and `Shared Root Sync Room`s, reusing existing admission (`DeviceCertificate`), `roomKey` bearer secrets, `min(PeerId)` host-election re-adoption (`RoomChannelSeamProxy`), and `Star Relay` (`0x72`). Pair it with:
     - A thin **`PrioritizedSeam`** scheduler between `RoomChannelSeamProxy` and `MuxSeam` so Tag `0x00` (CRDT) and Tag `0x01` (Presence) strictly preempt Tag `0x02` (Media);
     - Dynamic chunk sizing (`min(64 KiB, maxPayloadBytes - overhead)`, shrinking to `16 KiB` on Nearby/constrained links, re-read on every send);
     - Credit-based sliding-window flow control (`4–8` chunks in flight per peer, well below `MuxBase`'s `256`-frame spool and `SeamRoom`'s `64`-frame `RELAY_FORWARD_CAPACITY`);
     - Non-blocking handoff from Tag `0x02`'s `incoming` flow so `MuxBase`'s shared collector never stalls.
   - **Phase 2 (Optional Large-Media Offload)**: Keep `MediaReplicator` coded against a narrow `Seam`-based channel abstraction so future bulk transports (an on-demand dedicated `Seam`, Android Nearby `Payload.fromStream`, or an `iroh-blobs`/HTTP range relay for >10 MiB video/audio) can be plugged in without changing the wire protocol or `MediaStore`.

4. **Do NOT store large media blobs in `SqliteDurableStore` (`lava.db`)**:
   - `LavaDatabase` serializes all CRDT writes, FTS5 search queries, and tree projections through a single `Mutex` (`core-foundation/src/storage/LavaDatabase.kt:23-60`), `SqliteDurableStore` encodes/decodes whole `ByteArray`s with CBOR (`DurableStore.kt:36-41`), and `wasmJs` transfers whole query rows across the `opfs-sahpool` Web Worker boundary (`lava-sqlite-worker.mjs:100-111`).
   - Media bytes belong in a dedicated content-addressed **`MediaStore`** (filesystem CAS via `kotlinx-io` on JVM/Android/iOS; OPFS files or chunked IndexedDB outside `lava.db` on WasmJS), with SQLite holding only lightweight index/pin/LRU metadata.

---

## 2. Primary-Source Baseline: `KeyedQuilter` and Lava's Current Sync Stack

### 2.1 Current Room & `MuxSeam` Wiring

Per [ADR-0020](../adr/0020-single-responsibility-stores-and-mux-seam-replication.md) and verified directly in `core-sync`:

- `LavaNetworkRoomManager.startRoomLifecycle` (`core-sync/src/net/LavaNetworkRoomManager.kt:183-205`) weaves one underlying `rawSeam` via `loom.weave(Rendezvous.New(pattern))`, wraps it in `NonClosingSeamView` (for `SeamRoomFactory.adopt` re-adoptions across `min(PeerId)` host elections) and `RoomChannelSeamProxy` (forwarding admitted `Room.incoming` and `Room.broadcast`/`sendTo`), and instantiates a single `MuxSeam(proxy, scope)` per room.
- `LavaSyncCoordinator` (`core-sync/src/LavaSyncCoordinator.kt:190-222, 235-276`) binds two sub-seam consumers to each room's `MuxSeam`:

| Sync Room (`Room`) | `MuxSeam` Tag | Consumer | Key Type (`K`) |
| :--- | :--- | :--- | :--- |
| **Personal Sync Room** (`lava:user:<userId>`) | `0x00` | `KeyedQuilter<UserSyncKey>` | `Catalog`, `Devices`, `Contacts`, `Settings` (P0); `Root.Tree(rootId)` (P1); `Root.Doc(rootId, docId, docTypeId)` (P2) (`core-sync/src/SyncKeys.kt:9-31`) |
| | `0x01` | `RoomPresenceReplicator` | Ephemeral `RoomPresenceFrame(docId, EphemeralMap<PeerPresence>)` (`core-sync/src/RoomPresenceReplicator.kt:27-31`) |
| **Shared Root Sync Room** (`lava:root:<rootId>`) | `0x00` | `KeyedQuilter<RootSyncKey>` | `Policy` (P0); `Tree` (P1); `Doc(docId, docTypeId)` (P2) (`core-sync/src/SyncKeys.kt:34-44`) |
| | `0x01` | `RoomPresenceReplicator` | Ephemeral `RoomPresenceFrame` filtered to `treeStore.docIdsForRoot(rootId)` (`LavaSyncCoordinator.kt:274`) |

### 2.2 Concrete Architectural Constraints Inside `KeyedQuilter`

Direct inspection of `core-sync/src/KeyedQuilter.kt`, `core-sync/src/KeyedQuiltMessage.kt`, `core-sync/src/KeyedQuilterConfig.kt`, and `core-foundation/src/sync/EntityBinding.kt` reveals five concrete structural incompatibilities with bulk binary media:

1. **Single-Frame Full-Entity Transfers (`SyncResponse`)**:
   - `KeyedQuiltMessage.SyncResponse` carries the entire entity snapshot or slice in a single `payload: ByteArray` (`KeyedQuiltMessage.kt:84-89`), emitted via a single `seam.sendTo(peer, cborBytes)` call (`KeyedQuilter.kt:529-537, 667-671`). There is no chunking, offset/range addressing, incremental persistence, or resumption on disconnect.
   - `EntityBinding` (`core-foundation/src/sync/EntityBinding.kt:42-52`) forces every entity to materialize its full state as an in-memory `ByteArray` (`encodeFullState(): ByteArray`, `decodeAndMerge(bytes: ByteArray): MergeOutcome`).

2. **Eager Anti-Entropy Pull for All Summarized Keys**:
   - Every `antiEntropyInterval` (`500ms`, `KeyedQuilterConfig.kt:9`), `KeyedQuilter` calls `refreshAllSummariesLockedSync()` and broadcasts `CollectionDigest(collectionRoot, inlineSummaries)` (`KeyedQuilter.kt:185-190, 445-452`).
   - Whenever `msg.collectionRoot != localRoot`, the receiver sends `KeyDigestRequest(keys = null)` (`KeyedQuilter.kt:479-481`), receives every Priority `>= 2` summary in `KeyDigest`, and **unconditionally enqueues a `SyncRequest` for every key that is missing locally or has a differing `stateRoot`** (`KeyedQuilter.kt:497-514`).
   - Any media key exposed through `KeyedEntityProvider.listSummaries()` would therefore be eagerly downloaded by every connected peer regardless of whether a document is opened or pinned—violating ADR-0003 Decision #4 (*Lazy Document Sync with Pinning*).

3. **Small Shared `pendingDeltas` Buffer Eviction**:
   - `KeyedQuilterConfig` caps outbound delta retention at `maxPendingDeltaEntries = 256` and `maxPendingDeltaBytes = 4 MiB` (`KeyedQuilterConfig.kt:13-14`).
   - Calling `KeyedQuilter.apply(key, bytes)` with a 5 MiB image immediately evicts every retained CRDT delta across all keys (`KeyedQuilter.kt:262-281`), advancing `minRetainedSeq` and forcing peers requesting `Resend` to fall back to expensive full-state `SyncResponse` transfers (`KeyedQuilter.kt:387-389, 408-420`).

4. **Inline Receive-Loop Processing & Serial Worker Execution**:
   - `KeyedQuilter`'s incoming collector (`KeyedQuilter.kt:142-151`) invokes `handleMessage(sender, msg)` sequentially inline; `handleSyncResponse` (`KeyedQuilter.kt:541-550`) directly executes `binding.use { it.decodeAndMerge(msg.payload) }` (including disk persistence) on the receive loop, blocking all subsequent `Delta`, `AckBatch`, `CollectionDigest`, and `Delivered` frames on Tag `0x00`.
   - Furthermore, `runSyncWorker` (`KeyedQuilter.kt:645-659`) runs a single coroutine loop that awaits `semaphore.withPermit { runSuspendCatching { task.action() } }` inline without launching child coroutines, meaning outbound/inbound sync tasks execute **one at a time** despite `maxConcurrentOutboundSyncs = 4` (`KeyedQuilterConfig.kt:16-17`). A slow media transfer in that queue stalls higher-priority `Policy` (P0) and `Tree` (P1) sync tasks until the current action completes.

5. **CRDT Causal Machinery Mismatch**:
   - `KeyedQuilter` is purpose-built for mutable CRDT convergence: per-`(ReplicaId, K)` ordered delivery (`nextExpectedSeq`, `pendingInbound`), 50ms `AckBatch`, 250ms `Delivered` `VersionVector` gossip, `CutFrontier` tombstone compaction, and `CausalWatermark` incremental slicing (`KeyedQuilter.kt:93-115, 552-625`).
   - Immutable content-addressed media blobs never mutate, never produce deltas, never merge concurrently, and never compact tombstones. Their digest *is* their complete version identity.

---

## 3. Primary-Source Baseline: Kuilt v0.7.3 (and v0.7.8) Transport & Framing Constraints

Primary-source inspection of `us.tractat.kuilt:{kuilt-core,kuilt-session,kuilt-quilter,kuilt-liveness,kuilt-websocket,kuilt-nw,kuilt-nearby,kuilt-bolt}:0.7.3` (and upstream `0.7.8`) plus Ktor `io.ktor:ktor-websockets:3.5.2` establishes the exact lower-layer boundaries Lava must respect.

### 3.1 No Upstream Blob, Chunking, or Streaming Abstraction

- **Kuilt v0.7.3 and v0.7.8** contain **no blob, stream, or application-level chunking primitive** in `kuilt-core`, `kuilt-session`, `kuilt-quilter`, or `kuilt-bolt`.
  - Upstream `kuilt-quilter` `0.7.3 -> 0.7.8` adds only `VectorDigest`/`StateReply` anti-entropy and `CompactionProgress`.
  - Upstream `kuilt-session` `0.7.8` adds per-member bounded inboxes (`MemberInbox.kt`, `FramesLost.kt`) for loss signaling rather than bulk streaming.
  - `kuilt-bolt` (`Bolt.kt:70`) is an append-only CRC-checked CBOR operation log (`InMemoryBolt`, `MappedBolt`, `PosixMappedBolt`) that holds whole typed `Op` byte arrays with no streaming read/write API; it is unsuitable for multi-megabyte media storage.

### 3.2 Transport Payload Budgets and Framing Overhead

| Layer / Transport Ply | Source Reference | Effective Payload / Frame Limit | Framing Overhead & Enforcement Semantics |
| :--- | :--- | :--- | :--- |
| **`Seam.maxPayloadBytes`** | `kuilt-core`: `Seam.kt:135-195`, `LinkSeam.kt:96,120-135`, `MeshSeam.kt:517` | Dynamic `min` across live links (`null` = unknown) | `sendTo` throws `PayloadTooLarge` (`PayloadTooLarge.kt`); **`broadcast` silently drops oversized frames**. `Room.kt:237` explicitly warns that reading `maxPayloadBytes` once before a chunk loop is a bug—re-read per chunk. |
| **`kuilt-nw` (macOS / iOS)** | `NwFraming.kt:14,41`, `NwSeam.kt:142`, `RealNwApi.kt:1419` | **`16 MiB`** (`DEFAULT_MAX_FRAME_SIZE`) | 4-byte length prefix; receives read in `64 KiB` (`RECEIVE_MAX_LENGTH = 65_536u`) reads; publishes `16 MiB` as `maxPayloadBytes`. |
| **`kuilt-nearby` (Android)** | `ChunkCodec.kt:31,127,261`, `GmsNearbyApi.kt:142` | Internal chunks of **`32 KiB - header`** (`MAX_BYTES_DATA_SIZE`) | Only transport with internal chunking (`Payload.fromBytes`); `DEFAULT_MAX_PENDING_MESSAGES = 16` concurrent reassemblies. Large frames fan out into hundreds of 32 KiB BT/WiFi-Direct packets. |
| **`kuilt-websocket` / `MdnsWebSocketMeshLoom`** | `ui-app/src@jvm/net/MdnsWebSocketMeshLoom.kt:95,566-583`; Ktor `RawWebSocketCommon.kt:34,44`, `RawWebSocketJvm.kt:22,68` | `maxPayloadBytes = null`; Ktor default `maxFrameSize = Int.MAX_VALUE` | Sends entire payload as a single `Frame.Binary(fin = true)` guarded by per-link `link.sendMutex` (`MdnsWebSocketMeshLoom.kt:290,569-580`); reads whole frames via `readBytes()`. No fragmentation or stream multiplexing. |
| **`MuxSeam` (`kuilt-core`)** | `MuxSeam.kt:47`, `NamedMux.kt:14`, `MuxBase.kt:97,102` | `delegate.maxPayloadBytes - 1` | 1-byte tag (`0x00..0xFF`, 256 channels max). Allocates a fresh `ByteArray` copy on every send (`framing.wrap(payload)`). |
| **`Room` & `RoomFramePrefix`** | `kuilt-session`: `RoomFramePrefix.kt`, `Room.kt:141-151` | `seam.maxPayloadBytes - 256` (when relayed) | Leading bytes `0x61` (`a`), `0x63` (`c`), `0x65` (`e`), `0x6b` (`k`), `0x72` (`r`) are reserved on raw `Room.broadcast`/`sendTo` (throws `ReservedRoomPrefix`). Safe `MuxSeam` tags on `RoomChannelSeamProxy` avoid these 5 bytes (e.g., `0x00`, `0x01`, `0x02`). |
| **`RoomChannel`** | `kuilt-session`: `RoomChannel.kt:68,184-185,209-223` | `room.maxPayloadBytes - 3` | 3-byte header (`0x63` + 2-byte deterministic `subId`). Conservative, route-independent budget. |
| **Star Relay (`0x72`)** | `kuilt-session`: `RelayEnvelope.kt:67`, `SeamRoom.kt:368,2460,2506,2514,2553` | `RELAY_ENVELOPE_BUDGET = 256` bytes | Host forwards spoke-to-spoke frames via a bounded queue of **`RELAY_FORWARD_CAPACITY = 64`** frames with a per-recipient send deadline equal to `HeartbeatConfig.interval` (**5 s**). |

### 3.3 Head-of-Line (HoL) Blocking and Heartbeat Liveness Hazards

Three mechanics in Kuilt's source code directly constrain how bulk media traffic can safely share a connection with CRDTs and presence:

1. **Single FIFO Outbox per Transport Link (`LinkSeam.kt:100-110`, `DeliveryPolicy.kt:19`)**:
   - `LinkSeam` queues all outbound frames into a single `Channel<ByteArray>(capacity = 256, onBufferOverflow = SUSPEND)` drained in strict FIFO order by one `writeLoop` coroutine (and `MdnsWebSocketMeshLoom` serializes all writes to a peer behind one `link.sendMutex`, `MdnsWebSocketMeshLoom.kt:569-580`).
   - There is no transport-level stream priority or frame interleaving. Enqueueing 200 media chunks queues every subsequent CRDT `Delta`, presence cursor update, and heartbeat ping behind all 200 chunks.

2. **Shared `MuxBase` Collector Backpressure Hazard (`MuxBase.kt:52-86`)**:
   - `MuxBase` subscribes to `delegate.incoming` once via `shareIn(scope, Eagerly, replay = 0)` and fans out frames in a single collector coroutine calling `spool.deliver(...)` on each channel's `Spool(DeliveryPolicy.Reliable)` (`capacity = 256`, `SUSPEND`).
   - **Consequence**: If a `MediaReplicator` on `MuxSeam` Tag `0x02` performs blocking disk writes or slow decryption directly inside its `seam.incoming.collect` loop and allows its 256-slot `Spool` to fill, **`MuxBase`'s shared collector suspends—halting inbound delivery for Tag `0x00` (`KeyedQuilter`) and Tag `0x01` (`RoomPresenceReplicator`) across the entire room!**

3. **Heartbeat Partition Timeout Coupling (`HeartbeatConfig.kt:13-49`)**:
   - Verified in `kuilt-liveness:0.7.3` (`commonMain/us/tractat/kuilt/liveness/HeartbeatConfig.kt`):
     - `interval = 5.seconds`
     - `timeout = 15.seconds` — explicitly documented as *"How long without any inbound frame (ping or application) before the peer is considered unresponsive."*
     - `reconnectWindow = 60.seconds`
   - **Consequence**: Sending an unchunked `10 MiB` binary frame over a `500 KiB/s` link (e.g., mobile Wi-Fi or Bluetooth/Nearby) takes **20 seconds** before a single inbound frame completes delivery—directly exceeding `HeartbeatConfig.timeout` (15 s) and triggering a **false partition/disconnect**! Conversely, sending small `16–64 KiB` chunks ensures continuous frame arrival well within 15 seconds *and* allows heartbeats and CRDT deltas to interleave between chunks.

---

## 4. External Primary-Source Patterns for P2P Blob & Encrypted Media Sync

To avoid reinventing settled distributed-systems mechanics, we surveyed primary specifications and first-party implementations across P2P blob protocols and E2EE attachment systems.

### 4.1 Content Addressing, Chunk Groups, and Verified Streaming (`iroh-blobs` & Bao)

- **Protocol & Data Model** (`iroh-blobs` [README.md](https://raw.githubusercontent.com/n0-computer/iroh-blobs/main/README.md), [src/protocol.rs](https://raw.githubusercontent.com/n0-computer/iroh-blobs/main/src/protocol.rs)):
  - A *Blob* is pure bytes with zero embedded metadata; a *Link* is a 32-byte BLAKE3 hash; a *HashSeq* is a blob of concatenated 32-byte hashes (used for collections / batching small blobs without one RTT per blob).
  - Range requests (`GetRequest` carrying `ChunkRangesSeq`) operate at a minimum granularity of **16 KiB chunk groups** (`16 × 1 KiB` BLAKE3 chunks; worst-case proof overhead ≈ 2 chunk groups per range). Resumable transfers simply re-request the missing chunk ranges.
  - `iroh-blobs` explicitly declares graph traversal and peer discovery as **non-goals**: who holds a hash is discovered out of band (e.g., via CRDT metadata or a separate gossip/docs protocol), and the blob protocol mounts on its own QUIC ALPN (`iroh_blobs::ALPN`, [src/lib.rs](https://raw.githubusercontent.com/n0-computer/iroh-blobs/main/src/lib.rs)) so blob streams remain isolated from control/doc streams.
- **Verified Streaming** (Bao [docs/spec.md](https://raw.githubusercontent.com/oconnor663/bao/master/docs/spec.md)):
  - Bao stores an outboard Merkle tree of 1 KiB BLAKE3 chunks separately from the payload; slices embed required sibling hashes inline so a receiver verifies every chunk against the root hash **before emitting or persisting bytes**.

### 4.2 Pull-Based Discovery & Want/Have Exchange (IPFS Bitswap 1.2.0)

- **Spec** ([specs.ipfs.tech/bitswap-protocol](https://specs.ipfs.tech/bitswap-protocol/)):
  - Bitswap 1.2.0 splits discovery from transfer via `WantHave` (cheap probe: "do you have CID X?") and `WantBlock` (fetch bytes), answered with `Have`, `DontHave` (explicit negative reply when `sendDontHave` is set, preventing stalled timeouts), or raw block data.
  - Block sizes of `<= 2 MiB` are recommended; larger files are split into DAG/chunk blocks.
- **Lesson for Lava**: In a multi-peer `Sync Room` (2–50 peers per ADR-0004), a peer needing an image must not blindly broadcast `Get` to all peers (which causes $N\times$ redundant uploads). A lightweight `HaveQuery` -> `Have`/`DontHave` probe lets the requester pick one peer (or stripe chunk ranges across multiple peers) before pulling bytes.

### 4.3 Keeping Binary Blobs Out of CRDT State (Automerge & Local-First Practice)

- Automerge's document model ([automerge.org/docs/reference/documents](https://automerge.org/docs/reference/documents/)) provides a `Byte arrays` scalar for small binary values, not a blob store. Embedding megabyte attachments directly in CRDT op-logs bloats snapshots, compaction state, and anti-entropy digests for every peer forever.
- Standard local-first architecture keeps only immutable metadata pointers (`{ blobHash, size, mediaType, dimensions, keyRef }`) inside the CRDT, replicating actual bytes lazily over a content-addressed blob channel.

### 4.4 End-to-End Encrypted Attachments & Chunked AEAD (Matrix & `age` / STREAM)

- **Matrix E2EE Attachment Pattern** ([matrix-spec: end_to_end_encryption.md](https://raw.githubusercontent.com/matrix-org/matrix-spec/main/content/client-server-api/modules/end_to_end_encryption.md)):
  - Each attachment is encrypted with a **fresh, single-use CSPRNG 256-bit symmetric key and IV** (Matrix uses AES-256-CTR; modern designs prefer AEAD).
  - The key, IV, URI, and a **cryptographic hash of the ciphertext** are stored inside the already-E2EE room event (Lava's equivalent: the Root-encrypted CRDT metadata).
  - The spec mandates **verifying the ciphertext hash before decrypting or using the media**, ensuring corrupted or tampered bytes from untrusted relays or peers are rejected prior to decryption.
- **Chunked AEAD — `age` / STREAM Construction** ([C2SP/age.md](https://raw.githubusercontent.com/C2SP/C2SP/main/age.md); Hoang, Reyhanitabar, Rogaway, Vizár, [ePrint 2015/189](https://eprint.iacr.org/2015/189)):
  - A fresh 16-byte random nonce is generated per file; the payload key is derived via `HKDF-SHA-256(ikm = fileKey, salt = nonce, info = "payload")`.
  - The payload is split into **`64 KiB` chunks**, each encrypted with an AEAD cipher using a 12-byte nonce constructed as an **11-byte big-endian chunk counter concatenated with a 1-byte final-chunk flag (`0x00` for non-final chunks, `0x01` for the final chunk)**.
  - This prevents **chunk reordering, chunk substitution, and silent truncation attacks** while allowing independent verification and decryption of any chunk range during resumable streaming!
- **Mapping to Lava's Existing Zero-New-Dependency Crypto Stack** (`dev.whyoleg.cryptography:cryptography-core:0.6.0`, verified in `Digest.kt:55`, `HKDF.kt:27`, `ChaCha20Poly1305.kt:28`, and `core-identity/src/access/KeyManagementService.kt:5,127-152`):
  - Lava already depends on `SHA256`, `HKDF`, `AES.GCM`, and `ChaCha20Poly1305` via `cryptography-core:0.6.0`, and **does not** currently include BLAKE3.
  - Standardizing on **`AES-256-GCM` + `HKDF-SHA-256` + `SHA-256`** requires **zero new dependencies** and enjoys hardware-accelerated native support across all five Lava targets (`jvm`, `android`, `iosArm64`, `iosSimulatorArm64`, and `wasmJs` WebCrypto—noting that WebCrypto natively supports `AES-GCM`, `SHA-256`, and `HKDF`, whereas it does not expose `ChaCha20-Poly1305`).

---

## 5. Comparative Evaluation of Integration Topologies

This section directly evaluates the architectural options for integrating media synchronization into Lava's `Sync Room` / `KeyedQuilter` stack.

```
Option 1 (Inside 0x00)           Option 2 (MuxSeam 0x02) [RECOMMENDED Ph.1]     Option 4 (Separate Seam)
======================           ==========================================     ========================
Room / RoomChannelSeamProxy      Room / RoomChannelSeamProxy                    Control Room       Media Seam (on-demand)
  └─ MuxSeam                       └─ PrioritizedSeam (High: 00/01, Low: 02)      └─ MuxSeam         └─ MediaReplicator
       ├─ 0x00 KeyedQuilter             └─ MuxSeam                                     ├─ 0x00 CRDT       (own socket /
       │       (+ blobs)                     ├─ 0x00 KeyedQuilter (CRDTs)              └─ 0x01 Pres.       own LinkSeam)
       └─ 0x01 Presence                      ├─ 0x01 RoomPresenceReplicator
                                             └─ 0x02 MediaReplicator (Blobs)
```

### 5.1 Option-by-Option Analysis

#### Option 1: Directly Inside `KeyedQuilter<K>` (`MuxSeam` Tag `0x00`)

- **Variant 1A — Model media as standard `EntityBinding` keys (`UserSyncKey.Root.Media` / `RootSyncKey.Media`)**:
  - **Verdict: Unviable.** Fails immediately against `KeyedQuilter`'s core invariants: `SyncResponse` sends whole `ByteArray` payloads in one frame (`KeyedQuiltMessage.kt:87`), `handleKeyDigest` pulls every missing key eagerly (`KeyedQuilter.kt:497-514`), `pendingDeltas` (`4 MiB` cap) gets wiped out by a single image (`KeyedQuilterConfig.kt:14`), `handleSyncResponse` blocks the incoming receive loop inline (`KeyedQuilter.kt:541-550`), and `KeyedQuilter` wastes CPU running `VersionVector` gossip and `CutFrontier` compaction on immutable bytes.
- **Variant 1B — Extend `KeyedQuiltMessage<K>` with dedicated chunked blob messages (`BlobHave`, `BlobGet`, `BlobChunk`) on Tag `0x00`**:
  - **Verdict: Poor separation of concerns with residual HoL risk.** Even with separate CBOR message variants, blob chunks still share `KeyedQuilter`'s single CBOR receive loop (`seam.incoming.collect`, `KeyedQuilter.kt:143`), its single `MuxBase` `Spool(256)` slot budget, and an already-large class (`KeyedQuilter.kt` is 721 LOC with `@Suppress("LargeClass", "TooManyFunctions")`). It violates ADR-0020's single-responsibility design without gaining any protocol advantage over Tag `0x02` (both ride the same `MuxSeam` and `Room`).

#### Option 2: Dedicated `MuxSeam` Sub-Seam Tag `0x02` Inside Existing Sync Rooms

- Reuse the existing admitted `Room`, `RoomChannelSeamProxy`, and `MuxSeam` (`LavaNetworkRoomManager.kt:200-204`), allocating Tag **`0x02`** to a dedicated `MediaReplicator` alongside Tag `0x00` (`KeyedQuilter`) and Tag `0x01` (`RoomPresenceReplicator`).
  - Note on Tag Safety: Tag `0x02` does not collide with `RoomFramePrefix` (`0x61, 0x63, 0x65, 0x6b, 0x72`).
- **Strengths**:
  - **Zero extra network setup**: Reuses existing mDNS/NW/Nearby connections, Ed25519 `DeviceCertificate` admission, `roomKey` bearer secrets, `min(PeerId)` host-election re-adoption (`RoomChannelSeamProxy`), and `Star Relay` (`0x72`).
  - **Clean ADR-0020 layering**: `KeyedQuilter` (`0x00`) remains a pure CRDT engine; `RoomPresenceReplicator` (`0x01`) remains pure awareness; `MediaReplicator` (`0x02`) owns pull-based, chunked, credit-controlled blob transfer.
  - **Atomic `Key Epoch` lifecycle**: `LavaSyncCoordinator.rotateSharedRootEpoch` (`LavaSyncCoordinator.kt:498-514`) already tears down and re-binds room consumers on epoch rotation; resumable `ChunkRange` requests resume smoothly on the new epoch room.
  - **Zero radio contention on mobile**: Avoids opening a second concurrent Nearby Connections or Apple NW service session.
- **Required Mitigations (from Kuilt 0.7.3 primary sources)**:
  1. **Outbound Priority Scheduling (`PrioritizedSeam`)**: Wrap `RoomChannelSeamProxy` with a small priority-scheduling `Seam` before `MuxSeam` (or inspect the 1-byte `MuxSeam` tag inside the wrapper) so `0x00` (CRDT) and `0x01` (Presence) frames ALWAYS jump ahead of `0x02` (Media chunks) before entering `LinkSeam`'s FIFO writer, with a small concurrency cap (e.g., 1–2 media frames pushed into `LinkSeam` at a time) so `LinkSeam`'s 256-frame outbox stays empty for heartbeats and keystrokes.
  2. **Non-Blocking Inbound Drain on Tag `0x02`**: `MediaReplicator` must immediately move incoming chunks off Tag `0x02`'s `Seam.incoming` into a bounded internal channel (sized to the receiver's active credit window, `<= 32` chunks total) so `MuxBase`'s shared collector coroutine (`MuxBase.kt:79-86`) never suspends waiting on disk I/O.
  3. **Tight Credit Window & Small Chunks**: Keep `maxInFlightChunks` small (`4–8` per peer) and chunk payload `<= min(64 KiB, maxPayloadBytes - 512)` (or `16 KiB` over Nearby / Star Relay) so `SeamRoom`'s `RELAY_FORWARD_CAPACITY = 64` and `HeartbeatConfig.timeout = 15s` are never threatened.

#### Option 3: Dedicated Kuilt `Room.channel("lava:media")` (`RoomChannel`)

- Kuilt's `Room.channel(id)` wraps payloads in a 3-byte header (`0x63` + 2-byte `subId`, `RoomChannel.kt:68`).
- **Comparison against Option 2 (`MuxSeam` Tag `0x02`)**:
  - In Lava's current `LavaNetworkRoomManager`, `MuxSeam` sits *above* `RoomChannelSeamProxy` specifically so sub-seams survive `min(PeerId)` host-election re-adoptions without closing (`RoomChannelSeamProxy.kt:24-30`). Opening a `RoomChannel` directly on `Room` would tear down on every host re-adoption unless wrapped in a second proxy, adds 3 bytes instead of 1 byte per frame, and still shares the exact same underlying `LinkSeam` writer and `SeamRoom` dispatch loop as `MuxSeam` Tag `0x02`.
  - **Verdict**: Strictly dominated by Option 2 (`MuxSeam` Tag `0x02`) under ADR-0020.

#### Option 4: Separate Dedicated Media `Seam` / `Room` (`lava:media:user:<userId>` / `lava:media:root:<rootId>`)

- Weave an on-demand second `Seam` (or `SeamRoom`) dedicated exclusively to bulk media transfer, closed after an idle timeout.
- **Strengths**:
  - **True OS/Socket-Level Isolation**: On TCP/WebSocket (`MdnsWebSocketMeshLoom`) and Apple NW (`kuilt-nw`), a separate `Seam` opens independent sockets with independent `LinkSeam` writers and `MuxBase` collectors—eliminating application-layer HoL blocking completely.
  - **Transport-Native Bulk Offload**: Enables future plies to use streaming file APIs (Android Nearby `Payload.fromStream`/`Payload.fromFile`, HTTP Range over LAN/relay, or `iroh-blobs` QUIC streams) without touching the interactive control room.
- **Weaknesses**:
  - **Connection & Discovery Overhead**: Adds extra mDNS advertisements (`_lava._tcp`), duplicate peer dialing, duplicate admission handshakes (if `SeamRoom`) or custom `roomKey`/certificate auth (if raw `Seam`), and extra cold-start latency before the first inline image can display.
  - **Mobile Radio / Browser Friction**: Android Nearby Connections shares physical Bluetooth/Wi-Fi Direct radios and limits concurrent advertising/discovery sessions; browser `wasmJs` relay connections double per room.
  - **Epoch Rotation Complexity**: `LavaSyncCoordinator` must synchronize `Key Epoch` teardown across two rooms per `Shared Root`.

### 5.2 Summary Trade-Off Matrix

| Criterion | Opt. 1A: `KeyedQuilter` `EntityBinding` | Opt. 1B: `KeyedQuiltMessage` Ext. (`0x00`) | Opt. 2: `MuxSeam` Tag `0x02` + `PrioritizedSeam` | Opt. 4: Separate Media `Seam` / `Room` |
| :--- | :---: | :---: | :---: | :---: |
| **Chunking & Resumability** | None (fails >16 MiB / Nearby) | Possible, bloats `KeyedQuilter` | Clean native protocol | Clean native protocol |
| **Lazy Fetch / On-Demand** | Broken (eager anti-entropy) | Requires bypassing digest loop | Native pull-based | Native pull-based |
| **CRDT / Presence HoL Isolation** | Severe (stalls receive & worker) | Moderate (shares `0x00` spool & loop) | Strong (with `PrioritizedSeam` + credit window) | Complete (separate OS socket & `LinkSeam`) |
| **Heartbeat Safety (`15s` timeout)** | Unsafe on slow links | Safe if chunked + paced | Safe (16–64 KiB chunks + priority pacing) | Completely isolated |
| **Auth / Admission / Epoch Reuse** | Automatic | Automatic | Automatic (zero extra handshakes) | Extra admission & epoch plumbing |
| **Time-to-First-Image Latency** | N/A | Immediate (warm room) | Immediate (warm room) | Extra discovery + handshake RTTs |
| **Mobile Radio / Relay Footprint** | Single connection | Single connection | Single connection | 2× connections / Nearby radio risk |
| **Future Bulk-Stream Offload** | Coupled to CRDT engine | Coupled to CRDT engine | Pluggable if coded to `BlobChannel` seam | Native fit |

### 5.3 Recommendation: Phased Hybrid Integration

1. **Phase 1 (Immediate Target)**: Adopt **Option 2 (`MuxSeam` Tag `0x02` + `PrioritizedSeam`)**. It delivers zero-RTT connection reuse, automatic `DeviceCertificate`/`roomKey`/epoch alignment, Star Relay compatibility, and clean ADR-0020 module separation while mitigating all three Kuilt HoL hazards via strict priority scheduling, `16–64 KiB` chunking, and a small credit window.
2. **Phase 2 (Optional Large-Media Scaling)**: Define `MediaReplicator` against a narrow `Seam`-compatible `BlobChannel` interface. When transferring very large assets (e.g., `> 10 MiB` videos/PDFs) or connecting via WAN relays, Lava can transparently attach an out-of-band bulk `Seam` (Option 4) or HTTP/QUIC ply without modifying `MediaStore`, CRDT `MediaRef` schemas, or the chunked wire protocol.

---

## 6. Recommended Media Sync Protocol & Storage Architecture

### 6.1 Domain Model & CRDT Integration (Zero Raw Bytes in CRDTs)

Keep CRDTs lightweight by separating **metadata replication (Tag `0x00`)** from **byte replication (Tag `0x02`)**:

1. **Immutable `MediaId` / `BlobHash`**:
   - Address every encrypted blob by its 32-byte `SHA-256` ciphertext Merkle root (represented as a compact typed value class `MediaId` / `BlobHash`, e.g., `lava:media:<base32-or-hex-hash>`).
   - Addressing by **ciphertext hash** (matching Matrix E2EE and enabling Bao-style pre-decryption verification) guarantees that any peer—or future untrusted relay—can verify every chunk before writing to disk or decrypting.
2. **CRDT Media Reference (`MediaDescriptor`)**:
   - Stored inside the `Document` (e.g., an embedded image block / Markdown image URI referencing `lava:media:<blobHash>`) and optionally cataloged in a Root-scoped `MediaManifest` CRDT (`LWWMap<MediaId, MediaDescriptor>` replicated via `KeyedQuilter` on `0x00` at Priority 1 or 2):
     ```
     MediaDescriptor {
       blobHash: ByteArray         // 32-byte SHA-256 root of encrypted chunks
       plaintextHash: ByteArray    // 32-byte SHA-256 of plaintext (for UI dedup / integrity)
       sizeBytes: Long             // plaintext size
       encryptedSizeBytes: Long    // ciphertext size (including AEAD tags)
       chunkSize: Int              // encryption chunk size (default 65_536 bytes)
       chunkCount: Int
       chunkHashes: List<ByteArray> // or compact Merkle tree / HashSeq blobHash for large files
       mediaType: String           // e.g. "image/png", "image/webp", "application/pdf"
       width: Int?                 // optional image/video intrinsic dimensions
       height: Int?
       placeholder: ByteArray?     // optional <= 1 KiB ThumbHash / BlurHash for instant render
       encryption: BlobEncryptionDescriptor // per-blob key (or HKDF derivation) + 16-byte salt + keyEpoch
     }
     ```
   - **Instant Placeholder Rendering**: Carrying a ~25–100 byte ThumbHash/BlurHash (or optional `<= 4 KiB` tiny blurred preview) inside `MediaDescriptor` lets documents render layout-stable image frames immediately upon CRDT sync, before a single byte travels over Tag `0x02`.
   - **Domain Modeling Note (for future ADR / `/domain-modeling`)**: `LavaTreeNode` (`core-tree/src/LavaTreeNode.kt:8-22`) currently models `Folder`, `DocRef`, and `DocAlias`. Whether standalone media items appear in the Root tree as a `DocRef` with a media `DocTypeId` (e.g., `lava:type:media`) or as a new `Tree Node` kind (`MediaNode` / attachment-only) is an explicit domain decision to settle prior to implementation.

### 6.2 Pull-Based Chunked Wire Protocol on `MuxSeam` Tag `0x02`

Inspired by IPFS Bitswap 1.2.0 (`WantHave`/`Have`/`DontHave`) and `iroh-blobs` (`ChunkRangesSeq` resumable range requests), encoded in CBOR (`DefaultKeyedQuiltCbor`):

```kotlin
@Serializable
sealed interface MediaSyncMessage {
    /** Probe which connected peers hold a blob (and optionally which chunk ranges). */
    @Serializable
    data class HaveQuery(
        val requestId: Long,
        val hashes: List<ByteArray>,
    ) : MediaSyncMessage

    /** Explicit positive and negative availability reply (Bitswap 1.2.0 DontHave semantics). */
    @Serializable
    data class HaveReply(
        val requestId: Long,
        val present: List<BlobAvailability>, // hash + complete flag or available chunk ranges
        val missing: List<ByteArray>,
    ) : MediaSyncMessage

    /** Pull specific chunk ranges with explicit receiver flow-control credit and chunk ceiling. */
    @Serializable
    data class GetRanges(
        val transferId: Long,
        val hash: ByteArray,
        val ranges: List<ChunkRange>, // [startChunk..endChunkInclusive]
        val maxFrameBytes: Int,       // receiver's advertised ceiling
        val initialCredits: Int,      // e.g. 4..8 chunks in flight
    ) : MediaSyncMessage

    /** Grant additional in-flight chunk credits as chunks are verified & persisted. */
    @Serializable
    data class GrantCredits(
        val transferId: Long,
        val additionalCredits: Int,
    ) : MediaSyncMessage

    /** Single verified ciphertext chunk (or sub-chunk slice if transport MTU < encryption chunk). */
    @Serializable
    data class ChunkData(
        val transferId: Long,
        val hash: ByteArray,
        val chunkIndex: Int,
        val sliceOffset: Int = 0,     // supports sub-slicing 64 KiB AEAD chunks to 16 KiB Nearby frames
        val sliceTotal: Int = 1,
        val payload: ByteArray,
    ) : MediaSyncMessage

    /** Abort an in-flight transfer (e.g., document closed or peer switched). */
    @Serializable
    data class Cancel(val transferId: Long) : MediaSyncMessage

    /** Terminal or retryable error for a transfer. */
    @Serializable
    data class TransferError(
        val transferId: Long,
        val code: MediaErrorCode,     // NOT_FOUND, BUSY, PAYLOAD_TOO_LARGE, UNAUTHORIZED
    ) : MediaSyncMessage
}
```

#### Key Protocol Mechanics Grounded in Kuilt 0.7.3 Limits

- **Two-Level Chunking (Encryption Chunk vs Wire Slice)**:
  - **Encryption & Hash Granularity (`64 KiB`)**: Aligns with the `age`/STREAM standard (`64 KiB` AEAD chunks + 16-byte GCM tag = `65,552` bytes), keeping Merkle/chunk-hash metadata compact (a `10 MiB` file has only `160` chunks -> `5.1 KiB` of SHA-256 hashes, small enough to store in a single `HashSeq` metadata blob or manifest).
  - **Dynamic Wire Slice (`16 KiB` to `64 KiB`)**: Before every `seam.sendTo`, the sender reads `val budget = seam.maxPayloadBytes` (`Room.kt:237`) and caps each `ChunkData` frame at `min(64 KiB, (budget ?: 64 KiB) - 512)`. On `kuilt-nw` (`16 MiB` budget) or LAN WebSocket (`null` budget), a full `64 KiB` encrypted chunk fits in 1 frame (`sliceTotal = 1`). On constrained links or `kuilt-nearby` (`32 KiB` internal chunks), `sliceTotal = 4` sends four `16 KiB` slices so heartbeats and CRDT deltas interleave with `< 20ms` jitter.
- **Credit-Based Flow Control**:
  - The sender tracks `remainingCredits` per `transferId` and NEVER transmits a frame when `remainingCredits == 0`.
  - Default `initialCredits = 4..8` frames (`<= 256–512 KiB` in flight per peer), staying an order of magnitude below `MuxBase`'s `256`-frame `Spool` (`MuxBase.kt:77`) and `SeamRoom`'s `64`-frame `RELAY_FORWARD_CAPACITY` (`SeamRoom.kt:368`).
  - As the receiver verifies each chunk hash and writes it to `MediaStore`, it replenishes credits via `GrantCredits`, naturally matching network throughput to the slowest peer's disk I/O without ever stalling `MuxBase`.
- **Resumability Across Reconnections & `Key Epoch` Rotations**:
  - Partial downloads persist received verified chunks alongside a compact chunk bitmap. On disconnect, peer churn, `min(PeerId)` host re-adoption, or `Shared Root` `Key Epoch` rotation (`LavaSyncCoordinator.rotateSharedRootEpoch`), the receiver computes missing `ChunkRange`s from its local bitmap and resumes from byte-accurate chunk boundaries with any peer holding the blob.

### 6.3 End-to-End Encryption & `Key Epoch` Revocation (ADR-0004 Alignment)

| Encryption Key Strategy | Mechanism | Pros | Cons |
| :--- | :--- | :--- | :--- |
| **Random Per-Blob Key** *(Matrix pattern — Recommended)* | CSPRNG 256-bit `fileKey` + 16-byte `salt` stored in `MediaDescriptor` inside the Root-encrypted CRDT. | Zero confirmation-of-file leakage; safe even if ciphertext blobs are stored on an untrusted relay; clean re-sharing across Roots by re-wrapping only `MediaDescriptor` (or re-encrypting). | Uploading the exact same image twice under two different `fileKey`s produces two distinct ciphertext hashes (mitigated locally by checking `plaintextHash` in the Root's `MediaManifest` before uploading!). |
| **Convergent Epoch-Scoped Key** | `fileKey = HKDF-SHA-256(rootContentKey_epoch, salt = plaintextHash, info = "lava:media:v1")`. | Automatic cross-peer deduplication within the same `(Root, KeyEpoch)` even if two offline peers independently attach the same image. | Leaks content equality within the epoch (acceptable for Root members); ties blob encryption directly to `rootContentKey` availability during upload. |

- **Chunked AEAD Construction (STREAM / `age`-style with `AES-256-GCM`)**:
  - `payloadKey = HKDF-SHA-256(ikm = fileKey, salt = blobSalt16, info = "lava:blob:payload:v1")`
  - For chunk `i` in `0 until chunkCount`:
    - `nonce` (12 bytes) = `i` (11 bytes big-endian) `||` `(if (i == chunkCount - 1) 0x01 else 0x00)`
    - `aad` = `rootId || keyEpoch || chunkIndex || chunkCount`
    - `ciphertextChunk[i] = AES-256-GCM.encrypt(payloadKey, nonce, plaintextChunk[i], aad)`
  - Uses only primitives already verified in `dev.whyoleg.cryptography:cryptography-core:0.6.0` (`SHA256`, `HKDF`, `AES.GCM`).
- **Alignment with ADR-0004 Lazy Epoch Key Ratcheting**:
  - Consistent with [ADR-0004](../adr/0004-access-control-and-group-sharing.md) Decision #4 (*"Future CRDT commits and attachments are encrypted under the new epoch key, guaranteeing forward secrecy. Historical commits remain encrypted under their original epoch keys"*):
    - Existing immutable blobs remain readable under their historical `Key Epoch` (revoked collaborators already had access).
    - Newly attached media after revocation is encrypted under a fresh `fileKey` inside the new epoch's CRDT state (or derived from the new epoch's `Root Content Key`), preserving forward secrecy without re-encrypting historical attachments.
    - Note: Because `LavaSyncCoordinator` currently relies on transport-level `roomKey` admission (`LavaRendezvous.deriveSharedRootRoomKey`) and `KeyManagementService` (`core-identity/src/access/KeyManagementService.kt`) manages epoch keys, encrypting media blobs at rest/in transit with `AES-256-GCM` ensures blobs remain E2E encrypted even when future untrusted relay servers or shared-cache peers assist replication.

### 6.4 Local Persistence: Dedicated Content-Addressed `MediaStore` vs `SqliteDurableStore`

Primary-source inspection of `core-foundation/src/storage/` demonstrates why binary media must **not** be persisted in `SqliteDurableStore`:
- `LavaDatabase` (`LavaDatabase.kt:23-60`) guards its single `SQLiteConnection` with one `Mutex` shared across `SqliteDurableStore`, `FTS5SearchProjection`, `QuadStoreProjection`, and `TreeProjection`. Reading or writing a 10 MiB image BLOB stalls live search queries and debounced CRDT flushes.
- `SqliteDurableStore` (`SqliteDurableStore.kt:30-61`) reads/writes complete `ByteArray` values wrapped in CBOR (`DurableStore.kt:36-41`), forcing full-file heap allocations and copy overhead.
- On `wasmJs`, `lava-sqlite-worker.mjs` (`core-foundation/resources@wasmJs/lava-sqlite-worker.mjs:100-111`) materializes full `rows` arrays across the Web Worker message boundary over `opfs-sahpool`.

**Recommended `MediaStore` Architecture** (a new domain store in the zero-network tier of ADR-0020's DAG):
- **Interface**: Chunk-oriented `suspend` API (`hasBlob`, `availableRanges`, `readChunk`, `writeVerifiedChunk`, `commitBlob`, `openReadStream`/`readDecrypted`, `deleteBlob`) supporting atomic staging and resumable partial writes.
- **Platform Backends**:
  - **JVM / Android / iOS**: Filesystem CAS under the profile directory (`<profileDir>/media/<h0..1>/<h2..3>/<hash>.enc`, plus `.part` + chunk bitmap while downloading, atomically renamed upon completion) using `kotlinx-io` (`SystemFileSystem`), already adopted in [ADR-0027](../adr/0027-all-platform-sqlite-androidx-and-wasm-worker.md).
  - **WasmJS**: Direct OPFS files (via `FileSystemWritableFileStream` / `createSyncAccessHandle` in a dedicated worker) or chunked IndexedDB object store (`(hash, chunkIndex) -> Uint8Array`), keeping `lava.db` lean and fast.
  - **Tests**: `InMemoryMediaStore` (matching `InMemoryDurableStore`).
- **SQLite Index Table (`media_cache_index` in `lava.db`)**: Lightweight metadata-only rows (`blob_hash`, `root_id`, `size_bytes`, `is_complete`, `is_pinned`, `last_accessed_at`) for fast cache eviction, quota enforcement, and pinning queries without storing blob bytes in SQLite.

### 6.5 Lazy Fetch, Pinning, and Garbage Collection

Aligns directly with [ADR-0003](../adr/0003-kuilt-session-topology-and-sync-channels.md) Decision #4 (*Two-Tier Personal Sync: Eager Trees, Lazy Docs with Pinning*):
- **On-Demand (Default)**: When a `Document` is unopened, only its CRDT `MediaRef` (and tiny placeholder) replicates on Tag `0x00`. Opening the document causes UI/session layers to request visible `MediaId`s from `MediaStore` -> `MediaReplicationService` (`0x02`), prioritizing viewport-visible images first.
- **Pinned Nodes ("Available Offline")**: A background low-priority prefetch queue watches pinned `Root`s/`Folder`s and fetches referenced `MediaId`s over `0x02` when peers are connected.
- **Local Cache Eviction vs Global GC**:
  - *Unpinned local cache eviction*: Safe at any time via LRU when a local disk quota is exceeded, because immutable blobs can be re-fetched on demand from peers.
  - *Orphaned media GC*: Because CRDT undo (`Local Undo Scope`, `UndoGroup`) or concurrent edits can revive a recently deleted image reference, authoritative deletion of unreferenced blobs requires a reachability sweep plus a grace period (or `CutFrontier`-gated stability) confirming no live `Document` or `Tree Node` references the `MediaId`.

---

## 7. Open Architectural Decisions & Recommended Next Steps

Before drafting an ADR (e.g., `ADR-0029`) and implementation tickets, the following product and engineering questions should be resolved:

1. **Media as Document Attachments vs First-Class `Tree Node`s**: Should images/PDFs exist only as document-embedded `MediaRef`s (with a Root `MediaManifest`), or also as standalone `Tree Node` entries in `MovableTree` (`DocRef` with `lava:type:media` or a new `LavaNodeKind`)?
2. **Inline Placeholder Budget**: Standardize on ThumbHash (~25 bytes) or small WebP thumbnails (`<= 2–4 KiB`) inside CRDT `MediaDescriptor`?
3. **Max Single-Media Size Ceiling**: Establish a Phase 1 soft/hard limit (e.g., `50–100 MiB`) and define when Phase 2's out-of-band bulk `Seam` becomes required.
4. **Hash Algorithm**: Standardize on `SHA-256` chunk Merkle trees (zero new dependencies, native WebCrypto) vs adding a pure-Kotlin KMP `BLAKE3` / Bao implementation for 1 KiB verified streaming.
5. **Where `PrioritizedSeam` Lives**: Implement `PrioritizedSeam` in Lava's `core-sync/src/net/` (wrapping `RoomChannelSeamProxy`) for immediate delivery, and evaluate contributing priority-aware `MuxSeam` / `LinkSeam` scheduling upstream to Kuilt.

---

## 8. Primary Sources & Citations

### Lava Repository Sources
- `core-sync/src/KeyedQuilter.kt` (lines 44-198, 262-281, 387-425, 445-550, 645-671) — `KeyedQuilter<K>` protocol, anti-entropy loop, `pendingDeltas` eviction, inline `handleSyncResponse`, serial `runSyncWorker`.
- `core-sync/src/KeyedQuiltMessage.kt` (lines 20-117) — CBOR wire messages (`Delta`, `SyncRequest`, `SyncResponse`, `CollectionDigest`, `KeyDigest`, `Delivered`).
- `core-sync/src/KeyedQuilterConfig.kt` (lines 7-18) — Default intervals, `channelTag = 0x00`, `maxPendingDeltaBytes = 4 MiB`.
- `core-sync/src/SyncKeys.kt` (lines 8-44) — `UserSyncKey` and `RootSyncKey` definitions.
- `core-sync/src/DocumentSyncProviders.kt` (lines 51-112, 413-599) — `KeyedEntityProvider` implementations and priority tiers (`0`, `1`, `2`).
- `core-sync/src/LavaSyncCoordinator.kt` (lines 190-276, 438-514) — `MuxSeam` Tag `0x00`/`0x01` binding and `rotateSharedRootEpoch`.
- `core-sync/src/RoomPresenceReplicator.kt` (lines 27-41) — Tag `0x01` ephemeral presence framing.
- `core-sync/src/net/LavaNetworkRoomManager.kt` (lines 183-276) — `CompositeLoom` weaving, `NonClosingSeamView`, `RoomChannelSeamProxy`, `MuxSeam` creation.
- `core-sync/src/net/RoomChannelSeamProxy.kt` (lines 23-105) — Admitted `Room` proxy preserving `MuxSeam` across `min(PeerId)` host re-adoptions.
- `core-sync/src/net/LavaRendezvous.kt` (lines 37-74) — Deterministic `roomKey` derivation via SHA-256.
- `core-foundation/src/sync/EntityBinding.kt` (lines 41-59) — Whole-`ByteArray` `EntityBinding` contract.
- `core-foundation/src/storage/DurableStore.kt` (lines 36-41, 89-99), `SqliteDurableStore.kt` (lines 15-69), `LavaDatabase.kt` (lines 18-60) — Single-`Mutex` SQLite persistence and CBOR encoding.
- `core-foundation/resources@wasmJs/lava-sqlite-worker.mjs` (lines 1-115) — `opfs-sahpool` Web Worker row transfer model.
- `core-identity/src/access/KeyManagementService.kt` (lines 70-203) — `Root Content Key`, per-epoch keys, X25519 + AES-GCM `EncryptedKeyBox`.
- `core-tree/src/LavaTreeNode.kt` (lines 8-22) — `LavaNodeKind` (`Folder`, `DocRef`, `DocAlias`).
- `ui-app/src@jvm/net/MdnsWebSocketMeshLoom.kt` (lines 94-103, 288-294, 566-583) — Embedded Ktor CIO WebSocket server, `Frame.Binary(fin = true)`, per-peer `sendMutex`.
- Lava ADRs: [ADR-0003](../adr/0003-kuilt-session-topology-and-sync-channels.md), [ADR-0004](../adr/0004-access-control-and-group-sharing.md), [ADR-0005](../adr/0005-local-storage-and-incremental-projection.md), [ADR-0020](../adr/0020-single-responsibility-stores-and-mux-seam-replication.md), [ADR-0027](../adr/0027-all-platform-sqlite-androidx-and-wasm-worker.md).

### External Library Primary Sources (Inspected via KotlinLib MCP)
- `us.tractat.kuilt:kuilt-core:0.7.3` (& `0.7.8`): `Seam.kt` (L135-195), `PayloadTooLarge.kt`, `DeliveryPolicy.kt` (L15-19), `Spool.kt`, `MuxSeam.kt` (L47), `NamedMux.kt` (L14), `MuxBase.kt` (L52-108), `fabric/Connection.kt` (L54), `fabric/LinkSeam.kt` (L96-135), `fabric/MeshSeam.kt` (L517).
- `us.tractat.kuilt:kuilt-session:0.7.3` (& `0.7.8`): `Room.kt` (L141-151, L213, L237), `RoomFramePrefix.kt` (L75-84), `RoomChannel.kt` (L68, L184-223), `RelayEnvelope.kt` (L67), `SeamRoom.kt` (L368, L2460-2553), `MemberInbox.kt` (`0.7.8`), `FramesLost.kt` (`0.7.8`).
- `us.tractat.kuilt:kuilt-liveness:0.7.3`: `HeartbeatConfig.kt` (L13-49 — `interval = 5s`, `timeout = 15s`, `reconnectWindow = 60s`).
- `us.tractat.kuilt:kuilt-nw:0.7.3`: `NwFraming.kt` (L14, L41), `NwSeam.kt` (L142), `RealNwApi.kt` (L1419).
- `us.tractat.kuilt:kuilt-nearby:0.7.3`: `ChunkCodec.kt` (L31, L127, L261), `GmsNearbyApi.kt` (L142).
- `us.tractat.kuilt:kuilt-websocket:0.7.3`: `WebSocketConnection` (`Frame.Binary(fin = true)`, `readBytes()`, `maxFrameBytes = null`).
- `us.tractat.kuilt:kuilt-quilter:0.7.3` (& `0.7.8`): `Quilter.kt` (L48), `QuiltMessage.kt`.
- `us.tractat.kuilt:kuilt-bolt:0.7.3`: `Bolt.kt` (L70), `MappedBolt`, `PosixMappedBolt`.
- `io.ktor:ktor-websockets:3.5.2`: `RawWebSocketCommon.kt` (L34, L44), `RawWebSocketJvm.kt` (L22, L68), `DefaultWebSocketSession.kt` (L411-413).
- `dev.whyoleg.cryptography:cryptography-core:0.6.0`: `algorithms/Digest.kt` (`SHA256`, L55), `algorithms/HKDF.kt` (L27), `algorithms/AES.kt` (`AES.GCM`), `algorithms/ChaCha20Poly1305.kt` (L28).

### External Protocol Specifications
- **iroh-blobs**: [README.md](https://raw.githubusercontent.com/n0-computer/iroh-blobs/main/README.md), [src/protocol.rs](https://raw.githubusercontent.com/n0-computer/iroh-blobs/main/src/protocol.rs), [src/lib.rs](https://raw.githubusercontent.com/n0-computer/iroh-blobs/main/src/lib.rs).
- **Bao Verified Streaming**: [docs/spec.md](https://raw.githubusercontent.com/oconnor663/bao/master/docs/spec.md).
- **IPFS Bitswap 1.2.0**: [specs.ipfs.tech/bitswap-protocol](https://specs.ipfs.tech/bitswap-protocol/).
- **Automerge Data Model**: [automerge.org/docs/reference/documents](https://automerge.org/docs/reference/documents/).
- **Matrix E2EE Encrypted Attachments**: [matrix-spec: end_to_end_encryption.md](https://raw.githubusercontent.com/matrix-org/matrix-spec/main/content/client-server-api/modules/end_to_end_encryption.md).
- **`age` / STREAM Chunked AEAD**: [C2SP/age.md](https://raw.githubusercontent.com/C2SP/C2SP/main/age.md); Hoang, Reyhanitabar, Rogaway, Vizár, [ePrint 2015/189](https://eprint.iacr.org/2015/189).
