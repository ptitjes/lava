# CRDT & Architecture Guidelines

Invariants for implementing `core` CRDT types, `Quilted` / `OpLogCrdt` state models, delta mutators, replicators, and package layout.

## Package Architecture & Domain Isolation

1. **CRDT Primitives (`core/src/{richtext,tree,identity,access}/`)**: Pure, domain-agnostic CRDT data structures, delta mutators, and sequence primitives live in dedicated subpackages under `io.github.ptitjes.lava.core.*`. Keep them free of Lava domain vocabulary, canonical URIs (`lava:doc:...`), and UI dependencies.
2. **Headless Domain & Engine Layers (`core/src/{repository,session,persistence,editor,net,presence,navigation,workspace}/`)**: Place all Lava session routing, `Room` channel naming, Markdown-LD translation, SQLite/FTS5 projections, and domain repositories in their respective subpackages under `core/src/`.
3. **Mirrored Test Packaging (`core/test/`)**: Test suites in `core/test/` must mirror the package hierarchy of `core/src/` (e.g. `core/test/richtext/`, `core/test/tree/`, `core/test/identity/`, `core/test/access/`, `core/test/repository/`, `core/test/session/`) rather than flatly accumulating in `core/test/`.

---

## Kuilt CRDT Invariants

### 1. Delta-Mutator Law (`Patch<S>` & `EditResult<S, R>`)
- **Minimal Deltas (`EditResult<S, R>`)**: Every pure CRDT mutator on `TextCrdt`, `RichTextCrdt<Block, Span>`, and `TreeState<K, M>` must return `EditResult<S, R>(val state: S, val patch: Patch<S>, val value: R)` containing a minimal delta `Patch<S>` alongside the updated state `S` such that `priorState.piece(patch.delta) == newState`.
- **Reactive Stateful Containers (`Document<S, R, E>` & `ReplicatedTree<K, M>`)**: Stateful editing wrappers (`Text : Document<TextCrdt, TextRope, TextEditor>`, `RichText<Block, Span> : Document<RichTextCrdt<Block, Span>, RichTextRope<Block, Span>, RichTextEditor<Block, Span>>`, and `ReplicatedTree<K, M>`) manage their state via `state: StateFlow<S>`, `rope: StateFlow<R>` (`Flow<R>`), and `edit { ... }` via `E`, and expose `patches: SharedFlow<Patch<S>>` (emitted only on local edits/undo/redo) and `mutations: SharedFlow<S>` (emitted on both local edits and remote `piece`/`applyPatch` merges). Configure both `MutableSharedFlow`s with `MutableSharedFlow(replay = 0, extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)` so `tryEmit` never drops newest deltas under burst mutations.
- **Replicator Broadcasts**: `DocumentReplicator<S : Quilted<S>>` and `TreeReplicator` subscribe directly to `Document<S, *, *>.patches` and `ReplicatedTree.patches` to pass each minimal delta `Patch<S>` once to `Quilter.apply(patch)` — never wrap a full state snapshot in `Patch(state)` or trigger redundant full-state broadcasts on local edits. Wrap suspending `_quilter.apply(...)` calls in `runSuspendCatching` (`core/src/util/Coroutines.kt`) rather than raw `try / catch (_: IllegalStateException)` blocks so `CancellationException` is always rethrown.
- **Monotonic Tree Kinds & Tombstone Deletion**: `TreeState<K, M>` stores node kinds in an `LWWMap<String, K>` and deletes nodes by moving them to `MovableTree.TRASH_ID` via `ReplicatedTree.deleteNode`, ensuring kind updates (`DocRef` -> `DocAlias`) and deletions converge monotonically under `Quilted.piece`.

### 2. Causality, Identity & Logical Time
- **Value-Typed Identity**: Use Kuilt's `ReplicaId` for peer identity, `@JvmInline value class BlockId(val id: FugueId)` for block identity (`BlockId.HEAD` for the first block), `@JvmInline value class WrapperId` for contiguous block wrapper equivalence classes, and `@JvmInline value class SpanId` for span identity rather than raw `String` aliases.
- **Unified Internal Lamport Clock**: Derive the next Lamport timestamp inside the CRDT state (`maxLamport + 1L`) on each mutation rather than accepting external `lamport: Long` parameters or reading wall clocks.
- **Single Causal Dot-Space**: On composite `OpLogCrdt` types (`TextCrdt`, `RichTextCrdt`), `causalDots()` and `causalFloor()` must delegate exclusively to the underlying `Fugue` or `Rga` op-log so `Quilter`'s `CutFrontier` never mixes sequence numbers from auxiliary `ORMap`/`ORSet` dot contexts.

