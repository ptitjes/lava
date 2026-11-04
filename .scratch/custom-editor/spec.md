# Technical Specification: Custom Block-Segmented Rope-Backed Text, Markdown, and MD-LD Editor

**Effort Map**: [`.scratch/custom-editor/map.md`](map.md)  
**Companion ADRs**:
- [ADR 0019: Rope-Backed Document and Transactional Editor Architecture](../../docs/adr/0019-rope-backed-document-and-transactional-editor-architecture.md)
- [ADR 0011: Collaborative Rich-Text Editor Component and Interaction Model](../../docs/adr/0011-collaborative-rich-text-editor-component.md)

---

## 1. Architecture Overview & Shared Foundation

Lava's collaborative prose editor is a custom, virtualized block-segmented Compose Multiplatform editor spanning `core` and `app/shared` across Desktop (JVM), Android, iOS, and Web (`wasmJs`). It is built in three progressive stages on top of the resolved `Document<S, R, E>`, `Text` / `TextRope`, and `RichText<Block, Span>` / `RichTextRope` architecture ([ADR 0019](../../docs/adr/0019-rope-backed-document-and-transactional-editor-architecture.md)):

1. **Stage 1 — Pure Text Editor (`lava:type:text`)**: Backed by `Text` (`Document<TextCrdt, TextRope, TextEditor>`).
2. **Stage 2 — Rich Text Markdown Editor (`lava:type:markdown`)**: Backed by `MdRichText` (`RichText<MdBlock, MdSpan>`).
3. **Stage 3 — MD-LD Linked Data Editor (`lava:type:markdown-ld`)**: Backed by `MdldRichText` (`RichText<MdldBlock, MdldSpan>`).

### 1.1 Generic `DocumentSession<S, R, E>`, `AnyDocumentSession`, and Direct `Document<S, R, E>` Binding

- **Canonical `DocTypeIds` (`core/src/repository/DomainModels.kt`)**:
  ```kotlin
  public object DocTypeIds {
      public const val TEXT: String = "lava:type:text"
      public const val MARKDOWN: String = "lava:type:markdown"
      public const val MARKDOWN_LD: String = "lava:type:markdown-ld"
  }
  ```
- **Sealed `AnyDocumentSession` & Parameterized `DocumentSession<S, R, E>` (`core/src/session/DocumentSession.kt`)**:
  ```kotlin
  public sealed interface AnyDocumentSession {
      public val rootId: String
      public val docId: String
      public val docTypeId: String
      public val title: String
      public val document: Document<*, out TextRope, *>
      public val rope: StateFlow<TextRope>
      public val contentState: StateFlow<DocumentState>
      public val presenceState: StateFlow<PresenceState>
      public val framePacedPresence: Flow<PresenceState>
      public val status: StateFlow<DocumentSessionStatus>
      public val refCount: StateFlow<Int>
      public val isEvicting: Boolean
      public val isDisposed: Boolean

      public fun acquire(): DocumentSessionHandle
      public suspend fun undo(): Boolean
      public suspend fun redo(): Boolean
      public suspend fun rename(newName: String)
      public suspend fun save()
      public suspend fun updateLocalCaret(
          offset: Int,
          selectionStart: Int? = null,
          selectionEnd: Int? = null,
          caretAnchor: CaretAnchor? = null,
          selectionStartAnchor: CaretAnchor? = null,
          selectionEndAnchor: CaretAnchor? = null,
      )
  }

  public sealed class DocumentSession<S : DocumentCrdt<S>, out R : TextRope, E>(
      override val rootId: String,
      override val docId: String,
      override val docTypeId: String,
      initialTitle: String = docId,
      abstract override val document: Document<S, R, E>,
      public val store: DurableStore,
      public val treeRepository: TreeRepository,
      public val peerId: String = "peer-default",
      ...
  ) : AnyDocumentSession {
      override val rope: StateFlow<R> get() = document.rope
      public fun <T> edit(coalesce: Boolean = true, block: E.() -> T): T = document.edit(coalesce, block)
  }

  public class TextDocumentSession(...) : DocumentSession<TextCrdt, TextRope, TextEditor>(...)
  public class MdDocumentSession(...) : DocumentSession<MdRichTextCrdt, MdRichTextRope, MdRichTextEditor>(...)
  public class MdldDocumentSession(...) : DocumentSession<MdldRichTextCrdt, MdldRichTextRope, MdldRichTextEditor>(...)
  ```
