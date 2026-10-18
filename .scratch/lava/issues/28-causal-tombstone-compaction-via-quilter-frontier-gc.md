# 28: Causal Tombstone Compaction via Quilter Frontier GC

**What to build:** Collaborative authoring sessions bound memory and storage growth by coordinating with `Quilter`'s causal frontier to automatically purge causally stable deleted tree nodes and character tombstones once all active peers acknowledge receipt past the deletion horizon.

**Blocked by:** 25: Migrate Tree Replication to Quilter and RoomReplicator, 26: Enable Multi-Peer Document Sync via RoomReplicator, 27: Decouple RichText Formatting into Dual-CRDT Architecture

**Status:** resolved

- [x] `MovableTreeGcCoordinator` and `FugueGcCoordinator` integrate with `Quilter`'s vector clock causal frontiers (`cutFrontier`, `deliveredLocal`) on tree and document Content Channels.
- [x] Tombstoned Tree Nodes and deleted text characters that have been causally acknowledged by all active peers in the Sync Room are compacted safely without breaking concurrent operations from lagging peers within the causal window.
- [x] Snapshots persisted to the Durable Store write compacted states, bounding on-disk storage size across long-lived collaborative Roots and documents.
- [x] Active peer departure or disconnect updates the stability frontier appropriately so that lingering disconnected peers do not indefinitely block garbage collection.
- [x] Long-running multi-peer editing simulation tests verify that repeated insertions and deletions result in bounded memory footprint and compacted CRDT representations while maintaining 100% convergence.

## Resolution

- Integrated `MovableTreeGcCoordinator` into `TreeReplicator`, observing `_quilter.cutFrontier` and `_quilter.deliveredLocal` to automatically compact superseded move operations once causally stable across active peers.
- Integrated `FugueGcCoordinator` into `DocumentReplicator` and `RichTextReplicator`, observing causal frontiers to automatically purge deleted character tombstones without breaking concurrent operations or subtree reachability.
- Persisted compacted representations to `DurableStore`, bounding storage footprint for long-lived collaborative documents and roots.
- Validated that peer departure / disconnection unblocks GC progression via Quilter's eviction horizon without leaving orphaned tombstones.
- Created comprehensive test suite in `CausalTombstoneCompactionGcTest.kt` verifying GC integration, lagging peer reconciliation, persistent storage bounding, peer departure handling, and 30-round multi-peer editing convergence.
