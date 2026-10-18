# 21: CRDT State Compaction and Snapshot Durability

**What to build:** The storage engine automatically compacts CRDT operation logs into minimal snapshot states in `kuilt-store`, preventing unbounded disk growth and ensuring crash-safe recovery across unexpected power cuts or system restarts.

**Blocked by:** 05: Concurrent Tree Conflict Resolution and Projection Watermarks, 13: Lazy Key Epoch Ratcheting and Dual-Tier Access Enforcement

**Status:** resolved

- [x] `DurableStore` implements causally stable state compaction for `Fugue` sequences, `MovableTree` hierarchies, `LWWMap` registries, and `RootAccessPolicy` CRDTs.
- [x] Tombstoned nodes and compacted operations that are causally stable across all active peers are purged from operational memory.
- [x] Snapshots are persisted atomically under deterministic store keys, preventing half-written states.
- [x] Crash simulation tests verify that recovering from a sudden simulated process kill restores consistent, valid CRDT states without corruption.

## Resolution

### Summary of Changes
- Enhanced `DurableStore` with `writeAtomically` staging/commit semantics, `AtomicDurableStore` wrapper for two-phase write isolation, `CrashSimulatedDurableStore` for verifying recovery under simulated process kills, and `DurableStoreKeys` defining standardized deterministic key paths for roots, documents, metadata, and policies.
- Implemented causal state compaction on `DocumentSequence` (`Fugue`), `ReplicatedTree` (`MovableTree` + `LWWMap`), and `RootAccessPolicy` (purging revoked members and outdated epoch keys once causally stable), updating in-memory operational state and persisting minimal snapshots.
- Integrated atomic persistence and compaction methods across `LavaRoot` and `LavaEngine`, coordinating compaction across tree, documents, and root access policies.
- Added extensive test suites in `kuilt-ext-tree`, `kuilt-ext-access`, and `core/test/CrashSimulationPersistenceTest.kt` verifying crash recovery, atomic staging isolation, and causal compaction.

### Key Files Touched
- `kuilt-ext/kuilt-ext-tree/src/DurableStore.kt`: `DurableStoreKeys`, `writeAtomically`, `AtomicDurableStore`, and `CrashSimulatedDurableStore`.
- `kuilt-ext/kuilt-ext-tree/src/ReplicatedTree.kt`: `ReplicatedTree.compact` and atomic `save`.
- `kuilt-ext/kuilt-ext-access/src/Access.kt`: `RootAccessPolicy.compact`.
- `core/src/DocumentSequence.kt`: `DocumentSequence.compact` and atomic `save`/`load` with `DurableStoreKeys`.
- `core/src/LavaRoot.kt` & `core/src/LavaEngine.kt`: Integrated `RootAccessPolicy` lifecycle, compaction coordination (`compactRoot`, `compactDocument`), and atomic snapshot persistence.
- `core/test/CrashSimulationPersistenceTest.kt`: Comprehensive crash simulation, atomic staging, and compaction verification suite.

### Verification Evidence
- Command: `./kotlin test -p jvm`
- Result: All test suites passed without regressions (including multi-peer convergence, crash simulation, and causal state compaction tests across all modules).
