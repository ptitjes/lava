# 26: Enable Multi-Peer Document Sync via RoomReplicator

**What to build:** Collaborative document authoring synchronizes character insertions and deletions in real time across peers using `RoomReplicator` over document Content Channels, applying remote delta operations directly to local sequences rather than discarding remote network frames.

**Blocked by:** 24: First-Class Fugue Wire Serialization and Deserialization

**Status:** resolved

- [x] `DocumentReplicator` manages a `RoomReplicator` instance bound to the document's Content Channel (`lava:doc:<docId>:content`) within the Sync Room.
- [x] Local text mutations produce incremental delta operations transmitted across the channel, and remote delta frames apply directly to the local `Fugue` sequence.
- [x] Out-of-order network frames are causally buffered, missing sequence numbers trigger automated resends, and diverging states reconcile via Merkle anti-entropy.
- [x] The incoming remote frame loop processes received operations instead of discarding them as placeholder frames.
- [x] Multi-peer typing tests verify that two or more peers editing concurrently in the same document converge to identical text content and character ordering without lost updates.

## Resolution

### Summary of Changes
- Refactored `DocumentReplicator` to wrap Kuilt's `RoomReplicator` and `Quilter` bound to dedicated Content Channel `lava:doc:<docId>:content`.
- Integrated `DocumentSequence` mutation listeners to broadcast local character insertions and deletions as compact `QuiltMessage.Delta` frames over the room channel.
- Handled remote state updates by observing `Quilter.state` Flow and merging incoming remote `Fugue<Char>` states into the local sequence CRDT with zero data loss.
- Used Kotlin 2.x standard multiplatform atomic primitives (`AtomicReference`, `AtomicBoolean` under `kotlin.concurrent.atomics.*`) in `DocumentSequence` and replication tests.
- Replaced manual channel byte parsing and placeholder frame discarding with Quilter-managed causal buffering, gap-based resend requests, and Merkle anti-entropy reconciliation.
- Added comprehensive unit and integration test suites in `P2PDocumentReplicationTest` and `LavaEngine` document channel tests.

### Key Files Touched
- `core/src/DocumentReplicator.kt`: Implemented `RoomReplicator` and `Quilter` integration for document content channel replication.
- `core/src/DocumentSequence.kt`: Added mutation listeners, atomic reference state management via stdlib multiplatform atomics, and CRDT merge/apply operations.
- `core/src/LavaEngine.kt`: Exposed `connectDocumentChannel(room, docId)` on `LavaEngine` returning active `DocumentReplicator`.
- `core/test/P2PDocumentReplicationTest.kt`: Authoritative test suite validating channel binding, delta transmission, out-of-order causal buffering, gap resend, Merkle anti-entropy partition reconciliation, and LavaEngine multi-peer collaborative editing.
- `core/test/DocumentSequenceTest.kt`: Updated replication tests to use `RoomReplicator` channel semantics and monotonic time sources.

### Verification Evidence
- Command: `./kotlin test -p jvm -m core`
- Command: `./kotlin test -p jvm`
- Result: All 161 core tests and all test suites across the repository passed with 0 failures.
