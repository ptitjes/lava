# Custom Block-Segmented Tiered B-Tree and Fugue Editor Specification Map

Label: `wayfinder:map`

## Destination

A comprehensive technical specification (`.scratch/custom-editor/spec.md`) and accompanying ADR updates (`docs/adr/0011-collaborative-rich-text-editor-component.md`) for Lava's custom, block-segmented, tiered B-Tree/Fugue-backed rich-text and Markdown-LD editor across `core` and `app/shared` (Desktop JVM, Android, iOS, and Web `wasmJs`), ready to hand off to implementation ticketing.

## Notes

- **Domain**: Local-first, peer-to-peer collaborative rich-text and Linked Data (MD-LD) document editing engine and Compose Multiplatform UI component.
- **Skills to consult**: `wayfinder`, `grilling`, `domain-modeling`, `kotlin-engineer`.
- **Authoritative references**:
  - [Research 06: Kotlin Multiplatform Markdown and Rich Text Editors, Linked Data Extensibility, and Custom Editor Architecture](../../docs/research/06-kotlin-markdown-and-rich-text-editors.md)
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
  - **Tier 1 (Causal Sequence Core)**: `DocumentSequence` in `core` upgrades from plain `TextCrdt` (`Fugue<Char>`) to `RichTextCrdt<LavaSpanPayload>` (`Fugue<RichTextItem>`), storing both inline formatting (`Bold`, `Italic`, `Underline`, `Strikethrough`, `InlineCode`, `Link`) and MD-LD semantic annotations (`Subject`, `Predicate`, `ClassAnnotation`) as paired zero-length CRDT anchors rather than a volatile in-memory span list.
  - **Block CRDT & Identity Model**: Blocks remain delimited by newline characters and Markdown structural prefixes inside the single document `RichTextCrdt` sequence (`Indexed Newline Delimiters`). Each virtualized block in `LazyColumn` derives its stable identity from the immutable `FugueId` of its preceding `\n` character (with a deterministic root sentinel ID for the first block), ensuring splitting or merging a block never shifts keys or invalidates layout caches of subsequent blocks.
  - **Tier 2 (Indexed Buffer Cache in `core`)**: Keep `kuilt-ext-rich-text` minimal and domain-agnostic; maintain the Augmented Metric B-Tree rope and reactive span interval index as a local editor projection cache in `core` (`io.github.ptitjes.lava.core.editor`), providing $O(\log N)$ character, line/block, entity offset, and active span queries.
  - **Tier 3 & 4 (Custom Text & Inlay Engine across all 4 CMP targets)**: Replace per-block `BasicTextField(TextFieldValue)` wrappers in `app/shared` with a custom Compose text and inlay node built on `PlatformTextInputModifierNode` and `TextMeasurer` across Desktop (JVM), Android, iOS, and Web (`wasmJs`). `Semantic Pill` inlays render inline without `\uFFFC` object replacement characters so visual character offsets never diverge from `Unicode Caret Index`.
  - **Unified Custom Text Cells for Tables & Code Blocks**: Reuse the custom text and inlay engine inside Markdown Table cells and multi-line Code Blocks with coordinated cross-block and cross-cell navigation and selection.

## Decisions so far

<!-- the index: one line per closed ticket, enough to judge relevance, then zoom the link for the detail the ticket holds -->

## Not yet specified

<!-- see "Fog of war": in-scope fog you can't ticket yet; graduates as the frontier advances -->

- Interactive Markdown Table structural editing UX (row/column insertion, deletion, column alignment, and `Tab`/`Shift+Tab` cell focus traversal) atop the unified custom text cells once block segmentation and custom text nodes are specified.
- Code Block syntax highlighting tokenization pipeline (incremental lexer integration with the Tier 2 B-Tree and custom `TextMeasurer` span projection) and in-block language selector UX.
- Caret- and inlay-anchored overlay positioning geometry (`PopupPositionProvider` anchored to custom `TextMeasurer` glyph bounding boxes and `Semantic Pill` inlay bounds) for the `Floating Formatting Toolbar`, `Slash Command Palette`, and `Quad Inspector` popover.
- Migration and cleanup plan for retiring legacy `BlockViews.kt` (`BasicTextField`), whole-document `BlockDecomposer.reconstructText` wipes, and `oldui` editor remnants, alongside deterministic TestBalloon simulation and Compose UI test verification harnesses.

## Out of scope

<!-- see "Out of scope": work ruled beyond the destination; closed, never graduates -->

- Wrapping or extending third-party Compose rich-text libraries (`richeditor-compose`, `compose-richtext`, `multiplatform-markdown-renderer`) or hybrid WebView/JS editors (ProseMirror, TipTap, Milkdown).
- Splitting a document into separate per-block `RichTextCrdt` instances or introducing structural tree CRDT nodes per paragraph.
- Embedding Lava-specific block semantics or UI layout caches inside `kuilt-ext-rich-text` (which remains a domain-agnostic Kuilt extension module).
- Infinite canvas (`lava:type:canvas`), binary media/image attachment rendering, or WYSIWYG drag-and-drop block reordering handles outside the core rich-text and MD-LD prose/table/code editor.
