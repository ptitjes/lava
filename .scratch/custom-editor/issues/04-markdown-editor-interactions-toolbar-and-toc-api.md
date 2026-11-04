# 04: Stage 2b — Rich Text (Markdown) Editor: Enriched Editing, Action Toolbars, and TOC API

Type: grilling
Status: resolved
Blocked by: 02, 03

## Question

How should the Rich Text (Markdown) editor handle enriched keyboard interactions, formatting toolbars, and the heading Table of Contents (TOC) API?

Specifically:
1. **Enriched Structural Keyboard Editing**: What are the exact state transition rules on `Enter`, `Shift+Enter`, `Backspace`, `Delete`, `Tab`, and `Shift+Tab` across `MdBlock` types and `parents`/`wrappers` stacks (e.g., splitting a heading at the end into a paragraph, pressing `Enter` on an empty list/quote item to unwrap one level, pressing `Shift+Enter` to insert a continuation block sharing the same `ListItem` `WrapperId`, or rebinding trailing contiguous `WrapperId`s when splitting a multi-block list item)?
2. **Markdown Auto-Transforms & Shortcuts**: How should live Markdown prefix transforms (`# `, `- `, `1. `, `- [ ] `, `> `, `> [!NOTE]`, ```` ```lang ````, `---`) and inline delimiter transforms (`**bold**`, `*italic*`, `~~strike~~`, `` `code` ``, `[text](url)`) execute via `RichTextEditor` while supporting single-`Backspace` reversion to literal syntax?
3. **Enriched Action Toolbar, Inline Bar & Slash Commands**: What controls and state queries (`spansAt`, `spansIn`, `blockAt`) drive the enriched top action toolbar, floating inline selection bar, and `/` slash command palette in Edit mode, and how are links, code blocks, horizontal rules, callouts, and task checkboxes rendered in View mode?
4. **Table of Contents (TOC) & Reveal Heading API**: What is the exact API exposed by the Markdown document/editor to (a) reactively retrieve the hierarchical TOC (`List<TocEntry>` with `BlockId`, heading level, title text, and `charRange`), (b) resolve any character `index: Int` or `Position` to its active TOC heading entry, and (c) programmatically reveal and scroll to a heading (`revealHeading(blockId)`)?

## Answer

### 1. Enriched Structural Keyboard Editing & Multi-Block Wrapper Transitions

All structural keyboard transitions execute inside `document.edit(coalesce = false) { ... }` over `MdRichTextEditor` (`RichTextEditor<MdBlock, MdSpan>`):

- **`Enter` (`Key.Enter` / `Key.NumPadEnter` without modifiers)**:
  - **Non-Empty Selection (`!selection.isCollapsed`)**: First deletes `selection.range`, then applies the collapsed-caret `Enter` rule at `selection.minIndex`.
  - **Inside `BlockKind.CodeBlock`**:
    - Inserts a bare intra-block newline (`insert(index, "\n")`) without a `BlockMarker`, keeping all code lines inside the same `RichBlockRange<MdBlock>`, **unless** the caret is at the end of a trailing empty line (`\n\n` at the end of the `CodeBlock`), in which case `Enter` deletes the trailing `\n` and calls `splitBlock(index, BlockAttributes.paragraph(wrappers = block.attributes.wrappers))` to exit the `CodeBlock` while preserving outer wrappers.
  - **In an Empty Wrapped Block (`block.charRange.isEmpty()` and `block.attributes.wrappers.isNotEmpty()`)**:
    - **Unwrap One Inner Level**: Drops the innermost wrapper (`wrappers.dropLast(1)`) via `updateBlock(block.id, block.attributes.withWrappers(wrappers.dropLast(1)))` without inserting a newline.
    - If the dropped wrapper at depth `d = wrappers.lastIndex` had trailing contiguous continuation blocks sharing its `WrapperId`, invokes `WrapperProjection.rebindTrailingContiguousWrappers(...)` in the same transaction so any blocks after the unwrapped block start a fresh container equivalence class.
  - **In `BlockKind.Heading(level)`**:
    - **At End of Heading (`index == block.charRange.last + 1`)**: Splits into a new `BlockKind.Paragraph` inheriting the heading's `wrappers` (`splitBlock(index, BlockAttributes.paragraph(wrappers = block.attributes.wrappers))`).
    - **At Start of Heading (`index == block.charRange.first` and `!block.charRange.isEmpty()`)**: Inserts an empty `Paragraph` above by splitting at `index` with `block.attributes` and resetting the leading block `block.id` to `BlockKind.Paragraph`.
    - **In Middle of Heading**: Splits into a second `Heading(level)` with `block.attributes` (`splitBlock(index, block.attributes)`).
  - **In a Non-Empty Wrapped Block (`wrappers.isNotEmpty()`)**:
    - **Innermost Wrapper is `ListItem(id = w1, kind, checked, ordinal)`**:
      - Mints a fresh `WrapperId` (`w2 = WrapperId.random()`) for the innermost `ListItem` (resetting `checked = if (kind == BlockListKind.Task) false else null` and `ordinal = null`), keeps outer wrappers `0..<wrappers.lastIndex` unchanged, and calls `splitBlock(index, BlockAttributes.paragraph(wrappers = newWrappers))` to create a new sibling list item.
      - As built into `RichText.splitBlock` (`rebindTrailingContinuationBlocksOnSplit`), any contiguous trailing blocks that previously shared `w1` at that depth are automatically rebound to `w2` in the same transaction.
    - **Innermost Wrapper is `Blockquote(id = w1)` or `Callout(id = w1, kind)`**:
      - Calls `splitBlock(index, BlockAttributes.paragraph(wrappers = block.attributes.wrappers))`, preserving the exact same `WrapperId` (`w1`) so the new paragraph continues the same blockquote or callout container.
  - **In an Unwrapped `BlockKind.Paragraph`**:
    - Calls `splitBlock(index, BlockAttributes.DEFAULT)`.

- **`Mod+Enter` (`Cmd+Enter` on macOS / `Ctrl+Enter` on Desktop/Web/Android) — Multi-Block Container Continuation Split**:
  - Inside any block with `wrappers.isNotEmpty()` (such as a `ListItem`, `Blockquote`, or `Callout`), `Mod+Enter` calls `splitBlock(index, BlockAttributes.paragraph(wrappers = block.attributes.wrappers))`, preserving the **exact same `WrapperId` stack** (`wrappers`) on the newly created block.
  - Under `WrapperProjection`, the newly created block has `continuesContainerAt(d) == true` for all depths `0..wrappers.lastIndex`, creating a continuation paragraph (which can then be converted to a `CodeBlock`, nested `Blockquote`, `Callout`, or heading) inside the same `ListItem` without rendering a duplicate bullet, number, or task checkbox.
  - Inside a `CodeBlock`, `Mod+Enter` immediately exits the `CodeBlock` by splitting at `block.charRange.last + 1` into a `Paragraph` preserving `block.attributes.wrappers`.

- **`Shift+Enter` — Intra-Block Soft Line Break**:
  - Consistently inserts a bare `RichTextItem.Text('\n')` (`insert(index, "\n")`) **without** a trailing `BlockMarker` across all prose blocks (`Paragraph`, `Heading`, `ListItem`, `Blockquote`, `Callout`), creating a CommonMark soft line break inside the current `BlockRange`.

- **`Backspace` at Column `0` (`index == block.charRange.first` with `selection.isCollapsed`)**:
  1. **Immediate Post-Auto-Transform Reversion**: If `canRevertAutoTransform` is active at the current caret, calls `document.undo()` to restore the literal Markdown prefix or inline delimiters (see Section 2).
  2. **Reset Non-Paragraph `BlockKind`**: If `block.attributes.kind != BlockKind.Paragraph` (e.g., `Heading`, `CodeBlock`, `HorizontalRule`), converts the block in place to `BlockKind.Paragraph` (`updateBlock(block.id, block.attributes.withKind(BlockKind.Paragraph))`) while keeping its `wrappers`.
  3. **Unwrap Innermost Wrapper**: Otherwise, if `block.attributes.wrappers.isNotEmpty()`, removes the innermost wrapper (`wrappers.dropLast(1)`) via `updateBlock` and rebinds any trailing contiguous blocks sharing the removed wrapper's `WrapperId`.
  4. **Join with Preceding Block**: Otherwise, if `block.id != BlockId.HEAD` (`blockIndex > 0`):
     - If the preceding block is `BlockKind.HorizontalRule` (void block), deletes the preceding block's break (`joinBlock(block.id)` / updates attributes) so the horizontal rule is removed.
     - Otherwise calls `joinBlock(block.id)`, placing the caret at the join offset (the end of the preceding block's original `charRange`), while preserving all character `FugueId`s and inline spans from both merged blocks.

- **`Delete` at End of Block (`index == block.charRange.last + 1` with `selection.isCollapsed`)**:
  - If a next block `nextBlock = blockByIndex(blockIndex + 1)` exists:
    - If `nextBlock.attributes.kind == BlockKind.HorizontalRule`, deletes `nextBlock`.
    - Otherwise calls `joinBlock(nextBlock.id)`, merging `nextBlock`'s text and inline spans onto the end of the current block while keeping the current block's `BlockAttributes`.

- **`Tab` and `Shift+Tab` (Indentation & Outdentation)**:
  - **Inside `BlockKind.CodeBlock`**:
    - `Tab` inserts 4 spaces (`"    "`) at the caret (or indents every selected line in `selection.range` by 4 spaces); `Shift+Tab` removes up to 4 leading spaces from the current/selected line(s).
  - **Inside `ListItem` (when `wrappers.lastOrNull() is BlockWrapper.ListItem`)**:
    - **`Tab` (`indentBlock`)**: If the immediately preceding visible block `prevBlock` has a `ListItem` wrapper at depth `d = wrappers.lastIndex`, indents the current block (and any selected blocks) by inserting that parent `ListItem` wrapper at depth `d` and pushing a nested `ListItem(id = nestedId, kind = currentListItem.kind)` at depth `d + 1` (adopting `prevBlock.wrappers[d + 1].id` if `prevBlock` already has a matching `ListItem` at `d + 1`, or minting a new `WrapperId` otherwise).
    - **`Shift+Tab` (`outdentBlock`)**: Removes the innermost `ListItem` wrapper (or pops one nesting level), and rebinds any trailing contiguous blocks that shared the outdented wrapper's `WrapperId`.

### 2. Markdown Auto-Transforms & Shortcuts with Two-Step Native `Undo` Reversion

- **Two-Step Transactional Execution for Instant `Backspace` / `Undo` Reversion**:
  - Every live Markdown auto-transform executes as **two sequential transactions**:
    1. **Step 1 — Raw Trigger Character Insertion**: The triggering character (e.g., `' '`, `'*'`, `'_'`, `'~'`, `` '`' ``, `')'`, or `'-'`) is committed to `document.edit(coalesce = true) { insert(index, triggerChar) }` as a normal text edit, so the literal Markdown syntax exists in the CRDT and undo stack.
    2. **Step 2 — Atomic Structural/Span Transform**: `MarkdownAutoTransforms` inspects the active block's text and spans in `currentRope`. If a prefix or inline delimiter pattern matches at the new caret position, the controller immediately executes a second transaction `document.edit(coalesce = false) { ... }` (which flushes Step 1's typing group and records an isolated atomic `UndoGroup` for the transform) and sets a lightweight boolean flag `canRevertLastAutoTransform = true` in `RichTextEditorController` (cleared on any subsequent edit, selection change, or caret movement).
  - **Single-`Backspace` Reversion**:
    - When the user presses `Backspace` while `canRevertLastAutoTransform == true` (or presses `Cmd/Ctrl+Z`), the controller simply invokes `document.undo()` and clears `canRevertLastAutoTransform = false`.
    - Because Step 2 was recorded as an atomic `UndoGroup` (`DELETE_TEXT` + `UPDATE_BLOCK` / `SPLIT_BLOCK` / `FORMAT_SPAN`), `document.undo()` deterministically undeletes the stripped Markdown prefix/delimiters and reverts the block/span attributes back to Step 1's literal text state—with zero custom `AutoTransformRecord` side-tables or out-of-band state reconciliation.

