# 01: Factor Out Generic UndoManager<S, E>, EditResult<S, R>, and Reactive Document<S> in kuilt-ext-rich-text

**What to build:** Unify `TextEditResult<R>` and `RichTextEditResult<T, R>` into `EditResult<S, R>(val state: S, val patch: Patch<S>, val value: R)`, extract the duplicated undo/redo stack and 750ms keystroke coalescing policy into a generic `UndoManager<S, E>` in `kuilt-ext-rich-text`, and introduce `abstract class Document<S : Quilted<S>>` extended by both `Text` (`Document<TextCrdt>`) and `RichText<T>` (`Document<RichTextCrdt<T>>`). Manage document state via `stateFlow: StateFlow<S>`, `patches: SharedFlow<Patch<S>>`, and `mutations: SharedFlow<S>`, and remove all `FugueId`-exposing methods from `Document<S>`, `Text`, and `RichText<T>` so `FugueId` stays encapsulated in `TextCrdt` and `RichTextCrdt<T>`.

```kotlin
package us.tractat.kuilt.ext.richtext

public data class EditResult<S, out R>(
    public val state: S,
    public val patch: Patch<S>,
    public val value: R,
)

public abstract class Document<S : Quilted<S>>(
    public val replicaId: ReplicaId,
    initialState: S,
) {
    public val stateFlow: StateFlow<S>
    public val state: S
    public val patches: SharedFlow<Patch<S>>
    public val mutations: SharedFlow<S>

    public abstract fun text(): String
    public abstract val length: Int

    public abstract fun canUndo(): Boolean
    public abstract fun canRedo(): Boolean
    public abstract fun undo(): Boolean
    public abstract fun redo(): Boolean
    public abstract fun flushActiveGroup()
    public abstract fun <R> transact(block: () -> R): R

    public fun piece(remoteState: S): Boolean
    public fun applyPatch(patch: Patch<S>): Boolean
}
```

**Blocked by:** None (can start immediately)

**Status:** closed

- [x] `EditResult<S, R>(val state: S, val patch: Patch<S>, val value: R)` replaces `TextEditResult` and `RichTextEditResult` across `TextCrdt` and `RichTextCrdt<T>`, with all pure CRDT mutators satisfying `priorState.piece(patch.delta) == state`.
- [x] `UndoManager<S, E>` in `kuilt-ext-rich-text` encapsulates undo/redo stacks, 750ms keystroke burst coalescing (`coalesceWindowMs`), punctuation boundary breaks, `transact { ... }` grouping, and the 200-group cap (`maxGroups = 200`) for both `Text` and `RichText<T>`.
- [x] `Text` extends `Document<TextCrdt>` and `RichText<T>` extends `Document<RichTextCrdt<T>>`, updating `stateFlow: StateFlow<S>`, emitting minimal delta `Patch<S>` to `patches: SharedFlow<Patch<S>>` on local edits/undo/redo, and emitting `S` to `mutations: SharedFlow<S>` on both local edits and remote `piece`/`applyPatch` merges.
- [x] `Text` and `RichText<T>` expose only visible character coordinates (`0..length`) and `SpanId` (`FugueId` does not appear on any public signature of `Document<S>`, `Text`, or `RichText<T>`), and mutators return `Unit` unless a `Boolean` status (`undo`, `redo`, `piece`, `applyPatch`, `removeAnchorPair`, `updateAnchorPayload`) is consumed by callers.
- [x] `TextCrdtTest` and `RichTextTest` are updated so `FugueId`-level assertions test `TextCrdt` / `RichTextCrdt<T>` directly while `Text` / `RichText<T>` tests verify visible coordinates, `stateFlow`, `patches`, `mutations`, and `UndoManager` behavior with `./kotlin test -p jvm -m kuilt-ext-rich-text` passing.
