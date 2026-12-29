# CRDT & Architecture Guidelines

Invariants for implementing `core` CRDT types, `Quilted` / `OpLogCrdt` state models, delta mutators, replicators, and package layout.

## Module Architecture & Domain Isolation

See [ADR-0026](../adr/0026-multi-module-kmp-architecture.md) for the full `core-*` module DAG. Each module lives at the project root with flat `src/` folders (omitting `io/github/ptitjes/lava/core/<module>`):

1. **Pure CRDT, Format & Editor Modules (`core-text`, `core-format`, `core-editor`)**: Pure, domain-agnostic CRDT data structures, delta mutators, Rope sequences (`core-text`), Markdown/MD-LD codecs (`core-format`), and headless editor controllers (`core-editor`). Keep them free of Metro DI, SQLDelight, Ktor, Kuilt session networking, and UI dependencies.
2. **Domain Store, Projection & Sync Modules (`core-foundation`, `core-identity`, `core-settings`, `core-document`, `core-tree`, `core-sync`, `core-runtime`)**: Place neutral primitives and `DurableStore` in `core-foundation`; Domain Stores (`*Store`), projections, and replication/pairing services in their respective `core-*` modules with `internal` implementations behind public interfaces; and aggregate `CoreGraph` in thin `core-runtime`.
3. **Colocated Mirrored Test Packaging (`<module>/test/`)**: Test suites live inside each owning module's `test/` directory, mirroring the sub-package structure of that module's `src/`.

---

## Kuilt CRDT Invariants

### 1. Delta-Mutator Law (`Patch<S>` & `EditResult<S, R>`)
- **Minimal Deltas (`EditResult<S, R>`)**: Every pure CRDT mutator on `TextCrdt`, `RichTextCrdt<Block, Span>`, and `TreeState<K, M>` must return `EditResult<S, R>(val state: S, val patch: Patch<S>, val value: R)` containing a minimal delta `Patch<S>` alongside the updated state `S` such that `priorState.piece(patch.delta) == newState`.
- **Reactive Stateful Containers (`Document<S, R, E>` & `ReplicatedTree<K, M>`)**: Stateful editing wrappers (`Text : Document<TextCrdt, TextRope, TextEditor>`, `RichText<Block, Span> : Document<RichTextCrdt<Block, Span>, RichTextRope<Block, Span>, RichTextEditor<Block, Span>>`, and `ReplicatedTree<K, M>`) manage their state via `state: StateFlow<S>`, `rope: StateFlow<R>` (`Flow<R>`), and `edit { ... }` via `E`, and expose `patches: SharedFlow<Patch<S>>` (emitted only on local edits/undo/redo) and `mutations: SharedFlow<S>` (emitted on both local edits and remote `piece`/`applyPatch` merges). Configure both `MutableSharedFlow`s with `MutableSharedFlow(replay = 0, extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)` so `tryEmit` never drops newest deltas under burst mutations.
- **Flush-Time Delta Broadcasts**: Per [ADR-0038](../adr/0038-eager-delta-sync-and-compact-cbor-wire-format.md), `DocumentPersister` captures prior `DocSyncSummary.watermark` on flush and attaches `previousWatermark` to `DocumentChangeEvent.ContentChanged`, enabling `LavaSyncCoordinator` to broadcast incremental `sliceSince(previousWatermark)` deltas via `KeyedQuilter` (falling back to `encodeFullState()` only when no baseline exists or slicing crosses a compaction boundary). Wrap suspending sync calls in `runSuspendCatching` (`core-foundation/src/util/Coroutines.kt`) so `CancellationException` is always rethrown.
- **Monotonic Tree Kinds & Tombstone Deletion**: `TreeState<K, M>` stores node kinds in an `LWWMap<String, K>` and deletes nodes by moving them to `MovableTree.TRASH_ID` via `ReplicatedTree.deleteNode`, ensuring kind updates (`DocRef` -> `DocAlias`) and deletions converge monotonically under `Quilted.piece`.

### 2. Causality, Identity & Logical Time
- **Value-Typed Identity**: Use Kuilt's `ReplicaId` for peer identity, `@JvmInline value class BlockId(val id: FugueId)` for block identity (`BlockId.HEAD` for the first block), `@JvmInline value class WrapperId` for contiguous block wrapper equivalence classes, and `@JvmInline value class SpanId` for span identity rather than raw `String` aliases.
- **Unified Internal Lamport Clock**: Derive the next Lamport timestamp inside the CRDT state (`maxLamport + 1L`) on each mutation rather than accepting external `lamport: Long` parameters or reading wall clocks.
- **Single Causal Dot-Space**: On composite `OpLogCrdt` types (`TextCrdt`, `RichTextCrdt`), `causalDots()` and `causalFloor()` must delegate exclusively to the underlying `Fugue` or `Rga` op-log so `Quilter`'s `CutFrontier` never mixes sequence numbers from auxiliary `ORMap`/`ORSet` dot contexts.

