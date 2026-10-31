# CRDT & Architecture Guidelines

Invariants for implementing `kuilt-ext-*` modules, `Quilted` / `OpLogCrdt` state types, and `core` replicators.

## Domain Isolation

1. **Domain-Agnostic Extensions (`kuilt-ext/*`)**: Build `kuilt-ext-*` modules as standalone Kuilt libraries under `io.github.ptitjes.lava.core.*`. Keep them free of `core` imports, Lava domain vocabulary, canonical URIs (`lava:doc:...`), and UI dependencies.
2. **Headless Engine (`core`)**: Place all Lava session routing, `Room` channel naming, Markdown-LD translation, and SQLDelight projections in `core`.

---

## Kuilt CRDT Invariants

### 1. Delta-Mutator Law (`Patch<S>` & `EditResult<S, R>`)
- **Minimal Deltas (`EditResult<S, R>`)**: Every pure CRDT mutator on `TextCrdt`, `RichTextCrdt<T>`, and `TreeState<K, M>` must return `EditResult<S, R>(val state: S, val patch: Patch<S>, val value: R)` containing a minimal delta `Patch<S>` alongside the updated state `S` such that `priorState.piece(patch.delta) == newState`.
- **Reactive Stateful Containers (`Document<S>` & `ReplicatedTree<K, M>`)**: Stateful editing wrappers (`Text : Document<TextCrdt>`, `RichText<T> : Document<RichTextCrdt<T>>`, and `ReplicatedTree<K, M>`) manage their state via `stateFlow: StateFlow<S>` and expose `patches: SharedFlow<Patch<S>>` (emitted only on local edits/undo/redo) and `mutations: SharedFlow<S>` (emitted on both local edits and remote `piece`/`applyPatch` merges). Configure both `MutableSharedFlow`s with `MutableSharedFlow(replay = 0, extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)` so `tryEmit` never drops newest deltas under burst mutations.
- **Replicator Broadcasts**: `DocumentReplicator<S : Quilted<S>>` and `TreeReplicator` subscribe directly to `Document<S>.patches` and `ReplicatedTree.patches` to pass each minimal delta `Patch<S>` once to `Quilter.apply(patch)` — never wrap a full state snapshot in `Patch(state)` or trigger redundant full-state broadcasts on local edits. Wrap suspending `_quilter.apply(...)` calls in `runSuspendCatching` (`core/src/util/Coroutines.kt`) rather than raw `try / catch (_: IllegalStateException)` blocks so `CancellationException` is always rethrown.
- **Monotonic Tree Kinds & Tombstone Deletion**: `TreeState<K, M>` stores node kinds in an `LWWMap<String, K>` and deletes nodes by moving them to `MovableTree.TRASH_ID` via `ReplicatedTree.deleteNode`, ensuring kind updates (`DocRef` -> `DocAlias`) and deletions converge monotonically under `Quilted.piece`.

### 2. Causality, Identity & Logical Time
- **Value-Typed Identity**: Use Kuilt's `ReplicaId` for peer identity and `@JvmInline value class SpanId` for span identity rather than raw `String` aliases.
- **Unified Internal Lamport Clock**: Derive the next Lamport timestamp inside the CRDT state (`maxLamport + 1L`) on each mutation rather than accepting external `lamport: Long` parameters or reading wall clocks.
- **Single Causal Dot-Space**: On composite `OpLogCrdt` types (`TextCrdt`, `RichTextCrdt`), `causalDots()` and `causalFloor()` must delegate exclusively to the underlying `Fugue` or `Rga` op-log so `Quilter`'s `CutFrontier` never mixes sequence numbers from auxiliary `ORMap`/`ORSet` dot contexts.

### 3. Reversible Deletions, `UndoableFugue`, & Generic `UndoManager<S, E>`
- **Multi-Peer Deletion Map**: Track deletions in `ReversibleDeletions<FugueId>` keyed by element ID and `ReplicaId` with $O(1)$ lookups. An element is deleted while at least one peer marks it deleted, and revives only when all deleting peers undelete it.
- **Visible-Origin Insertion**: Resolve `leftOrigin` and `rightOrigin` against the active (tombstone-aware) `Fugue` view while storing only `FugueOp.Insert` and `FugueOp.Compact` in the base sequence, so uncompacted deletions remain reversible and insertions after deletions land at the exact visible offset.
- **Forward-Moving Undo/Redo via `UndoManager<S, E>`**: Synthesize inverse CRDT delta patches (`deleteById` / `undeleteById` / `deleteAnchorPair`) in `Document<S>` subclasses (`Text`, `RichText<T>`) using the shared `UndoManager<S, E>` in `kuilt-ext-rich-text` (750ms keystroke burst coalescing, punctuation boundaries, 200-group cap) rather than rolling back state history or duplicating undo stacks in `core`.

