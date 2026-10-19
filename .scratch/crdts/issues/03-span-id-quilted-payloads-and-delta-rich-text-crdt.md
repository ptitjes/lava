# 03: Type-Safe `SpanId`, Lattice-Merged `T : Quilted<T>` Payloads, and Delta-Mutator `RichTextCrdt`

**What to build:** Developers using `RichTextCrdt<T : Quilted<T>>` and `RichText<T : Quilted<T>>` can attach strongly typed `SpanId` Paired Anchors carrying lattice-merged `Quilted` payloads (or `LWWRegister<V>` for simple Last-Write-Wins styles) on top of the shared `UndoableFugue<RichTextItem>` engine. Concurrent updates to the same `SpanId` across partitioned peers merge associatively via `T.piece` during state or patch joins rather than overwriting via Last-Write-Wins timestamps, a single internal Lamport clock governs all text and span mutations, and every mutator emits a minimal delta `Patch<RichTextCrdt<T>>` used by `core`'s `RichTextReplicator` and `MDLDPayload`.

**Blocked by:** 01: Shared Reversible Deletions, `UndoableFugue`, and Delta-Mutator `TextCrdt`

**Status:** resolved

- [x] `@Serializable @JvmInline value class SpanId(val value: String) : Comparable<SpanId>` (with optional deterministic minting from a start anchor's `FugueId`) replaces raw `String` span identifiers across `RichTextCrdt` and `RichText`.
- [x] `RichTextCrdt<T : Quilted<T>>` constrains span payloads to `Quilted<T>` and stores span attributes in a lattice-merging map keyed by `SpanId` so concurrent updates to the same `SpanId` on partitioned peers merge associatively via `T.piece` during `RichTextCrdt.piece`, without runtime reflection or `.toString()` tie-breaking.
- [x] Callers needing simple Last-Write-Wins scalar payloads can parameterize `RichTextCrdt` with `LWWRegister<V>` (or an ergonomic `@Serializable` LWW wrapper).
- [x] `RichTextCrdt<T>` is backed by `UndoableFugue<RichTextItem>` with a single unified internal Lamport clock (no external `lamport: Long` parameters on mutators) and consistent `ReplicaId` typing.
- [x] Every mutator on `RichTextCrdt<T>` returns a structured edit result containing the updated state, a minimal delta `Patch<RichTextCrdt<T>>`, and the operation output, satisfying `priorState.piece(result.patch.delta) == result.state`.
- [x] `MDLDPayload` and `RichTextReplicator` in `core` are updated to use `SpanId`, `MDLDPayload : Quilted<MDLDPayload>`, and minimal delta `Patch<RichTextCrdt<T>>` broadcasts over `Quilter`.
- [x] TestBalloon suites verify concurrent `Quilted` span payload merging across partitioned peers, `LWWRegister` scalar payload usage, Delta-Mutator equivalence for all character and span operations, and join-semilattice laws.

## Resolution

### Summary of Changes
- Introduced `@Serializable @JvmInline value class SpanId(val value: String)` and deterministic minting helper `SpanId.mint`.
- Created `SpanAttributeMap<T : Quilted<T>>` as a first-class `Quilted` join-semilattice map where concurrent mutations to identical `SpanId`s merge associatively via `T.piece`.
- Implemented `LWWRegister<V>` implementing `Quilted<LWWRegister<V>>` for Last-Write-Wins scalar formatting payloads.
- Implemented `RichTextEditResult<T, R>` and pure delta-mutators on `RichTextCrdt<T : Quilted<T>>` backed by `UndoableFugue<RichTextItem>`, verifying `priorState.piece(result.patch.delta) == result.state`.
- Added resolved span query APIs: `spans(): List<SpanRange<T>>`, `spansAt(index: Int): List<SpanRange<T>>`, `span(spanId: SpanId): SpanRange<T>?`.
- Updated `RichTextReplicator`, `FragmentResolver`, and `MDLDSerializer` in `core` to use strongly typed `SpanId` and `SpanAttributeMap`.
- Authored extensive TestBalloon test suites in `RichTextTest.kt` covering semilattice properties (idempotence, commutativity, associativity), delta homomorphism, boundary expansion rules, multi-peer partition and healing convergence, and local undo/redo.

### Key Files Touched
- `kuilt-ext/kuilt-ext-rich-text/src/SpanId.kt`: Strongly-typed `SpanId` value class.
- `kuilt-ext/kuilt-ext-rich-text/src/SpanAttributeMap.kt`: Join-semilattice attribute map merging payloads via `T.piece`.
- `kuilt-ext/kuilt-ext-rich-text/src/LWWRegister.kt`: Last-Write-Wins register wrapper for scalar payloads.
- `kuilt-ext/kuilt-ext-rich-text/src/SpanRange.kt`: `SpanRange<T>`, `RichTextSpan<T>`, and `RichTextItem` sequence element definitions.
- `kuilt-ext/kuilt-ext-rich-text/src/RichTextEditResult.kt`: Structured CRDT mutation result with state, delta `Patch`, and value.
- `kuilt-ext/kuilt-ext-rich-text/src/RichTextCrdt.kt`: Pure immutable CRDT with delta-mutator methods and unified Lamport clock.
- `kuilt-ext/kuilt-ext-rich-text/src/RichText.kt`: Stateful editing session with keystroke coalescing, transactions, and undo/redo.
- `kuilt-ext/kuilt-ext-rich-text/src/UndoableFugue.kt`: `UndoableFugue` sequence CRDT with in-order visible operations lookup.
- `kuilt-ext/kuilt-ext-rich-text/src/ReversibleDeletions.kt`: Per-replica deletion records and LWW tombstone semilattice.
- `core/src/RichTextReplicator.kt`: Content channel replication via `Quilter` with delta patch broadcasting.
- `core/src/FragmentResolver.kt`: Fragment resolution with `SpanId`.
- `core/src/MDLDSerializer.kt`: Serialization and RDF quad extraction with `SpanId`.
- `kuilt-ext/kuilt-ext-rich-text/test/RichTextTest.kt`: TestBalloon verification suite (63 passed tests).
- `core/test/MultiPeerQuiltedConvergenceTest.kt`: Multi-peer convergence test with `SpanId`.

### Verification Evidence
- `./kotlin test -m kuilt-ext-rich-text -p jvm`: 63 tests started, 63 successful, 0 failed.
- `./kotlin test -m kuilt-ext-tree -p jvm`: 13 tests started, 13 successful, 0 failed.
- `./kotlin test -m server -p jvm`: 1 test started, 1 successful, 0 failed.
- `./kotlin test -m desktopApp -p jvm`: compilation successful.
- Compilation for `core` and `shared` verified clean.
