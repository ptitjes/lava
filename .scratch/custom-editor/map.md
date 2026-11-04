# Custom Block-Segmented Rope-Backed Text, Markdown, and MD-LD Editor Specification Map

Label: `wayfinder:map`

## Destination

A comprehensive technical specification (`.scratch/custom-editor/spec.md`) and accompanying ADR updates (`docs/adr/0011-collaborative-rich-text-editor-component.md`) for Lava's custom, rope-backed collaborative editor across `core` and `app/shared` (Desktop JVM, Android, iOS, and Web `wasmJs`), structured in three progressive stages—(1) Pure Text Editor, (2) Rich Text (Markdown) Editor, and (3) MD-LD Text Editor—built on top of the resolved `Document<S, R, E>`, `Text` / `TextRope`, and `RichText<Block, Span>` / `RichTextRope` architecture ([ADR 0019](../../docs/adr/0019-rope-backed-document-and-transactional-editor-architecture.md)), ready to hand off to implementation ticketing.

## Notes

- **Domain**: Local-first, peer-to-peer collaborative plain-text, rich-text (Markdown), and Linked Data (MD-LD) document editing engine and Compose Multiplatform UI component.
- **Skills to consult**: `wayfinder`, `grilling`, `domain-modeling`, `kotlin-engineer`.
- **Authoritative references**:
  - [Custom Editor Plan & Notes](notes.md)
  - [ADR 0019: Rope-Backed Document and Transactional Editor Architecture](../../docs/adr/0019-rope-backed-document-and-transactional-editor-architecture.md)
  - [Research 06: Kotlin Multiplatform Markdown and Rich Text Editors, Linked Data Extensibility, and Custom Editor Architecture](../../docs/research/06-kotlin-markdown-and-rich-text-editors.md)
  - [Research 07: Block-Level and Compound Constructs in Rich-Text CRDTs](../../docs/research/07-block-and-compound-constructs-in-rich-text-crdts.md)
  - [Research 01: MD-LD and Rich Text CRDTs](../../docs/research/01-mdld-and-rich-text-crdts.md)
  - [Research 05: Collaborative Undo/Redo and Style Spans](../../docs/research/05-collaborative-undo-redo-and-style-spans.md)
  - [ADR 0006: Collaborative Rich Text Undo/Redo Model](../../docs/adr/0006-collaborative-rich-text-undo-redo-model.md)
  - [ADR 0007: Kuilt Extension Modules and Dual-CRDT Extensibility](../../docs/adr/0007-kuilt-extension-modules-and-rich-text-extensibility.md)
  - [ADR 0008: UI Architecture, Circuit Presentation, and Reactive CRDT State Binding](../../docs/adr/0008-ui-architecture-circuit-and-crdt-state-binding.md)
  - [ADR 0011: Collaborative Rich-Text Editor Component and Interaction Model](../../docs/adr/0011-collaborative-rich-text-editor-component.md)
  - [ADR 0012: Collaborative Presence, Remote Carets, and Multi-Peer Awareness UX](../../docs/adr/0012-collaborative-presence-and-multi-peer-awareness.md)
  - [CRDT & Architecture Guidelines](../../docs/agents/crdt-engineering.md)
  - [UI Components & Circuit Guidelines](../../docs/agents/ui-components.md)
  - [Domain Vocabulary (`CONTEXT.md`)](../../CONTEXT.md)
