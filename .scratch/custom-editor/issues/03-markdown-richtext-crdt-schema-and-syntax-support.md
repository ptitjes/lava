# 03: Stage 2a — Rich Text (Markdown) Editor: MD Block & Span CRDT Schema and Standard Markdown Support

Type: grilling
Status: open
Blocked by: 01, 02

## Question

How should Stage 2 of the custom editor model Markdown blocks and inline spans in `RichText<MdBlock, MdSpan>` and support the full standard Markdown syntax?

Specifically:
1. **MD Block & Span CRDT Schema (`MdBlock` & `MdSpan`)**: How should the Markdown block attribute CRDT (`parents: List<MdBlockType>` / `wrappers: List<BlockWrapper>` with `WrapperId` and `type: MdBlockType` / `kind: BlockKind` from `BlockSchema.kt`) and inline span attribute CRDT (`style: MdSpanStyle` for `Bold`, `Italic`, `Underline`, `Strikethrough`, `InlineCode`, `Link`, etc.) be structured, merged (`Quilted.piece`), and assigned `ExpandBehavior` in `RichText<MdBlock, MdSpan>`?
2. **Full Standard Markdown Support & Compound Nesting**: How should the editor represent and render all standard Markdown constructs ([Basic Syntax](https://www.markdownguide.org/basic-syntax/) + GFM)—including headings (`H1`–`H6`), paragraphs, intra-block soft line breaks (`\n` without `BlockMarker`) vs block splits (`\n` + `BlockMarker`), code blocks, horizontal rules, blockquotes, callouts, tables, and **ordered/unordered/task list items containing multiple paragraphs or arbitrary nested blocks (`CodeBlock`, `Blockquote`, nested lists)** via `WrapperId` contiguous equivalence classes?
3. **Coalesced Block & Span Mutations**: How do structural edits (`splitBlock`, `joinBlock`, `updateBlock`, wrapper indentation/outdentation) and inline span edits (`addSpan`, `removeSpan`, `updateSpan`, toggling overlapping or partial styles) coalesce inside `RichText.edit { ... }` into atomic undo groups and minimal `Patch` emissions?
4. **Markdown Import/Export & Plain-Text Projection**: How should the Markdown parser and serializer convert between raw `.md` text and `RichText<MdBlock, MdSpan>` (for file import/export, clipboard Markdown copy/paste, and FTS5 indexing)?
