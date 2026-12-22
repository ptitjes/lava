# 19. Rope-Backed Document and Transactional Editor Architecture

Date: 2026-11-02
Status: Accepted
Amends: [0006. Collaborative Rich-Text Undo/Redo Model](0006-collaborative-rich-text-undo-redo-model.md), [0007. Kuilt Extension Modules and Rich-Text Extensibility](0007-kuilt-extension-modules-and-rich-text-extensibility.md), [0011. Collaborative Rich-Text Editor Component](0011-collaborative-rich-text-editor-component.md)

## Context

In the initial implementations of `TextCrdt`, `RichTextCrdt<T>`, `Text`, and `RichText<T>`, visible character indexing and span resolution relied on two mechanisms that did not scale cleanly to a full block-and-span rich-text editor:

1. **Duplicate `activeSequence` in `UndoableFugue<V>`**: `UndoableFugue` maintained both `baseSequence: Fugue<V>` (all uncompacted elements including tombstones) and `activeSequence: Fugue<V>` (only non-deleted elements) so it could map visible indices to `FugueId`s. Maintaining two `Fugue` trees doubled memory overhead and required translating visible character offsets by scanning past zero-length `RichTextItem.Anchor` items on every mutation and span query ($O(N)$).
2. **Positional Mutators on Pure CRDT States**: `TextCrdt` and `RichTextCrdt<T>` mixed topological CRDT operations with character-indexed operations (`insertChar(replicaId, index, ch)`, `deleteChar(replicaId, index)`, `spansAt(index)`), and only supported span-level attributes (`T`), lacking first-class block-break items (`BlockBreak`), stable block identifiers (`BlockId`), and block-level attribute maps (`Block`).
3. **Lack of Unified Coordinate & Block Indexing**: The custom collaborative editor requires fast $O(\log N)$ translation between `Entity Index` (in `baseSequence`), `Unicode Caret Index` (`index: Int`), 0-based `(line, column)` `Position`, `BlockRange`s (keyed by stable `BlockId`), and `SpanRange`s (keyed by `SpanId`), as well as a clean transactional mutation scope (`edit { ... }`) for coalescing operations into `UndoGroup`s and delta `Patch`es.

## Decision

### 1. Topological / Entity-Index CRDT Layer (`UndoableFugue`, `TextCrdt`, `RichTextCrdt<Block, Span>`)

- **Removal of `activeSequence`**: `UndoableFugue<V>` stores only `baseSequence: Fugue<V>` and `deletions: ReversibleDeletions<FugueId>`. Local insertions against `UndoableFugue` take an `entityIndex: Int` in `0..baseSequence.size` (resolved in $O(\log N)$ by the Rope), and deletions/undeletions operate strictly by `FugueId`.
- **Pure ID & Entity-Index CRDT API**: `TextCrdt` and `RichTextCrdt<Block : Quilted<Block>, Span : Quilted<Span>>` speak exclusively in terms of `entityIndex: Int`, `FugueId`, `BlockId`, and `SpanId`. All character-index (`index: Int`) and `(line, column)` (`Position`) conversions are moved out of the CRDT state classes and into the Rope.
- **First-Class Blocks and Spans (`RichTextCrdt<Block, Span>`)**:
  - `RichTextCrdt<Block : Quilted<Block>, Span : Quilted<Span>>` is parameterized by both block attributes (`Block`) and inline span attributes (`Span`), stored in lattice-merging attribute maps (`blockAttributes: AttributeMap<BlockId, Block>` and `spanAttributes: AttributeMap<SpanId, Span>`).
  - The first block of a document is identified by `BlockId.HEAD = BlockId(FugueId.HEAD)`, and every subsequent block is identified by `BlockId(id)` where `id` is the `FugueId` of its leading block-splitting entity (`'\n'` in `TextCrdt`, `RichTextItem.BlockBreak` in `RichTextCrdt`).
  - In `RichTextCrdt`, a block-splitting newline is represented as a single `RichTextItem.BlockBreak` entity (`@SerialName("b")`) whose visible character is `'\n'` and whose `openedBlockId` is `BlockId(id)`. `RichTextItem.Text('\n')` represents an intra-block line break (e.g., inside a `CodeBlock` or soft line breaks) that advances `Position.line` without splitting the block.
  - Because `RichTextItem.BlockBreak` is a single self-contained entity with character weight `1`, `insertBlockBreak(replicaId, entityIndex, newBlockAttributes)` inserts one Fugue element and returns `EditResult<RichTextCrdt<Block, Span>, BlockId>`, while `deleteBlockBreak(replicaId, blockId)` and `undeleteBlockBreak(replicaId, blockId, attributes)` operate directly on `blockId.id` with no secondary marker ID or adjacency reconciliation.