- **Direct `Document<S, R, E>` Binding + Passive Session Observation**:
  - The editor controllers (`TextEditorController`, `MdEditorController`, `MdldEditorController`) and Compose UI components bind directly to `Document<S, R, E>` (observing `document.rope: StateFlow<R>` and executing mutations via `document.edit(coalesce = true) { ... }`, `document.undo()`, and `document.redo()`), allowing standalone instantiation over any in-memory `Text`, `MdRichText`, or `MdldRichText` instance in tests, previews, or embedded views.
  - `DocumentSession<S, R, E>` passively observes `document.rope` and `document.mutations` inside `sessionScope` to update session metadata (`title`, `lamportClock`, `canUndo`, `canRedo`, `isLoaded`), persist state to `DurableStore`, and emit `DocumentChangeEvent.ContentChanged`.

### 1.2 Caret & Selection Representation and `FugueId` Anchoring

- **Primary Coordinate Model (`core/src/editor/model/EditorSelectionModels.kt`)**:
  ```kotlin
  @Serializable
  public data class CaretAnchor(
      public val entityId: FugueId,
      public val bias: CaretBias = CaretBias.Right,
  )

  @Serializable
  public data class CaretPosition(
      public val index: Int,
      public val bias: CaretBias = CaretBias.Right,
      public val anchor: CaretAnchor? = null,
  )

  @Serializable
  public data class EditorSelection(
      public val anchor: CaretPosition,
      public val focus: CaretPosition,
      public val preferredX: Float? = null,
  ) {
      public val isCollapsed: Boolean get() = anchor.index == focus.index
      public val minIndex: Int get() = minOf(anchor.index, focus.index)
      public val maxIndex: Int get() = maxOf(anchor.index, focus.index)
      public val range: IntRange get() = minIndex..<maxIndex
  }
  ```
- **$O(\log N)$ `FugueId` Caret Anchoring on `TextRope`**:
  - `TextRope` exposes:
    ```kotlin
    public fun caretAnchorAt(index: Int, bias: CaretBias = CaretBias.Right): CaretAnchor
    public fun resolveCaretAnchor(anchor: CaretAnchor): Int
    ```
  - Whenever `document.rope` emits a new snapshot following a remote CRDT merge, causal compaction, or undo/redo, the editor controller resolves `selection.anchor.anchor` and `selection.focus.anchor` against the new `R` snapshot to keep the local caret and selection pinned without character-offset drift.
  - `PresenceChannel` (`CursorPosition` and `SelectionRange`) carries optional `CaretAnchor` fields so remote peer carets and selections also resolve via `rope.resolveCaretAnchor(...)` in $O(\log N)$.

### 1.3 Shared Virtualized Block Styling (`BlockStyleProvider`) & `IncrementalLayoutCache`

- **Generic `IncrementalLayoutCache<K, V>` in `core/src/editor/layout/IncrementalLayoutCache.kt`**:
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
- **Pluggable `BlockStyleProvider<in R : TextRope, in B : BlockRange>` & `BlockLayoutKey`**:
  - Given `(rope: R, block: B)`, produces `BlockStyledRuns` (inline `SpanStyle` runs, code/semantic pill canvas decorations, and block wrapper chrome).
  - Compose `app/shared` pairs `IncrementalLayoutCache<BlockLayoutKey, TextLayoutResult>` with `BlockLayoutKey(text, styledRuns, imeComposition, textStyle, maxWidthPx, density, layoutDirection)` so keystrokes in Block $K$ never re-measure untouched blocks ($O(1)$ cache hit).

### 1.4 Toggled `EditorMode.Edit` and `EditorMode.View`

