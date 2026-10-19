# Upstream-Grade Text and Rich-Text CRDTs (`crdts`)

Status: ready-for-agent

## Problem Statement

The current implementations of `TextCrdt` and `RichTextCrdt` do not yet meet the bar for upstream-grade `kuilt-crdt` / `kuilt-quilter` citizens and suffer from several architectural and correctness defects:

1. **Module Fragmentation and Duplicated Reversible Deletion Logic**: `TextCrdt` lives in `core` while importing deletion primitives from `kuilt-ext-rich-text`, and both `TextCrdt` and `RichTextCrdt` duplicate the same `fullSequence` + `LWWMap` deletion tracking pattern.
2. **Broken Insertion Coordinates After Deletions & $O(D)$ Rebuild Overhead**: Both CRDTs maintain a `fullSequence` (`Fugue` without `Remove` ops) alongside a derived `sequence` (rebuilt by folding `FugueOp.Remove` over `fullSequence` on every edit). Local insertions compute or pass visible character indices directly into `fullSequence.insertAt(...)`, which still contains deleted elements—causing characters inserted after any deletion to land at the wrong offset while invalidating `Fugue`'s internal incremental sequence cache (`FugueSeqState`) on every keystroke.
3. **Leaking Internal Anchor Storage Coordinates (`rawIndex` / `entityIndex`)**: `RichTextCrdt` exposes internal `Fugue` element indices (`entityLength`, `allItems`, `visibleItems`, `unicodeToEntityIndex`, `entityToUnicodeIndex`) where zero-length Paired Anchors are interleaved with characters. Callers are forced to reason about storage-level offsets that shift whenever spans are added or removed, while `getSpans()` omits resolved character start/end offsets. Additionally, `RichText.removeChar(index)` indexes into `allItems()` using a character offset, corrupting undo recording whenever an anchor precedes the removed character, and left-boundary Peritext expansion (`ExpandBehavior.Before` / `ExpandBehavior.Both`) is not respected when inserting at the start of a span.
4. **Violation of Kuilt's Delta-Mutator Law ($O(\text{state})$ Wire Broadcasts)**: Unlike `Fugue`, `Rga`, `ORMap`, `ORSet`, and `LWWMap` in `kuilt-crdt`, mutators on `TextCrdt` and `RichTextCrdt` return only the full mutated state instead of a minimal delta `Patch<S>`. Consequently, replicators on a Content Channel must broadcast `Patch(fullState)` on every keystroke, transmitting the entire document op-log, deletions, and attributes over the wire.
5. **Blunt LWW Overwriting of Span Payloads**: `RichTextCrdt<T>` stores span attributes in an `LWWMap<String, T>` and uses runtime reflection (`is Quilted<*>`) with `.toString()` tie-breaking only during local updates. When two peers concurrently update the same span's payload while partitioned, `LWWMap.piece` overwrites one peer's payload by timestamp instead of merging via `Quilted.piece`, violating the Dual-CRDT model (ADR-0007).
6. **Unsound Causal Dots and Compaction Semantics**:
   - `RichTextCrdt` lacks `compact(...)` altogether, and `RichTextReplicator` attaches `FugueGcCoordinator` to a derived projection (`state.map { it.sequence }`), compacting recently deleted characters before they leave the undo horizon or baking temporary `FugueOp.Remove` operations into `fullSequence` so nothing can ever be undeleted afterward.
   - `TextCrdt.compact(...)` replaces `fullSequence` with the compacted derived `sequence` and never purges compacted `FugueId`s from the deletions map or compacted spans from the attributes map.
   - `causalDots()` mixes dot spaces from non-op-log sub-CRDTs into `Quilter`'s per-replica contiguous `VersionVector`, risking dot sequence collisions.
   - Externalized `lamport: Long` parameters on mutators create dual Lamport clocks that can drift from the underlying `Fugue` clock.

## Solution

Re-architect `TextCrdt` and `RichTextCrdt` inside `kuilt-ext-rich-text` as cohesive, upstream-grade CRDTs built on a shared reversible-deletion sequence foundation that integrates natively with Kuilt's `Quilted`, `Patch`, `Quilter`, and causal compaction infrastructure:

