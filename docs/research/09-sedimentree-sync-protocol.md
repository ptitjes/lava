# Research: Sedimentree Sync Protocol (Automerge / Subduction) and Applicability to Lava

**Date:** 2026-12-13  
**Context:** Lava Core Synchronization Architecture — Primary-Source Investigation of Ink & Switch / Automerge's Sedimentree Data-Partitioning & Subduction Sync Protocol, and Evaluation of Potential Adoption Paths for Lava  
**Primary Sources:** `inkandswitch/subduction` (`README.md`, `sedimentree_core/`, `subduction_core/`, `design/sedimentree.md`, `design/protocol.md`, `design/assumptions.md`, `design/minimized_tree_store.md`, `design/security/threats.md`, `design/sync/{README,batch,incremental,subscriptions}.md`), Ink & Switch Keyhive Notebook 05, Ink & Switch Newsletter Dispatch 014, Automerge Blog (July 2026), and Lava `core-sync` / `core-foundation` / `core-document` sources and ADRs (`0003`, `0004`, `0005`, `0020`, `0026`).

---

## 1. Executive Summary

**Sedimentree** is a deterministic, hash-depth-based partitioning scheme for content-addressed causal DAGs, developed by the Automerge / Ink & Switch team as the core data-structuring layer (`sedimentree_core`) inside **Subduction** (`inkandswitch/subduction`)—their next-generation peer-to-peer and blind-relay CRDT synchronization protocol.

It was created to solve a specific problem introduced by end-to-end encrypted (E2EE) sync servers (such as Beelay / Keyhive): when a sync server holds only ciphertext, it cannot read CRDT plaintext to run on-the-fly compaction or plaintext-aware sync (as Automerge's older reference sync server did), yet syncing per-keystroke commit hashes directly (e.g., via plain RIBLT) wastes bandwidth. Sedimentree solves this by letting **clients** deterministically bundle ranges of commits into exponentially larger, opaque, content-addressed **Fragments** based on leading (or trailing) zeros in commit hashes, and then reconciling trees between peers in **1.5 round trips** using keyed **SipHash-2-4 `FingerprintSummary`** exchanges.

### Key Findings for Lava

1. **Sedimentree is CRDT-agnostic—and surprisingly compatible with Kuilt's `Quilted` join-semilattice math, *if* wrapped in a commit-DAG layer**:
   - Sedimentree never inspects blob payloads; it only requires 32-byte content-derived `CommitId`s, parent sets (a DAG), and client-produced compacted `Fragment` blobs.
   - Because Lava's Kuilt CRDTs (`TextCrdt`, `RichTextCrdt`, `TreeState`, `LWWMap`) produce minimal `Patch<S>` deltas that are themselves `Quilted<S>` values, compacting any commit range `[boundary..head]` into a Sedimentree `Fragment` is simply folding `Quilted.piece(...)` over the deltas in that range—and homomorphic tombstone purging (`docs/agents/crdt-engineering.md` §5) preserves convergence across compacted and uncompacted peers.
   - However, Lava currently stores **compacted mutable snapshots** in `SqliteDurableStore` (`DurableStoreKeys.docContent`, `rootTree`, `rootPolicy`) with no persisted immutable commit DAG; adopting Sedimentree requires introducing a commit-DAG envelope and persistence table/store.

2. **Where Sedimentree genuinely solves an unsolved Lava need: Asynchronous, Untrusted Cloud Relay / Store-and-Forward Sync**:
   - Lava's current `KeyedQuilter<K>` over `MuxSeam` Tag `0x00` excels at **simultaneously-online direct P2P** `Sync Room`s (LAN mDNS/WebSocket, Apple `kuilt-nw`, Android Nearby), where both peers are live and can exchange `CausalWatermark` slices.
   - It does **not** support an always-on **blind (E2EE) cloud relay** that reconciles devices which are never online at the same time—because a blind relay cannot decrypt Lava's `Root Content Key` ciphertexts to run `EntityBinding.encodeSliceSince(watermark)`.
   - Sedimentree is purpose-built for exactly that blind-relay / store-and-forward tier, and aligns naturally with **ADR-0004's Lazy Epoch Key Ratcheting** (treating each epoch's encrypted commits/fragments as opaque blobs).

3. **Where Sedimentree does NOT fit Lava**:
   - **Not a drop-in replacement for real-time P2P `KeyedQuilter` (`0x00`) or `RoomPresenceReplicator` (`0x01`)**: Subduction's incremental push is explicitly best-effort/unordered and relies on periodic batch sync to repair drops.
   - **Not a media blob transfer protocol**: Per [Research 08](08-media-sync-protocol-and-integration.md), large binary media (images, PDFs, audio/video) have no causal DAG or compaction strata and need chunked, resumable range transfer (`16–64 KiB` chunks); Subduction caps WebSocket binary frames at `5 MiB` with whole-blob transfers.
   - **Not usable as a direct Rust library dependency in Lava today**: `inkandswitch/subduction` is explicitly marked *"early release preview … very unstable API … DO NOT use for production"* and ships **no Kotlin, JVM, UniFFI, or C-FFI bindings** (only Rust `no_std` and Wasm).