### 3. Reversible Deletions, `UndoableFugue`, & Generic `UndoManager<S, E>`
- **Multi-Peer Deletion Map**: Track deletions in `ReversibleDeletions<FugueId>` keyed by element ID and `ReplicaId` with $O(1)$ lookups. An element is deleted while at least one peer marks it deleted, and revives only when all deleting peers undelete it.
- **Single-Sequence `UndoableFugue` & Rope-Resolved Entity Index**: `UndoableFugue<V>` maintains only `(baseSequence: Fugue<V>, deletions: ReversibleDeletions<FugueId>)` (no duplicate `activeSequence`). Local insertions pass an `entityIndex: Int` in `0..baseSequence.size` resolved in $O(\log N)$ by the unified B-tree `Rope`.
- **Forward-Moving Undo/Redo via `UndoManager<S, E>`**: Synthesize inverse CRDT delta patches (`delete` / `undelete` / `updateBlock` / `updateSpan`) in `Document<S, R, E>` subclasses (`Text`, `RichText<Block, Span>`) using the shared `UndoManager<S, E>` in `core-text` with 750ms keystroke burst coalescing, punctuation boundaries, atomic multi-op `edit { ... }` groups, and 200-group cap, rather than rolling back state history.

### 4. Rope Boundary, Block Breaks, Paired Anchors, & `Quilted` Payloads
- **Pure Entity-Index / ID CRDT vs. `index: Int` / `Position` Rope & Editor**: `TextCrdt` and `RichTextCrdt<Block, Span>` speak strictly in terms of `entityIndex: Int`, `FugueId`, `BlockId`, and `SpanId`. Visible character `index: Int` and 0-based `(line, column)` `Position` coordinates live on `BlockRope<out Block>` (`TextRope`, `RichTextRope<out Block, out Span>`) and the transactional `TextEditor` / `RichTextEditor<Block, Span>` receivers of `Document.edit { ... }`. Neither `RichTextRope` nor `RichTextEditor` constrains `Block` or `Span` to `Quilted`.
- **Block Boundaries (`BlockBreak`)**: The first block is identified by `BlockId.HEAD`, and every subsequent block is identified by `BlockId(id)` of its leading block-splitting entity. In `RichTextCrdt<Block, Span>`, block-splitting newlines are represented by a single `RichTextItem.BlockBreak` entity (with visible character `'\n'` and `openedBlockId = BlockId(id)`), while `RichTextItem.Text('\n')` represents an intra-block line break.
- **Paired Zero-Length Anchors**: Bound spans with `Start` and `End` anchors sharing a `SpanId`. Report `SpanRange<Span>` only when both anchors are present, non-deleted, and well-ordered (`start <= end`).
- **Peritext Boundary Resolution**: When inserting text at character `index` or `Position`, resolve the contiguous run of anchors between `index - 1` and `index` across all four `ExpandBehavior` modes (`None`, `Before`, `After`, `Both`) at both `Start` and `End` boundaries. Use `ExpandBehavior.None` for semantic Linked Data spans.
- **Lattice-Merged Attributes (`Block : Quilted<Block>`, `Span : Quilted<Span>`)**: Constrain `RichTextCrdt<Block, Span>` and `RichText<Block, Span>` payloads to `Quilted` and store block and span attributes in lattice-merging maps so concurrent updates to the same `BlockId` or `SpanId` join via `.piece`.

### 5. Semilattice-Preserving Causal Compaction
- **Homomorphic Purging**: When `Fugue.compact` evicts causally stable tombstones into `compactedIds`, both `compact(...)` and `piece(other)` must deterministically strip `compactedIds` from `ReversibleDeletions` (and strip `SpanId`s from attributes once both `Start` and `End` anchors are in `compactedIds`). This preserves commutativity, associativity, and idempotence when compacted and uncompacted peers merge.
- **Unified Keyed Compaction**: Drive background compaction via `KeyedQuilter`'s `CutFrontier` delivery gossip calling `EntityBinding.compact(cut)` (`compactState` wired on `TextDocumentTypeHandler`, `MdDocumentTypeHandler`, and `MdLdDocumentTypeHandler` through `Document.compactWithPatch`).

---

## Authoritative References

- **Domain Vocabulary**: [`CONTEXT.md`](../../CONTEXT.md)
- **Services & Domain Stores**: [`services-and-stores.md`](../architecture/services-and-stores.md)
- **Kuilt Library Sources**: [`libraries.md`](libraries.md)
- **ADRs**: [`0001`](../adr/0001-document-tree-crdt-and-addressing.md), [`0006`](../adr/0006-collaborative-rich-text-undo-redo-model.md), [`0007`](../adr/0007-kuilt-extension-modules-and-rich-text-extensibility.md), [`0018`](../adr/0018-deep-domain-modules-and-lava-engine-dissolution.md), [`0019`](../adr/0019-rope-backed-document-and-transactional-editor-architecture.md), [`0020`](../adr/0020-single-responsibility-stores-and-mux-seam-replication.md), [`0026`](../adr/0026-multi-module-kmp-architecture.md), [`0038`](../adr/0038-eager-delta-sync-and-compact-cbor-wire-format.md)