- `enum class EditorMode { Edit, View }` preserves the exact same `BlockId`-keyed `LazyColumn`, `LazyListState` scroll position, and `IncrementalLayoutCache` across mode toggles.
- In `EditorMode.View`, the blinking caret is hidden, `EditorTextInputModifierNode` IME sessions are detached, and mutating actions are disabled, while multi-click/drag selection, keyboard selection (`Shift+Arrow`, `Cmd/Ctrl+A`), `Copy` (`Cmd/Ctrl+C` and inline bar), direct-click link/pill navigation, and code block Copy remain active.

---

## 2. Stage 1 — Pure Text Editor (`lava:type:text`)

- **Virtualized `LazyColumn` & Single Editor-Level Input Node**:
  - Virtualizes `items(items = rope.blocks, key = { block -> block.id })` where each line is a `BlockRange` keyed by `BlockId`.
  - Mounts **one** outer focus target, hardware key handler, pointer selection gesture detector, and `PlatformTextInputModifierNode` (`EditorTextInputModifierNode`) on the viewport container wrapping the `LazyColumn`.
  - Renders each visible block via a lightweight `BlockTextCanvas` that draws its cached `TextLayoutResult`, block-local selection highlight path, IME composition underline, and blinking caret bar, and registers its `LayoutCoordinates` and `TextLayoutResult` in `VisibleBlockLayoutRegistry`.
- **Multiplatform IME Composition Buffer (`ImeCompositionState`)**:
  - Holds `(blockId: BlockId, offsetInBlock: Int, anchor: CaretAnchor, composingText: String, compositionSelection: TextRange)` in local UI state only.
  - `SetComposingText` / dead keys update `imeComposition` with zero CRDT traffic; `CommitText` clears `imeComposition` and executes `document.edit(coalesce = true) { replace(targetRange, committedText) }`.
  - Concurrent remote patches resolve `imeComposition.anchor` via `rope.resolveCaretAnchor(...)` without interrupting the platform IME session.
- **Keyboard Editing, Navigation, Selection & Clipboard (`TextEditorController`)**:
  - Printable characters execute `document.edit(coalesce = true) { replace(selection.range, text) }` (750ms coalescing window).
  - `Enter` executes `document.edit(coalesce = false) { replace(selection.range, "\n") }`; `Backspace` and `Delete` handle selection deletion, grapheme cluster deletion, word/line deletion (`Alt/Ctrl+Backspace/Delete`, `Cmd+Backspace`), and cross-block `\n` joining.
  - Horizontal (`Left`, `Right`, `Home`, `End`, word/line jumps) and vertical (`Up`, `Down`, `PageUp`, `PageDown` with `preferredX: Float` memory across soft-wrapped visual lines and adjacent blocks) navigation.
  - Single-click caret placement, double-click word selection, triple-click block selection, and cross-block drag selection with `32.dp` viewport edge auto-scroll.
  - Clipboard `Copy` (`Cmd/Ctrl+C`), `Cut` (`Cmd/Ctrl+X`), `Paste` (`Cmd/Ctrl+V` with `\r\n`/`\r` $\to$ `\n` normalization), and `Select All` (`Cmd/Ctrl+A`), plus `Undo` (`Cmd/Ctrl+Z`) and `Redo` (`Cmd/Ctrl+Shift+Z` / `Ctrl+Y`).
- **Extensible `EditorActionToolbar` & Selection-Anchored `EditorInlineActionBar`**:
  - `EditorActionToolbar` provides `Undo`/`Redo`, an extensible `formattingActions` slot, `EditorMode` (`Edit`/`View`) switcher, and presence controls.
  - `EditorInlineActionBar` floats above (or flips below) non-empty selections after a `150ms` settle debounce with `Cut`, `Copy`, `Paste`, `Select All`, and an extensible `inlineFormattingActions` slot (`Copy` and `Select All` only in `View` mode).

---

## 3. Stage 2 — Rich Text Markdown Editor (`lava:type:markdown`)

### 3.1 CRDT Schema (`MdBlock` & `MdSpan`)

