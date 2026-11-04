# 02: Stage 1 — Pure Text Editor: Block Virtualization, Custom Input Node, IME, and Core Editing

Type: grilling
Status: resolved
Blocked by: 01

## Question

How should Stage 1 of the custom editor—a pure text editor backed by `Document<TextCrdt, TextRope, TextEditor>` (`Text`)—be architected across `core` and `app/shared`?

Specifically:
1. **Rope-Driven Block Virtualization & Layout Cache**: How does the pure text editor virtualize lines/blocks in `LazyColumn` directly from `TextRope.blocks` (`BlockRange` keyed by `BlockId`), measure text via `TextMeasurer` (with optional style spans such as syntax highlighting), and cache `TextLayoutResult` per `BlockId` so keystrokes in one block never re-measure unchanged blocks?
2. **Custom Text Input Node & Multiplatform IME Bridge**: How should the custom Compose modifier node (`PlatformTextInputModifierNode`, pointer hit-testing, custom caret and selection drawing) and local `IME Composition Buffer` work across Desktop (JVM), Android, iOS, and Web (`wasmJs`), ensuring uncommitted IME compositions overlay visually on the active block without mutating `Text` until commit?
3. **Keyboard Editing, Navigation, Selection & Clipboard**: How should standard keyboard editing, intra- and cross-block caret navigation (Left/Right/Up/Down with preferred X-coordinate memory, Home/End, word jumps), cross-block pointer drag & `Shift+Arrow` selection, Copy/Cut/Paste, and Undo/Redo (`Text.edit(coalesce = true)`, `undo()`, `redo()`) operate over `TextEditor`?
4. **Action Toolbar, Inline Action Bar & Edit/View Mode**: What actions and UI contracts belong in the pure text editor's top action toolbar (e.g., Undo, Redo, Edit/View mode toggle) and floating inline selection action bar (e.g., Copy, Cut, Paste, Select All), and how does View mode behave for pure text?

## Answer

### 1. Rope-Driven Block Virtualization & Generic `IncrementalLayoutCache` Across `core` and `app/shared`

- **Virtualized `LazyColumn` Over `TextRope.blocks` Keyed by `BlockId`**:
  - `BTreeBaseTextRope` lazily memoizes `val blocks: List<R>` per immutable rope snapshot while providing $O(1)$ `blockCount` and $O(\log N)$ `blockByIndex(blockIndex)` / `blockById(blockId)`.
  - The editor's `LazyColumn` virtualizes `items(items = rope.blocks, key = { block -> block.id })`, preserving stable Compose item identity per `BlockId` (`BlockId.HEAD` for the first block and `BlockId(newlineId)` for every subsequent block) across local typing, block splits/joins, undo/redo, and remote CRDT merges.