### 3. Reversible Deletions, `UndoableFugue`, & Generic `UndoManager<S, E>`
- **Multi-Peer Deletion Map**: Track deletions in `ReversibleDeletions<FugueId>` keyed by element ID and `ReplicaId` with $O(1)$ lookups. An element is deleted while at least one peer marks it deleted, and revives only when all deleting peers undelete it.
- **Single-Sequence `UndoableFugue` & Rope-Resolved Entity Index**: `UndoableFugue<V>` maintains only `(baseSequence: Fugue<V>, deletions: ReversibleDeletions<FugueId>)` (no duplicate `activeSequence`). Local insertions pass an `entityIndex: Int` in `0..baseSequence.size` resolved in $O(\log N)$ by the unified B-tree `Rope`.
- **Forward-Moving Undo/Redo via `UndoManager<S, E>`**: Synthesize inverse CRDT delta patches (`delete` / `undelete` / `updateBlock` / `updateSpan`) in `Document<S, R, E>` subclasses (`Text`, `RichText<Block, Span>`) using the shared `UndoManager<S, E>` in `core/src/document/text` with 750ms keystroke burst coalescing, punctuation boundaries, atomic multi-op `edit { ... }` groups, and 200-group cap, rather than rolling back state history.

### 4. Rope Boundary, Block Breaks, Paired Anchors, & `Quilted` Payloads
- **Pure Entity-Index / ID CRDT vs. `index: Int` / `Position` Rope & Editor**: `TextCrdt` and `RichTextCrdt<Block, Span>` speak strictly in terms of `entityIndex: Int`, `FugueId`, `BlockId`, and `SpanId`. Visible character `index: Int` and 0-based `(line, column)` `Position` coordinates live on `BlockRope<out Block>` (`TextRope`, `RichTextRope<out Block, out Span>`) and the transactional `TextEditor` / `RichTextEditor<Block, Span>` receivers of `Document.edit { ... }`. Neither `RichTextRope` nor `RichTextEditor` constrains `Block` or `Span` to `Quilted`.
- **Block Boundaries (`BlockBreak`)**: The first block is identified by `BlockId.HEAD`, and every subsequent block is identified by `BlockId(id)` of its leading block-splitting entity. In `RichTextCrdt<Block, Span>`, block-splitting newlines are represented by a single `RichTextItem.BlockBreak` entity (with visible character `'\n'` and `openedBlockId = BlockId(id)`), while `RichTextItem.Text('\n')` represents an intra-block line break.
- **Paired Zero-Length Anchors**: Bound spans with `Start` and `End` anchors sharing a `SpanId`. Report `SpanRange<Span>` only when both anchors are present, non-deleted, and well-ordered (`start <= end`).
- **Peritext Boundary Resolution**: When inserting text at character `index` or `Position`, resolve the contiguous run of anchors between `index - 1` and `index` across all four `ExpandBehavior` modes (`None`, `Before`, `After`, `Both`) at both `Start` and `End` boundaries. Use `ExpandBehavior.None` for semantic Linked Data spans.
- **Lattice-Merged Attributes (`Block : Quilted<Block>`, `Span : Quilted<Span>`)**: Constrain `RichTextCrdt<Block, Span>` and `RichText<Block, Span>` payloads to `Quilted` and store block and span attributes in lattice-merging maps so concurrent updates to the same `BlockId` or `SpanId` join via `.piece`.

### 5. Semilattice-Preserving Causal Compaction
- **Homomorphic Purging**: When `Fugue.compact` evicts causally stable tombstones into `compactedIds`, both `compact(...)` and `piece(other)` must deterministically strip `compactedIds` from `ReversibleDeletions` (and strip `SpanId`s from attributes once both `Start` and `End` anchors are in `compactedIds`). This preserves commutativity, associativity, and idempotence when compacted and uncompacted peers merge.
- **Dedicated GC Coordinators**: Drive background compaction via `TextGcCoordinator` / `RichTextGcCoordinator` directly against `Quilter<TextCrdt>` / `Quilter<RichTextCrdt<T>>`.

---

## Package & Key File Map