- **Block CRDT (`typealias MdBlock = BlockAttributes`)**:
  - Uses `BlockAttributes` (`kindRegister: LWWRegister<BlockKind>` + `wrappersRegister: LWWRegister<List<BlockWrapper>>` with `WrapperId` contiguous equivalence classes evaluated by `WrapperProjection`).
  - Supported `BlockKind`s: `Paragraph`, `Heading(level: 1..6)`, `CodeBlock(language: String)`, `HorizontalRule`, `Embed`. *(Markdown Tables are out of scope.)*
  - Supported `BlockWrapper`s: `Blockquote(id: WrapperId)`, `Callout(id: WrapperId, kind: BlockCalloutKind)`, `ListItem(id: WrapperId, kind: BlockListKind, checked: Boolean?, ordinal: Int?)`.
- **Span CRDT (`MdSpan` & `MdSpanStyle` in `core/src/crdt/markdown/MdSchema.kt`)**:
  - Each `SpanId` represents a single formatting mark wrapped in `LWWRegister<MdSpanStyle>`:
    - `Bold`, `Italic`, `Underline`, `Strikethrough` $\to$ `ExpandBehavior.Both`.
    - `InlineCode`, `Link(url: String, title: String = "")` $\to$ `ExpandBehavior.None`.
  - Stage 2 typealiases: `MdRichTextCrdt`, `MdRichTextRope`, `MdRichTextEditor`, `MdRichText`.
- **Block Splits vs Soft Line Breaks & Multi-Block List Items**:
  - `Enter` in prose blocks calls `splitBlock(index, newAttrs)` (`\n` + `BlockMarker`).
  - `Shift+Enter` in prose blocks and `Enter` inside `CodeBlock` call `insert(index, "\n")` (bare `\n` without `BlockMarker`, keeping all lines inside a single `RichBlockRange<MdBlock>`).
  - Contiguous blocks sharing the same `WrapperId` at depth $d$ render as multi-paragraph / multi-block containers (`opensContainerAt(d)` renders the bullet/number/checkbox or callout header; `continuesContainerAt(d)` continues indentation and container borders without duplicate markers).

### 3.2 Coalesced Mutation Extension Functions on `RichTextEditor<MdBlock, MdSpan>`

- **`toggleStyle(range: IntRange, style: MdSpanStyle)`**:
  - Unformats `range` (splitting/trimming overlapping matching spans) if `range` is completely covered by `style`; otherwise merges overlapping and adjacent matching spans into a single unified `SpanId` over `[unionStart, unionEnd)`.
- **Link Helpers**: `setLink(range, url, title)`, `updateLink(spanId, url, title)`, `removeLink(rangeOrSpanId)`, `clearFormatting(range)`.
- **Block & Wrapper Helpers**: `setBlockKind`, `toggleHeading`, `toggleQuoteWrapper`, `wrapInCallout`, `toggleListItem`, `indentBlock`, `outdentBlock`, `toggleTaskChecked` (automatically invoking `WrapperProjection.rebindTrailingContiguousWrappers(...)` when unwrapping or splitting a multi-block container).

### 3.3 Enriched Keyboard Interactions, Two-Step Auto-Transforms & Toolbars

- **Structural Keys (`MdEditorController`)**:
  - `Enter`: In `CodeBlock`, inserts bare `\n` (or exits on trailing `\n\n`); in an empty wrapped block, unwraps one inner level; at end of `Heading`, splits into `Paragraph`; in `ListItem`, splits into a sibling `ListItem` with a fresh `WrapperId` (rebinding trailing continuation blocks); in `Blockquote`/`Callout`, continues the same `WrapperId`.
  - `Mod+Enter` (`Cmd/Ctrl+Enter`): Splits a wrapped block into a continuation `Paragraph` preserving the **exact same `WrapperId` stack** (`continuesContainerAt(d) == true`), or exits `CodeBlock`.
  - `Shift+Enter`: Inserts bare `\n` soft line break.
  - `Backspace` at column `0`: (1) Reverts immediate auto-transform via `document.undo()`, (2) resets non-`Paragraph` `BlockKind` to `Paragraph`, (3) unwraps innermost `BlockWrapper`, or (4) calls `joinBlock(block.id)`.
  - `Tab` / `Shift+Tab`: 4-space indent/outdent in `CodeBlock`; wrapper nesting `indentBlock` / `outdentBlock` in `ListItem`.