- **Contiguous Equivalence-Class `WrapperId` for Compound Blocks**:
  - Block attributes (`Block`) represent a `BlockKind` and an ancestor wrapper stack (`wrappers: List<BlockWrapper>` from outermost to innermost, such as `Blockquote`, `Callout`, `ListItem`), where each wrapper carries a `WrapperId`.
  - `WrapperId` acts as a contiguous equivalence-class token rather than a foreign-key pointer to another block: a wrapper at depth $d$ continues an open container if and only if the immediately preceding visible block has a wrapper with the same `WrapperId` at depth $d$; otherwise it opens a new container. Deleting or unwrapping a leading or middle block never produces orphaned blocks.
  - Splitting a multi-block wrapper item (e.g., pressing `Enter` between two paragraphs sharing `ListItem(id = w1)`) mints `w2` for the new block and updates contiguous trailing continuation blocks from `w1` to `w2` within the same transactional `edit` block.

### 2. Unified In-Memory Augmented B-Tree Rope (`MetricBTree`, `BlockRope`, `TextRope`, `RichTextRope`)

- **Non-Persisted, Reconstructed on Session Activation**: The Rope is an in-memory persistent (path-copied) augmented B-tree constructed in $O(N)$ bottom-up when `Text` or `RichText` is instantiated in an active `DocumentSession`, and is never persisted to `DurableStore` or sent over the wire.
- **Single Unified B-Tree with Pure Monoid Summary (`BTreeBaseTextRope`)**:
  - Every `baseSequence` entity (including tombstones, `BlockBreak`s, and `Anchor`s) is stored in a single B-tree so entity indices and visible coordinates never drift, and each entity's metric (`charCount`, `newlineCount`, `blockCount`, `openedBlockIds`) is a pure local function of the entity itself.
  - `BTreeBaseTextRope` shares coordinate conversion, block range resolution, `insertEntity`, `insertEntities`, `setEntityDeleted*`, and bottom-up `fromBaseAndDeletions` tree construction across `BTreeTextRope` and `BTreeRichTextRope`.
  - Internal B-tree nodes summarize `(entityCount, charCount, newlineCount, blockCount, openedBlockIds, maxTag)`—augmented in `RichTextRope` with span boundary sets (`startSpanIds`, `endSpanIds`) for $O(\log N + K)$ `spansIn(range)` queries and fast `FugueId` / `BlockId` / `SpanId` lookup.
  - Local edits, undo/redo, and attribute/deletion-only patches update the persistent B-tree incrementally in $O(\log N)$; initial load, causal `compact`, and structural remote `Fugue.piece` merges rebuild or synchronize the B-tree in $O(N)$.
