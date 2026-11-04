# 09: FugueId Caret Anchoring, EditorSelection, IncrementalLayoutCache, and BlockStyleProvider Foundation

**What to build:** Provide the shared coordinate, caret-anchoring, block-styling, and incremental layout caching foundation for Lava's 3-stage rope-backed editor so that local and remote carets/selections remain pinned to logical `FugueId` characters across concurrent CRDT merges, undo/redo, and causal compaction, while untouched blocks hit a `BlockId`-keyed layout cache in $O(1)$ across both `EditorMode.Edit` and `EditorMode.View`.

**Blocked by:** None (can start immediately)

**Status:** resolved

Type shapes from design specification (`ADR 0011` / `spec.md`):

```kotlin
@Serializable
public enum class EditorMode {
    Edit,
    View,
}

@Serializable
public data class CaretAnchor(
    public val entityId: FugueId,
    public val bias: CaretBias = CaretBias.Right,
)

@Serializable
public data class CaretPosition(
    public val index: Int,
    public val bias: CaretBias = CaretBias.Right,
    public val anchor: CaretAnchor? = null,
)

@Serializable
public data class EditorSelection(
    public val anchor: CaretPosition,
    public val focus: CaretPosition,
    public val preferredX: Float? = null,
) {
    public val isCollapsed: Boolean get() = anchor.index == focus.index
    public val minIndex: Int get() = minOf(anchor.index, focus.index)
    public val maxIndex: Int get() = maxOf(anchor.index, focus.index)
    public val range: IntRange get() = minIndex..<maxIndex
}

public class IncrementalLayoutCache<K : Any, V : Any> {
    public val hitCount: Long
    public val missCount: Long
    public val invalidationCount: Long
    public val size: Int

    public fun getOrPut(blockId: BlockId, key: K, compute: (K) -> V): V
    public fun get(blockId: BlockId, key: K): V?
    public fun put(blockId: BlockId, key: K, value: V)
    public fun invalidate(blockId: BlockId): Boolean
    public fun retainAll(activeBlockIds: Set<BlockId>): Set<BlockId>
    public fun clear()
}
```

- [x] `EditorMode` (`Edit`, `View`), `CaretAnchor(entityId: FugueId, bias: CaretBias)`, `CaretPosition(index, bias, anchor)`, and `EditorSelection(anchor, focus, preferredX)` are defined and serializable.
- [x] `TextRope` (implemented in `BTreeBaseTextRope` for both `BTreeTextRope` and `BTreeRichTextRope`) exposes $O(\log N)$ `caretAnchorAt(index: Int, bias: CaretBias = CaretBias.Right): CaretAnchor` and `resolveCaretAnchor(anchor: CaretAnchor): Int` that deterministically map between visible `Unicode Caret Index` (`0..length`) and `FugueId` across insertions, deletions, undo/redo, and causal compaction.
- [x] `PresenceChannel` (`CursorPosition` and `SelectionRange`) and `PresenceCaret` carry optional `CaretAnchor` fields so remote collaborator carets and selections can be resolved against the active `TextRope` without character-offset drift during concurrent typing.
- [x] Generic `IncrementalLayoutCache<K : Any, V : Any>` keyed by `BlockId` is implemented in `core` with `hitCount`, `missCount`, `invalidationCount`, `getOrPut`, `get`, `put`, `invalidate`, `retainAll`, and `clear`, alongside the pluggable `BlockStyleProvider<in R : TextRope, in B : BlockRange>` contract and default `PlainTextStyleProvider`.
- [x] `TextCaretAnchorTest` and `IncrementalLayoutCacheTest` pass across unit and property-based checks (verifying $O(1)$ cache hit/miss tracking, `retainAll` pruning, and `FugueId` caret stability under concurrent multi-peer merges and compaction).

## Resolution

### Summary of Changes
- Defined serializable `EditorMode`, `CaretAnchor`, `CaretPosition`, and `EditorSelection` models in `core/src/editor/model/EditorSelectionModels.kt`.
- Implemented $O(\log N)$ `caretAnchorAt(index, bias)` and `resolveCaretAnchor(anchor)` on `TextRope` (`BTreeBaseTextRope`, `BTreeTextRope`, `BTreeRichTextRope`, and `Document`), including compaction ancestor resolution via `compactPositions`.
- Extended `CursorPosition`, `SelectionRange`, `PresenceCaret`, and `DocumentSession` with optional `CaretAnchor` fields and reactive rope re-resolution for drift-free remote collaborator carets and selections.
- Implemented generic `BlockId`-keyed `IncrementalLayoutCache<K : Any, V : Any>` (`core/src/editor/layout/IncrementalLayoutCache.kt`) and `BlockStyleProvider` / `PlainTextStyleProvider` / `BlockStyledRuns` (`core/src/editor/style/BlockStyleProvider.kt`).
- Added `TextCaretAnchorTest` and `IncrementalLayoutCacheTest` covering unit, property, multi-peer convergence, and causal compaction scenarios.

### Key Files Touched
- `core/src/editor/model/EditorSelectionModels.kt`: Defines `EditorMode`, `CaretAnchor`, `CaretPosition`, and `EditorSelection`.
- `core/src/crdt/RopeContracts.kt` & `core/src/crdt/rope/BTreeBaseTextRope.kt`: Exposes and implements $O(\log N)$ `caretAnchorAt` and `resolveCaretAnchor`.
- `core/src/sync/PresenceChannel.kt`, `core/src/repository/DomainModels.kt` & `core/src/session/DocumentSession.kt`: Adds `CaretAnchor` support to remote collaborator presence models and session broadcasts.
- `core/src/editor/layout/IncrementalLayoutCache.kt` & `core/src/editor/style/BlockStyleProvider.kt`: Provides `IncrementalLayoutCache<K, V>` and `BlockStyleProvider` contracts.
- `core/test/crdt/TextCaretAnchorTest.kt` & `core/test/editor/IncrementalLayoutCacheTest.kt`: Verification suites for caret anchoring and layout caching.

### Verification Evidence
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -m core -p jvm && TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -m shared -p jvm`
- Result: All test suites passed without regressions (478 tests in `core`, 90 tests in `shared`).
