# 03: Type-Safe `SpanId`, Lattice-Merged `T : Quilted<T>` Payloads, and Delta-Mutator `RichTextCrdt`

**What to build:** Developers using `RichTextCrdt<T : Quilted<T>>` and `RichText<T : Quilted<T>>` can attach strongly typed `SpanId` Paired Anchors carrying lattice-merged `Quilted` payloads (or `LWWRegister<V>` for simple Last-Write-Wins styles) on top of the shared `UndoableFugue<RichTextItem>` engine. Concurrent updates to the same `SpanId` across partitioned peers merge associatively via `T.piece` during state or patch joins rather than overwriting via Last-Write-Wins timestamps, a single internal Lamport clock governs all text and span mutations, and every mutator emits a minimal delta `Patch<RichTextCrdt<T>>` used by `core`'s `RichTextReplicator` and `MDLDPayload`.

**Blocked by:** 01: Shared Reversible Deletions, `UndoableFugue`, and Delta-Mutator `TextCrdt`

**Status:** ready-for-agent

- [ ] `@Serializable @JvmInline value class SpanId(val value: String) : Comparable<SpanId>` (with optional deterministic minting from a start anchor's `FugueId`) replaces raw `String` span identifiers across `RichTextCrdt` and `RichText`.
- [ ] `RichTextCrdt<T : Quilted<T>>` constrains span payloads to `Quilted<T>` and stores span attributes in a lattice-merging map keyed by `SpanId` so concurrent updates to the same `SpanId` on partitioned peers merge associatively via `T.piece` during `RichTextCrdt.piece`, without runtime reflection or `.toString()` tie-breaking.
- [ ] Callers needing simple Last-Write-Wins scalar payloads can parameterize `RichTextCrdt` with `LWWRegister<V>` (or an ergonomic `@Serializable` LWW wrapper).
- [ ] `RichTextCrdt<T>` is backed by `UndoableFugue<RichTextItem>` with a single unified internal Lamport clock (no external `lamport: Long` parameters on mutators) and consistent `ReplicaId` typing.
- [ ] Every mutator on `RichTextCrdt<T>` returns a structured edit result containing the updated state, a minimal delta `Patch<RichTextCrdt<T>>`, and the operation output, satisfying `priorState.piece(result.patch.delta) == result.state`.
- [ ] `MDLDPayload` and `RichTextReplicator` in `core` are updated to use `SpanId`, `MDLDPayload : Quilted<MDLDPayload>`, and minimal delta `Patch<RichTextCrdt<T>>` broadcasts over `Quilter`.
- [ ] TestBalloon suites verify concurrent `Quilted` span payload merging across partitioned peers, `LWWRegister` scalar payload usage, Delta-Mutator equivalence for all character and span operations, and join-semilattice laws.