- **Order-Tag Maintenance & Entity Lookup Invariants** _(amended 2026-12-22)_:
  - Previously, `BTreeBaseTextRope` assigned `Double` order tags via naive midpoint bisection without rebalancing and stored `idToTag` in a plain `Map`. Repeated inserts before a tombstone exhausted IEEE 754 `Double` significand precision (53 bits), causing distinct entities to share one tag, `entityIndexOf(id)` to return `-1`, and `setEntitiesDeleted` to silently drop CRDT deletions from the live rope.
  - **Exact `Long` Order Tags**: Entity `tag` and subtree `maxTag` use non-negative `Long` integers in `[0L, Long.MAX_VALUE]` (with `Long.MIN_VALUE` as the empty-subtree `maxTag` sentinel), avoiding floating-point rounding and keeping `rightTag - leftTag` overflow-free. Initial rebuilds (`buildTreeFromBaseAndDeletions`) and edge inserts use a wide default stride centered inside `[0L, Long.MAX_VALUE]` rather than tightly packing from `1L` or halving toward `0L`.
  - **Local Window Relabeling**: Both single (`insertEntity`) and batch (`insertEntities`) inserts share one gap-allocation path. When the available gap `(rightTag - leftTag)` cannot hold `count` strictly increasing tags (`rightTag - leftTag <= count`), the rope expands a minimal contiguous window `[start, endExclusive)` around the insertion point until the enclosing boundary gap fits the existing window plus the new entities, evenly re-spaces those tags in `MetricBTree` and `idToTag`, and asserts strict monotonicity (`leftTag < tag_0 < ... < tag_{k-1} < rightTag`).
  - **Persistent `idToTag` Map**: `idToTag` uses `PersistentMap<FugueId, Long>` (from `kotlinx.collections.immutable`) so single inserts and local window relabels update only affected entries instead of copying the full map on every edit.
  - **Strict Missing-ID Policy**: `setEntityDeleted(id, deleted)` and `setEntitiesDeleted(deletions)` throw immediately if any requested `FugueId` is absent from the rope, preventing silent divergence between the CRDT and the in-memory rope. Callers that can legally reference causally compacted IDs (`Text.undo()`/`redo()` and `RichText.undo()`/`redo()`) must filter out compacted IDs before calling `setEntitiesDeleted`.
- **Decoupled Generic Bounds in the Rope & Editor Layer**:
  - `BlockRope<out Block>`, `RichTextRope<out Block, out Span>`, and `RichTextEditor<Block, Span>` do **not** require `Block` or `Span` to implement `Quilted`. The `Quilted` constraint applies only at the CRDT merge layer (`RichTextCrdt<Block : Quilted<Block>, Span : Quilted<Span>>` and `RichText<Block : Quilted<Block>, Span : Quilted<Span>>`).
- **First-Class `Position` and Read-Only Rope Contracts**:

```kotlin
public data class Position(val line: Int, val column: Int) : Comparable<Position>

public data class BlockRange<out B>(
    val id: BlockId,
    val blockIndex: Int,
    val charRange: IntRange, // visible character offsets (excluding the leading '\n')
    val lineRange: IntRange, // 0-based line numbers covered by this block
    val attributes: B,
)

public interface BlockRope<out Block> : CharSequence {
    override val length: Int
    public val lineCount: Int
    public val blockCount: Int

    public fun text(range: IntRange = 0..<length): String

    // Index <-> Position (line, column)
    public fun indexToPosition(index: Int): Position
    public fun positionToIndex(position: Position): Int
    public fun lineRange(line: Int): IntRange

    // Block queries (in plain Text, Block is Unit and every line is a block)
    public val blocks: List<BlockRange<Block>>
    public fun blockAt(blockIndex: Int): BlockRange<Block>
    public fun blockAtIndex(index: Int): BlockRange<Block>
    public fun blockAtPosition(position: Position): BlockRange<Block>
    public fun blockById(blockId: BlockId): BlockRange<Block>?
}

public typealias TextRope = BlockRope<Unit>

public interface RichTextRope<out Block, out Span> : BlockRope<Block> {
    public val spans: List<SpanRange<Span>>
    public fun spanById(spanId: SpanId): SpanRange<Span>?
    public fun spansAt(index: Int): List<SpanRange<Span>>
    public fun spansAt(position: Position): List<SpanRange<Span>>
    public fun spansIn(range: IntRange): List<SpanRange<Span>>
}
```

