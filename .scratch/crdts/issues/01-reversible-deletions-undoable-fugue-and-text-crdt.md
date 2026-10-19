# 01: Shared Reversible Deletions, `UndoableFugue`, and Delta-Mutator `TextCrdt`

**What to build:** Consumers of `kuilt-ext-rich-text` can create, edit, undo/redo, and replicate plain-text sequences using `TextCrdt` and its stateful `Text` editing session backed by a shared `ReversibleDeletions<Id>` and `UndoableFugue<V>` foundation. Local character insertions after prior deletions land at the exact visible character offset, deletion lookups (`isDeleted` and `deletingPeers`) run in $O(1)$ time per element, a single unified internal Lamport clock advances automatically across mutations without external timestamp parameters, `ReplicaId` is used uniformly for peer identity, and every mutator returns a minimal delta `Patch<TextCrdt>` satisfying the Kuilt Delta-Mutator Law (`state.piece(patch.delta) == newState`).

**Blocked by:** None (can start immediately)

**Status:** resolved

- [x] `ReversibleDeletions<Id>` tracks per-element, per-replica deletion states with $O(1)$ `isDeleted(id)` and `deletingPeers(id)` lookups, keeping an element deleted as long as at least one `ReplicaId` has an active deletion and restoring it only when all deleting peers have undeleted it.
- [x] `UndoableFugue<V>` resolves `leftOrigin` and `rightOrigin` for insertions against the active visible sequence while keeping `baseSequence` free of permanent `FugueOp.Remove` operations, so inserting at visible index `i` after earlier characters have been deleted always places the new element at visible index `i`.
- [x] `TextCrdt` and the stateful `Text` session live in `kuilt-ext-rich-text`, use Kuilt's `ReplicaId` consistently (without raw string peer aliases), and manage a single monotonic Lamport clock internally across insertions, deletions, and undeletions without requiring callers to pass `lamport: Long`.
- [x] Every mutator on `TextCrdt` (`insertAt`, `insertText`, `removeAt`, `deleteRange`, `deleteById`, `undeleteById`) returns a structured edit result containing the new `TextCrdt` state, a minimal delta `Patch<TextCrdt>`, and the operation value, satisfying `priorState.piece(result.patch.delta) == result.state`.
- [x] The stateful `Text` session supports local `undo()` and `redo()` with 750ms keystroke coalescing and `transact { ... }` atomic batching, clearing only the local peer's deletion flag on undo and emitting delta `Patch<TextCrdt>` updates.
- [x] TestBalloon verification suites in `kuilt-ext-rich-text` validate `TextCrdt` and `Text` for insertion after deletion, multi-peer concurrent deletion and selective undo, Delta-Mutator equivalence (`state.piece(patch.delta) == newState`), and join-semilattice commutativity, associativity, and idempotence.

## Resolution

### Summary of Changes
- Implemented `ReversibleDeletions<Id>` providing an isolated, join-semilattice CRDT tracking per-replica deletion intents with $O(1)$ `isDeleted` and `deletingPeers` lookups, where elements remain deleted until all deleting peers clear their intent.
- Built `UndoableFugue<V>` maintaining a clean `baseSequence` without permanent removals and a projected `activeSequence` against which new insertions resolve origins to guarantee accurate visible index insertion after prior deletions.
- Implemented `TextCrdt` in `kuilt-ext-rich-text` with unified internal Lamport clock advancement and pure delta-mutator methods (`insertAt`, `insertText`, `removeAt`, `deleteRange`, `deleteById`, `undeleteById`) returning `TextEditResult` satisfying the Kuilt Delta-Mutator Law (`priorState.piece(result.patch.delta) == result.state`).
- Built stateful `Text` editing session managing `ReplicaId` identity, 750ms keystroke coalescing, atomic transaction batching, and selective local peer undo/redo.
- Authored comprehensive TestBalloon test suite `TextCrdtTest` in `kuilt-ext-rich-text` testing CRDT semilattice invariants, insertion-after-deletion convergence, delta-mutator equivalence, and multi-peer selective undo.

### Key Files Touched
- `kuilt-ext/kuilt-ext-rich-text/src/ReversibleDeletions.kt`: Multi-peer reversible deletion tracking CRDT with $O(1)$ lookups and semilattice composition.
- `kuilt-ext/kuilt-ext-rich-text/src/UndoableFugue.kt`: Composite sequence CRDT combining Fugue topology and reversible deletions.
- `kuilt-ext/kuilt-ext-rich-text/src/TextCrdt.kt`: Pure plain-text CRDT conforming to `Quilted` with delta-mutator methods and automatic Lamport clock.
- `kuilt-ext/kuilt-ext-rich-text/src/Text.kt`: Stateful editing session with keystroke coalescing, atomic transactions, and multi-peer undo/redo.
- `kuilt-ext/kuilt-ext-rich-text/test/TextCrdtTest.kt`: TestBalloon verification suite covering all acceptance criteria.

### Verification Evidence
- Command: `./kotlin test -m kuilt-ext-rich-text -p jvm`
- Result: 60 tests successful, 0 failed. All verification suites for `TextCrdt`, `Text`, `UndoableFugue`, `ReversibleDeletions`, and existing `RichText` passed.