- **Standing architectural decisions & preferences**:
  - **Resolved CRDT & Unified B-Tree Rope Foundation ([ADR 0019](../../docs/adr/0019-rope-backed-document-and-transactional-editor-architecture.md))**:
    - `UndoableFugue<V>` maintains a single `baseSequence: Fugue<V>` + `deletions: ReversibleDeletions<FugueId>` (no duplicate `activeSequence`). `TextCrdt` and `RichTextCrdt<Block : Quilted<Block>, Span : Quilted<Span>>` operate purely on `entityIndex: Int`, `FugueId`, `BlockId`, and `SpanId`.
    - Every `\n` gets `BlockId(newlineId)` with `BlockId.HEAD = BlockId(FugueId.HEAD)` for the first block. In `RichTextCrdt`, block-splitting `\n` characters are immediately followed by `RichTextItem.BlockMarker`, whereas bare `\n` characters represent intra-block line breaks.
    - Compound block wrappers (`Blockquote`, `Callout`, `ListItem`) carry a `WrapperId` evaluated by the **contiguous equivalence-class rule** (`WrapperProjection`), allowing multi-paragraph and multi-block list items/blockquotes/callouts without foreign-key pointer corruption.
    - `Document<S, R, E>` (`Text` and `RichText<Block, Span>`) maintains an in-memory persistent `MetricBTree` rope (`BTreeTextRope` / `BTreeRichTextRope`), exposing `rope: StateFlow<R>`, `currentRope: R`, `Position(line, column)` and character `index: Int` queries (`blocks`, `blockById`, `blockAt`, `text(range)`, `spansIn(range)`), and transactional `edit(coalesce = true) { ... }`.
  - **Session-Driven Reactive Editor Binding**:
    - `DocumentSessionManager` provides a `DocumentSession` that directly exposes `Document<S, R, E>` and its reactive `rope: StateFlow<R>`, eliminating full-document `String` round-trips (`BlockDecomposer.reconstructText`).
    - The editor architecture cleanly separates shared rope/block virtualization from the variability between `Text` and `RichText` (caret position representation and styled/highlighted block layout).
  - **Three-Stage Custom Editor Progression**:
    1. **Stage 1 — Pure Text Editor (`Text` / `TextRope` / `TextEditor`)**: Block virtualization over the augmented `MetricBTree` rope (`BlockId`), custom Compose text input (`PlatformTextInputModifierNode` + `TextMeasurer` + local IME composition buffer), full keyboard editing, navigation, and selection, undo/redo, copy/paste, action toolbar & inline action bar, and toggled edit/view modes.
    2. **Stage 2 — Rich Text (Markdown) Editor (`RichText<MdBlock, MdSpan>` / `RichTextRope` / `RichTextEditor`)**: `BlockId` & `SpanId`, MD block CRDT (`parents: List<MdBlockType>`, `type: MdBlockType`) and MD span CRDT (`style: MdSpanStyle`), coalesced block and span changes, enriched keyboard editing and action toolbar, full support for standard Markdown (including multi-paragraph / arbitrary blocks inside list items), and TOC API (retrieve TOC, resolve index to TOC position, reveal headings).
    3. **Stage 3 — MD-LD Text Editor**: Linked Data CRDT additions to blocks and spans, zero-offset Semantic Pill rendering, enriched editing with completion based on local (`QuadStoreProjection`) and external known entities, `Ctrl+Click` (or `Cmd+Click`) semantic link navigation in edit mode and direct click in view mode, and API to reveal a linked entity.

## Decisions so far

<!-- the index: one line per closed ticket, enough to judge relevance, then zoom the link for the detail the ticket holds -->

- [ADR 0019: Rope-Backed Document and Transactional Editor Architecture](../../docs/adr/0019-rope-backed-document-and-transactional-editor-architecture.md): Resolved and implemented single-sequence `UndoableFugue`, entity-index `TextCrdt` & `RichTextCrdt<Block, Span>` with `BlockId`/`BlockMarker`/`WrapperId`, persistent `MetricBTree` ropes (`TextRope`, `RichTextRope`), and transactional `Document<S, R, E>` (`Text`, `RichText`).

## Not yet specified

<!-- see "Fog of war": in-scope fog you can't ticket yet; graduates as the frontier advances -->

- Interactive Markdown Table structural editing UX (row/column insertion, deletion, column alignment, and `Tab`/`Shift+Tab` cell focus traversal) and embedded `TableCrdt` coordination once Stage 2 Markdown block/span editing is specified.
- Code Block syntax highlighting tokenization pipeline (incremental lexer integration with the `TextRope` / `RichTextRope` style provider and custom `TextMeasurer` span projection) and in-block language selector UX.
- Caret- and inlay-anchored overlay positioning geometry (`PopupPositionProvider` anchored to custom `TextMeasurer` glyph bounding boxes and `Semantic Pill` inlay bounds) for the inline action bar, slash command palette, entity completion menu, and Quad Inspector popover.
- Migration and cleanup plan for retiring legacy `BlockViews.kt` (`BasicTextField`), whole-document `BlockDecomposer.reconstructText` wipes, and `DocumentRepository.documentSpans` in-memory span side-tables, alongside deterministic TestBalloon and Compose UI test verification harnesses.

## Out of scope

<!-- see "Out of scope": work ruled beyond the destination; closed, never graduates -->

- Wrapping or extending third-party Compose rich-text libraries (`richeditor-compose`, `compose-richtext`, `multiplatform-markdown-renderer`) or hybrid WebView/JS editors (ProseMirror, TipTap, Milkdown).
- Splitting a prose document into separate per-block `RichTextCrdt` instances or introducing structural tree CRDT nodes per paragraph.
- Infinite canvas (`lava:type:canvas`), binary media/image attachment rendering, or WYSIWYG drag-and-drop block reordering handles outside the core text, Markdown, and MD-LD editor.
