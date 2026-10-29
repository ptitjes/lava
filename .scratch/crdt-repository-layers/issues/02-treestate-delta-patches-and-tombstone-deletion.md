# 02: Enforce Delta-Mutator Law, LWW Node Kinds, and Tombstone Deletion in TreeState and ReplicatedTree

**What to build:** Upgrade `TreeState<K, M>` and `ReplicatedTree<K, M>` in `kuilt-ext-tree` so every tree mutation returns a minimal delta `Patch<TreeState<K, M>>` satisfying the Delta-Mutator Law (`priorState.piece(patch.delta) == state`), node kinds are stored in a monotonic `LWWMap<String, K>`, node deletions move nodes to `MovableTree.TRASH_ID`, and `ReplicatedTree<K, M>` exposes the reactive triple (`stateFlow`, `patches`, `mutations`) matching `Document<S>`.

**Blocked by:** None (can start immediately)

**Status:** resolved

- [x] `TreeState<K, M>` stores node kinds in `LWWMap<String, K>` (instead of a grow-only `Map<String, K>`) and provides pure mutators (`addNode`, `move`, `updateMetadata`, `updateKind`, `deleteNode`) returning `TreeEditResult<K, M, R>(val state: TreeState<K, M>, val patch: Patch<TreeState<K, M>>, val value: R)` that satisfy `priorState.piece(patch.delta) == state`.
- [x] `TreeState.deleteNode` / `ReplicatedTree.deleteNode` moves the target node to `MovableTree.TRASH_ID` in `MovableTree<K>` so deleted nodes do not resurrect when merging (`piece`) with remote peers.
- [x] `ReplicatedTree<K, M>` manages its state via `stateFlow: StateFlow<TreeState<K, M>>` and exposes `patches: SharedFlow<Patch<TreeState<K, M>>>` (for local mutations) and `mutations: SharedFlow<TreeState<K, M>>` (for both local mutations and remote `piece`/`applyPatch` merges).
- [x] `ReplicatedTreeTest` verifies the Delta-Mutator Law for `addNode`, `move`, `updateMetadata`, `updateKind`, and `deleteNode`, monotonic convergence of deleted nodes and updated kinds across peers, and reactive emissions on `stateFlow`, `patches`, and `mutations` with `./kotlin test -p jvm -m kuilt-ext-tree` passing.