4. **Recommended Strategy**:
   - **Do not** adopt `inkandswitch/subduction` crates directly today or replace `KeyedQuilter` for live LAN `Sync Room`s.
   - **When Lava adds asynchronous / untrusted cloud relay sync**, implement the **Sedimentree partitioning + 1.5-RTT `FingerprintSummary` pattern in pure KMP Kotlin** (or, if `subduction` stabilizes to v1.0 and Lava wants to reuse an off-the-shelf Rust Subduction relay server, implement a pure-Kotlin client speaking Subduction's canonical binary wire codec—avoiding cross-platform Rust FFI across JVM, Android, iOS, and WasmJS).

> **Terminology Note:** In Lava's domain vocabulary ([`CONTEXT.md`](../../CONTEXT.md)), a **Fragment** refers to a sub-document URL target (`<docid>#<fragment>`). In Sedimentree, a **`Fragment`** is a compacted range of commits spanning a depth boundary. Throughout this document, Sedimentree's type is written in code font (`Fragment`) to distinguish it from Lava's URL fragment concept.

---

## 2. Ecosystem, Lineage, and Maturity

### 2.1 Repository and Workspace Layout

Sedimentree does not have a standalone repository; it lives as the `sedimentree_core` crate inside Ink & Switch's **Subduction** monorepo ([`inkandswitch/subduction`](https://github.com/inkandswitch/subduction), [`sedimentree_core/README.md`](https://github.com/inkandswitch/subduction/blob/main/sedimentree_core/README.md), [`design/sedimentree.md`](https://github.com/inkandswitch/subduction/blob/main/design/sedimentree.md)):

- **Maintainer:** `inkandswitch` GitHub organization (Automerge / Keyhive / Local-First research team).
- **License:** Dual-licensed under **Apache-2.0 or MIT** (`LICENSE-APACHE`, `LICENSE-MIT`, [`sedimentree_core/README.md`](https://github.com/inkandswitch/subduction/blob/main/sedimentree_core/README.md)).
- **Workspace Crates** ([repo root & `README.md`](https://github.com/inkandswitch/subduction/blob/main/README.md)):
  - **Core:** `sedimentree_core` (`no_std`-compatible), `subduction_core`, `subduction_crypto`.
  - **Storage:** `sedimentree_fs_storage`, `subduction_redb_storage` (plus in-memory backend).
  - **Transports:** `subduction_websocket`, `subduction_hyper`, `subduction_http_longpoll`, `subduction_iroh`, `subduction_tokio`.
  - **Wasm & Automerge Adapters:** `sedimentree_wasm`, `subduction_wasm`, `automerge_subduction_wasm`, `automerge_subduction_ingest`.
  - **Access Control & Extras:** `subduction_keyhive`, `subduction_keyhive_policy`, `subduction_ephemeral`, `subduction_cli`.

### 2.2 Motivation & Lineage

Primary-source design notes trace Sedimentree's origin to two concrete bottlenecks in Automerge's earlier sync stack:

1. **Blind E2EE Sync Servers Cannot Compact Plaintext** ([Ink & Switch Keyhive Notebook 05 — "Sedimentree"](https://www.inkandswitch.com/keyhive/notebook/05)):
   - In Beelay/Keyhive, sync servers store only encrypted document chunks. Automerge's original sync protocol assumed the server held plaintext and could dynamically generate minimal diffs or compact histories.
   - Syncing individual encrypted Automerge commits (often one commit per keystroke) with plain set-reconciliation (like RIBLT) over raw commit hashes *"would use a lot of bandwidth"* (Keyhive Notebook 05 uses RIBLT for Keyhive's smaller CGKA group-key operation set, and Sedimentree for document histories).
   - Sedimentree shifts compaction to **clients**, using deterministic hash-derived boundaries so independent peers agree on chunk boundaries without coordination.
2. **Scalability Under Heavy Load** ([Ink & Switch Newsletter Dispatch 014](https://www.inkandswitch.com/newsletter/dispatch-014)):
   - Describes Subduction as an alternative to Automerge's reference sync server (which timed out under heavy load) that *"deterministically chunks documents and streams only the minimal state needed."*

### 2.3 Maturity & Platform Availability (as of 2026-12)

- **Activity:** Repository created `2025-07-18`, actively developed (pushed `2026-12-12`, 145 GitHub stars as of `2026-12-13`).
- **Stability Warning:** Both the root [`README.md`](https://github.com/inkandswitch/subduction/blob/main/README.md) and [`sedimentree_core/README.md`](https://github.com/inkandswitch/subduction/blob/main/sedimentree_core/README.md) carry an explicit warning:
  > *"early release preview. It has a very unstable API. No guarantees are given. DO NOT use for production."*
- **Language Bindings:** Rust (`no_std` core), Wasm (browser / Node.js), and CLI only. There are **no Kotlin, JVM, UniFFI, or C-FFI crates** in the workspace.

---

## 3. Core Data Model and Geometry

Sedimentree models a document's history as a stratified collection of **loose commits** and **compacted fragments** referencing content-addressed opaque blobs ([`design/sedimentree.md`](https://github.com/inkandswitch/subduction/blob/main/design/sedimentree.md), [`sedimentree_core/src/`](https://github.com/inkandswitch/subduction/tree/main/sedimentree_core/src)).

### 3.1 Identifiers and Core Types

| Type | Source | Fields / Representation | Purpose & Limits |
| :--- | :--- | :--- | :--- |
| **`SedimentreeId`** | [`src/id.rs`](https://github.com/inkandswitch/subduction/blob/main/sedimentree_core/src/id.rs) | `[u8; 32]` | Opaque 32-byte identifier for a single replicated tree/document. |
| **`CommitId`** | [`src/loose_commit/id.rs`](https://github.com/inkandswitch/subduction/blob/main/sedimentree_core/src/loose_commit/id.rs) | 32-byte content-derived hash | Causal identity of a commit in the DAG (determines stratum depth). |
| **`Digest<Blob>` / `BlobMeta`** | [`src/blob.rs`](https://github.com/inkandswitch/subduction/blob/main/sedimentree_core/src/blob.rs) | `digest: Digest<Blob>` (32-byte BLAKE3), `size_bytes: u64` | Content-addressed reference to an opaque (typically encrypted) payload blob. |
| **`LooseCommit`** | [`src/loose_commit.rs`](https://github.com/inkandswitch/subduction/blob/main/sedimentree_core/src/loose_commit.rs) | `sedimentree_id`, `head: CommitId`, `parents: BTreeSet<CommitId>`, `blob_meta: BlobMeta` | An individual uncompacted DAG node. Enforces `MAX_PARENTS = 255` (`u8::MAX`). |
| **`FragmentSummary`** | [`src/fragment.rs`](https://github.com/inkandswitch/subduction/blob/main/sedimentree_core/src/fragment.rs) | `head: CommitId`, `boundary: BTreeSet<CommitId>`, `blob_meta: BlobMeta` | Compact descriptor of a compacted range ending at `head` and terminating at `boundary` commits. |
| **`Fragment`** | [`src/fragment.rs`](https://github.com/inkandswitch/subduction/blob/main/sedimentree_core/src/fragment.rs) | `sedimentree_id`, `summary: FragmentSummary`, `checkpoints: BTreeSet<Checkpoint>` | A compacted range of commits bundled into one blob. Enforces `MAX_BOUNDARIES = 255`, `MAX_CHECKPOINTS = 65535`. |
| **`Checkpoint`** | [`src/fragment/checkpoint.rs`](https://github.com/inkandswitch/subduction/blob/main/sedimentree_core/src/fragment/checkpoint.rs), [`design/sedimentree.md`](https://github.com/inkandswitch/subduction/blob/main/design/sedimentree.md) | 12-byte truncated commit digest | Interior commit markers inside a `Fragment` used to determine subsumption/coverage. Cuts wire size ~62% with ~10⁻¹⁷ collision probability at 1M items. *(Note: `Checkpoint` is strictly an interior commit marker, not a snapshot layer.)* |

*(Note: Code snippets in `design/sedimentree.md` lag the Rust implementation slightly—for example, showing an untyped `digest: Digest` on `LooseCommit` whereas `src/loose_commit.rs` uses typed `head: CommitId` and `blob_meta: BlobMeta`.)*

### 3.2 Depth Metric and Stratification

Commits are deterministically assigned a `Depth(u32)` by a [`DepthMetric`](https://github.com/inkandswitch/subduction/blob/main/sedimentree_core/src/depth.rs) function `to_depth(CommitId) -> Depth`:

- **Default metric (`CountLeadingZeroBytes`)**: Counts leading `0x00` bytes in the 32-byte `CommitId`. Each level is exponentially rarer by a factor of **1/256** (~256 commits per Depth-1 fragment, ~65,536 per Depth-2 fragment, etc.).
- **Alternative metric (`CountTrailingZerosInBase(NonZero<u8>)`)**: Counts trailing zeros of the `CommitId` in a chosen base (closer to Keyhive Notebook 05's original "trailing zeros" description, useful when tuning average fragment span for coarser commit cadences).
- **Boundary & Placement Rules** ([`src/depth.rs`](https://github.com/inkandswitch/subduction/blob/main/sedimentree_core/src/depth.rs), [`design/sedimentree.md`](https://github.com/inkandswitch/subduction/blob/main/design/sedimentree.md)):
  - A commit is a boundary when `depth.is_boundary()` (`depth > 0`).
  - A commit of depth $d$ is valid at every stratum $0 \dots d$.
  - When a client creates a commit of depth $d > 0$, it compacts the causal range back to prior boundary commits of depth $\ge d$ into a `Fragment` at stratum $d$, recording interior lower-depth boundary commits in `checkpoints` and the stopping commits in `boundary`.

```mermaid
flowchart TD
    D2[Depth 2 Fragment: head H2, boundary B0] -->|subsumes| D1A[Depth 1 Fragment: H1a]
    D2 -->|subsumes| D1B[Depth 1 Fragment: H1b]
    D1B -->|covers| C1[Loose Commits: c1..c255]
    D2 -->|followed by| C2[Recent Uncompacted Loose Commits]
    D1C[New Depth 1 Fragment: H1c] -->|not yet subsumed| C2
```

### 3.3 Subsumption (`Fragment::supports`), Minimization, and Semilattice Convergence

Sedimentree enforces three key structural invariants directly in [`sedimentree_core/src/fragment.rs`](https://github.com/inkandswitch/subduction/blob/main/sedimentree_core/src/fragment.rs) and [`sedimentree_core/src/sedimentree.rs`](https://github.com/inkandswitch/subduction/blob/main/sedimentree_core/src/sedimentree.rs):

1. **Fragment Support (`Fragment::supports`, `fragment.rs:136-168`)**:
   - Helper `supports_block(id)` is true iff `id == self.summary.head`, `Checkpoint::new(id) ∈ self.checkpoints`, or `id ∈ self.summary.boundary`.
   - Fragment `self` supports `other` iff they have equal summaries, OR:
     - `self.depth >= other.depth`, AND
     - `self.supports_block(other.head)`, AND
     - every commit in `other.boundary` is supported by `self` (or `self.boundary ⊇ other.boundary`).
2. **Strict-Depth Minimization (`Sedimentree::minimize` / `keep_sets`, `sedimentree.rs:554-670`)**:
   - Fragments are sorted deterministically by `head` bytes (avoiding `HashMap` iteration-order variance across processes) and grouped by descending depth.
   - A fragment is dropped **only if a strictly deeper kept fragment individually supports it**. Same-depth fragments **never** dominate each other: as documented in `sedimentree.rs:630-636`, merge-heavy DAGs produce same-depth fragments that cross-reference each other's heads in their boundaries, and dropping either would silently lose change data.
   - Loose commits whose causal ranges are covered by kept fragments are pruned.
   - Computing `minimize` takes $O(|M|^2 \times \text{avg\_boundary})$ time; [`MinimizedSedimentree`](https://github.com/inkandswitch/subduction/blob/main/design/minimized_tree_store.md) caches the minimized form so repeated calls to `heads_assuming_minimal()` (`sedimentree.rs:886-911`) avoid re-minimizing.
   - `minimal_hash()` computes a deterministic `MinimalTreeHash` (BLAKE3 over sorted causal IDs) so any two peers holding equivalent histories compute the same minimal tree hash.
3. **Deterministic Tie-Breaking on Duplicate Heads (`sedimentree.rs:278-309`)**:
   - Because two peers can independently encrypt or compress the same logical commit or fragment into different ciphertexts (producing different `BlobMeta` digests), `add_commit` and `add_fragment` key maps by causal `head: CommitId` and tie-break collisions by keeping the entry with the lexicographically smaller `Digest::hash(...)`. This keeps `Sedimentree::merge` commutative, associative, and idempotent.
4. **DAG Heads and Ordering**:
   - `heads_assuming_minimal()` returns all loose commit IDs and fragment head IDs not referenced in any commit's `parents`, any fragment's `boundary`, or any fragment's `checkpoints`.
   - `topsorted_blob_order()` (`sedimentree.rs:431`) produces a topological replay order (detecting cycles with `CycleError`) for hydrating a CRDT from stored blobs.

---

## 4. Synchronization Protocol (Subduction)

Subduction layers bidirectional reconciliation, live subscriptions, authentication, and transport framing over `sedimentree_core` ([`design/sync/README.md`](https://github.com/inkandswitch/subduction/blob/main/design/sync/README.md), [`design/sync/batch.md`](https://github.com/inkandswitch/subduction/blob/main/design/sync/batch.md), [`design/sync/incremental.md`](https://github.com/inkandswitch/subduction/blob/main/design/sync/incremental.md), [`design/sync/subscriptions.md`](https://github.com/inkandswitch/subduction/blob/main/design/sync/subscriptions.md), [`design/protocol.md`](https://github.com/inkandswitch/subduction/blob/main/design/protocol.md)).

### 4.1 1.5-RTT Bidirectional Batch Sync

Used for initial sync, reconnection, and periodic repair ([`design/sync/batch.md`](https://github.com/inkandswitch/subduction/blob/main/design/sync/batch.md)):

```mermaid
flowchart TD
    A[Requester] -->|1. BatchSyncRequest: id, req_id, FingerprintSummary, subscribe| B[Responder]
    B -->|2. BatchSyncResponse: SyncDiff missing items + RequestedData + responder_heads| A
    A -->|3. Fire-and-forget push of RequestedData commits and fragments| B
```

1. **Request:** Requester generates a fresh random 128-bit `FingerprintSeed` and computes a `FingerprintSummary` containing **8-byte SipHash-2-4 fingerprints** of its minimized commits and fragments.
   - **Bandwidth savings:** ~75% smaller than full 32-byte digests (the design doc cites ~1,200 items shrinking from ~38 KB to ~9.6 KB).
   - **Causal-identity fingerprinting:** Commit fingerprints hash `commit.head()`; fragment fingerprints hash `(fragment.head, fragment.boundary)` and **exclude `blob_meta`**. Two peers that compacted or encrypted the same causal range differently still recognize equivalence and avoid redundant transfers.
   - **Collision resilience:** The per-request random seed prevents chosen-collision attacks; an accidental 64-bit collision merely skips one item for one round and self-heals on the next sync with a fresh seed.
2. **Response:** Responder runs `diff_remote_fingerprints` (`sedimentree.rs:784`) and replies with `BatchSyncResponse { req_id, id, diff: SyncDiff, responder_heads }`:
   - `SyncDiff` bundles `missing_commits: Vec<(Signed<LooseCommit>, Blob)>`, `missing_fragments`, and `requesting: RequestedData` (echoing the requester's fingerprints for items the responder lacks).
   - `responder_heads` (`RemoteHeads { counter: u64, heads: Vec<CommitId> }`) supports staleness detection and `RemoteHeadsObserver` notifications.
3. **Push & Self-Confirmation:** Requester resolves the echoed fingerprints via `FingerprintResolver` and pushes the missing commits/fragments fire-and-forget. There is **no explicit ACK**: *"Confirmation is just another sync"*—a subsequent batch sync returns an empty `requesting` set once all pushed items have been stored.

### 4.2 Incremental Push and Subscriptions

- **Opt-In Subscriptions** ([`design/sync/subscriptions.md`](https://github.com/inkandswitch/subduction/blob/main/design/sync/subscriptions.md)): Sending `BatchSyncRequest` with `subscribe: true` registers the peer for live updates on that `SedimentreeId`.
- **Fire-and-Forget Forwarding** ([`design/sync/incremental.md`](https://github.com/inkandswitch/subduction/blob/main/design/sync/incremental.md)): Newly created `LooseCommit` and `Fragment` messages are pushed immediately to subscribed *and* authorized peers without request/response tracking.
- **Best-Effort Semantics:** Send failures drop the connection; duplicate items are silently ignored via idempotent storage; missed or out-of-order incremental pushes are repaired by the next batch sync.

### 4.3 Wire Format and Framing

Per [`design/protocol.md`](https://github.com/inkandswitch/subduction/blob/main/design/protocol.md) and the [Automerge July 2026 blog](https://automerge.org/blog/2026-july):

- **Custom Canonical Binary Codec:** Intentionally **not** CBOR, MessagePack, Postcard, or Bincode (*"No CBOR/MessagePack edge cases or implementation variance"*). Uses big-endian integers, fixed field order, and `bijou64` varints via `sedimentree_core::codec` (`Schema`, `EncodeFields`, `Encode`, `Decode`).
- **Signed Envelopes:** `[4-byte schema header] [issuer Ed25519 verifying key] [canonical fields] [Ed25519 signature]` (e.g., `STC\x00` for Sedimentree commits, `SUM\x00` for Subduction message envelopes). Unknown prefixes or versions are rejected.
- **Transport Cap:** Maximum WebSocket binary frame size is **`5 MiB`** ([`design/sync/batch.md`](https://github.com/inkandswitch/subduction/blob/main/design/sync/batch.md), "Wire Format").

---

## 5. Storage, Compaction, and Security / E2EE Properties

### 5.1 Storage Model and Assumptions

- **`Storage<Async: FutureForm>` trait** ([`subduction_core/src/storage/traits.rs`](https://github.com/inkandswitch/subduction/blob/main/subduction_core/src/storage/traits.rs)): Provides CRUD for sedimentree IDs, loose commits, fragments, metadata listings (`load_loose_commit_metas`, `load_fragment_metas`), and `save_batch`. Backends include in-memory, `sedimentree_fs_storage`, and `subduction_redb_storage`.
- **Operational Assumptions** ([`design/assumptions.md`](https://github.com/inkandswitch/subduction/blob/main/design/assumptions.md)):
  - Idempotent writes and immediate durability once a write returns success.
  - Per-commit atomicity, **no multi-commit atomicity** (partial sync states are observable).
  - Transport either delivers frames intact or fails; clocks are within ±10 minutes; Ed25519 and BLAKE3 are sound; local storage is trusted.
- **Compaction & GC:** Clients create `Fragment`s whenever a new commit crosses a depth boundary (`depth > 0`) and run `minimize` to prune redundant lower-depth fragments and covered loose commits. While `Storage` exposes `delete_loose_commit(s)` and `delete_fragment(s)`, no protocol-level distributed blob GC policy is documented in the primary design docs reviewed.

### 5.2 End-to-End Encryption and Metadata Leakage

Per [`design/security/threats.md`](https://github.com/inkandswitch/subduction/blob/main/design/security/threats.md):

- **Application-Layer E2EE:** Sedimentree does **not** encrypt blobs itself; it treats payloads as opaque bytes encrypted by the application or Keyhive (T8 "Content Inference").
- **Authentication & Authorization:**
  - Connections use TLS plus an Ed25519-signed handshake (T1–T3).
  - `StoragePolicy::authorize_fetch` and `authorize_put` gate per-tree access; unauthorized fetches return an **empty diff** rather than an error, avoiding existence leakage (T4).
  - `subduction_keyhive` and `subduction_keyhive_policy` integrate Keyhive capabilities for connection and tree authorization.
- **What an Untrusted Sync Server CAN Still See (Explicit Residual Risk in T8):**
  - `SedimentreeId`, `CommitId`s, parent DAG topology, and fragment `head` / `boundary` / `checkpoints`.
  - Exact ciphertext byte sizes via `BlobMeta.size_bytes`.
  - Commit counts, edit timing, and subscription/access patterns.
  - Primary docs explicitly note: *"Metadata analysis (size, timing) may reveal information. Consider padding for high-security applications."*

---

## 6. Applicability to Lava: Fit Analysis and Adoption Options

### 6.1 Side-by-Side Comparison: Lava's `KeyedQuilter` vs. Sedimentree / Subduction

| Dimension | Lava Today (`KeyedQuilter<K>` on `MuxSeam` `0x00`) | Sedimentree / Subduction |
| :--- | :--- | :--- |
| **Underlying CRDT Model** | Kuilt `Quilted<S>` state/delta join-semilattices (`TextCrdt`, `RichTextCrdt`, `TreeState`, `LWWMap`), persisted as single compacted CBOR snapshots in `SqliteDurableStore` (`core-foundation/src/storage/DurableStore.kt`). | Content-addressed immutable causal commit DAG (`LooseCommit` + `Fragment` blobs), originally targeting Automerge. |
| **Primary Topology** | Simultaneously-online direct P2P `Sync Room`s (`CompositeLoom`: LAN mDNS/WebSocket, Apple `kuilt-nw`, Android Nearby, Star Relay `0x72`; ADR-0003 & ADR-0020). | Peer-to-peer and **always-on blind (untrusted) sync relays** over WebSocket, HTTP long-poll, or Iroh. |
| **Reconciliation Mechanism** | 500ms `CollectionDigest` (`SplitMix64` `collectionRoot`) → `KeyDigest` → `SyncRequest(CausalWatermark)` → `encodeSliceSince(watermark)` or full-state fallback (`core-sync/src/KeyedQuilter.kt:445-550`). | 1.5-RTT `BatchSyncRequest` (`FingerprintSummary` with per-request SipHash-2-4 seed) → `SyncDiff` (missing blobs + requested fingerprints) → fire-and-forget push. |
| **Blind Relay / Server-Side E2EE Support** | **No.** `encodeSliceSince(watermark)` requires plaintext CRDT state; a blind relay cannot slice or compact encrypted Kuilt states. | **Yes (core design goal).** Relays diff and serve opaque encrypted `LooseCommit`/`Fragment` blobs without decryption keys. |
| **Long-Offline Catch-Up** | Bounded outbound `pendingDeltas` (`256` entries / `4 MiB`, `KeyedQuilterConfig.kt:13-14`); missed deltas fall back to `encodeSliceSince` or full-state `SyncResponse`. | Logarithmic strata: peers offline for days/months fetch a handful of deep `Fragment` blobs instead of thousands of commits or full unpartitioned snapshots. |
| **Real-Time Interactive Collaboration** | Ordered per-`(ReplicaId, K)` `Delta` delivery, 50ms `AckBatch`, 250ms `Delivered` `VersionVector` gossip, `CutFrontier` GC, plus `RoomPresenceReplicator` on Tag `0x01`. | Best-effort unordered fire-and-forget push + batch sync repair; ephemeral awareness lives in separate `subduction_ephemeral`. |
| **Media Blobs (Images/PDF/A/V)** | Excluded from `KeyedQuilter` (`0x00`); dedicated chunked pull-based `MediaReplicator` recommended on Tag `0x02` ([Research 08](08-media-sync-protocol-and-integration.md)). | Unsuitable for large binary media (no causal DAG, no byte-range resumption, `5 MiB` frame cap). |
| **Platform / KMP Fit** | 100% pure Kotlin Multiplatform (`jvm`, `android`, `iosArm64`, `iosSimulatorArm64`, `wasmJs`; ADR-0026). | Early-preview Rust (`no_std`) + Wasm only; **no Kotlin / JVM / UniFFI bindings**. |

### 6.2 Why Kuilt's `Quilted<S>` Actually Pairs Well with Sedimentree's Compaction Model

At first glance, Lava's state/delta CRDTs look incompatible with a commit-DAG protocol like Sedimentree because Kuilt does not natively assign hash IDs to edits. However, Lava's CRDT invariants (`docs/agents/crdt-engineering.md`) make building a Sedimentree commit-DAG envelope surprisingly clean:

1. **Delta-Mutator Law (`Patch<S>`)**: Every local mutation on `TextCrdt`, `RichTextCrdt<Block, Span>`, and `TreeState<K, M>` already produces a minimal `Patch<S>` delta such that `priorState.piece(patch.delta) == newState` (`docs/agents/crdt-engineering.md` §1). Wrapping a coalesced `Patch<S>` (CBOR-encoded, Ed25519-signed, and ChaCha20-Poly1305-encrypted under the active `Root Content Key`) as a `LooseCommit` blob is straightforward.
2. **Zero-Drama Client-Side Fragment Compaction**: Because `Patch<S>.delta` is itself a `Quilted<S>` join-semilattice element, creating a Sedimentree `Fragment` covering `[boundary..head]` requires **no special CRDT compaction algorithm**—the client simply folds `.piece(...)` over all decrypted commit deltas in that DAG range, re-serializes the merged `S` delta, and encrypts it as the `Fragment` blob.
3. **Order-Independent Application**: Applying received `LooseCommit`s and `Fragment`s (even if partially overlapping or out of topological order) converges identically via `Quilted.piece`, because `.piece` is commutative, associative, and idempotent.
4. **Compatibility with Homomorphic Tombstone Compaction**: Per `docs/agents/crdt-engineering.md` §5, `Fugue.compact` records evicted tombstones in `compactedIds` and strips them deterministically during `piece`. A deep `Fragment` (or periodic compacted checkpoint) carrying `compactedIds` merges cleanly even with older uncompacted `LooseCommit`s.

### 6.3 Evaluation of Adoption Options

| Option | Description | Verdict |
| :--- | :--- | :--- |
| **Option A: Adopt `inkandswitch/subduction` Rust crates via FFI/Wasm** | Wrap `sedimentree_core` / `subduction_core` with JNI/UniFFI (JVM/Android/iOS) + `subduction_wasm` (WasmJS). | **Not recommended today.** Unstable pre-1.0 API explicitly marked *"DO NOT use for production"*, zero official Kotlin/JVM/UniFFI bindings, and heavy KMP build/packaging complexity across 5 targets. |
| **Option B: Replace `KeyedQuilter` (`0x00`) in Live LAN `Sync Room`s** | Swap `KeyedQuilter` for a Sedimentree protocol on direct P2P rooms. | **Not recommended.** Direct P2P rooms already have plaintext peers on both ends, so `KeyedQuilter`'s `CausalWatermark` slicing, ordered delta delivery, and `CutFrontier` tracking are simpler and avoid persisting an extra commit-DAG for LAN-only sync. |
| **Option C: Implement the Sedimentree Pattern in Pure KMP Kotlin for Blind Cloud Relay / Store-and-Forward Sync** *(Recommended when adding async cloud sync)* | Keep `KeyedQuilter` (`0x00`) + `RoomPresenceReplicator` (`0x01`) + `MediaReplicator` (`0x02`) for live P2P `Sync Room`s, and add a pure-Kotlin Sedimentree commit/fragment log + 1.5-RTT `FingerprintSummary` sync adapter for untrusted cloud relays (or offline backup/object-store sync). | **Recommended.** Solves Lava's real architectural gap (asynchronous E2EE sync when devices aren't online simultaneously) with ~1–2k LOC of pure KMP Kotlin, zero Rust FFI, full compatibility with ADR-0004's pairwise X25519 `Root Content Key` + `DeviceCertificate` model, and clean reuse of Lava's existing `Quilted.piece` delta math. |
| **Option D: Pure-Kotlin Subduction Wire-Compatible Client (Future Interop Path)** | Implement Subduction's canonical wire codec (`STC\x00`/`SUM\x00`, `bijou64`, Ed25519 handshake, BLAKE3, SipHash-2-4) in pure KMP Kotlin once `subduction` reaches v1.0, allowing Lava clients to sync against off-the-shelf Rust Subduction relay servers. | **Viable future upgrade of Option C.** Worth tracking `inkandswitch/subduction` stabilization; keeps client code 100% KMP while avoiding writing/maintaining a custom relay server. |

```mermaid
flowchart TD
    DS[Lava Domain Stores: TreeStore, DocumentStore, AccessPolicyStore] -->|live P2P patches| KQ[KeyedQuilter on MuxSeam 0x00]
    DS -->|debounced encrypted LooseCommits & Fragments| SL[Pure-KMP Sedimentree Log]
    KQ -->|direct LAN / Nearby / nw| P2P[Online Peer Sync Room]
    SL -->|1.5-RTT FingerprintSummary sync| BR[Untrusted Blind Cloud Relay]
    BR -->|async catch-up when peer wakes| P2[Offline Peer Device]
```

---

## 7. Concrete Design Considerations for a Lava Integration

If Lava decides to adopt the Sedimentree pattern (Option C or D) for untrusted cloud relay / asynchronous sync, six concrete design decisions must be nailed down up front:

1. **Entity-to-`SedimentreeId` Mapping (Preventing ID Leakage)**:
   - Each synced entity key (`UserSyncKey` or `RootSyncKey` in `core-sync/src/SyncKeys.kt`) maps to a 32-byte `SedimentreeId`.
   - Derive `SedimentreeId = HMAC-BLAKE3(rootMetadataKey, "lava:sedimentree:v1" || encodedKey)` (rather than raw `DocId` bytes) so a blind relay cannot correlate document IDs across rooms or infer entity types (`Policy` vs `Tree` vs `Doc`).
   - Keep **Root-level security boundaries** (ADR-0004): a Root's tree, policy, and documents share the Root's key material, while each document remains its own `SedimentreeId` to preserve **ADR-0003 Decision #4 (Lazy Document Sync with Pinning)**—clients only batch-sync and subscribe to `SedimentreeId`s for open or pinned documents plus the Root's `Tree` and `Policy`.

2. **Commit Cadence & `DepthMetric` Tuning**:
   - Automerge generates a commit per keystroke, making `CountLeadingZeroBytes` (~1/256) create Depth-1 fragments every ~256 keystrokes.
   - Lava coalesces edits into `DocumentPersister` flushes (`300ms` debounce, `core-document/src/DocumentPersister.kt`) or `UndoGroup`s (`750ms`). At 1 commit per flush, 1/256 would wait hundreds of editing sessions before creating a Depth-1 fragment.
   - Use a configurable `DepthMetric` tuned to Lava's commit cadence—for example, `CountTrailingZerosInBase(16)` (1/16 per stratum, i.e., hex nibbles: ~16 commits at Depth 1, ~256 at Depth 2, ~4,096 at Depth 3) or `CountTrailingZerosInBase(8)` (1/8 per stratum).

3. **`KeyEpoch` Rotation Boundary Invariant (ADR-0004)**:
   - Under ADR-0004, revoking a collaborator increments `KeyEpoch` ($e \to e + 1$) and generates a new `Root Content Key` without re-encrypting history.
   - **Rule:** A `Fragment` encrypted under Epoch $e$'s key must **never** include commits from Epoch $e + 1$ (which would leak post-revocation edits to evicted peers!). Conversely, when a Depth-$d$ boundary falls after an epoch rotation, either:
     - **Option 1 (Cleanest):** Treat an epoch rotation commit as a hard compaction barrier (fragments do not span across epochs), preserving zero-re-encryption lazy ratcheting; or
     - **Option 2:** Allow a post-rotation fragment to span older commits *only* if the compacted fragment is encrypted under the **newest** epoch key in its range (so evicted peers cannot decrypt it, while authorized peers can).

4. **Preserving ADR-0004 Dual-Tier Write Authorization (No Keyhive Required)**:
   - ADR-0004 deliberately chose pairwise X25519 `EncryptedKeyBox`es + Ed25519 `DeviceCertificate` delta signatures over MLS/CGKA ratchets for 2–50 member Roots.
   - Lava does **not** need `subduction_keyhive` to use Sedimentree. Every `LooseCommit` and `Fragment` blob carries the author's Ed25519 `DeviceCertificate` signature over `(sedimentreeId, head, parents/boundary, epoch, plaintextDelta)` (or signed ciphertext envelope), and honest peers verify writer permissions against `RootAccessPolicy` before applying `.piece(...)`, rejecting `Viewer`-authored writes even if a blind relay accepted and forwarded them.
   - Note one subtlety for **client-compacted `Fragment`s**: a compacted `Fragment` merges commits from multiple authors, so any authorized `Editor`/`Owner` who builds the `Fragment` signs the `Fragment` envelope, while the relay/peers can either trust any `Editor`/`Owner`-signed `Fragment` (valid under Lava's trust model since `Editor`s already hold write authority on the Root) or retain original author signatures if auditability is required.

5. **Local Storage Placement (`lava.db` vs. Separate Log)**:
   - Keep `SqliteDurableStore` (`lava.db`) holding the authoritative materialized CRDT snapshot for fast local boot and `ProjectionPipeline` rebuilds (ADR-0005 / ADR-0027).
   - Store the Sedimentree metadata index (`sedimentree_commits`, `sedimentree_fragments` tables) and encrypted commit/fragment blobs in dedicated SQLite tables or the filesystem/OPFS CAS alongside `MediaStore` (keeping large history blobs out of `durable_store` CBOR rows).
   - Prune local loose commits once covered by a minimized kept `Fragment` (mirroring `Sedimentree::minimize`), bounding local disk growth.

6. **Metadata Leakage Mitigation (`threats.md` T8)**:
   - Pad encrypted `LooseCommit` and `Fragment` blobs to fixed size buckets (e.g., 256-byte or power-of-2 buckets) before computing `BlobMeta` so blind relays cannot infer keystroke length or document edit sizes from `size_bytes`.
   - Batch debounced edits (e.g., on `DocumentPersister` flush rather than per-keystroke) to obscure fine-grained typing cadence.

---

## 8. Known Limitations, Open Risks, and Research Gaps

### Explicitly Documented in Primary Sources

- **API & Wire Instability:** Both `README.md` and `sedimentree_core/README.md` warn that the API is very unstable and unsuitable for production.
- **Metadata Visibility to Blind Relays:** Commit IDs, DAG structure, fragment boundaries, blob sizes, commit counts, and timing remain visible to sync servers ([`design/security/threats.md`](https://github.com/inkandswitch/subduction/blob/main/design/security/threats.md), T8).
- **No Multi-Commit Atomicity:** Partial sync results are observable on crash or mid-sync disconnect ([`design/assumptions.md`](https://github.com/inkandswitch/subduction/blob/main/design/assumptions.md)).
- **Best-Effort Incremental Push:** Unordered, fire-and-forget; relies on batch sync for eventual consistency ([`design/sync/README.md`](https://github.com/inkandswitch/subduction/blob/main/design/sync/README.md), [`design/sync/incremental.md`](https://github.com/inkandswitch/subduction/blob/main/design/sync/incremental.md)).
- **Single-Round Fingerprint Collisions:** A 64-bit SipHash-2-4 collision skips an item for one sync round until the next request's fresh `FingerprintSeed` heals it ([`design/sync/batch.md`](https://github.com/inkandswitch/subduction/blob/main/design/sync/batch.md)).
- **Partial DoS Mitigation & Replay Window:** `threats.md` (T5) recommends load-balancer rate limiting; residual risks include a ~60-second replay window and TLS-terminating proxies.
- **Frame Size Limit:** `5 MiB` maximum WebSocket binary frame ([`design/sync/batch.md`](https://github.com/inkandswitch/subduction/blob/main/design/sync/batch.md)).
- **Quadratic Minimization Pass:** Uncached `minimize()` is $O(|M|^2 \times \text{avg\_boundary})$, requiring `MinimizedSedimentree` caching for hot paths (`sedimentree.rs:886-894`).

### Gaps Not Found in Primary Sources Reviewed

- **No formal academic paper or asymptotic complexity proof** for Sedimentree was located.
- **No published primary-source benchmarks** comparing Sedimentree against Automerge's earlier bloom-filter sync protocol, Prolly trees, or RIBLT.
- **No documented distributed blob garbage-collection protocol** specifying when blind relays may safely reclaim subsumed loose commits and lower-depth fragments while lagging peers still exist.
- **Subduction GitHub issue tracker and `design/sync/reconnection.md` / `handshake.md`** were not exhaustively audited; if Lava ever pursues Option D (wire-level interop with Subduction servers), those docs and active issues should be reviewed first.

---

## 9. Primary Sources & Citations

### Ink & Switch / Automerge / Subduction Primary Sources
1. **Subduction Repository & Root README:** `https://github.com/inkandswitch/subduction` and `https://github.com/inkandswitch/subduction/blob/main/README.md` (workspace crates, license, early-preview stability warning, CRDT-agnosticism).
2. **`sedimentree_core` Crate README:** `https://github.com/inkandswitch/subduction/blob/main/sedimentree_core/README.md` (`no_std`, dual Apache-2.0/MIT license, wire-count validation, stability warning).
3. **Sedimentree Design Document:** `https://github.com/inkandswitch/subduction/blob/main/design/sedimentree.md` (BLAKE3 digests, strata/placement rules, 12-byte `Checkpoint` wire savings & collision math, minimization, `SedimentreeSummary` vs wire fingerprints).
4. **Sedimentree Rust Implementation:**
   - `sedimentree_core/src/id.rs` (`SedimentreeId([u8; 32])`)
   - `sedimentree_core/src/blob.rs` (`BlobMeta { digest, size_bytes }`)
   - `sedimentree_core/src/loose_commit.rs` (`LooseCommit`, `MAX_PARENTS = 255`)
   - `sedimentree_core/src/fragment.rs` (`Fragment`, `FragmentSummary`, `MAX_BOUNDARIES = 255`, `MAX_CHECKPOINTS = 65535`, `Fragment::supports`, `Fragment::supports_block`)
   - `sedimentree_core/src/depth.rs` (`Depth`, `DepthMetric`, `CountLeadingZeroBytes`, `CountTrailingZerosInBase`)
   - `sedimentree_core/src/sedimentree.rs` (`add_commit`/`add_fragment` digest tie-breaking, `minimize`/`keep_sets` strict-depth dominance, `diff_remote_fingerprints`, `heads_assuming_minimal`, `topsorted_blob_order`)
5. **Subduction Protocol & Sync Design Docs:**
   - `design/protocol.md` (custom canonical binary codec, big-endian, 4-byte schema headers `STC\x00`/`SUM\x00`, Ed25519 signed envelopes, future PQ ML-DSA note)
   - `design/sync/README.md` (overview of batch vs incremental sync)
   - `design/sync/batch.md` (1.5-RTT bidirectional batch sync, `FingerprintSummary`, SipHash-2-4 + `FingerprintSeed`, causal-identity fingerprinting, `RemoteHeads`, `5 MiB` WebSocket frame cap, self-confirming sync)
   - `design/sync/incremental.md` (fire-and-forget push, best-effort error handling)
   - `design/sync/subscriptions.md` (opt-in `subscribe: true`, authorized forwarding)
   - `design/minimized_tree_store.md` (caching minimized sedimentrees)
   - `design/assumptions.md` (idempotent writes, durability, per-commit atomicity, ±10 min clock skew)
   - `design/security/threats.md` (T1–T8: TLS + Ed25519 handshake, `StoragePolicy` empty-diff authz, DoS rate limiting, T8 metadata leakage & padding recommendation)
   - `subduction_core/src/storage/traits.rs` (`Storage<Async: FutureForm>` trait)
6. **Ink & Switch Keyhive Notebook 05 ("Sedimentree"):** `https://www.inkandswitch.com/keyhive/notebook/05` (Beelay ciphertext-only server motivation, why plain RIBLT over per-keystroke commit hashes is bandwidth-heavy, client-side compaction).
7. **Ink & Switch Newsletter Dispatch 014:** `https://www.inkandswitch.com/newsletter/dispatch-014` (Subduction vs reference sync server timeouts, deterministic chunking).
8. **Automerge Blog — "This Month in Automerge: July '26":** `https://automerge.org/blog/2026-july` (`bijou64` varints in Sedimentree/Subduction, bespoke canonical encoding).

### Lava Codebase Primary Sources
- `CONTEXT.md` (authoritative domain vocabulary)
- `docs/agents/crdt-engineering.md` (Delta-Mutator Law, `Quilted.piece`, homomorphic tombstone compaction)
- `docs/adr/0003-kuilt-session-topology-and-sync-channels.md` (`Sync Room`s, Lazy Document Sync with Pinning)
- `docs/adr/0004-access-control-and-group-sharing.md` (Root-scoped E2EE, pairwise X25519 `EncryptedKeyBox`, Lazy Epoch Key Ratcheting, Ed25519 `DeviceCertificate` write verification)
- `docs/adr/0005-local-storage-and-incremental-projection.md` (`SqliteDurableStore`, `lava.db`)
- `docs/adr/0020-single-responsibility-stores-and-mux-seam-replication.md` (`MuxSeam` `0x00`/`0x01`, Domain Store DAG)
- `docs/adr/0026-multi-module-kmp-architecture.md` (KMP targets: `jvm`, `android`, `iosArm64`, `iosSimulatorArm64`, `wasmJs`)
- `docs/research/08-media-sync-protocol-and-integration.md` (`KeyedQuilter` constraints, `MediaReplicator` on `MuxSeam` `0x02`)
- `core-sync/src/KeyedQuilter.kt`, `core-sync/src/KeyedQuiltMessage.kt`, `core-sync/src/SyncKeys.kt`, `core-foundation/src/sync/EntityBinding.kt`, `core-foundation/src/sync/CausalWatermark.kt`, `core-foundation/src/storage/DurableStore.kt`, `core-document/src/DocumentPersister.kt`