1. **Shared Reversible-Deletion Engine (`ReversibleDeletions` & `UndoableFugue`)**: Factor per-peer reversible tombstones into a dedicated, indexed CRDT primitive (`ReversibleDeletions<FugueId>`) with $O(1)$ per-element deletion lookups, paired with `UndoableFugue<V>` so that insertions always resolve `leftOrigin` and `rightOrigin` against the active visible sequence while preserving undeletability in the underlying `Fugue<V>`. Move `TextCrdt` into `kuilt-ext-rich-text` alongside `RichTextCrdt`.
2. **Pure Character-Coordinate Public API**: Hide all internal `Fugue` element indices (`rawIndex` / `entityIndex`) where Paired Anchors reside. Expose all queries, mutations, and resolved span ranges (`SpanRange<T>` with `start: Int` and `end: Int`) strictly in character coordinates (`0..length`) and stable CRDT identifiers (`FugueId`, `SpanId`), with full Peritext boundary expansion (`ExpandBehavior.None`, `Before`, `After`, `Both`) at both left and right span boundaries.
3. **Type-Safe `SpanId` and `T : Quilted<T>` Span Attributes**: Introduce `@JvmInline value class SpanId(val value: String)` and constrain `RichTextCrdt<T : Quilted<T>>` so span payloads are stored in a causal/lattice map (`ORMap<SpanId, T>` or lattice-merging map) that associatively joins concurrent payload updates via `T.piece` during `RichTextCrdt.piece`. Callers needing simple Last-Write-Wins scalar payloads compose `LWWRegister<V>`.
4. **Delta-Mutator Contract (`Patch<S>`) and Unified Internal Lamport Clock**: Have every mutator on `TextCrdt` and `RichTextCrdt<T>` advance a single unified internal Lamport clock and return a minimal delta `Patch<S>` alongside the updated state and operation metadata, satisfying `X.piece(delta) == newState` and reducing Content Channel wire broadcasts to $O(\text{delta})$.
5. **Compaction-Safe Reversible Deletions, Attribute Purging, and GC Coordinators**: Implement `compact(stableCut, frontierMax, delivered)` on both `TextCrdt` and `RichTextCrdt<T>` (plus dedicated `TextGcCoordinator` and `RichTextGcCoordinator`) so that only causally stable tombstones eligible for eviction are compacted via `FugueOp.Compact`, while `deletions` and `attributes` deterministically purge entries whose `FugueId`s are in `compactedIds` during both `compact` and `piece` without violating join-semilattice commutativity, associativity, or idempotence.

## User Stories

