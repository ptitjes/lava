# 03: Stage 2a — Rich Text (Markdown) Editor: MD Block & Span CRDT Schema and Standard Markdown Support

Type: grilling
Status: resolved
Blocked by: 01, 02

## Question

How should Stage 2 of the custom editor model Markdown blocks and inline spans in `RichText<MdBlock, MdSpan>` and support the full standard Markdown syntax?

Specifically:
1. **MD Block & Span CRDT Schema (`MdBlock` & `MdSpan`)**: How should the Markdown block attribute CRDT (`parents: List<MdBlockType>` / `wrappers: List<BlockWrapper>` with `WrapperId` and `type: MdBlockType` / `kind: BlockKind` from `BlockSchema.kt`) and inline span attribute CRDT (`style: MdSpanStyle` for `Bold`, `Italic`, `Underline`, `Strikethrough`, `InlineCode`, `Link`, etc.) be structured, merged (`Quilted.piece`), and assigned `ExpandBehavior` in `RichText<MdBlock, MdSpan>`?
2. **Full Standard Markdown Support & Compound Nesting**: How should the editor represent and render all standard Markdown constructs ([Basic Syntax](https://www.markdownguide.org/basic-syntax/) + GFM)—including headings (`H1`–`H6`), paragraphs, intra-block soft line breaks (`\n` without `BlockMarker`) vs block splits (`\n` + `BlockMarker`), code blocks, horizontal rules, blockquotes, callouts, tables, and **ordered/unordered/task list items containing multiple paragraphs or arbitrary nested blocks (`CodeBlock`, `Blockquote`, nested lists)** via `WrapperId` contiguous equivalence classes?
3. **Coalesced Block & Span Mutations**: How do structural edits (`splitBlock`, `joinBlock`, `updateBlock`, wrapper indentation/outdentation) and inline span edits (`addSpan`, `removeSpan`, `updateSpan`, toggling overlapping or partial styles) coalesce inside `RichText.edit { ... }` into atomic undo groups and minimal `Patch` emissions?
4. **Markdown Import/Export & Plain-Text Projection**: How should the Markdown parser and serializer convert between raw `.md` text and `RichText<MdBlock, MdSpan>` (for file import/export, clipboard Markdown copy/paste, and FTS5 indexing)?

## Answer

### 1. MD Block & Span CRDT Schema (`MdBlock` & `MdSpan`)

- **Reusing `BlockAttributes` Directly as `MdBlock`**:
  - Stage 2 uses `BlockAttributes` from `core/src/crdt/block/BlockSchema.kt` directly as the block attribute CRDT (`typealias MdBlock = BlockAttributes`), combining:
    - `kindRegister: LWWRegister<BlockKind>` (`Paragraph`, `Heading(level: 1..6)`, `CodeBlock(language: String)`, `HorizontalRule`, `Embed(embedId, kind)`).
    - `wrappersRegister: LWWRegister<List<BlockWrapper>>` ordered from outermost (`depth = 0`) to innermost (`Blockquote(id: WrapperId)`, `Callout(id: WrapperId, kind: BlockCalloutKind)`, `ListItem(id: WrapperId, kind: BlockListKind, checked: Boolean?, ordinal: Int?)`).
  - Concurrent changes to a block's leaf `BlockKind` and its ancestor `wrappers` stack merge independently via `LWWRegister.piece` inside `BlockAttributes.piece`, and the model is structured so Stage 3 (MD-LD) can extend or compose block attributes with Linked Data subject/type metadata.
- **Single-Style Per `SpanId` (`MdSpan` & `MdSpanStyle`)**:
  - Each inline formatting span (`SpanId`) in `RichText<MdBlock, MdSpan>` represents a **single** formatting mark whose payload is wrapped in an `LWWRegister<MdSpanStyle>`:
    ```kotlin
    @Serializable
    public sealed interface MdSpanStyle {
        @Serializable public data object Bold : MdSpanStyle
        @Serializable public data object Italic : MdSpanStyle
        @Serializable public data object Underline : MdSpanStyle
        @Serializable public data object Strikethrough : MdSpanStyle
        @Serializable public data object InlineCode : MdSpanStyle
        @Serializable public data class Link(
            public val url: String,
            public val title: String = "",
        ) : MdSpanStyle

        public val defaultExpandBehavior: ExpandBehavior
            get() = when (this) {
                Bold, Italic, Underline, Strikethrough -> ExpandBehavior.Both
                InlineCode, is Link -> ExpandBehavior.None
            }

        public fun isSameCategory(other: MdSpanStyle): Boolean = this::class == other::class
    }

    @Serializable
    public data class MdSpan(
        public val styleRegister: LWWRegister<MdSpanStyle>,
    ) : Quilted<MdSpan> {
        public constructor(
            style: MdSpanStyle,
            lamport: Long = 0L,
            replicaId: ReplicaId = ReplicaId(""),
        ) : this(LWWRegister(style, lamport, replicaId))

        public val style: MdSpanStyle get() = styleRegister.value
        override fun piece(other: MdSpan): MdSpan = MdSpan(styleRegister.piece(other.styleRegister))
        override fun causalDots(): Set<Dot> = emptySet()
        override fun causalFloor(): VersionVector = VersionVector()
    }
    ```
  - Overlapping styles (e.g., `Bold` over `0..10` and `Italic` over `5..15`) exist as separate `SpanId` anchor pairs in `RichTextCrdt`, while wrapping `MdSpanStyle` in `LWWRegister` allows in-place attribute updates (such as editing a `Link`'s `url` or `title` via `updateSpan`) to merge deterministically.
  - **Peritext `ExpandBehavior` Assignment**:
    - `Bold`, `Italic`, `Underline`, and `Strikethrough` default to `ExpandBehavior.Both` so typing at either boundary continues the active formatting mark.
    - `InlineCode` and `Link` default to `ExpandBehavior.None` so typing at the leading or trailing edge of a code span or hyperlink inserts plain text outside the span rather than trapping the caret inside it.
  - **Stage 2 Typealiases**:
    - `public typealias MdBlock = BlockAttributes`
    - `public typealias MdRichTextCrdt = RichTextCrdt<MdBlock, MdSpan>`
    - `public typealias MdRichTextRope = RichTextRope<MdBlock, MdSpan>`
    - `public typealias MdRichTextEditor = RichTextEditor<MdBlock, MdSpan>`
    - `public typealias MdRichText = RichText<MdBlock, MdSpan>`

### 2. Full Standard Markdown Support & Compound Nesting

- **Leaf Block Constructs (`BlockKind`)**:
  - `Paragraph`: Default prose block (`BlockAttributes.DEFAULT`).
  - `Heading(level: 1..6)`: ATX/Setext heading levels `H1`–`H6` rendered with scaled typography (`Typography.headlineLarge` down to `titleSmall`).
  - `CodeBlock(language: String)`: Monospace block container with an optional language tag.
  - `HorizontalRule`: Void divider block (`charRange` is empty) rendered as a horizontal rule across the block content area.
  - *(Note: Markdown Tables are explicitly ruled **out of scope** for this effort.)*
- **Block Splits (`\n` + `BlockMarker`) vs Intra-Block Line Breaks (Bare `\n`)**:
  - **Block Split (`Enter` in normal blocks)**: Calls `splitBlock(index, newBlockAttributes)`, which inserts `RichTextItem.Text('\n')` immediately followed by `RichTextItem.BlockMarker`, starting a new `RichBlockRange<MdBlock>` identified by `BlockId(newlineId)`.
  - **Intra-Block Line Break (`Shift+Enter` soft break in prose blocks, or `Enter` inside `CodeBlock`)**: Calls `insert(index, "\n")`, inserting a bare `RichTextItem.Text('\n')` **without** a trailing `BlockMarker`. All lines of a `CodeBlock` (or a paragraph with soft line breaks) remain inside a single `RichBlockRange<MdBlock>` whose `lineRange` spans all constituent lines (`Position.line`).
- **Compound Nesting & Multi-Block List Items via `WrapperId` Contiguous Equivalence Classes**:
  - Every `RichBlockRange<MdBlock>` carries `attributes.wrappers: List<BlockWrapper>` from outermost (`depth = 0`) to innermost, projected against its immediately preceding visible block via `WrapperProjection.projectBlock(blockIndex, attributes, previousWrappers)`.
  - **Arbitrary Blocks Inside List Items (`ListItem`, `Blockquote`, `Callout`)**:
    - An ordered, unordered, or task list item can contain multiple paragraphs, `CodeBlock`s, `Blockquote`s, `Callout`s, `HorizontalRule`s, or nested `ListItem`s by sharing the same `ListItem(id = wrapperId, ...)` at depth `d` across contiguous blocks.
    - At each wrapper depth `d` (`0 until wrappers.size`):
      - When `projection.opensContainerAt(d)` is `true` (the first block of that container equivalence class):
        - `ListItem`: Renders the bullet marker (`•`, `◦`, `▪`), computed ordered number (`1.`, `2.`, `3.`), or interactive task checkbox (`[ ]` / `[x]`) in the left gutter at indentation level `d`.
        - `Callout`: Renders the callout admonition header bar (icon + flavor label for `Note`, `Tip`, `Info`, `Warning`, `Danger`) and top container border/background.
        - `Blockquote`: Opens the vertical quote accent bar at indentation level `d`.
      - When `projection.continuesContainerAt(d)` is `true` (a subsequent paragraph, code block, or nested block inside the same container):
        - Indents at depth `d` and continues the `Blockquote` / `Callout` background and vertical accent bar seamlessly, while **suppressing** duplicate list bullets/numbers/checkboxes or callout headers at depth `d`.
    - **Ordered List Numbering**: Computed deterministically across visible blocks: at a given wrapper depth `d` and identical outer wrapper prefix `0..<d`, the first `ListItem(kind = Ordered)` uses `ordinal ?: 1`, and each subsequent contiguous sibling `ListItem(kind = Ordered)` where `opensContainerAt(d)` is `true` increments the counter by `1`.

### 3. Coalesced Block & Span Mutations via `RichTextEditor` Extension Functions

- **Minimal `RichTextEditor<Block, Span>` Interface + Extension Functions**:
  - `RichTextEditor<Block, Span>` keeps only the core primitive mutators (`insert`, `delete`, `replace`, `splitBlock`, `joinBlock`, `updateBlock`, `addSpan`, `removeSpan`, `updateSpan`).
  - Higher-level Markdown formatting and structural operations are implemented as **extension functions** on `RichTextEditor<MdBlock, MdSpan>` (and invoked inside `document.edit(coalesce = false) { ... }`), ensuring that multi-step span splits/merges and multi-block wrapper rebindings coalesce into a single atomic `UndoGroup` and emit a single `Patch<MdRichTextCrdt>`:
    - **`RichTextEditor<MdBlock, MdSpan>.toggleStyle(range: IntRange, style: MdSpanStyle)`**:
      - Queries `spansIn(range)` and filters to existing spans `s` where `s.payload.style.isSameCategory(style)`.
      - **Full-Coverage Check**: Determines whether every character offset in `range` is covered by at least one matching span.
      - **If `range` is completely covered (Unformat)**:
        - For each overlapping matching span `s`:
          1. Calls `removeSpan(s.spanId)`.
          2. If `s.start < range.first`, calls `addSpan(s.start..<range.first, s.payload, s.expand)` to preserve the leading prefix.
          3. If `s.end > range.last + 1`, calls `addSpan((range.last + 1)..<s.end, s.payload, s.expand)` to preserve the trailing suffix.
      - **If `range` is not completely covered (Format)**:
        - Finds all matching spans that overlap or are immediately adjacent (`s.end >= range.first && s.start <= range.last + 1`) to `range`.
        - Computes the merged extent `unionStart = minOf(range.first, minExistingStart)` and `unionEnd = maxOf(range.last + 1, maxExistingEnd)`.
        - Removes the superseded matching spans via `removeSpan(s.spanId)` and inserts a single unified span `addSpan(unionStart..<unionEnd, MdSpan(style), style.defaultExpandBehavior)`.
    - **Link Extension Helpers (`setLink`, `updateLink`, `removeLink`)**:
      - `setLink(range: IntRange, url: String, title: String = ""): SpanId`: Removes any overlapping `MdSpanStyle.Link` spans in `range` (trimming partial overlaps outside `range`) and calls `addSpan(range, MdSpan(MdSpanStyle.Link(url, title)), ExpandBehavior.None)`.
      - `updateLink(spanId: SpanId, url: String, title: String = ""): Boolean`: Updates the existing `SpanId` in place via `updateSpan(spanId, MdSpan(MdSpanStyle.Link(url, title)))` without moving its `Start`/`End` anchors.
      - `removeLink(rangeOrSpanId)`: Removes the `Link` span(s) while leaving the anchor carrier text intact.
    - **Block & Wrapper Extension Helpers (`setBlockKind`, `toggleHeading`, `wrapInQuote`, `wrapInCallout`, `toggleListItem`, `indentBlock`, `outdentBlock`, `toggleTaskChecked`)**:
      - Operate over all blocks overlapping a target character `IntRange` or a specific `BlockId`, updating `BlockAttributes` via `updateBlock(blockId, newAttrs)`.
      - When unwrapping, outdenting, or changing a wrapper on a middle block of a multi-block `WrapperId` equivalence class, automatically invokes `WrapperProjection.rebindTrailingContiguousWrappers(...)` and applies `updateBlock` to the trailing contiguous continuation blocks in the same transaction so the split container halves receive distinct `WrapperId`s.

### 4. Markdown Import/Export (`MarkdownCodec`) & Plain-Text Projection

- **`MarkdownCodec` (`MarkdownParser` + `MarkdownSerializer`) in `core`**:
  - Located in `core/src/format/markdown/`, operating on `MdRichText` / `MdRichTextRope` / `MdRichTextEditor`:
  - **`MarkdownParser`**:
    - `fun parse(replicaId: ReplicaId, markdown: String): MdRichText` and extension `fun RichTextEditor<MdBlock, MdSpan>.insertMarkdown(index: Int, markdown: String)` (executing inside a single `edit(coalesce = false)` transaction).
    - Parses CommonMark + GFM constructs into `MdBlock` (`BlockAttributes`) and `MdSpan`:
      - Blocks: ATX (`#`–`######`) and Setext headings, paragraphs, intra-block soft line breaks vs blank-line block splits, fenced (` ```lang ` / `~~~lang`) and indented code blocks (storing internal newlines as bare `\n` without `BlockMarker`), horizontal rules (`---`, `***`, `___`), blockquotes (`> `), GFM callouts (`> [!NOTE]`, `> [!TIP]`, `> [!INFO]`, `> [!WARNING]`, `> [!DANGER]`), and bullet (`-`, `*`, `+`), ordered (`1.`), and task (`- [ ]`, `- [x]`) list items.
      - Multi-block list items & nested wrappers: Continuation paragraphs, fenced code blocks, blockquotes, and nested lists indented under an open list item inherit the parent `ListItem`'s `WrapperId`, preserving multi-paragraph list items across import/export round-trips.
      - Inline spans: `**bold**` / `__bold__`, `*italic*` / `_italic_`, `~~strikethrough~~`, `<u>underline</u>`, `` `inline code` ``, and `[text](url "title")` links (creating `MdSpan`s with their respective `ExpandBehavior`).
  - **`MarkdownSerializer`**:
    - `fun serialize(rope: MdRichTextRope, range: IntRange = 0..<rope.length): String`
    - Walks `rope.blocks` overlapping `range` alongside `WrapperProjection.project(...)`:
      - Emits outer wrapper prefixes (`> `, `> [!KIND]`, `- `, `1. `, `- [ ] `, `- [x] `) when `opensContainerAt(d)` is `true`, and emits continuation indentation spaces (plus separating blank lines between sibling blocks sharing the same `ListItem` `WrapperId`) when `continuesContainerAt(d)` is `true`.
      - Serializes leaf block prefixes (`#`–`###### `, fenced ```` ```lang ```` ... ```` ``` ````, `---`) and weaves inline `MdSpanStyle` delimiters (`**`, `*`, `~~`, `<u>`/`</u>`, `` ` ``, `[...](...)`) ordered deterministically by span length and style priority.
- **Clipboard & FTS5 Search Projection Integration**:
  - **Clipboard (`Copy`, `Cut`, `Paste`, `Paste as Plain Text`)**:
    - `Copy` / `Cut` in the Stage 2 Markdown editor copies `MarkdownSerializer.serialize(rope, selection.range)` (alongside plain text `rope.text(selection.range)`).
    - `Paste` (`Cmd/Ctrl+V`) parses structured Markdown via `editor.insertMarkdown(selection.minIndex, clipboardText)` inside `document.edit(coalesce = false) { ... }`, while `Paste as Plain Text` (`Cmd/Ctrl+Shift+V`) inserts literal unparsed text via `replace(selection.range, plainText)`.
  - **Plain-Text Projection for `FTS5SearchProjection`**:
    - Because all block markers (`RichTextItem.BlockMarker`), block attributes (`blockAttributes`), and span anchors (`RichTextItem.Anchor` + `spanAttributes`) live out-of-band from `RichTextItem.Text`, `rope.text()` (and `crdt.text()`) directly yields clean, un-marked plain text for SQLite FTS5 indexing without regex stripping.
