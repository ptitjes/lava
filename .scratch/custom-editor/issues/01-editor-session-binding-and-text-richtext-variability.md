# 01: Shared Editor Session Binding, Rope Projection, and Text vs RichText Variability

Type: grilling
Status: resolved
Blocked by: None

## Question

With `Document<S, R, E>`, `Text` (`TextRope`, `TextEditor`), and `RichText<Block, Span>` (`RichTextRope`, `RichTextEditor`) now implemented in `core` ([ADR 0019](../../../docs/adr/0019-rope-backed-document-and-transactional-editor-architecture.md)), how should `DocumentSession` and the shared UI editor foundation bind to `Document<S, R, E>` and abstract over the variability between `Text` and `RichText`?

Specifically:
1. **Session & Document Exposure**: How should `DocumentSessionManager` and `DocumentSession` expose `Document<S, R, E>` (whether `Text` or `RichText<Block, Span>`) and its reactive `rope: StateFlow<R>` to the Circuit presenter (`DocumentEditorPresenter`) so edits execute directly via `document.edit { ... }` without full-document `String` round-trips (`DocumentState.text` / `BlockDecomposer.reconstructText`)?
2. **Caret & Selection Representation Variability**: How should the editor represent local and remote caret/selection state across `Text` vs `RichText` (combining character `index: Int` / `Position(line, column)`, `BlockId` + block-local offset, `CaretBias` at span boundaries, and stable `FugueId` anchoring across concurrent remote patches)?
3. **Block Range & Styled Layout Variability**: How should the shared block rendering pipeline query `blocks`, `text(range)`, and styled runs so that both `Text` (e.g., pluggable syntax highlighting or search/match decorations over `TextRope`) and `RichText` (projecting `RichTextRope.spansIn(range)` onto block-local ranges) share the same virtualized layout engine?
4. **Toggled Edit and View Modes**: How should the shared editor state model the toggle between `Edit` mode and read-only `View` mode (preserving scroll position, block virtualization, selection/copying, and interactive affordances across mode switches)?

## Answer

### 1. Generic `DocumentSession<S, R, E>` & Decoupled `Document<S, R, E>` Editor Binding

- **Generic Session Parameterization**:
  - `DocumentSession<S : DocumentCrdt<S>, out R : TextRope, E>` is parameterized over `Document<S, R, E>`, exposing `val document: Document<S, R, E>` and `val rope: StateFlow<R> get() = document.rope`.
  - Typealiases provide ergonomic specialization across stages:
    - `typealias TextDocumentSession = DocumentSession<TextCrdt, TextRope, TextEditor>`
    - `typealias RichTextDocumentSession<Block, Span> = DocumentSession<RichTextCrdt<Block, Span>, RichTextRope<Block, Span>, RichTextEditor<Block, Span>>`
- **Maximum Reusability via Direct `Document<S, R, E>` Binding + Passive Session Observation**:
  - The reusable UI editor controller and Compose components bind directly to `Document<S, R, E>` (observing `document.rope: StateFlow<R>` and executing mutations via `document.edit(coalesce = true) { ... }`, `document.undo()`, and `document.redo()`). This decouples the editor UI from `DocumentSessionManager` and `DocumentRepository`, allowing standalone instantiation over any in-memory `Text` or `RichText` instance in tests, previews, or embedded views.
  - `DocumentSession<S, R, E>` passively observes `document.rope` and `document.mutations` inside `sessionScope` to update session metadata (`title`, `lamportClock`, `canUndo`, `canRedo`, `isLoaded`), persist state to `DurableStore`, and emit `DocumentChangeEvent.ContentChanged`—while also exposing a convenience `session.edit(coalesce = true) { ... }` wrapper that delegates to `document.edit(coalesce) { ... }`.
  - Full-document `String` round-trips (`BlockDecomposer.reconstructText` and `DocumentRepository.replaceText`) and the legacy `DocumentRepository.documentSpans` side-table are eliminated from the editing hot path.

### 2. Caret & Selection Representation and `FugueId` Anchoring