- **`core/src/richtext/`**: `Document.kt`, `EditResult.kt`, `UndoManager.kt`, `Text.kt`, `TextCrdt.kt`, `TextGcCoordinator.kt`, `RichText.kt`, `RichTextCrdt.kt`, `RichTextGcCoordinator.kt`, `UndoableFugue.kt`, `ReversibleDeletions.kt`, `SpanAttributeMap.kt`, `SpanId.kt`, `SpanRange.kt`, `LWWRegister.kt`
- **`core/src/tree/`**: `ReplicatedTree.kt`, `TreeState.kt`, `TreeEditResult.kt`, `DurableStore.kt`, `FileSystemDurableStore.kt`
- **`core/src/access/`**: `Access.kt`
- **`core/src/identity/`**: `Identity.kt`, `KuiltCryptoProvider.kt`
- **`core/src/repository/`**: `TreeRepository.kt`, `DocumentRepository.kt`, `SyncRepository.kt`, `AccessRepository.kt`, `IdentityRepository.kt`, `SearchRepository.kt`, `ProjectionPipeline.kt`, `DomainModels.kt`, `TreeExpansionStorage.kt`, `DevicePairingHoster.kt`, `DevicePairingJoiner.kt`, `DevicePairingSession.kt`
- **`core/src/session/`**: `DocumentSession.kt`, `DocumentSessionManager.kt`
- **`core/src/persistence/`**: `TextPersistence.kt`
- **`core/src/editor/`**: `BlockDecomposer.kt`, `DualCoordinateTranslator.kt`, `EditorBlockModels.kt`, `IncrementalTextLayoutCache.kt`, `MarkdownAutoTransforms.kt`, `SlashCommandModels.kt`
- **`core/src/net/` & `presence/` & `sync/`**: `InMemoryMeshLoom.kt`, `LavaRendezvous.kt`, `NonClosingSeamView.kt`, `PairingMessages.kt`, `KeyedQuilter.kt`, `RoomPresenceReplicator.kt`, `PresenceModels.kt` (using `MuxSeam` `0x00` for `KeyedQuilter<K>` with `CausalWatermark` slicing + cold `sync-summary.cbor` index, and `0x01` for `RoomPresenceReplicator`)
- **`core/src/navigation/` & `workspace/`**: `DocumentUrlHelper.kt`, `NavigationHistory.kt`, `WorkspaceGeometry.kt`
- **`core/src/` (Engine Facade, Projections & Formats)**: `LavaRoot.kt`, `LavaTreeNode.kt`, `DocumentReplicator.kt`, `TreeReplicator.kt`, `ProjectionManager.kt`, `TreeProjection.kt`, `FTS5SearchProjection.kt`, `QuadStoreProjection.kt`, `MDLDParser.kt`, `MDLDSerializer.kt`, `FragmentResolver.kt`, `TestLavaWorkspace.kt`
- **`core/test/` (Mirrored Test Hierarchy)**:
  - `richtext/`: `DocumentTest.kt`, `RichTextTest.kt`, `TextCrdtTest.kt`, `TextDocumentTest.kt`, `UndoManagerTest.kt`, `CausalTombstoneCompactionGcTest.kt`
  - `tree/`: `ReplicatedTreeTest.kt`, `ConcurrentTreeConflictResolutionTest.kt`, `TreeWorkspaceHierarchyTest.kt`, `P2PTreeReplicationTest.kt`
  - `access/`: `RootAccessPolicyTest.kt`, `AccessRepositoryTest.kt`, `SharedRootPolicyEpochRotationTest.kt`
  - `identity/`: `IdentityTest.kt`, `DevicePairingTest.kt`, `DualTierPersistenceAndIdentityBootstrappingTest.kt`
  - `repository/`: `DocumentRepositoryTest.kt`, `TreeRepositoryTest.kt`, `SharedRootSyncRepositoryTest.kt`
  - `session/`: `DocumentSessionManagerAndCoalescingTest.kt`
  - `projection/` & `format/`: `TreeProjectionTest.kt`, `QuadStoreProjectionTest.kt`, `MDLDParserTest.kt`
  - `replication/` & `concurrency/`: `MultiPeerQuiltedConvergenceTest.kt`, `P2PDocumentReplicationTest.kt`, `RichTextReplicatorTest.kt`, `TieredReplicationWithPinnedNodesTest.kt`, `CooperativeCancellationTest.kt`, `DispatcherConfinementAndMainSafetyTest.kt`, `CrashSimulationPersistenceTest.kt`, `EphemeralPresenceChannelsTest.kt`, `RemotePresenceLifecycleAndMotionTest.kt`, `LavaRendezvousTest.kt`

---

## Authoritative References

- **Domain Vocabulary**: [`CONTEXT.md`](../../CONTEXT.md)
- **Kuilt Library Sources**: [`libraries.md`](libraries.md)
- **ADRs**: [`0001`](../adr/0001-document-tree-crdt-and-addressing.md), [`0006`](../adr/0006-collaborative-rich-text-undo-redo-model.md), [`0007`](../adr/0007-kuilt-extension-modules-and-rich-text-extensibility.md), [`0018`](../adr/0018-deep-domain-modules-and-lava-engine-dissolution.md), [`0019`](../adr/0019-rope-backed-document-and-transactional-editor-architecture.md)
- **Active Feature Specs**: `.scratch/<feature-slug>/spec.md` (see [`issue-tracker.md`](issue-tracker.md))
