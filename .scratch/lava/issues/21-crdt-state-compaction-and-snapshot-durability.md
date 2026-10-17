# 21: CRDT State Compaction and Snapshot Durability

**What to build:** The storage engine automatically compacts CRDT operation logs into minimal snapshot states in `kuilt-store`, preventing unbounded disk growth and ensuring crash-safe recovery across unexpected power cuts or system restarts.

**Blocked by:** 05: Concurrent Tree Conflict Resolution and Projection Watermarks, 13: Lazy Key Epoch Ratcheting and Dual-Tier Access Enforcement

**Status:** ready-for-agent

- [ ] `DurableStore` implements causally stable state compaction for `Fugue` sequences, `MovableTree` hierarchies, `LWWMap` registries, and `RootAccessPolicy` CRDTs.
- [ ] Tombstoned nodes and compacted operations that are causally stable across all active peers are purged from operational memory.
- [ ] Snapshots are persisted atomically under deterministic store keys, preventing half-written states.
- [ ] Crash simulation tests verify that recovering from a sudden simulated process kill restores consistent, valid CRDT states without corruption.
