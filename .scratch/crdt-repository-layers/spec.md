# Unify CRDT & Repository Layers: Document<S>, UndoManager<S, E>, TreeState Deltas, and Single-Source Replication

Status: ready-for-agent

## Problem Statement

Between the pure `Quilted` CRDT types (`TextCrdt`, `RichTextCrdt<T>`, `TreeState<K, M>`) and the domain repositories (`LavaTreeRepository`, `LavaDocumentRepository`, `LavaSyncRepository`), several intermediate wrappers duplicate state, violate the Kuilt Delta-Mutator Law, or maintain split ownership:

1. **Duplicate Undo & Sequence Wrappers (`Text` / `RichText<T>` vs `DocumentSequence` + `UndoManager`)**:
   - `kuilt-ext-rich-text` duplicates ~200 lines of undo/redo stack management, 750ms keystroke burst coalescing, and 200-group capping across `Text` (`TextUndoEntry` / `TextUndoGroup`) and `RichText<T>` (`RichTextUndoEntry` / `RichTextUndoGroup`), alongside separate `TextEditResult<R>` and `RichTextEditResult<T, R>` types.
   - `core` re-implements the same stateful editing wrapper and undo stack in `DocumentSequence` + `UndoManager` (where `DocumentSequence.nowMs()` returns hardcoded `0L`), and maintains two separate replicator classes (`DocumentReplicator` for `DocumentSequence` and `RichTextReplicator<T>` for `RichText<T>`).
   - `FugueId` leaks out of `Text` and `RichText<T>` mutators/queries (`insertChar`, `removeChar`, `removeAt`, `deleteText`, `undeleteText`, `charIdAt`, `indexOf`, `deletingPeers`) even though only pure CRDT internals and low-level CRDT tests need `FugueId`.
2. **Non-Monotonic Tree Deletions & Missing Delta `Patch`es in `TreeState` / `ReplicatedTree`**:
   - `ReplicatedTree` mutators (`addNode`, `move`, `updateMetadata`) return `Unit` rather than an `EditResult<TreeState<K, M>, R>` with a minimal delta `Patch<TreeState<K, M>>`, forcing `TreeReplicator` to wrap the entire `TreeState` snapshot in `Patch(replicatedTree.state)` on every tree edit.
   - `TreeState.kinds` is a plain grow-only `Map<String, K>` where `mergeKinds` takes the union (`kinds + other.kinds`). When `LavaRoot.deleteNode` removes a key (`kinds - nodeId`) or `LavaRoot.relinkAlias` overwrites a kind, merging with any remote peer resurrects the deleted node or overwrites the updated kind.
3. **Residual Legacy Hooks in `LavaRoot` and `LavaTreeRepository`**:
   - `LavaRoot` still holds `projection: TreeProjection?`, `replicators: MutableList<TreeReplicator>`, and `onDocRefCreated`, causing double SQLite projections and double tree broadcasts.
   - `LavaTreeNode` still leaks onto `TreeChangeEvent.RootOpened` and `LavaTreeRepository.getNodes` alongside `TreeNodeItemState`, and `LavaTreeRepository` still maintains a legacy `titleListeners` callback list.
4. **Dual Document Paths in `LavaDocumentRepository` vs `DocumentSessionManager`**:
   - `LavaDocumentRepository` checks `if (existingSession != null)` in every method and otherwise falls back to its own `openDocuments`, `documentFlows`, `presenceFlows`, `localCarets`, `docMutationListeners`, and `documentEventListeners`.
5. **Triple Replicator Broadcasts & Scattered Replicator References**:
   - Local document edits trigger three separate broadcasts: once via delta patch listener, once via `DocumentSession` calling `syncRepository.getDocumentReplicators(docId).forEach { it.broadcast() }`, and once via `LavaSyncRepository` handling `DocumentChangeEvent.ContentChanged(isLocal = true)` with `rep.broadcastFullState()`.
   - Replicator references are scattered across `LavaSyncRepository`, `LavaRoot.replicators`, and `DocumentSession.replicator` / `DocumentSession.presenceChannel`.

## Solution

Deepen and unify the CRDT-to-repository layers across five focused improvements:

1. **Unify `EditResult<S, R>`, Generic `UndoManager<S, E>`, and Reactive `Document<S>` in `kuilt-ext-rich-text`**:
   - Replace `TextEditResult<R>` and `RichTextEditResult<T, R>` with a single `EditResult<S, R>(val state: S, val patch: Patch<S>, val value: R)`.
   - Factor out undo/redo stack management, 750ms keystroke burst coalescing, punctuation boundaries, and the 200-group cap into a generic `UndoManager<S, E>` in `kuilt-ext-rich-text`.
   - Introduce `abstract class Document<S : Quilted<S>>` in `kuilt-ext-rich-text` managing `stateFlow: StateFlow<S>`, `patches: SharedFlow<Patch<S>>` (emitted on local mutations/undo/redo), `mutations: SharedFlow<S>` (emitted on both local mutations and remote `piece`/`applyPatch`), and `UndoManager<S, E>`.
   - Have both `Text` (`Document<TextCrdt>`) and `RichText<T>` (`Document<RichTextCrdt<T>>`) extend `Document<S>`, encapsulating `FugueId` strictly inside `TextCrdt` / `RichTextCrdt<T>` and returning values from `Text` / `RichText<T>` mutators only when used by callers (`Unit` for text/range/anchor-insert edits, `Boolean` for `undo`, `redo`, `piece`, `applyPatch`, `removeAnchorPair`, `updateAnchorPayload`).
2. **Enforce the Delta-Mutator Law and Monotonic Tombstones in `TreeState<K, M>` & `ReplicatedTree<K, M>`**:
   - Store node kinds in `LWWMap<String, K>` inside `TreeState<K, M>` and add `deleteNode(nodeId)` (moving deleted nodes to `MovableTree.TRASH_ID`) so deletions and kind updates (`DocRef` -> `DocAlias`) converge monotonically under `Quilted.piece`.
   - Have pure `TreeState<K, M>` mutators return `EditResult<TreeState<K, M>, R>` with minimal delta `Patch<TreeState<K, M>>` satisfying `priorState.piece(patch.delta) == state`.
   - Give `ReplicatedTree<K, M>` the same reactive flow triple (`stateFlow: StateFlow<TreeState<K, M>>`, `patches: SharedFlow<Patch<TreeState<K, M>>>`, `mutations: SharedFlow<TreeState<K, M>>`) as `Document<S>`.
3. **Strip Legacy Hooks from `LavaRoot` and Keep `LavaTreeNode` Internal**:
   - Remove `projection`, `replicators`, and `onDocRefCreated` from `LavaRoot`, and remove `titleListeners` from `LavaTreeRepository`.
   - Replace `LavaTreeNode` with `TreeNodeItemState` on `TreeChangeEvent.RootOpened` and public `TreeRepository` contracts so `LavaTreeNode` is strictly `internal` to `core`.
4. **Collapse `DocumentSequence` into `Document<S>` & Unify Single-Path Ownership in `DocumentSessionManager`**:
   - Delete `DocumentSequence` and `core`'s `UndoManager`, providing `DurableStore` `save`/`load` as extension functions on `Text` / `Document` in `core`.
   - Make `DocumentSessionManager` the sole owner of in-memory `DocumentSession` instances. Remove `openDocuments`, `documentFlows`, `presenceFlows`, `localCarets`, `docMutationListeners`, and `documentEventListeners` from `LavaDocumentRepository`, routing all active mutations, `observeDocument`, `observePresence`, and `mergeRemoteDocumentState` through `DocumentSessionManager` while keeping cold one-shot reads (`readDocumentText`, `encodeDocumentState`) lightweight against `DurableStore` when no session is open.
5. **Unify `DocumentReplicator<S>` and Centralize Single-Source Delta Replication in `LavaSyncRepository`**:
   - Collapse `DocumentReplicator` and `RichTextReplicator<T>` into a single `DocumentReplicator<S : Quilted<S>>` bound to `Document<S>`, subscribing to `document.patches` to pass minimal delta `Patch<S>` frames to `Quilter.apply(patch)`.
   - Update `TreeReplicator` to subscribe to `replicatedTree.patches` to pass minimal delta `Patch<TreeState<K, M>>` frames to `Quilter.apply(patch)`.
   - Remove replicator references and redundant `broadcastFullState()` / `broadcast()` calls from `DocumentSession`, `LavaRoot`, `LavaDocumentRepository`, and `LavaSyncRepository`'s local event handlers so `LavaSyncRepository` is the sole owner of replicator lifecycles.
