# CRDT Rope and Transactional Editor Specification (`crdt-rope`)

## Overview

The `crdt-rope` feature implements [ADR 0019: Rope-Backed Document and Transactional Editor Architecture](../../docs/adr/0019-rope-backed-document-and-transactional-editor-architecture.md), refactoring Lava's collaborative sequence CRDT and document editing layer around a unified, in-memory persistent augmented B-tree (`MetricBTree`) and scoped transactional editors (`TextEditor` and `RichTextEditor<Block, Span>`).

## Core Architectural Decisions

1. **Single-Sequence `UndoableFugue<V>` (No `activeSequence`)**:
   - `UndoableFugue<V>` retains only `baseSequence: Fugue<V>` and `deletions: ReversibleDeletions<FugueId>`.
   - Local insertions against `UndoableFugue` take an `entityIndex: Int` in `0..baseSequence.size` (resolved in $O(\log N)$ by the Rope), and deletions/undeletions operate strictly by `FugueId`.

2. **ID & Entity-Index Only CRDT Layer (`TextCrdt` & `RichTextCrdt<Block, Span>`)**:
   - `TextCrdt` and `RichTextCrdt<Block : Quilted<Block>, Span : Quilted<Span>>` speak exclusively in terms of `entityIndex: Int`, `FugueId`, `BlockId`, and `SpanId`.
   - Every `\n` character has a `BlockId(newlineId)` equal to its `FugueId`, with `BlockId.HEAD = BlockId(FugueId.HEAD)` identifying the first block of the document.
   - In `RichTextCrdt<Block, Span>`, block-splitting `\n` characters (`RichTextItem.Text('\n')`) are immediately followed by a zero-length `RichTextItem.BlockMarker` entity (`leftOrigin = newlineId`) with block attributes stored in `blockAttributes[BlockId]`. Bare `\n` characters without a trailing `BlockMarker` represent intra-block line breaks (e.g., inside `CodeBlock`s) that increment `Position.line` without splitting the block.
   - Normal character and span-anchor insertions immediately after `\n` step past `RichTextItem.BlockMarker` so the marker stays adjacent to its `\n`. A `BlockMarker` is active only when both it and its preceding `\n` are non-deleted.

3. **Contiguous Equivalence-Class `WrapperId` for Compound Blocks**:
   - Block attributes (`Block`) contain a `BlockKind` and an ancestor wrapper stack (`wrappers: List<BlockWrapper>` from outermost to innermost: `Blockquote`, `Callout`, `ListItem`), where each wrapper carries a `WrapperId`.
   - `WrapperId` is a contiguous equivalence-class token: a wrapper at depth $d$ continues an open container iff the immediately preceding visible block has the same `WrapperId` at depth $d$; otherwise it opens a new container (preventing orphaned blocks when earlier blocks are deleted or unwrapped).
   - Splitting a multi-block wrapper item (e.g., pressing `Enter` between two paragraphs sharing `ListItem(id = w1)`) mints `w2` for the new block and updates contiguous trailing continuation blocks from `w1` to `w2` in the same transactional `edit` block.

4. **Unified In-Memory Augmented B-Tree Rope (`MetricBTree`, `BlockRope`, `TextRope`, `RichTextRope`)**:
   - Reconstructed in $O(N)$ bottom-up when `Text` or `RichText` is instantiated in an active `DocumentSession`; never persisted to `DurableStore` or sent over the wire.
   - Stores all `baseSequence` entities (including zero-weight tombstones, `BlockMarker`s, and `Anchor`s) in a single persistent (path-copied) B-tree summarizing `(entityCount, charCount, newlineCount, blockCount)` plus span boundary summaries for $O(\log N + K)$ `spansIn(range)` queries.
   - Updated incrementally in $O(\log N)$ on local edits, undo/redo, and attribute/deletion-only patches; rebuilt in $O(N)$ bottom-up on initial load, causal `compact`, and structural remote `Fugue.piece` merges.
   - `BlockRope<out Block>`, `TextRope = BlockRope<Unit>`, `RichTextRope<out Block, out Span>`, `TextEditor`, and `RichTextEditor<Block, Span>` do **not** require `Block` or `Span` to extend `Quilted`, and use `index: Int` for character offsets alongside first-class `Position(val line: Int, val column: Int)` coordinates.

5. **Three-Parameter `Document<S, R, E>` & Transactional Coalescing**:
   - `Document<S : Quilted<S>, out R : BlockRope<*>, E>` exposes `rope: StateFlow<R>` (satisfying `Flow<R>`), `currentRope: R`, `state: StateFlow<S>`, `patches: SharedFlow<Patch<S>>`, and `fun <T> edit(coalesce: Boolean = true, block: E.() -> T): T`.
   - `edit(coalesce = true) { ... }` emits a single coalesced `Patch<S>` and a new immutable `R` snapshot per call, coalescing single-char typing within 750ms while grouping multi-operation or structural edits into atomic `UndoGroup`s.
   - `RichTextUndoEntry<Block, Span>` records `UPDATE_BLOCK` and `UPDATE_SPAN` alongside text, `BlockMarker`, and `Anchor` insertions/deletions.

## Ticket Map

1. [`01-metric-btree-and-rope-editor-contracts.md`](issues/01-metric-btree-and-rope-editor-contracts.md) — Generic `MetricBTree` and Rope/Editor Coordinate Contracts (`Position`, `BlockId`, `BlockRope`, `TextEditor`, `RichTextEditor`)
2. [`02-block-marker-attribute-maps-and-wrapper-id-schema.md`](issues/02-block-marker-attribute-maps-and-wrapper-id-schema.md) — `BlockMarker`, `BlockAttributeMap`, and Compound `WrapperId` Block Schema (Blocked by: `01`)
3. [`03-rope-backed-text-editor-and-document-contract.md`](issues/03-rope-backed-text-editor-and-document-contract.md) — Rope-Backed `Text`, `TextEditor`, Entity-Index `TextCrdt`, and `Document<S, R, E>` (Blocked by: `01`)
4. [`04-rich-text-rope-and-peritext-entity-index-resolver.md`](issues/04-rich-text-rope-and-peritext-entity-index-resolver.md) — `RichTextRope<Block, Span>` B-Tree, Block/Span Range Queries, and Peritext Entity-Index Resolution (Blocked by: `02`)
5. [`05-rich-text-crdt-editor-and-active-sequence-removal.md`](issues/05-rich-text-crdt-editor-and-active-sequence-removal.md) — Dual-Generic `RichTextCrdt<Block, Span>`, Transactional `RichTextEditor<Block, Span>`, and `UndoableFugue.activeSequence` Removal (Blocked by: `03`, `04`)