1. As a library consumer of `kuilt-ext-rich-text`, I want both `TextCrdt` and `RichTextCrdt<T>` to reside in `kuilt-ext-rich-text`, so that plain-text and rich-text sequence CRDTs with reversible deletions can be used without depending on `core` domain modules.
2. As a collaborative editor developer, I want `TextCrdt` and `RichTextCrdt<T>` to speak exclusively in visible character indices (`index: Int` in `0..length`) and stable identifiers (`FugueId`, `SpanId`), so that internal Paired Anchor storage offsets (`rawIndex` / `entityIndex`) never leak across the module boundary.
3. As a peer typing characters after deleting earlier characters in a document, I want `insertAt` / `insertChar` to resolve the insertion anchor against the active visible sequence rather than the un-tombstoned raw sequence, so that newly inserted characters always appear at the exact character `index` where the caret is positioned.
4. As a peer performing local edits, I want every mutator on `TextCrdt` and `RichTextCrdt<T>` to return a minimal `Patch` delta satisfying `state.piece(patch.delta) == newState`, so that `Quilter` only serializes and transmits the single operation over the Content Channel instead of the entire document state.
5. As a developer calling CRDT mutators, I want `TextCrdt` and `RichTextCrdt<T>` to manage their own monotonic Lamport clock internally across character insertions, deletions, undeletions, and span mutations, so that I do not have to thread an external `lamport: Long` parameter through every mutation call.
6. As a developer working with Kuilt primitives, I want `TextCrdt` and `RichTextCrdt<T>` to use Kuilt's `ReplicaId` consistently instead of mixing `ReplicaId` and raw `PeerId` strings, so that replica identity is type-safe and uniform across all Kuilt extensions.
7. As a developer formatting text with Paired Anchors, I want a strongly typed `@JvmInline value class SpanId(val value: String)` (with optional deterministic minting from the start anchor's `FugueId`), so that span identifiers cannot be accidentally swapped with replica IDs or text strings.
8. As a developer querying formatting and Semantic Spans on `RichTextCrdt<T>`, I want `spans()` and `spansAt(index)` to return resolved `SpanRange<T>` values containing `spanId: SpanId`, character `start: Int`, character `end: Int`, `payload: T`, and `expand: ExpandBehavior`, so that I can render or inspect spans directly in character coordinates without scanning internal anchor items.
9. As a collaborative editor rendering styled text, I want `RichTextCrdt<T>` to only report active spans whose start and end Paired Anchors are both present, non-deleted, and ordered (`start <= end`), so that out-of-order partial delivery or deleted anchors never produce dangling or inverted span ranges.
10. As a user typing at the left or right boundary of a formatted span or Semantic Span, I want `insertChar` (and `insertText`) to honor all four Peritext `ExpandBehavior` modes (`None`, `Before`, `After`, `Both`) at both `Start` and `End` Paired Anchors, so that bold/italic formatting expands as expected while links and Semantic Spans stay strictly bounded.
11. As a developer parameterizing `RichTextCrdt<T : Quilted<T>>` with a domain CRDT payload, I want concurrent updates to the same `SpanId` across partitioned peers to merge associatively via `T.piece` when states or patches join, so that independent attribute edits on the same span are preserved rather than overwritten by Last-Write-Wins timestamps.
12. As a developer who only needs simple Last-Write-Wins scalar payloads on spans, I want to instantiate `RichTextCrdt<LWWRegister<MyStyle>>`, so that LWW behavior remains ergonomic without reflection or `.toString()` tie-breaking hacks inside `RichTextCrdt`.
13. As a peer deleting a character or span that another peer also deletes concurrently, I want per-peer deletion state (`ReversibleDeletions<FugueId>`) to track which `ReplicaId`s have deleted each `FugueId` with $O(1)$ lookup per element, so that an element remains hidden as long as at least one peer's deletion is active and only reappears when all deleting peers have undone their deletion.
14. As a peer undoing my own deletion of a character or Paired Anchor in a multi-peer session, I want `undelete` to clear only my `ReplicaId`'s deletion flag for that `FugueId`, so that my local undo restores elements I deleted without overriding another peer's concurrent deletion of the same element.
15. As a peer deleting a character in `RichText` when Paired Anchors exist earlier in the document, I want `removeChar(index)` to record the exact deleted character at character `index` in the local undo stack, so that subsequent `undo()` and `redo()` operations reliably restore and re-delete the character.
16. As a peer performing rapid consecutive typing or backspacing, I want the local stateful editor wrapper (`Text` / `RichText<T>`) to coalesce contiguous single-character edits within the inactivity window into a single undo group and support `transact { ... }` for atomic multi-op batches, so that `undo()` and `redo()` operate at natural user-perceived granularity.
17. As a peer replicating `TextCrdt` or `RichTextCrdt<T>` through `Quilter`, I want `causalDots()` and `causalFloor()` to report strictly the underlying `Fugue` op-log's causal dots and floor, so that `Quilter`'s `CutFrontier` tracks causal stability accurately without dot-space collisions from auxiliary maps.
18. As a peer running causal garbage collection (`compact(stableCut, frontierMax, delivered)`), I want compaction to emit a `FugueOp.Compact` patch that purges only causally stable tombstones from `fullSequence` without baking temporary `FugueOp.Remove` operations into uncompacted elements, so that uncompacted deletions remain undoable.
19. As a peer applying compaction locally or receiving a compacted patch from a remote peer via `piece`, I want `ReversibleDeletions` to automatically purge entries whose `FugueId` is in `compactedIds` and `attributes` to purge spans whose start and end anchors are both in `compactedIds`, so that tombstone metadata does not leak memory unboundedly over long editing sessions.
20. As a distributed system operator, I want `TextCrdt.piece` and `RichTextCrdt.piece` to remain strictly commutative (`a.piece(b) == b.piece(a)`), associative (`a.piece(b).piece(c) == a.piece(b.piece(c))`), and idempotent (`a.piece(a) == a`) even when one peer has compacted tombstones and another peer still holds deletion or attribute entries for those compacted IDs, so that all peers converge to bit-identical state regardless of message or compaction ordering.
21. As a developer wiring a Content Channel replicator, I want `TextGcCoordinator` and `RichTextGcCoordinator<T>` (mirroring `FugueGcCoordinator`) that observe `Quilter.state`, `Quilter.cutFrontier`, and `Quilter.deliveredLocal` and apply compaction patches directly to `Quilter`, so that background causal compaction works out-of-the-box without manual projection hacks.
22. As a developer maintaining `core`, I want `DocumentSequence`, `DocumentReplicator`, and `RichTextReplicator` to delegate to the upgraded `kuilt-ext-rich-text` CRDTs, delta patches, and GC coordinators, so that `core` benefits from $O(\text{delta})$ Content Channel replication and sound compaction without regressions.

## Implementation Decisions

### 1. Module Consolidation in `kuilt-ext-rich-text`
- Both `TextCrdt` (pure plain-text CRDT with reversible deletions) and `RichTextCrdt<T : Quilted<T>>` (pure rich-text CRDT with reversible deletions, Paired Anchors, and lattice-merged span payloads), along with their shared reversible-deletion engine and local undo/redo session wrappers, will live in `kuilt-ext-rich-text` under package `us.tractat.kuilt.ext.richtext`.
- `core` will import `TextCrdt` and `RichTextCrdt` from `kuilt-ext-rich-text` and adapt `DocumentSequence`, `DocumentReplicator`, and `RichTextReplicator` to use their delta `Patch` mutators and GC coordinators.

### 2. Shared Reversible Deletion Primitive (`ReversibleDeletions<Id>`) and `UndoableFugue<V>`
- Extract a standalone `@Serializable` CRDT `ReversibleDeletions<Id : Comparable<Id>> : Quilted<ReversibleDeletions<Id>>` that tracks per-element, per-replica deletion registers (`Map<Id, Map<ReplicaId, LWWRegister<Boolean>>>`) and maintains an internal derived `Set<Id>` of currently active deleted IDs (where at least one replica's register is `true`).
- `isDeleted(id: Id): Boolean` and `deletingPeers(id: Id): Set<ReplicaId>` operate in $O(1)$ lookup time rather than scanning all deletion entries linearly.
- Factor the combination of `Fugue<V>` and `ReversibleDeletions<FugueId>` into an internal or public `UndoableFugue<V>` engine shared by both `TextCrdt` and `RichTextCrdt`:
  - Maintain `baseSequence: Fugue<V>` (containing only `FugueOp.Insert` and `FugueOp.Compact`, never permanent `FugueOp.Remove` for uncompacted elements) and a lazily cached active projection `activeSequence: Fugue<V>` where currently deleted `FugueId`s have `FugueOp.Remove` applied.
  - **Crucial Insertion Fix**: When inserting at visible index `i`, mint the `FugueOp.Insert<V>` against `activeSequence` (so `leftOrigin` is `activeSequence.visible[i - 1]` and `rightOrigin` walks the tombstone-aware tree), and then apply that exact `FugueOp.Insert<V>` to both `baseSequence` and `activeSequence` incrementally.
  - When deleting or undeleting an element `id`, update `ReversibleDeletions` with a delta `Patch` and incrementally update `activeSequence` (applying `FugueOp.Remove(id)` on transition from visible to deleted, and rebuilding `activeSequence` from `baseSequence` only on transition from deleted to visible or remote merge).
  - Track a single unified `lamport: Long` clock as `maxOf(baseSequence.lamport, deletions.maxLamport, attributes.maxLamport)` so every local mutation mints `nextLamport = lamport + 1L` internally without external `lamport` parameters.

### 3. Value Types and Type-Safe Span Payloads (`SpanId` & `T : Quilted<T>`)
- Replace raw `String` span identifiers and `typealias PeerId = String` with Kuilt's `ReplicaId` and a dedicated `@Serializable @JvmInline value class SpanId(val value: String) : Comparable<SpanId>`.
- Constrain `RichTextCrdt<T : Quilted<T>>` so that span payloads implement `Quilted<T>`.
- Store span payloads in a lattice-merging map keyed by `SpanId` (backed by `ORMap<SpanId, T>` or an explicit `@Serializable` `SpanAttributeMap<T : Quilted<T>>` whose per-key values merge via `left.piece(right)`). Concurrent updates to the same `SpanId` across peers deterministically join via `T.piece` without reflection or `.toString()` tie-breaking.
- Provide a lightweight `@Serializable` wrapper (or use Kuilt's `LWWRegister<V>`) for callers that want Last-Write-Wins semantics on plain immutable value types (such as formatting tags).

### 4. Character-Only Public API & Complete Peritext Boundary Resolution
- Remove `entityLength()`, `allItems()`, `visibleItems()`, `unicodeToEntityIndex()`, and `entityToUnicodeIndex()` from the public API of `RichTextCrdt` and `RichText`.
- All public positional methods on `TextCrdt` and `RichTextCrdt<T>` accept and return character offsets (`index: Int` in `0..length`) or stable element/span IDs (`FugueId`, `SpanId`):
  - Queries: `text(): String`, `length: Int`, `charIdAt(index: Int): FugueId`, `indexOf(id: FugueId): Int`, `isDeleted(id: FugueId): Boolean`, `deletingPeers(id: FugueId): Set<ReplicaId>`.
  - Span queries on `RichTextCrdt<T>`: `spans(): List<SpanRange<T>>`, `spansAt(index: Int): List<SpanRange<T>>`, `span(spanId: SpanId): SpanRange<T>?`, where `SpanRange<T>` exposes resolved character `start: Int` and `end: Int` offsets alongside `spanId: SpanId`, `payload: T`, `expand: ExpandBehavior`, `startAnchorId: FugueId`, and `endAnchorId: FugueId`.
- **Peritext Boundary Resolution on Character Insertion**:
  When inserting a character at character `index`, inspect the contiguous run of non-deleted Paired Anchors situated between character `index - 1` and character `index` in the underlying sequence, and position the insertion:
  - After `End` anchors whose `ExpandBehavior` does not expand after (`None`, `Before`) and after `Start` anchors whose `ExpandBehavior` expands before (`Before`, `Both`).
  - Before `End` anchors whose `ExpandBehavior` expands after (`After`, `Both`) and before `Start` anchors whose `ExpandBehavior` does not expand before (`None`, `After`).

### 5. Delta-Mutator Contract (`EditResult` / `Patch<S>`)
- Every mutating method on `TextCrdt` and `RichTextCrdt<T>` (`insertAt`/`insertChar`, `insertText`, `removeAt`/`removeChar`, `deleteRange`/`deleteText`, `deleteById`, `undeleteById`, `formatRange`/`addSpan`, `removeSpan`, `updateSpanPayload`) returns a structured result containing:
  - `state: S` (the updated local CRDT state),
  - `patch: Patch<S>` (the minimal delta state containing only the newly minted `FugueOp`(s), deletion register entry, or span attribute entry), and
  - `value: R` (operation-specific output such as `FugueId`, `List<FugueId>`, `SpanId`, or `Boolean`).
- Every mutator satisfies the Kuilt Delta-Mutator Law: `priorState.piece(result.patch.delta) == result.state`.

### 6. Causal Compaction, Monotonic Metadata Purging, and GC Coordinators
- `causalDots()` and `causalFloor()` on `TextCrdt` and `RichTextCrdt<T>` delegate strictly to the underlying `Fugue`'s `causalDots()` and `causalFloor()`, avoiding dot-space pollution in `Quilter`.
- `compact(stableCut: VersionVector, frontierMax: Map<ReplicaId, Long>, delivered: VersionVector): Patch<S>?`:
  - Computes eligible tombstones via `activeSequence.compact(stableCut, frontierMax, delivered)`.
  - If a `FugueOp.Compact` is produced, constructs a delta `Patch<S>` containing only a `Fugue` with that `FugueOp.Compact` (never copying `activeSequence`'s uncompacted `FugueOp.Remove` ops into `baseSequence`).
- **Semilattice-Preserving Metadata Purge**:
  - Whenever `baseSequence.compactedIds` is non-empty (both after `compact` and inside `piece`), `ReversibleDeletions` strips all keys whose `FugueId in baseSequence.compactedIds`.
  - In `RichTextCrdt<T>`, whenever both the `Start` and `End` anchor `FugueId`s for a `SpanId` are in `baseSequence.compactedIds` (tracked via a lightweight `spanAnchors: Map<SpanId, AnchorPairIds>`), `attributes` strips that `SpanId`.
  - Because `compactedIds` only grows monotonically under `Fugue.piece`, filtering `deletions` and `attributes` by the complement of `mergedBase.compactedIds` is a valid join-semilattice homomorphism—preserving strict commutativity, associativity, and idempotence even when a compacted peer merges with an uncompacted peer.
- Provide `TextGcCoordinator` and `RichTextGcCoordinator<T : Quilted<T>>` in `kuilt-ext-rich-text` (matching `FugueGcCoordinator`'s lifecycle and parameters) so replicators can attach causal GC directly to `Quilter<TextCrdt>` and `Quilter<RichTextCrdt<T>>`.

### 7. Stateful Session / Undo-Redo Coordinator Separation
- Keep a clean distinction between the pure, immutable `@Serializable` CRDT values (`TextCrdt` and `RichTextCrdt<T>`) and the stateful local editing session (`Text` / `RichText<T>`) that holds the current state, local `ReplicaId`, `UndoManager` (or local undo/redo stacks with 750ms keystroke coalescing and `transact { ... }` batching), and emits `Patch<S>` deltas to registered listeners or `Quilter`.

## Testing Decisions

### What Makes a Good Test
- Tests must exercise only the public external behavior of `TextCrdt`, `RichTextCrdt<T>`, `Text`, `RichText<T>`, `TextGcCoordinator`, and `RichTextGcCoordinator<T>` through the public API of `kuilt-ext-rich-text`—never inspecting private `Fugue` entity indices or internal tombstone maps.
- Every CRDT primitive and mutator must be verified for:
  1. **Delta-Mutator Equivalence**: `state.piece(mutation.patch.delta) == mutation.state` for every insert, delete, undelete, span creation, span removal, and payload update.
  2. **Join-Semilattice Algebraic Laws**: Commutativity (`a.piece(b) == b.piece(a)`), associativity (`a.piece(b).piece(c) == a.piece(b.piece(c))`), and idempotence (`a.piece(a) == a`) across arbitrary permutations of concurrent operations, including concurrent deletions/undeletions, concurrent span payload updates, and asymmetric compaction states.
  3. **Multi-Peer Empirical Convergence**: Partitioned peers performing concurrent character insertions after deletions, overlapping formatting spans, and local undo/redo operations over in-memory `Quilter` / `RoomReplicator` channels converge to identical `text()` and `spans()`.

### Modules Under Test
- Primary seam: `kuilt-ext-rich-text` (`us.tractat.kuilt.ext.richtext`), testing `TextCrdt`, `RichTextCrdt<T>`, `Text`, `RichText<T>`, `TextGcCoordinator`, and `RichTextGcCoordinator<T>` directly and with in-memory `Quilter` / `Room` replication.
- Regression seam: Existing replicator and session tests in `core` (`DocumentSequenceTest`, `CausalTombstoneCompactionGcTest`, `RichTextSyncAndOfflineConvergenceTest`) updated to compile against the refined API and run as regression verification.

### Prior Art in the Codebase
- `RichTextTest` in `kuilt-ext-rich-text`: Existing TestBalloon suite covering Paired Anchor insertion, Peritext expansion behaviors, multi-peer undo/redo, and `RichTextCrdt` serialization.
- `TextCrdtTest` and `CausalTombstoneCompactionGcTest` in `core`: Existing TestBalloon suites verifying per-peer reversible deletions, multi-peer convergence, and causal tombstone compaction over `RoomReplicator`.

## Out of Scope

- Changing the internal implementation of upstream `us.tractat.kuilt:kuilt-crdt` or `us.tractat.kuilt:kuilt-quilter` artifacts (all work is confined to `kuilt-ext-rich-text` and consumer updates in `core`).
- Cross-document undo/redo or tree-level structural undo/redo (covered separately by `kuilt-ext-tree`).
- UI rendering or Compose `AnnotatedString` layout caching in `app` (covered by editor UI presentation modules).
- Persistent SQLite / FTS5 / QuadStore projection indexing logic in `core` beyond adapting to the updated `TextCrdt` / `RichTextCrdt` API.

## Further Notes

- Aligning `TextCrdt` and `RichTextCrdt<T : Quilted<T>>` with Kuilt's `Quilted`, `Patch`, `ReplicaId`, `OpLogCrdt`, and `GcCoordinator` patterns prepares `kuilt-ext-rich-text` for direct upstream extraction into Kuilt without breaking source or wire compatibility.
- To preserve undo capability across background GC cycles, callers or `GcCoordinator` configurations may optionally gate compaction of recently deleted `FugueId`s that are still referenced by the local peer's active `UndoManager` stack, or gracefully treat a compacted `FugueId` during local undo as a no-op if causal GC has already evicted it.