- **Primary Coordinate Model (Rope-Derived from `index: Int` + `CaretBias`)**:
  - Local caret and selection state use visible character `index: Int` (`0..rope.length`) paired with `CaretBias` (`Left` or `Right`, defaulting to `CaretBias.Right`) as the primary coordinate:
    ```kotlin
    @Serializable
    public data class CaretAnchor(
        val entityId: FugueId,
        val bias: CaretBias = CaretBias.Right,
    )

    public data class CaretPosition(
        val index: Int,
        val bias: CaretBias = CaretBias.Right,
        val anchor: CaretAnchor? = null,
    )

    public data class EditorSelection(
        val anchor: CaretPosition,
        val focus: CaretPosition,
        val preferredX: Float? = null,
    ) {
        val isCollapsed: Boolean get() = anchor.index == focus.index
        val minIndex: Int get() = minOf(anchor.index, focus.index)
        val maxIndex: Int get() = maxOf(anchor.index, focus.index)
        val range: IntRange get() = minIndex..<maxIndex
    }
    ```
  - Line/column `Position(line, column)` and block-local coordinates `(blockId: BlockId, offsetInBlock: Int)` are derived in $O(\log N)$ from the active `R : TextRope` snapshot via `rope.indexToPosition(index)` and `rope.blockAt(index)`.
  - **Variability Between `Text` and `RichText`**:
    - In `Text` (`TextRope`), there are no inline span anchors and every `\n` splits a block (`blockIndex == line`), so `CaretBias` is a no-op.
    - In `RichText` (`RichTextRope<Block, Span>`), `CaretBias` governs `RichTextEditor.insert(index, text, bias)` and `resolveInsertEntityIndex(index, bias)` at inline span boundaries (`ExpandBehavior`), and a single block may span multiple lines (`block.lineRange`) when bare intra-block `\n` characters exist.
- **Public `FugueId` Caret Anchoring on `TextRope` Across Remote Edits**:
  - `TextRope` exposes $O(\log N)$ caret anchor resolution methods:
    ```kotlin
    public fun caretAnchorAt(index: Int, bias: CaretBias = CaretBias.Right): CaretAnchor
    public fun resolveCaretAnchor(anchor: CaretAnchor): Int
    ```
  - Whenever `document.rope` emits a new snapshot following a remote CRDT merge, causal compaction, or undo/redo, the editor resolves `selection.anchor.anchor` and `selection.focus.anchor` against the new `R` snapshot to keep the local caret and selection pinned to the exact logical text position without character-offset drift.
  - `PresenceChannel` (`CursorPosition` and `SelectionRange`) includes optional `CaretAnchor` fields so remote peer carets and selections also resolve via `rope.resolveCaretAnchor(...)` in $O(\log N)$ without drifting during concurrent typing.

### 3. Shared Virtualized Block Styling Pipeline (`BlockStyleProvider`)

- **Pluggable `BlockStyleProvider<in R : TextRope, in B : BlockRange>`**:
  - Both `Text` and `RichText` share the same virtualized `LazyColumn` block layout engine keyed by stable `BlockId` (`block.id`).
  - Variability in block styling and inline runs is abstracted through `BlockStyleProvider<in R : TextRope, in B : BlockRange>`:
    - Given `(rope: R, block: B)`, the provider produces block-local styled runs (`AnnotatedString` `SpanStyle`s, custom draw decorations such as code/pill backgrounds, and block wrapper chrome).
    - **Stage 1 (`Text`)**: Uses `PlainTextStyleProvider` by default, or an optional syntax/search highlighter implementing `BlockStyleProvider<TextRope, BlockRange>` over `rope.text(block.charRange)`.
    - **Stages 2 & 3 (`RichText<Block, Span>`)**: Uses `RichTextBlockStyleProvider`, which queries `rope.spansIn(block.charRange)` in $O(\log N + K)`, clamps each `RichSpanRange<Span>` to block-local coordinates `(span.start - block.charRange.first)..<(span.end - block.charRange.first)`, and combines them with `block.attributes` (`BlockKind` + `WrapperProjection`).
- **`BlockId`-Keyed `IncrementalTextLayoutCache`**:
  - `IncrementalTextLayoutCache` is keyed by `BlockId` and caches the measured Compose `TextLayoutResult` per `(BlockId, BlockLayoutKey(blockText, blockAttributes, blockSpans, imeComposition, constraints, typography))`, guaranteeing $O(1)$ layout reuse for all untouched blocks on every keystroke.

### 4. Toggled Edit and View Modes (`EditorMode`)

- **Shared Virtualized Layout & Scroll State**:
  - The shared editor state models `enum class EditorMode { Edit, View }`.
  - Toggling between `Edit` and `View` mode retains the exact same virtualized `LazyColumn` (keyed by `BlockId`), `LazyListState`, and `IncrementalTextLayoutCache`, preserving scroll position and cached `TextLayoutResult` instances without remounting or re-measuring blocks.
- **Read-Only Selection & Navigation Affordances in `View` Mode**:
  - In `View` mode, the blinking caret is hidden and all mutating actions (`PlatformTextInputModifierNode` IME sessions, character insertion/deletion, structural keybindings, slash commands, and formatting mutation toolbars) are disabled.
  - Cross-block pointer drag selection, keyboard selection (`Shift+Arrow`, `Cmd/Ctrl+A`), and clipboard `Copy` (`Cmd/Ctrl+C` and the floating inline Copy action bar) remain active in `View` mode.
  - Interactive inline and block affordances switch from edit behavior to read-only behavior (e.g., direct click on Markdown links or MD-LD semantic pills navigates immediately in `View` mode, whereas `Edit` mode places the caret on click and navigates on `Ctrl+Click` / `Cmd+Click`).
