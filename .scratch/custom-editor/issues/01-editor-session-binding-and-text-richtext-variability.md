# 01: Shared Editor Session Binding, Rope Projection, and Text vs RichText Variability

Type: grilling
Status: open
Blocked by: None

## Question

With `Document<S, R, E>`, `Text` (`TextRope`, `TextEditor`), and `RichText<Block, Span>` (`RichTextRope`, `RichTextEditor`) now implemented in `core` ([ADR 0019](../../../docs/adr/0019-rope-backed-document-and-transactional-editor-architecture.md)), how should `DocumentSession` and the shared UI editor foundation bind to `Document<S, R, E>` and abstract over the variability between `Text` and `RichText`?

Specifically:
1. **Session & Document Exposure**: How should `DocumentSessionManager` and `DocumentSession` expose `Document<S, R, E>` (whether `Text` or `RichText<Block, Span>`) and its reactive `rope: StateFlow<R>` to the Circuit presenter (`DocumentEditorPresenter`) so edits execute directly via `document.edit { ... }` without full-document `String` round-trips (`DocumentState.text` / `BlockDecomposer.reconstructText`)?
2. **Caret & Selection Representation Variability**: How should the editor represent local and remote caret/selection state across `Text` vs `RichText` (combining character `index: Int` / `Position(line, column)`, `BlockId` + block-local offset, `CaretBias` at span boundaries, and stable `FugueId` anchoring across concurrent remote patches)?
3. **Block Range & Styled Layout Variability**: How should the shared block rendering pipeline query `blocks`, `text(range)`, and styled runs so that both `Text` (e.g., pluggable syntax highlighting or search/match decorations over `TextRope`) and `RichText` (projecting `RichTextRope.spansIn(range)` onto block-local ranges) share the same virtualized layout engine?
4. **Toggled Edit and View Modes**: How should the shared editor state model the toggle between `Edit` mode and read-only `View` mode (preserving scroll position, block virtualization, selection/copying, and interactive affordances across mode switches)?
