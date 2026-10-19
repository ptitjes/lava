# CRDT & Architecture Guidelines

Invariants for implementing `kuilt-ext-*` modules, `Quilted` / `OpLogCrdt` state types, and `core` replicators.

## Domain Isolation

1. **Domain-Agnostic Extensions (`kuilt-ext/*`)**: Build `kuilt-ext-*` modules as standalone Kuilt libraries under `us.tractat.kuilt.ext.*`. Keep them free of `core` imports, Lava domain vocabulary, canonical URIs (`lava:doc:...`), and UI dependencies.
2. **Headless Engine (`core`)**: Place all Lava session routing, `Room` channel naming, Markdown-LD translation, and SQLDelight projections in `core`.

---

## Kuilt CRDT Invariants

### 1. Delta-Mutator Law (`Patch<S>`)
- **Minimal Deltas**: Every CRDT mutator must return a minimal delta `Patch<S>` alongside the updated state `S` such that `priorState.piece(patch.delta) == newState`.
- **Replicator Broadcasts**: Pass the mutator's delta `Patch<S>` directly to `Quilter.apply(patch)` — never wrap a full state snapshot in `Patch(state)`.

### 2. Causality, Identity & Logical Time
- **Value-Typed Identity**: Use Kuilt's `ReplicaId` for peer identity and `@JvmInline value class SpanId` for span identity rather than raw `String` aliases.
- **Unified Internal Lamport Clock**: Derive the next Lamport timestamp inside the CRDT state (`maxLamport + 1L`) on each mutation rather than accepting external `lamport: Long` parameters or reading wall clocks.
- **Single Causal Dot-Space**: On composite `OpLogCrdt` types (`TextCrdt`, `RichTextCrdt`), `causalDots()` and `causalFloor()` must delegate exclusively to the underlying `Fugue` or `Rga` op-log so `Quilter`'s `CutFrontier` never mixes sequence numbers from auxiliary `ORMap`/`ORSet` dot contexts.

### 3. Reversible Deletions & `UndoableFugue`
- **Multi-Peer Deletion Map**: Track deletions in `ReversibleDeletions<FugueId>` keyed by element ID and `ReplicaId` with $O(1)$ lookups. An element is deleted while at least one peer marks it deleted, and revives only when all deleting peers undelete it.
- **Visible-Origin Insertion**: Resolve `leftOrigin` and `rightOrigin` against the active (tombstone-aware) `Fugue` view while storing only `FugueOp.Insert` and `FugueOp.Compact` in the base sequence, so uncompacted deletions remain reversible and insertions after deletions land at the exact visible offset.
- **Forward-Moving Undo/Redo**: Synthesize inverse CRDT delta patches (`deleteById` / `undeleteById`) in stateful editing sessions (`Text`, `RichText`) rather than rolling back state history.

### 4. Paired Anchors & `Quilted` Span Payloads
- **Pure Character Coordinates**: Expose only visible character indices (`0..length`) and stable identifiers (`FugueId`, `SpanId`) on public rich-text APIs. Keep raw `Fugue` entity offsets (`rawIndex` including zero-length anchors) private.
- **Paired Zero-Length Anchors**: Bound spans with `Start` and `End` anchors sharing a `SpanId`. Report `SpanRange<T>` only when both anchors are present, non-deleted, and well-ordered (`start <= end`).
- **Peritext Boundary Resolution**: When inserting text at character `index`, resolve the contiguous run of anchors between `index - 1` and `index` across all four `ExpandBehavior` modes (`None`, `Before`, `After`, `Both`) at both `Start` and `End` boundaries. Use `ExpandBehavior.None` for semantic Linked Data spans.
- **Lattice-Merged Attributes (`T : Quilted<T>`)**: Constrain `RichTextCrdt<T : Quilted<T>>` payloads to `Quilted<T>` and store span attributes in a lattice-merging map so concurrent updates to the same `SpanId` join via `T.piece` (wrap scalar LWW styles in `LWWRegister<V>`).

### 5. Semilattice-Preserving Causal Compaction
- **Homomorphic Purging**: When `Fugue.compact` evicts causally stable tombstones into `compactedIds`, both `compact(...)` and `piece(other)` must deterministically strip `compactedIds` from `ReversibleDeletions` (and strip `SpanId`s from attributes once both `Start` and `End` anchors are in `compactedIds`). This preserves commutativity, associativity, and idempotence when compacted and uncompacted peers merge.
- **Dedicated GC Coordinators**: Drive background compaction via `TextGcCoordinator` / `RichTextGcCoordinator` directly against `Quilter<TextCrdt>` / `Quilter<RichTextCrdt<T>>`.

---

## Authoritative References

- **Domain Vocabulary**: [`CONTEXT.md`](../../CONTEXT.md)
- **Kuilt Library Sources**: [`libraries.md`](libraries.md)
- **ADRs**: [`0001`](../adr/0001-document-tree-crdt-and-addressing.md), [`0006`](../adr/0006-collaborative-rich-text-undo-redo-model.md), [`0007`](../adr/0007-kuilt-extension-modules-and-rich-text-extensibility.md)
- **CRDT Spec**: [`.scratch/crdts/spec.md`](../../.scratch/crdts/spec.md)
