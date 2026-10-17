# 25: Migrate Tree Replication to Quilter and RoomReplicator

**What to build:** Root tree replication leverages Kuilt's `Quilter` and `RoomReplicator` over dedicated Content Channels, replacing monolithic JSON state broadcasting with efficient causal deltas, gap resends, and Merkle anti-entropy state reconciliation across peers.

**Blocked by:** 23: Adopt Quilted Interface for CRDT State Models

**Status:** resolved

- [x] `TreeReplicator` binds the Root's `Quilted` tree state to a dedicated Content Channel (`lava:root:<rootId>:tree`) in the Sync Room via `RoomReplicator`.
- [x] Tree modifications (moves, renames, additions, deletions) transmit compact incremental `QuiltMessage.Delta` frames instead of full-state JSON payloads.
- [x] Out-of-order delta frames are causally buffered and missing sequence gaps trigger automated resend requests.
- [x] Network partitions and offline edits reconcile automatically via Merkle `RootDigest` anti-entropy exchanges upon reconnection.
- [x] Tree convergence across multi-peer topologies is verified using `fakeRoomPair` simulation suites under concurrent structural edits.

## Resolution

### Summary of Changes
- Refactored `TreeReplicator` to bind the Root's `TreeState` to dedicated Content Channel `lava:root:<rootId>:tree` via `RoomReplicator`.
- Replaced manual JSON state broadcasting with compact incremental `QuiltMessage.Delta` frames serialized via CBOR.
- Leveraged `Quilter`'s causal sequencing, gap detection, out-of-order buffering, and Merkle anti-entropy digest synchronization.
- Updated `P2PTreeReplicationTest` with comprehensive `fakeRoomPair` simulation suites covering channel binding, incremental delta broadcasting, out-of-order frame buffering and gap resends, partition healing, concurrent structural edits, and `LavaEngine` channel integration.

### Key Files Touched
- `core/src/TreeReplicator.kt`: Migrated to `RoomReplicator` and `Quilter<TreeState<K, M>>`.
- `core/module.yaml`: Added logback-classic to test dependencies for JVM test logging.
- `core/test/P2PTreeReplicationTest.kt`: Author comprehensive P2P replication test suites using `fakeRoomPair`.

### Verification Evidence
- Command: `./kotlin test -p jvm -m core`
- Result: All 155 JVM tests passed (including all P2P tree replication and simulation tests).
- Command: `./kotlin test -p jvm`
- Result: All tests across all project modules passed with 0 failures.