- **Generic `IncrementalLayoutCache<K, V>` in `core` + `TextLayoutResult` Cache in `app/shared`**:
  - Headless `core` defines a Compose-agnostic `IncrementalLayoutCache<K : Any, V : Any>` keyed by `BlockId`:
    ```kotlin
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
  - Compose `app/shared` instantiates `IncrementalLayoutCache<BlockLayoutKey, TextLayoutResult>` where `BlockLayoutKey` captures all inputs affecting glyph measurement for a single block:
    ```kotlin
    public data class BlockLayoutKey(
        val text: String,
        val styledRuns: BlockStyledRuns,
        val imeComposition: BlockImeOverlay?,
        val textStyle: TextStyle,
        val maxWidthPx: Int,
        val density: Density,
        val layoutDirection: LayoutDirection,
    )
    ```
  - During layout of a visible `BlockRange`, the block item slices `val blockText = rope.text(block.charRange)`, obtains `styledRuns` from `BlockStyleProvider<R, B>` (`PlainTextStyleProvider` by default in Stage 1, or an optional syntax/search highlighter), and calls `layoutCache.getOrPut(block.id, key) { textMeasurer.measure(...) }`. Keystrokes in Block $K$ change only Block $K$'s `BlockLayoutKey`; all other visible blocks hit the cache in $O(1)$ without re-running `TextMeasurer`.

### 2. Single Editor-Level Input Node, Custom Block Canvas, and Multiplatform IME Bridge

- **Single Editor-Level Input & Focus Topology**:
  - Rather than mounting a separate `BasicTextField` and `FocusRequester` inside each `LazyColumn` item, the editor mounts **one** focus target, hardware key handler, pointer selection gesture detector, and `PlatformTextInputModifierNode` (`EditorTextInputModifierNode`) on the outer editor viewport container wrapping the `LazyColumn`.
  - Each `LazyColumn` block item renders as a lightweight custom `Layout` / `Canvas` (`BlockTextCanvas`) that:
    1. Measures and draws its cached `TextLayoutResult` via `drawText(textLayoutResult)`.
    2. Draws block-local selection highlight paths (`textLayoutResult.getPathForRange(localSelStart, localSelEnd)`) when `selection` overlaps `block.charRange`.
    3. Draws custom background/border decorations from `BlockStyledRuns` and any active IME composition underline.
    4. Draws the blinking caret bar at `textLayoutResult.getCursorRect(localCaretOffset)` when `editorMode == EditorMode.Edit`, `selection.isCollapsed`, and the caret falls inside the block.
    5. Registers its `LayoutCoordinates` and `TextLayoutResult` in a viewport-scoped `VisibleBlockLayoutRegistry` (`blockId -> VisibleBlockLayout`) via `onGloballyPositioned` / `DisposableEffect`.
  - This single-node topology eliminates cross-block focus-hopping delays, race-prone `pendingLocalTexts` reconciliation, and IME session teardowns when arrowing, splitting, or joining across blocks.
- **Local Ephemeral `ImeCompositionState` & Multiplatform IME Bridge**:
  - Uncommitted IME state is held strictly in `TextEditorController` as:
    ```kotlin
    public data class ImeCompositionState(
        val blockId: BlockId,
        val offsetInBlock: Int,
        val anchor: CaretAnchor,
        val composingText: String,
        val compositionSelection: TextRange = TextRange(composingText.length),
    )
    ```
  - Across Desktop (JVM), Android, iOS, and Web (`wasmJs`), `EditorTextInputModifierNode` establishes a platform text input session when `editorMode == EditorMode.Edit` and the editor is focused:
    - **`SetComposingText` / `SetComposingRegion` / Dead Keys**: Updates `imeComposition` in local UI state only (zero CRDT operations). The active block's `BlockLayoutKey` splices `composingText` at `offsetInBlock` with an underline `SpanStyle` and shifts trailing block-local style ranges by `+composingText.length` for visual display, while reporting the composing cursor rect to the OS IME window via `VisibleBlockLayoutRegistry`.
    - **`CommitText` / `FinishComposingText`**: Clears `imeComposition` and atomically executes `document.edit(coalesce = true) { replace(targetRange, committedText) }`, advancing the caret to the end of the committed text.
    - **`DeleteSurroundingText` / `DeleteSurroundingTextInCodePoints`**: Translates the requested character/code-point counts around the current caret/selection into a document `IntRange` and executes `document.edit(coalesce = true) { delete(range) }`.
    - **Concurrent Remote Edits During Active IME**: When `document.rope` emits a remote patch while `imeComposition != null`, the controller resolves `imeComposition.anchor` against the new `TextRope` via `rope.resolveCaretAnchor(imeComposition.anchor)` and updates `(blockId, offsetInBlock)` without cancelling the platform IME session.

### 3. Keyboard Editing, Navigation, Selection & Clipboard Over `TextEditor`

- **Transactional Keyboard Editing & Undo/Redo**:
  - **Character Typing**: Printable characters execute `document.edit(coalesce = true) { replace(selection.range, text) }` (which inserts when `selection.isCollapsed` or replaces when non-empty), coalescing consecutive single-character edits within the 750ms window and breaking undo groups on whitespace/punctuation boundaries.
  - **Line / Block Split (`Enter` / `NumPadEnter`)**: Executes `document.edit(coalesce = false) { replace(selection.range, "\n") }`, creating a new block with `BlockId(newlineId)` and moving the caret to column `0` of the new block (`preferredX = null`).
  - **Backward / Forward Deletion (`Backspace` / `Delete` & Word/Line Deletions)**:
    - With a non-empty selection (`!selection.isCollapsed`), both `Backspace` and `Delete` delete `selection.range` in `document.edit(coalesce = false) { delete(selection.range) }` and collapse the caret to `selection.minIndex`.
    - With a collapsed caret, `Backspace` deletes the preceding grapheme cluster (or the block-splitting `'\n'` at `index - 1` when at column `0` of block $> 0$, joining the two blocks), and `Delete` deletes the following grapheme cluster (or the block-splitting `'\n'` at `index` when at the end of a block).
    - `Alt/Ctrl+Backspace` and `Alt/Ctrl+Delete` delete to the previous/next word boundary; `Cmd+Backspace` (macOS) deletes to the start of the visual line.
  - **Undo / Redo**: `Cmd/Ctrl+Z` calls `document.undo()` and `Cmd/Ctrl+Shift+Z` (or `Ctrl+Y`) calls `document.redo()`, resolving the post-undo/redo caret position from the updated rope snapshot.
- **Intra- and Cross-Block Caret Navigation with `preferredX` Memory**:
  - **Horizontal (`Left`, `Right`, `Home`, `End`, `Alt/Ctrl+Left/Right`, `Cmd+Left/Right`)**:
    - Moves across grapheme clusters, word boundaries (`TextLayoutResult.getWordBoundary`), or line boundaries (`TextLayoutResult.getLineStart` / `getLineEnd`), seamlessly stepping across the `\n` at `block.charRange.last + 1` between adjacent blocks and clearing `preferredX = null`.
    - Without `Shift`, collapses a non-empty selection to `minIndex` (`Left`) or `maxIndex` (`Right`); with `Shift`, extends `selection.focus` while keeping `selection.anchor` fixed.
  - **Vertical (`Up`, `Down`, `PageUp`, `PageDown`)**:
    - Maintains `preferredX: Float` (initialized from `textLayoutResult.getHorizontalPosition(localFocusOffset, usePrimaryDirection = true)` on the first vertical move and preserved across consecutive vertical moves).
    - When moving `Up` or `Down`: if the caret's current visual line within the block's `TextLayoutResult` has a previous/next visual soft-wrapped line in the same block, resolves `textLayoutResult.getOffsetForPosition(Offset(preferredX, targetLineCenterY))`; otherwise steps into `blockByIndex(blockIndex - 1)` (last visual line) or `blockByIndex(blockIndex + 1)` (first visual line).
    - If the target block is off-screen, `LazyListState` scrolls the target `blockIndex` into the viewport and resolves `preferredX` against its measured `TextLayoutResult` (using column-clamped fallback prior to measurement).
- **Pointer Hit-Testing, Multi-Click & Cross-Block Drag Selection**:
  - Viewport pointer events locate the target block in `VisibleBlockLayoutRegistry` by Y-coordinate (clamping to the top/bottom visible block when dragging outside the vertical bounds) and resolve the block-local character offset via `textLayoutResult.getOffsetForPosition(blockLocalOffset)`.
  - **Single click**: Places a collapsed caret (`anchor = focus = hitCaret`, `preferredX = null`).
  - **Double click**: Selects the word range at `hitOffset` via `textLayoutResult.getWordBoundary(localOffset)`.
  - **Triple click**: Selects the full block range (`block.charRange`).
  - **Drag / `Shift+Click`**: Keeps `selection.anchor` pinned at the initial press position (or existing anchor on `Shift+Click`) and updates `selection.focus` continuously across blocks, running a coroutine auto-scroll loop when the pointer is within `32.dp` of the top or bottom edge of the `LazyColumn` viewport.
- **Clipboard Operations (`Copy`, `Cut`, `Paste`, `Select All`)**:
  - **`Copy` (`Cmd/Ctrl+C`)**: Available in both `Edit` and `View` modes; when `!selection.isCollapsed`, writes `rope.text(selection.range)` to the platform clipboard.
  - **`Cut` (`Cmd/Ctrl+X`)**: Available in `Edit` mode; when `!selection.isCollapsed`, writes `rope.text(selection.range)` to the clipboard and runs `document.edit(coalesce = false) { delete(selection.range) }`.
  - **`Paste` (`Cmd/Ctrl+V`)**: Available in `Edit` mode; reads plain text from the clipboard, normalizes `\r\n` and `\r` line endings to `\n`, and runs `document.edit(coalesce = false) { replace(selection.range, normalizedText) }`, placing a collapsed caret at `selection.minIndex + normalizedText.length`.
  - **`Select All` (`Cmd/Ctrl+A`)**: Available in both `Edit` and `View` modes; sets `selection` to `0..rope.length`.

### 4. Action Toolbar, Inline Action Bar, and Edit/View Mode Contract

- **Extensible Top Action Toolbar (`EditorActionToolbar`)**:
  - Stage 1 provides a reusable top action toolbar bar bound to `TextEditorController` / `Document<S, R, E>` with:
    - **History Group**: `Undo` (`canUndo && mode == EditorMode.Edit`) and `Redo` (`canRedo && mode == EditorMode.Edit`).
    - **Extension Slot (`formattingActions: @Composable RowScope.() -> Unit = {}`)**: Empty in Stage 1 pure text; populated by Stage 2 (Markdown block/span style buttons) and Stage 3 (MD-LD semantic annotation actions) when `mode == EditorMode.Edit`.
    - **Mode Switcher & Trailing Slot**: `EditorMode` toggle (`Edit` vs `View`) alongside collaborator presence controls (`PresenceDensityToolbar`, `CollaboratorHeaderRoster`).
- **Caret/Selection-Anchored Floating Inline Action Bar (`EditorInlineActionBar`)**:
  - Positioned via a Compose `Popup` with a `PopupPositionProvider` anchored to the selection bounding box computed from `VisibleBlockLayoutRegistry` (`TextLayoutResult.getBoundingBox` / `getCursorRect` converted to root window coordinates, centered horizontally over the selection and floating `8.dp` above the top selection line, or `8.dp` below if clipped by the top edge of the viewport), appearing after a `150ms` selection-settle debounce (or on secondary-click / touch long-press at a collapsed caret).
  - **Stage 1 Actions in `Edit` Mode**: `Cut` (visible when `!selection.isCollapsed`), `Copy` (visible when `!selection.isCollapsed`), `Paste` (visible when clipboard has text), and `Select All` (when selection does not already cover `0..<rope.length`), plus an extensible `inlineFormattingActions: @Composable RowScope.() -> Unit = {}` slot for Stages 2 and 3.
  - **Stage 1 Actions in `View` Mode**: Strictly read-only—displays only `Copy` (when `!selection.isCollapsed`) and `Select All`.
- **`View` Mode Behavior in Stage 1**:
  - Retains the identical `LazyColumn` (keyed by `BlockId`), `LazyListState` scroll position, `IncrementalLayoutCache`, and `BlockTextCanvas` rendering pipeline.
  - Suppresses the blinking caret, detaches `EditorTextInputModifierNode` IME sessions, and ignores mutating keyboard/clipboard shortcuts (`Cut`, `Paste`, character typing, `Enter`, `Backspace`, `Delete`, `Undo`, `Redo`), while keeping pointer multi-click/drag selection, keyboard selection (`Shift+Arrow`, `Cmd/Ctrl+A`), and `Copy` (`Cmd/Ctrl+C` and inline bar) fully interactive.