- **Two-Step Markdown Auto-Transforms with Native `document.undo()` Reversion**:
  - Step 1 commits the trigger character via `document.edit(coalesce = true) { insert(...) }`; Step 2 immediately applies the prefix (`# `–`###### `, `- `, `1. `, `- [ ] `, `> `, `> [!NOTE] `, ```` ```lang ````, `---`) or inline delimiter (`**bold**`, `*italic*`, `~~strike~~`, `` `code` ``, `[label](url)`) transform via `document.edit(coalesce = false) { ... }` and sets `canRevertLastAutoTransform = true`.
  - Pressing `Backspace` immediately calls `document.undo()`, restoring the literal Markdown syntax without `AutoTransformRecord` side-tables.
- **Stage 2 Toolbars, Slash Command Palette & View Mode**:
  - Populates `EditorActionToolbar`, `EditorInlineActionBar`, `LinkEditorPopover`, and `/` `SlashCommandMenuView`.
  - In `EditorMode.View`, task checkboxes are strictly read-only, links navigate on direct single click, and code block headers show a static language label plus an interactive Copy button.

### 3.4 `MarkdownCodec` (`MarkdownParser` + `MarkdownSerializer`) & Table of Contents (`MarkdownToc`)

- **`MarkdownCodec` (`core/src/format/markdown/`)**:
  - Round-trips CommonMark + GFM (`parse`, `insertMarkdown`, `serialize`) including multi-paragraph list items (`WrapperId`), callouts, soft breaks vs block splits, and inline spans.
  - `rope.text()` directly yields clean plain text for `FTS5SearchProjection`.
- **TOC & Reveal Heading API (`core/src/format/markdown/MarkdownToc.kt`)**:
  - `RichTextRope<BlockAttributes, *>.toc(): List<TocEntry>`, `tocTree(): List<TocNode>`, and $O(\log N)$ `activeTocEntryAt(index: Int): TocEntry?` / `activeTocEntryAt(position: Position): TocEntry?`.
  - `MdEditorController` exposes `toc: StateFlow<List<TocEntry>>`, `tocTree: StateFlow<List<TocNode>>`, `activeTocEntry: StateFlow<TocEntry?>`, and `suspend fun revealHeading(blockId: BlockId): Boolean` (scrolling `LazyListState` and triggering the focus highlight pulse).

---

## 4. Stage 3 — MD-LD Linked Data Editor (`lava:type:markdown-ld`)

### 4.1 Composed CRDT Schema (`MdldBlock`, `MdldSpan`, `MDLDPayload`)

- **`MDLDPayload` (`core/src/format/mdld/MDLDModels.kt`)**:
  - Full MD-LD grammar with semilattice `piece` merge: `iri`, `subjectKind: SubjectDeclarationKind?` (`PersistentSubject` `{=IRI}` vs `SoftObject` `{+IRI}`), `predicates: List<MDLDPredicateSpec>` (`SubjectToLiteral` `p`, `SubjectToObject` `?p`, `ObjectToSubject` `!p`, `datatype`, `lang`, `polarity: StatementPolarity`), `typeSpecs: Set<MDLDClassSpec>` (`.Class` / `-.Class`), `label`, `comment`, and derived `SemanticRole` (`Subject`, `Predicate`, `ClassAnnotation`).
- **`MdldBlock` & `MdldSpan` (`core/src/crdt/mdld/MdldSchema.kt`)**:
  - `MdldBlock(markdown: MdBlock, ldRegister: LWWRegister<MDLDPayload?>, prefixRegister: LWWRegister<MdldPrefixDeclaration?>)`.
  - `MdldSpan`: Sealed interface with `Formatting(mdSpan: MdSpan)` (`ExpandBehavior` from `MdSpanStyle`) and `Semantic(payloadRegister: LWWRegister<MDLDPayload>)` (`ExpandBehavior.None`).
  - Stage 3 typealiases: `MdldRichTextCrdt`, `MdldRichTextRope`, `MdldRichTextEditor`, `MdldRichText`.

### 4.2 `MDLDCodec`, `QuadExtractor` & Automatic Empty-Carrier Removal

- **`MDLDCodec` (`MDLDParser` + `MDLDSerializer` in `core/src/format/mdld/`)**:
  - Layers over `MarkdownCodec` to round-trip `[prefix] <namespaceIri>`, block-trailing `{...}` annotations, `[carrier] {...}` inline pills, and combined styled carriers (`**carrier** {...}`, `[label](url) {...}`).
- **`QuadExtractor.extractQuads(rope: MdldRichTextRope, docId: String): List<Quad>`**:
  - Walks `rope.blocks` and `rope.spansIn(block.charRange)` in document order, expanding CURIEs via active `MdldPrefixDeclaration`s, tracking scoped `PersistentSubject` (`{=IRI}` / `{=#fragment}`), and emitting `(S, P, O, G)` quads while skipping any empty carrier (`carrierText.isEmpty()`) and applying `Retract` (`-`) polarity removals.
- **Automatic Empty-Carrier `SpanId` Removal**:
  - Whenever a deletion or replacement empties the text of an `MdldSpan.Semantic` span (`span.start >= span.end`), the transaction immediately calls `removeSpan(span.spanId)` inside the same `document.edit { ... }` `UndoGroup`, leaving zero orphan pills and restoring both carrier text and span atomically on `document.undo()`.

### 4.3 Zero-Offset `Semantic Pill` Rendering & `ExpandBehavior.None` Caret Boundaries

- **`MdldBlockStyleProvider` & `BlockTextCanvas` Drawing**:
  - Inserts **zero** synthetic `\uFFFC` characters into `AnnotatedString` (preserving `1:1` character offset mapping and native multi-line word wrapping).
  - Draws rounded capsule backgrounds (`pill*Background`), `1.dp` borders (`pill*Border`), and dotted baseline underlines behind `TextLayoutResult`, recording per-pill `List<Rect>` bounds in `VisibleBlockLayoutRegistry`.
  - Renders block-level `MDLDPayload` and `MdldPrefixDeclaration` annotations as clickable chips in `BlockSemanticBadgeRow` in the block chrome outside `BlockTextCanvas`.
- **`ExpandBehavior.None` Boundary Semantics**:
  - Typing at `index == span.start` inserts before `AnchorType.Start` (outside the pill); typing at `index == span.end` inserts after `AnchorType.End` (outside the pill); typing strictly inside `(span.start + 1)..<span.end` edits the carrier text.

### 4.4 Entity Completion, `QuadInspectorPopover`, Semantic Link Navigation & `revealEntity`

- **Multi-Modal Semantic Authoring & `CompositeMdldCompletionProvider`**:
  - Supports two-step `[carrier] {...}` / block `{...}` / `[prefix] <IRI>` auto-transforms, `@` entity mention and `{` attribute completion popups (`MdldCompletionPopup`), Stage 3 `/` slash commands (`/subject`, `/predicate`, `/class`, `/block-subject`, `/prefix`), and toolbar/inline bar actions.
  - `CompositeMdldCompletionProvider` merges candidates from Tier 1 (Active Document `MdldRichTextRope`), Tier 2 (Local Workspace `SearchRepository` / `QuadStoreProjection`), and Tier 3 (`BuiltInOntologyVocabularyProvider` + custom `OntologyVocabularyProvider`s) with automatic CURIE compaction.
- **`QuadInspectorPopover` (`SpanTarget` & `BlockTarget`)**:
  - In `EditorMode.Edit`: Anchored to the pill/badge `Rect`, supports live editing of IRI/role, predicates, and classes with real-time `QuadExtractor.extractQuadsForTarget` preview, committing via `updateSpan` / `updateBlock` / `removeSpan`.
  - In `EditorMode.View`: Opened via secondary-click or badge inspect icon; displays read-only expanded IRIs, emitted quads, backlink count, and a **Navigate to Entity** action.
- **Mode-Aware Semantic Link Navigation (`SemanticLinkRouter`)**:
  - `Mod+Click` (`Ctrl+Click` / `Cmd+Click`) in `EditorMode.Edit` and direct single click in `EditorMode.View` route in priority order: (1) In-document entity/fragment via `controller.revealEntity(target)`, (2) Workspace document/entity in `QuadStoreProjection` / `TreeRepository` via `DocumentEditorScreen(targetRootId, targetDocId, initialFragment)`, and (3) External URI via `UriHandler.openUri`.
- **Reveal Linked Entity API (`MdldRichTextRope.resolveEntity`, `FragmentResolver`, `MdldEditorController.revealEntity`)**:
  - `MdldRichTextRope.resolveEntity(iriOrFragment, docId): MdldEntityTarget?` and rope-backed `FragmentResolver.resolve(rope, fragment, docId)` locate `BlockTarget` or `SpanTarget` in priority order (`PersistentSubject` $\to$ `SoftObject` $\to$ heading slug $\to$ trailing IRI segment).
  - `suspend fun revealEntity(iriOrFragment: String): Boolean` scrolls `LazyListState` to the target block and triggers a `2000ms` focus pulse on the block (`BlockTarget`) or specific inline `SpanId` pill (`SpanTarget`).

---

## 5. Cross-Stage Polish: Syntax Highlighting & Overlay Positioning Geometry

### 5.1 Headless `CodeSyntaxHighlighter` & `CodeLanguagePickerPopover`

- **`CodeSyntaxHighlighter` (`core/src/editor/syntax/CodeSyntaxHighlighter.kt`)**:
  - Pure Kotlin Multiplatform tokenizer registry with built-in linear-time scanners for `kotlin`, `json`/`jsonld`, `turtle`/`sparql`, `markdown`/`mdld`, `sql`, `bash`, `yaml`, `html`/`xml`, `javascript`/`typescript`, and `python`.
  - Maps `SyntaxTokenCategory` to `LavaColors` syntax tokens (`syntaxKeyword`, `syntaxType`, `syntaxFunction`, `syntaxString`, `syntaxNumber`, `syntaxComment`, `syntaxAnnotation`, `syntaxProperty`, `syntaxPunctuation`) in both Dark and Light themes.
  - Tokenizes whole `BlockKind.CodeBlock(language)` blocks in Stages 2–3 (cached per `BlockId` in `IncrementalLayoutCache`) and optional per-line blocks in Stage 1 (`SyntaxHighlightingTextStyleProvider`).
- **`CodeBlock` Header Bar & `CodeLanguagePickerPopover`**:
  - Renders language badge + `BlockSemanticBadgeRow` (Stage 3) + **Copy Code** button.
  - Clicking the language badge in `EditorMode.Edit` opens the anchored searchable `CodeLanguagePickerPopover` (supporting alias filtering and custom fence language tags); in `EditorMode.View`, the language badge is static while **Copy Code** remains interactive.

### 5.2 `VisibleBlockLayoutRegistry`, `EditorOverlayPositionProvider` & `ActiveEditorOverlay`

- **`VisibleBlockLayoutRegistry` (`app/shared/src/ui/screens/editor/layout/VisibleBlockLayoutRegistry.kt`)**:
  - Tracks attached visible blocks (`TextLayoutResult`, `canvasCoordinates`, `semanticPillRectsInCanvas`, `semanticBadgeCoordinates`, `codeLanguageBadgeCoordinates`) and exposes window-space geometry queries (`cursorRectInWindow`, `selectionAnchorBoundsInWindow`, `spanBoundsInWindow`, `badgeBoundsInWindow`) for both popups and `PresenceOverlay`.
- **`EditorOverlayPositionProvider` (`PopupPositionProvider`)**:
  - Computes horizontal window-clamped coordinates and vertical placement (`AboveCenter`, `BelowStart`, `BelowCenter`) with automatic top/bottom viewport flip when clipped.
- **Mutually Exclusive `ActiveEditorOverlay`**:
  - `sealed interface ActiveEditorOverlay` (`None`, `InlineActionBar`, `SlashCommandMenu`, `MdldCompletion`, `LinkPopover`, `QuadInspector`, `CodeLanguagePicker`) guarantees at most one active popup, re-anchoring live on `LazyListState` scroll and hiding/dismissing when the anchor block leaves the viewport.

---

## 6. Legacy Retirement & Repository / Projection Migration

1. **Clean Cutover Deletions**:
   - Delete `core/src/editor/block/BlockDecomposer.kt`, `core/src/editor/coords/DualCoordinateTranslator.kt`, legacy models in `core/src/editor/model/EditorBlockModels.kt` (`EditorBlock`, `EditorSpan`, `SpanStyleType`, `BlockType`, `AutoTransformRecord`), `DocumentRepository.documentSpans` (`getDocumentSpans`, `setDocumentSpans`, `setFormatting`, `removeFormatting`), `app/shared/src/ui/screens/editor/FloatingFormattingToolbar.kt`, and per-block `BasicTextField` composables in `BlockViews.kt`.
2. **Multi-Type `DocumentPersistence`, `DocumentSessionManager`, `DocumentRepository` & `SyncRepository`**:
   - Persist and replicate `TextCrdt` (`lava:type:text`), `MdRichTextCrdt` (`lava:type:markdown`), and `MdldRichTextCrdt` (`lava:type:markdown-ld`) by `DocTypeId` (with one-time fallback migration for legacy `TextCrdt`-encoded Markdown/MD-LD snapshots).
3. **Direct Rope-Driven `ProjectionPipeline`**:
   - Feed `FTS5SearchProjection` directly from `rope.text()` and `QuadStoreProjection` directly from `QuadExtractor.extractQuads(mdldRope, docId)` without re-parsing raw strings on every edit.

---

## 7. Multiplatform Verification & Testing Matrix

All suites use **TestBalloon** (`testSuite` / `test`) and must pass across `core` and `app/shared` (`TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test`):

| Stage / Area | Test Suites | Key Invariants Verified |
| :--- | :--- | :--- |
| **Stage 1: Pure Text** | `IncrementalLayoutCacheTest`, `TextCaretAnchorTest`, `TextEditorControllerTest`, `TextEditorUiTest` | $O(1)$ per-`BlockId` layout cache hits; `FugueId` caret anchor stability under remote merges & compaction; 750ms typing coalescing; `ImeCompositionState` isolation; cross-block navigation (`preferredX`), selection, clipboard, and `Edit`/`View` mode toggle. |
| **Stage 2: Markdown** | `MdRichTextSchemaAndMutationsTest`, `MarkdownCodecTest`, `MarkdownTocTest`, `MdEditorControllerTest`, `MdEditorUiTest` | `MdBlock` (`WrapperId` equivalence classes) & `MdSpan` 3-peer convergence; `toggleStyle` split/merge/unformat; `MarkdownCodec` CommonMark/GFM round-trip; `Enter`/`Mod+Enter`/`Shift+Enter`/`Backspace`/`Tab` rules; two-step auto-transform + single-`Backspace` `document.undo()`; `toc()` & `revealHeading`. |
| **Stage 3: MD-LD** | `MdldRichTextSchemaTest`, `MDLDCodecAndQuadExtractorTest`, `MdldCompletionAndEntityResolutionTest`, `MdldEditorUiTest` | `MDLDPayload` semilattice laws & polarity; `MDLDCodec` round-trip; `QuadExtractor` document-order extraction & empty-carrier auto-removal + atomic undo restoration; zero-offset `Semantic Pill` rendering (`1:1` offsets); `ExpandBehavior.None` boundary typing; completion, `QuadInspectorPopover`, `SemanticLinkRouter`, and `revealEntity`. |
| **Cross-Stage & Repo** | `CodeSyntaxHighlighterTest`, `EditorOverlayPositionProviderTest`, `MultiTypeDocumentSessionAndProjectionTest`, `DocumentEditorCircuitTest` | 10-language syntax tokenization; popup above/below flip & window clamping; `ActiveEditorOverlay` mutual exclusion; `AnyDocumentSession` multi-type persistence, 3-peer replication, and direct rope-driven FTS5 & QuadStore projection. |
