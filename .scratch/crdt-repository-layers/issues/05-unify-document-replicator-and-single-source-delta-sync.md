# 05: Unify DocumentReplicator<S> and Centralize Single-Source Delta Replication in LavaSyncRepository

**What to build:** Collapse `DocumentReplicator` and `RichTextReplicator<T>` into a single generic `DocumentReplicator<S : Quilted<S>>` bound to `Document<S>`, update both `DocumentReplicator<S>` and `TreeReplicator` to subscribe directly to `Document<S>.patches` and `ReplicatedTree.patches` to feed minimal delta `Patch`es to `Quilter.apply(patch)`, and remove all replicator references and redundant full-state broadcasts from `DocumentSession`, `LavaRoot`, `LavaDocumentRepository`, and `LavaSyncRepository`.

**Blocked by:** 03: Strip Legacy Hooks from LavaRoot and Keep LavaTreeNode Internal to core, 04: Replace DocumentSequence with Document<S> and Unify Single-Path Ownership in DocumentSessionManager

**Status:** resolved

- [x] `RichTextReplicator` is merged into a unified `DocumentReplicator<S : Quilted<S>>` that binds a `Document<S>` to a Kuilt `Room` channel (`lava:doc:<docId>:content`), collects `document.patches` to invoke `_quilter.apply(patch)` with minimal delta patches, and merges remote `quilter.state` emissions back via `document.piece(remoteState)`.
- [x] `TreeReplicator` collects `replicatedTree.patches` to invoke `_quilter.apply(patch)` with minimal delta `Patch<TreeState<K, M>>` frames instead of wrapping full state snapshots in `Patch(replicatedTree.state)`.
- [x] `DocumentSession` removes its `replicator` and `presenceChannel` fields and its `syncRepository.getDocumentReplicators(docId).forEach { it.broadcast() }` calls.
- [x] `LavaSyncRepository` is the sole owner of `TreeReplicator`, `DocumentReplicator<S>`, and `PresenceChannel` instances, and no longer triggers redundant `broadcastFullState()` calls on every local `DocumentChangeEvent.ContentChanged` or `TreeChangeEvent.NodeMutated` when an active replicator is already subscribed to `patches`.
- [x] Multi-peer replication tests (`P2PTreeReplicationTest`, `RichTextReplicatorTest`, `SharedRootSyncRepositoryTest`, `SyncRepositoryTest`) verify single-delta replication and convergence across peers with `./kotlin test` passing.