### 4. Paired Anchors, `Quilted` Span Payloads, & `FugueId` Encapsulation
- **Pure Character Coordinates at the `Document<S>` Boundary**: Expose only visible character indices (`0..length`) and `SpanId` on `Document<S>`, `Text`, and `RichText<T>`. Keep `FugueId` and raw `Fugue` entity offsets (`rawIndex` including zero-length anchors) strictly encapsulated inside the pure CRDT layer (`TextCrdt`, `RichTextCrdt<T>`) and `UndoManager` entries. Mutators on `Text` and `RichText<T>` return `Unit` unless a boolean status (`undo`, `redo`, `piece`, `applyPatch`, `removeAnchorPair`, `updateAnchorPayload`) is consumed by callers.
- **Paired Zero-Length Anchors**: Bound spans with `Start` and `End` anchors sharing a `SpanId`. Report `SpanRange<T>` only when both anchors are present, non-deleted, and well-ordered (`start <= end`).
- **Peritext Boundary Resolution**: When inserting text at character `index`, resolve the contiguous run of anchors between `index - 1` and `index` across all four `ExpandBehavior` modes (`None`, `Before`, `After`, `Both`) at both `Start` and `End` boundaries. Use `ExpandBehavior.None` for semantic Linked Data spans.
- **Lattice-Merged Attributes (`T : Quilted<T>`)**: Constrain `RichTextCrdt<T : Quilted<T>>` payloads to `Quilted<T>` and store span attributes in a lattice-merging map so concurrent updates to the same `SpanId` join via `T.piece` (wrap scalar LWW styles in `LWWRegister<V>`).

### 5. Semilattice-Preserving Causal Compaction
- **Homomorphic Purging**: When `Fugue.compact` evicts causally stable tombstones into `compactedIds`, both `compact(...)` and `piece(other)` must deterministically strip `compactedIds` from `ReversibleDeletions` (and strip `SpanId`s from attributes once both `Start` and `End` anchors are in `compactedIds`). This preserves commutativity, associativity, and idempotence when compacted and uncompacted peers merge.
- **Dedicated GC Coordinators**: Drive background compaction via `TextGcCoordinator` / `RichTextGcCoordinator` directly against `Quilter<TextCrdt>` / `Quilter<RichTextCrdt<T>>`.

---

## Module & Key File Map

- **`kuilt-ext/kuilt-ext-rich-text/src/`**: `Document.kt`, `EditResult.kt`, `UndoManager.kt`, `Text.kt`, `TextCrdt.kt`, `TextGcCoordinator.kt`, `RichText.kt`, `RichTextCrdt.kt`, `RichTextGcCoordinator.kt`, `UndoableFugue.kt`, `ReversibleDeletions.kt`, `SpanAttributeMap.kt`, `SpanId.kt`, `SpanRange.kt`, `LWWRegister.kt`
- **`kuilt-ext/kuilt-ext-tree/src/`**: `ReplicatedTree.kt`, `TreeState.kt`, `TreeEditResult.kt`, `DurableStore.kt`, `FileSystemDurableStore.kt`
- **`kuilt-ext/kuilt-ext-access/src/`**: `Access.kt`
- **`kuilt-ext/kuilt-ext-identity/src/`**: `Identity.kt`
- **`core/src/`**:
  - Root & Replicators: `LavaRoot.kt`, `LavaTreeNode.kt`, `DocumentReplicator.kt`, `TreeReplicator.kt`, `PresenceChannel.kt`, `TestLavaWorkspace.kt`
  - Persistence & Sessions: `persistence/TextPersistence.kt`, `session/DocumentSession.kt`, `session/DocumentSessionManager.kt`
  - Domain Repositories: `repository/TreeRepository.kt`, `repository/DocumentRepository.kt`, `repository/SyncRepository.kt`, `repository/AccessRepository.kt`, `repository/IdentityRepository.kt`, `repository/SearchRepository.kt`, `repository/ProjectionPipeline.kt`, `repository/DomainModels.kt`
  - Projections & Markdown-LD: `TreeProjection.kt`, `FTS5SearchProjection.kt`, `QuadStoreProjection.kt`, `ProjectionManager.kt`, `MDLDParser.kt`, `MDLDSerializer.kt`, `FragmentResolver.kt`

---

## Authoritative References

- **Domain Vocabulary**: [`CONTEXT.md`](../../CONTEXT.md)
- **Kuilt Library Sources**: [`libraries.md`](libraries.md)
- **ADRs**: [`0001`](../adr/0001-document-tree-crdt-and-addressing.md), [`0006`](../adr/0006-collaborative-rich-text-undo-redo-model.md), [`0007`](../adr/0007-kuilt-extension-modules-and-rich-text-extensibility.md), [`0018`](../adr/0018-deep-domain-modules-and-lava-engine-dissolution.md)
- **Active Feature Specs**: `.scratch/<feature-slug>/spec.md` (see [`issue-tracker.md`](issue-tracker.md))
