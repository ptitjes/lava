# 03: Rope-Backed Text, TextEditor, Entity-Index TextCrdt, and Document<S, R, E>

**What to build:** Upgrade `Document<S, R, E>` to expose a reactive `rope: StateFlow<R>` (`Flow<R>`) and transactional `edit(coalesce = true) { ... }` receiver `E`, refactor `TextCrdt` to operate exclusively on `entityIndex: Int` and `FugueId`, and back `Text : Document<TextCrdt, TextRope, TextEditor>` with a `MetricBTree` rope that translates in $O(\log N)$ between `entityIndex`, character `index: Int`, `position: Position`, and line-based `BlockRange<Unit>`s.

**Blocked by:** 01: Generic MetricBTree and Rope/Editor Coordinate Contracts

**Status:** ready-for-agent

Type shape from design specification (`ADR 0019`):

```kotlin
public abstract class Document<S : Quilted<S>, out R : BlockRope<*>, E>(
    public val replicaId: String,
) : Closeable {
    public abstract val state: StateFlow<S>
    public abstract val currentState: S
    public abstract val rope: StateFlow<R>
    public abstract val currentRope: R
    public abstract val patches: SharedFlow<Patch<S>>
    public abstract val mutations: SharedFlow<S>

    public abstract fun <T> edit(coalesce: Boolean = true, block: E.() -> T): T
}
```

- [ ] `Document<S : Quilted<S>, out R : BlockRope<*>, E>` exposes `rope: StateFlow<R>`, `currentRope: R`, `state: StateFlow<S>`, `patches: SharedFlow<Patch<S>>`, and `fun <T> edit(coalesce: Boolean = true, block: E.() -> T): T`, emitting a single coalesced `Patch<S>` and updated `R` snapshot per `edit` call.
- [ ] `TextCrdt` mutators speak solely in terms of `entityIndex: Int` and `FugueId` (`insertChar(replicaId, entityIndex, char)`, `insertText(replicaId, entityIndex, text)`, `deleteById(replicaId, id)`, `undeleteById(replicaId, id)`), removing character-index mutators from `TextCrdt`.
- [ ] `TextRope` is implemented on top of `MetricBTree` over `UndoableFugue<Char>` entities (including zero-weight tombstones), supporting $O(\log N)$ `indexToPosition`, `positionToIndex`, `lineRange`, `blockAt`, `blockAtIndex`, `blockAtPosition`, and `blockById` (where line 0 has `BlockId.HEAD` and subsequent lines have `BlockId(newlineId)`).
- [ ] `Text : Document<TextCrdt, TextRope, TextEditor>` updates its `TextRope` incrementally in $O(\log N)$ on local `edit { ... }` operations and `undo()` / `redo()`, and rebuilds it in $O(N)$ bottom-up on initial load, `compact`, and remote `piece` merges, with all `Text`, `DocumentSession`, `DocumentRepository`, and plain-text test suites migrated and passing.