- **Supported Block-Prefix Auto-Transforms (at the start of a `BlockKind.Paragraph`)**:
  - `# ` through `###### ` $\to$ deletes the `#... ` prefix and updates `kind` to `BlockKind.Heading(1..6)`.
  - `- `, `* `, `+ ` $\to$ deletes the prefix and appends `BlockWrapper.ListItem(id = inheritedOrNewId, kind = BlockListKind.Bullet)` to `wrappers` (inheriting the preceding block's `WrapperId` at that depth only if continuing a multi-block item; for sibling items, each `ListItem` block has its own `WrapperId`).
  - `1. ` (or `<N>. `) $\to$ deletes the prefix and appends `BlockWrapper.ListItem(kind = BlockListKind.Ordered, ordinal = N)` to `wrappers`.
  - `- [ ] `, `- [x] `, `- [X] ` $\to$ deletes the prefix and appends `BlockWrapper.ListItem(kind = BlockListKind.Task, checked = isChecked)` to `wrappers`.
  - `> ` $\to$ deletes `> ` and appends `BlockWrapper.Blockquote(id = inheritedFromPrevBlockOrNew)` to `wrappers` (sharing the preceding visible block's `Blockquote` `WrapperId` at the same depth if adjacent, so consecutive `> ` lines merge into the same blockquote container).
  - `> [!NOTE] `, `> [!TIP] `, `> [!INFO] `, `> [!WARNING] `, `> [!DANGER] ` (triggered on space or `Enter`) $\to$ deletes the prefix and appends `BlockWrapper.Callout(id = newId, kind = calloutKind)` to `wrappers`.
  - ```` ```lang ```` or `~~~lang` (triggered on space or `Enter`) $\to$ deletes the fence prefix and updates `kind` to `BlockKind.CodeBlock(language = lang)`.
  - `---`, `***`, `___` (when the third character is typed on an otherwise empty `Paragraph`) $\to$ deletes the 3 characters, sets the block to `BlockKind.HorizontalRule`, and calls `splitBlock` to place the caret in a fresh `BlockKind.Paragraph` below the divider.

- **Supported Inline-Delimiter Auto-Transforms (within the active block)**:
  - `**text**` or `__text__` $\to$ deletes the opening and closing 2-char delimiters and calls `addSpan(contentRange, MdSpan(MdSpanStyle.Bold), ExpandBehavior.Both)`, leaving the caret at `contentRange.last + 1` with `CaretBias.Left` (so subsequent typing does not stay bold unless desired, or `CaretBias.Left` outside the closed delimiter).
  - `*text*` or `_text_` $\to$ deletes the 1-char delimiters and adds `MdSpan(MdSpanStyle.Italic)` (`ExpandBehavior.Both`), with `CaretBias.Left` at the trailing edge.
  - `~~text~~` $\to$ deletes the `~~` delimiters and adds `MdSpan(MdSpanStyle.Strikethrough)` (`ExpandBehavior.Both`), with `CaretBias.Left` at the trailing edge.
  - `` `code` `` $\to$ deletes the backtick delimiters and adds `MdSpan(MdSpanStyle.InlineCode)` (`ExpandBehavior.None`).
  - `[label](url)` or `[label](url "title")` $\to$ deletes `[`, `](url...)` while preserving `label`, and calls `addSpan(labelRange, MdSpan(MdSpanStyle.Link(url, title)), ExpandBehavior.None)`.
  - *Span Hygiene Guard*: Opening delimiters inside an existing `MdSpanStyle.InlineCode` span or inside a `BlockKind.CodeBlock` never trigger inline auto-transforms.

- **Keyboard Accelerators (`RichTextShortcut`)**:
  - **Inline Marks**:
    - `Cmd/Ctrl+B`: `toggleStyle(selection.range, MdSpanStyle.Bold)` (or toggles pending typing bias/mark at collapsed caret).
    - `Cmd/Ctrl+I`: `toggleStyle(selection.range, MdSpanStyle.Italic)`.
    - `Cmd/Ctrl+U`: `toggleStyle(selection.range, MdSpanStyle.Underline)`.
    - `Cmd/Ctrl+Shift+X` (or `Cmd/Ctrl+Shift+S`): `toggleStyle(selection.range, MdSpanStyle.Strikethrough)`.
    - `Cmd/Ctrl+E`: `toggleStyle(selection.range, MdSpanStyle.InlineCode)`.
    - `Cmd/Ctrl+K`: Opens the inline Link URL editor popover over `selection.range` (or over the existing `Link` span at the caret).
    - `Cmd/Ctrl+\`: `clearFormatting(selection.range)` (removes all `MdSpan`s overlapping `selection.range`, trimming partial overlaps outside `selection.range`).
  - **Block & Wrapper Structure**:
    - `Cmd/Ctrl+Alt+0`: `setBlockKind(BlockKind.Paragraph)`.
    - `Cmd/Ctrl+Alt+1..6`: `toggleHeading(level = 1..6)`.
    - `Cmd/Ctrl+Shift+7`: `toggleListItem(BlockListKind.Ordered)`.
    - `Cmd/Ctrl+Shift+8`: `toggleListItem(BlockListKind.Bullet)`.
    - `Cmd/Ctrl+Shift+9`: `toggleListItem(BlockListKind.Task)`.
    - `Cmd/Ctrl+Shift+B` (or `Cmd/Ctrl+Shift+.`): `toggleQuoteWrapper()`.
    - `Cmd/Ctrl+Alt+C`: `toggleCodeBlock()`.

### 3. Enriched Action Toolbar, Inline Bar, Slash Command Palette, and View Mode

- **Reactive Toolbar State Queries (`ActiveMarkdownFormatState`)**:
  - Derived in $O(\log N + K)$ from the current `MdRichTextRope` snapshot and `EditorSelection`:
    - `activeBlock: RichBlockRange<MdBlock> = rope.blockAt(selection.focus.index)`
    - `overlappingBlocks: List<RichBlockRange<MdBlock>>` covering `selection.range`
    - `activeSpans: List<RichSpanRange<MdSpan>>`:
      - When `selection.isCollapsed`: `rope.spansAt(selection.focus.index)` filtered by `CaretBias`.
      - When `!selection.isCollapsed`: `rope.spansIn(selection.range)`.
    - Style active flags (`isBold`, `isItalic`, `isUnderline`, `isStrikethrough`, `isInlineCode`, `activeLink: RichSpanRange<MdSpan>?`) are `true` when the corresponding `MdSpanStyle` covers `selection.range` (or is active at the collapsed caret).

- **Enriched Top Action Toolbar (`EditorActionToolbar` Stage 2 Slot)**:
  - Populates the `formattingActions` slot (visible/enabled in `EditorMode.Edit`) with:
    1. **Block Kind Selector Dropdown**: Shows the current `activeBlock.attributes.kind` (`Paragraph`, `Heading 1`–`6`, `Code Block`, `Divider`) and dispatches `setBlockKind` / `toggleHeading`.
    2. **Inline Style Toggles**: `Bold`, `Italic`, `Underline`, `Strikethrough`, `InlineCode`, `Link` (opens link URL popover), and `Clear Formatting`.
    3. **Wrapper & List Toggles**: `Bullet List`, `Ordered List`, `Task List`, `Blockquote`, `Callout` (with flavor picker `Note`/`Tip`/`Info`/`Warning`/`Danger`), `Indent`, and `Outdent`.

- **Enriched Floating Inline Selection Bar (`EditorInlineActionBar` Stage 2 Slot)**:
  - When `!selection.isCollapsed` in `EditorMode.Edit`, populates `inlineFormattingActions` with one-click toggles for `Bold`, `Italic`, `Underline`, `Strikethrough`, `InlineCode`, `Link`, `Clear Formatting`, plus quick block toggles (`H1`, `H2`, `H3`, `Quote`, `Code`).
  - **Inline Link Popover**: Clicking `Link` (`Cmd/Ctrl+K`) or positioning the caret inside an existing `MdSpanStyle.Link` opens an anchored link popover displaying the `url` and optional `title` fields with **Apply** (`setLink` / `updateLink`), **Open Link**, and **Remove Link** (`removeLink`) actions.

- **Caret-Anchored `/` Slash Command Palette (`SlashCommandState`)**:
  - **Trigger**: Typing `/` at column `0` of a block or immediately after whitespace in `EditorMode.Edit` (outside `CodeBlock` and `InlineCode`) opens `SlashCommandMenuView` in a Compose `Popup` anchored via `PopupPositionProvider` to the `/` character's cursor rect in `VisibleBlockLayoutRegistry`.
  - **Query & Keyboard Navigation**:
    - Subsequent characters typed after `/` update `query = rope.text((triggerIndex + 1)..<caretIndex)` and filter `SlashCommandCatalog` items via fuzzy matching.
    - `Up` / `Down` arrows cycle `selectedIndex`; `Escape`, `Backspace` past `/`, or clicking outside dismisses the palette while leaving the typed text untouched.
    - `Enter` or `Tab` (or clicking an item) executes the selected `SlashAction` inside `document.edit(coalesce = false) { delete(triggerIndex..<caretIndex); applySlashAction(...) }`, atomically deleting the `/query` text and mutating `MdBlock` / `MdSpan`.
  - **Stage 2 Catalog Categories**:
    - *Basic Blocks*: `Paragraph`, `Heading 1`–`6`, `Horizontal Rule`.
    - *Lists*: `Bullet List`, `Numbered List`, `Task List`.
    - *Containers & Code*: `Blockquote`, `Callout (Note, Tip, Info, Warning, Danger)`, `Code Block`.
    - *(Stage 3 extends `SlashCommandCatalog` with Linked Data semantic pill commands.)*

- **Interactive Block Chrome & `Edit` vs `View` Mode Rendering**:
  - **Task List Checkboxes (`BlockListKind.Task`)**:
    - In `EditorMode.Edit`: Clicking the checkbox in the block's left gutter executes `document.edit(coalesce = false) { toggleTaskChecked(block.id) }`.
    - In `EditorMode.View`: Strictly read-only (checkbox is non-interactive, displaying its current `checked` state).
  - **Code Blocks (`BlockKind.CodeBlock`)**:
    - Rendered with a monospace surface container and a top header bar showing the language badge and a **Copy Code** button (`rope.text(block.charRange)` to clipboard).
    - In `EditorMode.Edit`: Clicking the language badge opens an inline language selector that updates `BlockKind.CodeBlock(language)` via `updateBlock`.
    - In `EditorMode.View`: The language badge is a static label, while the **Copy Code** button and text selection remain active.
  - **Links (`MdSpanStyle.Link`)**:
    - In `EditorMode.Edit`: Single click places the caret inside the link text (and shows the link edit/open popover); `Ctrl+Click` (or `Cmd+Click` on macOS) navigates to `link.url`.
    - In `EditorMode.View`: Direct single click on the link span navigates immediately to `link.url` (with pointer hand cursor on hover).
  - **Horizontal Rules & Callouts**:
    - `BlockKind.HorizontalRule` renders as a full-width horizontal divider line (selectable/deletable in `Edit` mode, static divider in `View` mode).
    - `BlockWrapper.Callout` renders with its themed semantic accent border, background tint, and flavor header (`Note`, `Tip`, `Info`, `Warning`, `Danger`); in `Edit` mode clicking the flavor badge allows switching `BlockCalloutKind`.

### 4. Table of Contents (TOC) & Reveal Heading API

- **Headless TOC Models & `MdRichTextRope` Extensions in `core`**:
  - Defined in `core/src/format/markdown/MarkdownToc.kt`:
    ```kotlin
    @Serializable
    public data class TocEntry(
        public val blockId: BlockId,
        public val blockIndex: Int,
        public val level: Int,
        public val title: String,
        public val slug: String,
        public val charRange: IntRange,
        public val lineRange: IntRange,
    )

    @Serializable
    public data class TocNode(
        public val entry: TocEntry,
        public val children: List<TocNode> = emptyList(),
    )
    ```
  - **Extracting the TOC (`MdRichTextRope.toc()` and `MdRichTextRope.tocTree()`)**:
    - `public fun RichTextRope<BlockAttributes, *>.toc(): List<TocEntry>`:
      - Scans `blocks` for every `RichBlockRange<BlockAttributes>` where `block.attributes.kind is BlockKind.Heading`.
      - Extracts `title = text(block.charRange).trim()`, computes the CommonMark URL slug via `slugify(title)` with deterministic duplicate disambiguation (`slug`, `slug-1`, `slug-2`, matching `FragmentResolver`), and returns the ordered flat `List<TocEntry>`.
    - `public fun RichTextRope<BlockAttributes, *>.tocTree(): List<TocNode>`:
      - Folds the flat `toc()` list into a hierarchical tree nested by heading `level` (`1..6`), suitable for tree-structured outline views.
  - **Resolving Any Character Index or `Position` to its Active TOC Entry**:
    - `public fun RichTextRope<BlockAttributes, *>.activeTocEntryAt(index: Int): TocEntry?`
    - `public fun RichTextRope<BlockAttributes, *>.activeTocEntryAt(position: Position): TocEntry? = activeTocEntryAt(positionToIndex(position))`
    - Returns the last `TocEntry` whose `charRange.first <= index.coerceIn(0, length)` (via binary search over `toc()`), or `null` if `index` precedes the first heading in the document.
    - Also exposes `public fun RichTextRope<BlockAttributes, *>.tocEntryBySlug(slug: String): TocEntry?` and `public fun RichTextRope<BlockAttributes, *>.tocEntryByBlockId(blockId: BlockId): TocEntry?`.

- **Reactive Editor & Session TOC State + `revealHeading` API**:
  - **`RichTextEditorController` Reactive TOC Properties**:
    - Exposes `val toc: StateFlow<List<TocEntry>>` (and `val tocTree: StateFlow<List<TocNode>>`), derived reactively from `document.rope`.
    - Exposes `val activeTocEntry: StateFlow<TocEntry?>`, derived from `(document.rope, selection.focus.index)` via `rope.activeTocEntryAt(selection.focus.index)` (or from the top visible block in `LazyListState` when scrolling in `EditorMode.View`).
  - **Programmatic Heading Reveal (`revealHeading`)**:
    - `public suspend fun revealHeading(blockId: BlockId): Boolean`
    - `public suspend fun revealHeadingBySlug(slug: String): Boolean`
    - Looks up `val targetBlock = document.currentRope.blockById(blockId) ?: return false`:
      1. Scrolls the editor's `LazyListState` so `targetBlock.blockIndex` is positioned near the top of the viewport (`animateScrollToItem(targetBlock.blockIndex)`).
      2. In `EditorMode.Edit`, places a collapsed caret at the start of the heading (`targetBlock.charRange.first`, `CaretBias.Right`).
      3. Triggers the block focus highlight pulse (`jumpTargetBlockId = blockId`, `focusPulseTimestamp = clock()`) so the revealed heading visually pulses in both `Edit` and `View` modes.
      4. Updates the Workbench `SecondaryInspectorPanel` (`InspectorTab.OUTLINE`) so clicking any `TocEntry` in the Outline tab invokes `revealHeading(entry.blockId)` and highlights the active section as the user types or scrolls.