### 3. `Document<S, R, E>` and Transactional `TextEditor` / `RichTextEditor<Block, Span>`

- **Three-Parameter `Document<S, R, E>`**:
  - `Document<S : Quilted<S>, out R : BlockRope<*>, E>` is parameterized by the CRDT state `S`, the immutable Rope snapshot `R`, and the transactional editor receiver `E`.
  - `Document` exposes `val rope: StateFlow<R>` (satisfying `Flow<R>`), `val currentRope: R`, `val state: StateFlow<S>`, `val patches: SharedFlow<Patch<S>>`, and `fun <T> edit(coalesce: Boolean = true, block: E.() -> T): T`.
  - `Text : Document<TextCrdt, TextRope, TextEditor>` and `RichText<Block : Quilted<Block>, Span : Quilted<Span>> : Document<RichTextCrdt<Block, Span>, RichTextRope<Block, Span>, RichTextEditor<Block, Span>>`.
- **Editor Interfaces with Overloaded `index: Int` and `position: Position` Methods**:

```kotlin
public interface TextEditor : TextRope {
    public fun insert(index: Int, text: CharSequence)
    public fun insert(position: Position, text: CharSequence)
    public fun delete(range: IntRange)
    public fun delete(position: Position, count: Int = 1)
    public fun replace(range: IntRange, text: CharSequence)
}

public interface RichTextEditor<Block, Span> : RichTextRope<Block, Span> {
    public fun insert(index: Int, text: CharSequence, bias: CaretBias = CaretBias.Right)
    public fun insert(position: Position, text: CharSequence, bias: CaretBias = CaretBias.Right)
    public fun delete(range: IntRange)
    public fun delete(position: Position, count: Int = 1)
    public fun replace(range: IntRange, text: CharSequence, bias: CaretBias = CaretBias.Right)

    public fun splitBlock(index: Int, newBlockAttributes: Block): BlockId
    public fun splitBlock(position: Position, newBlockAttributes: Block): BlockId
    public fun joinBlock(blockId: BlockId): Boolean
    public fun updateBlock(blockId: BlockId, attributes: Block): Boolean

    public fun addSpan(
        range: IntRange,
        attributes: Span,
        expand: ExpandBehavior = ExpandBehavior.Both,
        spanId: SpanId = newSpanId(),
    ): SpanId
    public fun removeSpan(spanId: SpanId): Boolean
    public fun updateSpan(spanId: SpanId, attributes: Span): Boolean
}
```

- **Transactional Coalescing & Undo/Redo**:
  - Every `doc.edit(coalesce = true) { ... }` invocation executes against a mutable transaction over the CRDT and Rope and emits a single coalesced `Patch<S>` and a new immutable `R` snapshot upon completion.
  - Single-character typing operations with `coalesce = true` coalesce across calls within the 750ms typing window and punctuation boundaries; multi-operation or structural `edit` lambdas (or `coalesce = false`) form an atomic `UndoGroup`.
  - `RichTextUndoEntry<Block, Span>` records `UPDATE_BLOCK` and `UPDATE_SPAN` (capturing previous and new attribute payloads) alongside text, `BlockBreak`, and `Anchor` insertions/deletions.

## Consequences

- **Positive**: Eliminates `activeSequence` from `UndoableFugue`, halving Fugue tree memory and removing $O(N)$ anchor-skipping scans; unifies `Text` and `RichText` under `Document<S, R, E>` and `BlockRope<out Block>`; decouples UI/editor consumers of `RichTextRope` and `RichTextEditor` from `Quilted`; provides lock-free immutable `Rope` snapshots via `rope: StateFlow<R>` for Compose block virtualization.
- **Negative**: Requires migrating existing `Text` and `RichText` call sites from direct mutator methods (`insert(index, text)`) to `doc.edit { insert(index, text) }` and updating `TextCrdt` / `RichTextCrdt` tests to use topological/entity-index operations or `Text`/`RichText`.
