### CRDT & Rope (Resolved Specification — see [ADR 0019](../../docs/adr/0019-rope-backed-document-and-transactional-editor-architecture.md))

#### 1. Enhance RichText & UndoableFugue
- **Single-Sequence `UndoableFugue<V>`**: Remove `activeSequence`; `UndoableFugue<V>` retains only `(baseSequence: Fugue<V>, deletions: ReversibleDeletions<FugueId>)`. Local insertions take `entityIndex: Int` (`0..baseSequence.size`), resolved in $O(\log N)$ by the Rope.
- **ID & Entity-Index Only CRDT Layer**: `TextCrdt` and `RichTextCrdt<Block : Quilted<Block>, Span : Quilted<Span>>` only speak in terms of `entityIndex: Int`, `FugueId`, `BlockId`, and `SpanId`.
- **Block Boundaries (`\n` + `RichTextItem.BlockMarker`)**:
  - Every `\n` gets a `BlockId(newlineId)` equal to its `FugueId`, with `BlockId.HEAD = BlockId(FugueId.HEAD)` for the first block at the start of the document.
  - In `RichTextCrdt<Block, Span>`, block-splitting `\n` characters are immediately followed by a zero-length `RichTextItem.BlockMarker` (`leftOrigin = newlineId`) with associated block attributes in `blockAttributes[BlockId]`. Bare `\n` characters without a trailing `BlockMarker` represent intra-block line breaks (e.g., inside `CodeBlock`s).
  - Normal character/anchor insertions immediately after `\n` step past `RichTextItem.BlockMarker`, and a `BlockMarker` is active only when both it and its preceding `\n` are non-deleted.
- **Compound Block Wrappers (`WrapperId`)**:
  - Block attributes contain `kind: BlockKind` and `wrappers: List<BlockWrapper>` (`Blockquote`, `Callout`, `ListItem`), where each wrapper carries a `WrapperId`.
  - `WrapperId` uses the **contiguous equivalence-class rule**: a wrapper at depth $d$ continues an open container iff the immediately preceding visible block has the same `WrapperId` at depth $d$; otherwise it opens a new container (preventing orphaned blocks when earlier blocks are deleted or unwrapped).

#### 2. Build Unified Rope & Transactional Editor (`Document<S, R, E>`)
- **Non-Persisted Unified B-Tree Rope (`MetricBTree`)**:
  - Reconstructed in $O(N)$ bottom-up when `Text` or `RichText` is instantiated in an active `DocumentSession`; updated incrementally in $O(\log N)$ on local edits, undo/redo, and attribute/deletion patches.
  - Single unified persistent (path-copied) B-tree storing all `baseSequence` entities (including zero-weight tombstones, `BlockMarker`s, and `Anchor`s) with subtree summaries `(entityCount, charCount, newlineCount, blockCount)` + span boundary summaries.
- **First-Class `Position(line, column)` & Decoupled Generic Bounds**:
  - `BlockRope<out Block>`, `TextRope = BlockRope<Unit>`, `RichTextRope<out Block, out Span>`, `TextEditor`, and `RichTextEditor<Block, Span>` do **not** require `Block` or `Span` to extend `Quilted`.
  - Coordinate methods use `index: Int` for character index and `position: Position` for `(line, column)` pairs (`indexToPosition`, `positionToIndex`, overloaded `insert(index, ...)` / `insert(position, ...)`, `delete(range)` / `delete(position, count)`, `splitBlock(index, ...)` / `splitBlock(position, ...)`, `spansAt(index)` / `spansAt(position)`).
- **Three-Parameter `Document<S, R, E>`**:
  - `Document<S : Quilted<S>, out R : BlockRope<*>, E>` exposes `rope: StateFlow<R>` (satisfying `Flow<R>`), `currentRope: R`, `state: StateFlow<S>`, `patches: SharedFlow<Patch<S>>`, and `fun <T> edit(coalesce: Boolean = true, block: E.() -> T): T`.
  - `edit(coalesce = true) { ... }` coalesces single-char typing within 750ms while grouping multi-operation or structural edits into atomic `UndoGroup`s and emitting a single `Patch<S>`.
  - `RichTextUndoEntry<Block, Span>` supports `UPDATE_BLOCK` and `UPDATE_SPAN` alongside text, `BlockMarker`, and `Anchor` operations.

### Custom UI Editor Implementation Plan

- What does the editor need?
    - manager gives a session
    - the session exposes `Document<TextCrdt, TextEditor>`
    - reactive view of the rope
    - block boundaries
    - text and spans in a range
    - Variability between Text & RichText
        - carret position representation
        - layout with styles even for Text (syntax highlighting?)

1. Build a pure text editor
    - augmented metric B-Tree rope, to help block virtualization
    - full standard support for keyboard editing, navigation and selection
    - undo/redo support
    - copy/paste support
    - action toolbar and inline action bar support
    - IME support
    - toggled edit and view modes
2. Build a rich text (MD) editor
    - `BlockId` and `SpanId`
    - MD block CRDT
        - `parents: List<MdBlockType>`
        - `type: MdBlockType`
    - MD span CRDT
        - `style: MdSpanStyle`
    - coalesced block and span changes
    - enriched keyboard editing
    - enriched action toolbar
    - full support for standard MD
        - incl. P/all blocs in LI
        - https://www.markdownguide.org/basic-syntax/
    - API to retrieve the toc, resolve index to toc position and reveal headings
3. Build a MD-LD text editor
    - LD additions to CRDTs
        - model?
    - enriched editing with completion based on local and external known entities
    - Ctrl+click to navigate the semantic links in edit mode and click in view mode
    - API to reveal a linked entity
