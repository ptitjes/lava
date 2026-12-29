# 0038: Eager Delta Sync, Unified Byte-String CBOR, and Structural Summary Hashing

- **Status:** Accepted
- **Date:** 2026-12-29
- **Amends:** [0003. Kuilt Session Topology, Channel Multiplexing, and Sync Mechanics](0003-kuilt-session-topology-and-sync-channels.md), [0020. Single-Responsibility Domain Stores, Replication Services, Coordinators, and Entity-Scoped `MuxSeam` Multiplexing](0020-single-responsibility-stores-and-mux-seam-replication.md)

## Context

Live instrumentation on issue #299 traced `~78–103 MB` Wi-Fi bursts and `60–93 MB` Android Large Object Space (LOS) GC spikes during short edit/sync runs to six compounding causes:

1. **Full-state transfers everywhere:** `LavaSyncCoordinator.observeDocumentEventsForKeyedQuilters()` called `encodeFullState()` on every debounced local edit, the three document type handlers (`MdDocumentTypeHandler`, `MdLdDocumentTypeHandler`, `TextDocumentTypeHandler`) never passed `sliceState` or `compactState` to `TypedEntityBinding`, and non-document bindings (`LwwMap`, `Tree`, `Policy`, `Settings`) hardcoded `encodeSliceSince(...) = null`.
2. **Default CBOR `ByteArray` blowup:** `DefaultKeyedQuiltCbor` (and other Lava `Cbor` instances) did not enable `alwaysUseByteString = true`, encoding every binary CRDT byte as a CBOR integer inside an indefinite-length array (`1.94–1.96×` expansion and `1.4–2.3 s` encode CPU per multi-MB frame).
3. **Verbose CRDT serialization:** `RichTextItem` subtypes used full Kotlin FQN polymorphic discriminators (~`55 B` per character), and `Fugue.wireSerializer` in `kuilt-crdt:0.7.9` emits verbose keys and un-interned `ReplicaId`s without RLE text runs.
4. **Unbounded anti-entropy and inline merges:** `KeyedQuilter` broadcast `CollectionDigest` every `500 ms` with no backoff, queued duplicate `SyncRequest`s without in-flight deduplication, cached oversized full-state payloads inside the `4 MB` `pendingDeltas` buffer, and decoded/merged `SyncResponse` payloads inline on the single incoming frame coroutine.
5. **Multi-copy `stateRoot` hashing and stale sidecars:** `EntitySyncSummary.stateRoot` was computed as `fnv1a64(encodedBytes)`, forcing repeated full CRDT serializations solely to compute summaries, while `DocumentStore.getColdSyncSummary()` trusted stale `sync-summary.cbor` sidecars without validating them against `content.crdt`.
6. **ADR-0003 divergence:** ADR-0003 specified lazy sync for unopened, unpinned documents, whereas `KeyedQuilter.handleKeyDigest` already requested every mismatched document.

## Decision

1. **Hard Breaking Wire and Storage Cutover:**
   - Adopt the new CBOR and `RichTextItem` wire/storage format as a clean breaking cutover with no dual-read migration layer. Paired devices must upgrade together and reset or re-sync existing `content.crdt` blobs.

2. **Eager Sync of All Documents Including `$trash` (Amends ADR-0003):**
   - Replicate all documents in a root automatically—including documents directly inside `$trash` and descendants of trashed folders—via an explicit trash-inclusive enumeration (`docIdsIncludingTrash()`) for sync providers.
   - `Pinned Node` is retired as a replication concept and refers strictly to UI pinning/navigation.

3. **Unified Byte-String CBOR and Lava-First Compaction:**
   - Unify all Lava CBOR serialization (`DefaultKeyedQuiltCbor`, `StoreCbor`, `RichTextCrdt`, `TextCrdt`, `CommitSigning`, etc.) onto a single shared `Cbor { ignoreUnknownKeys = true; alwaysUseByteString = true }` configuration.
   - Add short `@SerialName` discriminators to `RichTextItem` subtypes (`Text`, `SpanAnchor`, `BlockBreak`) inside this repo.
   - Wire `compactState` into `MdDocumentTypeHandler`, `MdLdDocumentTypeHandler`, and `TextDocumentTypeHandler` so `KeyedQuilter.handleDelivered` performs `CutFrontier`-driven tombstone compaction.
   - Defer `FugueOp` key compaction, `ReplicaId` interning, and RLE text runs to a follow-up change in upstream `kuilt-crdt`.

4. **Watermark-Based `sliceSince` on Flush (Docs and Non-Docs):**
   - `DocumentPersister` captures the previous `DocSyncSummary.watermark` prior to persisting and attaches `previousWatermark: CausalWatermark?` to `DocumentChangeEvent.ContentChanged`, allowing `LavaSyncCoordinator` to broadcast true incremental deltas even on the first edit after cold start without exposing raw CRDT `Patch` objects through `DocumentStore`.
   - Wire `encodeSliceSince` on both document handlers and non-document bindings (`TreeEntityBinding`, `LwwMapEntityBinding`, `PolicyEntityBinding`, `SettingsEntityBinding`).

5. **Structural `stateRoot` Hashing with Byte-Validated Cold Sidecars:**
   - Compute `EntitySyncSummary.stateRoot` deterministically from `CausalWatermark` fields so `summary()` never serializes CRDT state.
   - Record `contentByteSize` and `fnv1a64(contentBytes)` from the single persistence write pass inside `DocSyncSummary` so cold reads detect and recompute stale or corrupted `sync-summary.cbor` sidecars without decoding CRDT CBOR.

6. **Bounded, Deduplicated, Backed-Off `KeyedQuilter` Anti-Entropy:**
   - Deduplicate in-flight `SyncRequest`s per `(sender, key)`.
   - Offload `handleSyncResponse` decode/merge from the incoming frame-collect coroutine to the prioritized sync worker pool.
   - Use exponential backoff on `antiEntropyInterval` (`500 ms` up to a `30 s` steady-state heartbeat) when `collectionRoot` matches, resetting immediately on peer join, mismatch, or local edit.
   - Skip buffering oversized payloads (e.g., full-state fallbacks above a per-entry threshold such as `256 KB`) in `pendingDeltas` so rare full-state transfers fall back to `SyncRequest` anti-entropy instead of evicting small deltas.

## Consequences

- Short edits transfer compact CBOR byte-string deltas with short item discriminators, removing both the `1.94–1.96×` integer-array expansion and repeated full-state broadcasts and summary encodes.
- Replicating all active and trashed documents simplifies offline availability and trash restore across personal devices without special lazy-fetch paths, relying on delta sync, tombstone compaction, and future Trash retention purging to keep storage bounded.
- Because the cutover is intentionally breaking, older builds cannot interoperate with upgraded peers or read newly written `content.crdt` blobs.
- `docs/agents/crdt-engineering.md`'s older `DocumentReplicator` / `Patch` broadcast description is superseded by `KeyedQuilter` watermark slicing on flush.
- Upstream `kuilt-crdt` sequence op compaction remains a separate follow-up to further cut per-character storage below what Lava-only changes achieve.
