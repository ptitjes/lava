# 03: Strip Legacy Hooks from LavaRoot and Keep LavaTreeNode Internal to core

**What to build:** Make `LavaRoot` a pure in-memory + `DurableStore` state holder for a single **Root** by removing its residual `projection`, `replicators`, and `onDocRefCreated` hooks, wiring `LavaRoot.deleteNode` and `LavaRoot.relinkAlias` to `ReplicatedTree`'s monotonic CRDT mutators (`deleteNode` and `updateKind`), removing `LavaTreeRepository.titleListeners`, and replacing `LavaTreeNode` with `TreeNodeItemState` on `TreeChangeEvent.RootOpened` and public `TreeRepository` signatures.

**Blocked by:** 02: Enforce Delta-Mutator Law, LWW Node Kinds, and Tombstone Deletion in TreeState and ReplicatedTree

**Status:** resolved

- [x] `LavaRoot` is stripped of `projection: TreeProjection?`, `replicators: MutableList<TreeReplicator>`, `addReplicator`, `removeReplicator`, `broadcastTreeChange`, and `onDocRefCreated`.
- [x] `LavaRoot.deleteNode` delegates to `ReplicatedTree.deleteNode` (moving deleted nodes to `MovableTree.TRASH_ID`) and `LavaRoot.relinkAlias` delegates to `ReplicatedTree.updateKind` + `updateMetadata` without non-monotonic map key removal (`kinds - nodeId`).
- [x] `LavaTreeNode` is marked `internal` to `core`, `TreeChangeEvent.RootOpened` carries `List<TreeNodeItemState>`, and `LavaTreeRepository.titleListeners` is removed in favor of `TreeRepository.treeEvents`.
- [x] Multiplatform tests in `core` verify that tree node deletion and alias relinking converge monotonically across peers and that `ProjectionPipeline` and `LavaTreeRepository` operate without duplicate projection calls with `./kotlin test -p jvm -m core` passing.
