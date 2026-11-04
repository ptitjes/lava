# 07: Cross-Stage Polish: Code Block Syntax Highlighting and Caret/Inlay Overlay Positioning Geometry

Type: grilling
Status: resolved
Blocked by: 02, 04, 06

## Question

With Stages 1 (`Text`), 2 (`MdRichText`), and 3 (`MdldRichText`) specified, how should the editor implement syntax highlighting for code blocks / plain text and coordinate anchored overlay geometry across all floating popups?

Specifically:
1. **Syntax Highlighting Tokenization Pipeline**: How should incremental syntax highlighting integrate with `BlockStyleProvider` across Stage 1 (`TextRope`, where each line is a `BlockRange`) and Stages 2 & 3 (`RichTextRope`, where an entire `BlockKind.CodeBlock(language)` is a single `RichBlockRange` containing bare `\n` line breaks), and what languages/tokenizers should be supported out of the box?
2. **In-Block Language Selector UX**: How should the `CodeBlock` header bar's language badge selector behave in `EditorMode.Edit` vs `EditorMode.View` (e.g., searchable dropdown/autocomplete, updating `BlockKind.CodeBlock(language)` via `updateBlock`, and fallback for unknown languages)?
3. **Caret-, Selection-, and Inlay-Anchored Overlay Geometry (`EditorOverlayPositionProvider`)**: How should the shared `PopupPositionProvider` compute window-clamped coordinates from `VisibleBlockLayoutRegistry` (`TextLayoutResult.getCursorRect`, `getBoundingBox`, `Semantic Pill` `Rect`s, and `BlockSemanticBadgeRow` bounds) for all floating overlays (`EditorInlineActionBar`, `SlashCommandMenuView`, `MdldCompletionPopup`, Link editor popover, and `QuadInspectorPopover`), including vertical flip rules when near the top/bottom of the viewport?
4. **Overlay Mutual Exclusion, Scroll Tracking & Dismissal Rules**: What are the priority, coexistence, and dismissal rules when multiple overlays could be active simultaneously or when the user scrolls the `LazyColumn` / resizes the editor pane?

## Answer

### 1. Headless Multiplatform Syntax Highlighting Pipeline (`CodeSyntaxHighlighter`) & `LavaColors` Tokens

- **Headless Tokenizer Registry in `core/src/editor/syntax/`**:
  - Syntax highlighting is implemented in pure Kotlin Multiplatform inside `core` with zero external UI or platform dependencies:
    ```kotlin
    @Serializable
    public enum class SyntaxTokenCategory {
        Keyword,
        TypeIdentifier,
        FunctionCall,
        StringLiteral,
        NumberLiteral,
        BooleanOrNull,
        Comment,
        AnnotationOrDirective,
        PropertyOrPredicate,
        IriOrCurie,
        Operator,
        Punctuation,
    }

    @Serializable
    public data class SyntaxTokenRange(
        public val range: IntRange,
        public val category: SyntaxTokenCategory,
    )

    @Serializable
    public data class SyntaxLanguageDescriptor(
        public val id: String,
        public val displayName: String,
        public val aliases: Set<String> = emptySet(),
    )

    public interface SyntaxTokenizer {
        public val descriptor: SyntaxLanguageDescriptor
        public fun tokenize(text: String): List<SyntaxTokenRange>
    }

    public object CodeSyntaxHighlighter {
        public val supportedLanguages: List<SyntaxLanguageDescriptor>
        public fun resolveLanguage(languageTag: String): SyntaxLanguageDescriptor?
        public fun normalizeLanguageTag(languageTag: String): String
        public fun tokenize(text: String, languageTag: String): List<SyntaxTokenRange>
    }
    ```
  - **Built-In Languages & Canonical Alias Resolution**:
    - Ships out of the box with deterministic, linear-time scanner/regex tokenizers for:
      1. `kotlin` (aliases: `kt`, `kts`)
      2. `json` / `jsonld` (aliases: `json-ld`, `jsonl`)
      3. `turtle` / `sparql` (aliases: `ttl`, `trig`, `nt`, `nquads`, `rq` — highlighting `@prefix`/`PREFIX`, `<IRI>`s, `prefix:local` CURIEs, `a` / `rdf:type`, literals, `^^datatype`, `@lang`, and `#` comments)
      4. `markdown` / `mdld` (aliases: `md`, `markdown-ld`)
      5. `sql` (aliases: `sqlite`, `postgresql`)
      6. `bash` (aliases: `sh`, `zsh`, `shell`, `console`)
      7. `yaml` (aliases: `yml`, `toml`)
      8. `html` / `xml` (aliases: `svg`, `xhtml`)
      9. `javascript` / `typescript` (aliases: `js`, `ts`, `jsx`, `tsx`)
      10. `python` (aliases: `py`)
    - For unrecognized non-empty language tags, `CodeSyntaxHighlighter.tokenize` returns `emptyList()` (rendering clean monospace `typography.codeMono` without false-positive coloring) or an optional generic C-style lexical fallback when configured.
- **Integration with `BlockStyleProvider` & `IncrementalLayoutCache` Across Stages 1, 2, and 3**:
  - **Stages 2 & 3 (`RichTextBlockStyleProvider` & `MdldBlockStyleProvider`)**:
    - Because a fenced `BlockKind.CodeBlock(language)` in `RichTextRope` is a single `RichBlockRange` whose internal line breaks are bare `\n` characters (Ticket 03), `RichTextBlockStyleProvider` passes the entire code block string `val blockText = rope.text(block.charRange)` and `language` to `CodeSyntaxHighlighter.tokenize(blockText, language)`.
    - The resulting `List<SyntaxTokenRange>` is mapped to `SpanStyle`s via `LavaColors` syntax tokens and included in `BlockStyledRuns` inside `BlockLayoutKey`.
    - Because `IncrementalLayoutCache<BlockLayoutKey, TextLayoutResult>` is keyed by `(block.id, BlockLayoutKey)`, multi-line strings and block comments (`/* ... */`, `""" ... """`) are tokenized across the whole code block in one pass and cached in $O(1)$ until that specific `CodeBlock`'s text or `language` attribute changes.
  - **Stage 1 (`TextEditor` / `TextRope`)**:
    - `PlainTextStyleProvider` remains the default for plain-text documents (`lava:type:text`), while `SyntaxHighlightingTextStyleProvider(languageTag: String)` implements `BlockStyleProvider<TextRope, BlockRange>` by invoking `CodeSyntaxHighlighter.tokenize(rope.text(block.charRange), languageTag)` per line block (cached in `IncrementalLayoutCache` per `BlockId`).
- **Theme Token Additions in `LavaColors` (`app/shared/src/ui/theme/LavaColors.kt`)**:
  - Adds semantic syntax highlighting tokens to both `LavaColors.Dark` and `LavaColors.Light` (preserving zero magic color literals in UI composables):
    - `syntaxKeyword: Color` (Dark: `0xFFCF8E6D`, Light: `0xFF0033B3`)
    - `syntaxType: Color` (Dark: `0xFF56A8F5`, Light: `0xFF00627A`)
    - `syntaxFunction: Color` (Dark: `0xFF56A8F5`, Light: `0xFF00627A`)
    - `syntaxString: Color` (Dark: `0xFF6AAB73`, Light: `0xFF067D17`)
    - `syntaxNumber: Color` (Dark: `0xFF2AACB8`, Light: `0xFF1750EB`)
    - `syntaxComment: Color` (Dark: `0xFF7A7E85`, Light: `0xFF8C8C8C`)
    - `syntaxAnnotation: Color` (Dark: `0xFFB3AE60`, Light: `0xFF9E880D`)
    - `syntaxProperty: Color` (Dark: `0xFFC77DBB`, Light: `0xFF871094`)
    - `syntaxPunctuation: Color` (defaults to `textSecondary`)

### 2. In-Block `CodeBlock` Header Bar & Searchable Language Selector UX

- **`CodeBlock` Header Bar Anatomy**:
  - Every `BlockKind.CodeBlock(language)` renders inside a rounded container (`colors.surfaceContainer`, `1.dp` `colors.borderSubtle` border) with a compact top header bar above `BlockTextCanvas`:
    - **Leading Language Badge**: Displays the resolved `SyntaxLanguageDescriptor.displayName` (e.g., `"Kotlin"`, `"Turtle"`, `"JSON-LD"`), or the raw `language` tag if custom/unknown, or `"Plain Text"` when `language.isEmpty()`.
    - **Trailing Action Group**: Includes any `BlockSemanticBadgeRow` chips (in Stage 3 when `block.attributes.ld != null`) and a **Copy Code** button that copies `rope.text(block.charRange)` to the platform clipboard with brief `"Copied"` visual feedback.
- **Mode-Specific Interaction (`EditorMode.Edit` vs `EditorMode.View`)**:
  - **In `EditorMode.Edit`**:
    - Clicking the language badge opens `CodeLanguagePickerPopover` anchored to the badge's `LayoutCoordinates` via `EditorOverlayPositionProvider`.
    - `CodeLanguagePickerPopover` presents a compact focused search text field at the top (`"Filter or type custom language..."`) and a scrollable list of `CodeSyntaxHighlighter.supportedLanguages` (plus `"Plain Text"`):
      - Typing filters supported languages by `id`, `displayName`, and `aliases` (so typing `"ttl"` matches `"Turtle"`, and `"kt"` matches `"Kotlin"`).
      - If the typed query does not match a built-in language, an explicit **`Use custom language "<query>"`** row is shown at the bottom of the list so arbitrary CommonMark fence info strings remain supported.
      - Pressing `Enter` or clicking an item executes `document.edit(coalesce = false) { updateBlock(block.id, block.attributes.withKind(BlockKind.CodeBlock(selectedLanguage))) }`, closes the popover, and restores keyboard focus to the editor.
  - **In `EditorMode.View`**:
    - The language badge renders as a static, non-clickable label (never opening `CodeLanguagePickerPopover`), while the **Copy Code** button and cross-line text selection inside `BlockTextCanvas` remain fully interactive.

### 3. Unified Anchored Overlay Geometry (`VisibleBlockLayoutRegistry` & `EditorOverlayPositionProvider`)

- **Viewport-Relative `VisibleBlockLayoutRegistry` (`app/shared/src/ui/screens/editor/layout/`)**:
  - Owned by the editor viewport container (`Box` wrapping the `LazyColumn`), which tracks its own `viewportCoordinates: LayoutCoordinates?` and `viewportBoundsInWindow: Rect`:
    ```kotlin
    public data class VisibleBlockLayout(
        public val blockId: BlockId,
        public val blockIndex: Int,
        public val charRange: IntRange,
        public val textLayoutResult: TextLayoutResult,
        public val canvasCoordinates: LayoutCoordinates,
        public val semanticPillRectsInCanvas: Map<SpanId, List<Rect>> = emptyMap(),
        public val semanticBadgeCoordinates: LayoutCoordinates? = null,
        public val codeLanguageBadgeCoordinates: LayoutCoordinates? = null,
    )
    ```
  - Expose deterministic geometry queries in **editor viewport coordinates** and **window coordinates**:
    - `fun cursorRectInWindow(index: Int): Rect?`: Resolves `(blockId, localOffset)` from `rope.blockAt(index)`, looks up `VisibleBlockLayout[blockId]`, queries `textLayoutResult.getCursorRect(localOffset)`, and translates via `canvasCoordinates.localToWindow(...)`, returning `null` if `blockId` is not currently attached or its rect does not intersect `viewportBoundsInWindow`.
    - `fun selectionAnchorBoundsInWindow(range: IntRange): SelectionOverlayBounds?`: Computes the bounding `Rect` of the first visible selected line (`topLineRect`) and last visible selected line (`bottomLineRect`) across `VisibleBlockLayout` entries overlapping `range`.
    - `fun spanBoundsInWindow(blockId: BlockId, spanId: SpanId, localRange: IntRange): Rect?`: Returns the union bounding `Rect` in window coordinates for a `Semantic Pill` (`semanticPillRectsInCanvas[spanId]`) or inline `MdSpanStyle.Link` (`getBoundingBox` across `localRange`).
    - `fun badgeBoundsInWindow(blockId: BlockId, badgeKind: BlockBadgeKind): Rect?`: Returns the window `Rect` of `semanticBadgeCoordinates` or `codeLanguageBadgeCoordinates`.
  - **Remote Collaborator Caret & Selection Projection (`PresenceOverlay`)**:
    - `PresenceOverlay` also queries `VisibleBlockLayoutRegistry` for each remote peer's `CaretAnchor`-resolved `index` and `selectionRange`, converting window/canvas coordinates into editor-viewport-local `Offset` and `List<Pair<Offset, Size>>` so remote carets and selection highlights track glyph positions accurately across virtualized blocks.
- **Shared `EditorOverlayPositionProvider` (`PopupPositionProvider`)**:
  - All floating editor popups use a single shared `EditorOverlayPositionProvider`:
    ```kotlin
    public enum class OverlayPreferredPlacement {
        AboveCenter,
        BelowStart,
        BelowCenter,
    }

    public class EditorOverlayPositionProvider(
        private val anchorRectInWindow: IntRect,
        private val viewportBoundsInWindow: IntRect,
        private val preferredPlacement: OverlayPreferredPlacement,
        private val verticalGapPx: Int,
        private val horizontalMarginPx: Int,
        private val fallbackBottomAnchorY: Int = anchorRectInWindow.bottom,
    ) : PopupPositionProvider
    ```
  - **Placement, Flip & Clamping Algorithm (`calculatePosition`)**:
    1. **Horizontal Calculation & Window Clamping**:
       - For `AboveCenter` / `BelowCenter`: `rawX = anchorRectInWindow.center.x - popupContentSize.width / 2` (flipped for RTL when needed).
       - For `BelowStart`: `rawX = anchorRectInWindow.left` (or `anchorRectInWindow.right - popupContentSize.width` in `LayoutDirection.Rtl`).
       - Clamps `x` into `[viewportBoundsInWindow.left + horizontalMarginPx, (viewportBoundsInWindow.right - popupContentSize.width - horizontalMarginPx).coerceAtLeast(viewportBoundsInWindow.left + horizontalMarginPx)]`.
    2. **Vertical Calculation & Automatic Top/Bottom Flip**:
       - When `preferredPlacement == AboveCenter` (`EditorInlineActionBar`):
         - Preferred `aboveY = anchorRectInWindow.top - verticalGapPx - popupContentSize.height`.
         - If `aboveY >= viewportBoundsInWindow.top + horizontalMarginPx`, places at `aboveY`.
         - Otherwise **flips below** the selection's bottom line: `belowY = fallbackBottomAnchorY + verticalGapPx`, clamped to `viewportBoundsInWindow.bottom - popupContentSize.height - horizontalMarginPx`.
       - When `preferredPlacement == BelowStart` or `BelowCenter` (`SlashCommandMenuView`, `MdldCompletionPopup`, `LinkEditorPopover`, `QuadInspectorPopover`, `CodeLanguagePickerPopover`):
         - Preferred `belowY = anchorRectInWindow.bottom + verticalGapPx`.
         - If `belowY + popupContentSize.height <= viewportBoundsInWindow.bottom - horizontalMarginPx`, places at `belowY`.
         - Otherwise **flips above** the anchor: `aboveY = anchorRectInWindow.top - verticalGapPx - popupContentSize.height`, clamped to `viewportBoundsInWindow.top + horizontalMarginPx`.
- **Per-Overlay Anchor Contracts**:
  - **`EditorInlineActionBar`**: `AboveCenter`, `verticalGap = spacing.sm` (`8.dp`), anchored to `selectionAnchorBounds.topLineRect` with `fallbackBottomAnchorY = selectionAnchorBounds.bottomLineRect.bottom`.
  - **`SlashCommandMenuView`**: `BelowStart`, `verticalGap = spacing.xs` (`4.dp`), anchored to `cursorRectInWindow(slashState.triggerIndex)`.
  - **`MdldCompletionPopup`**: `BelowStart`, `verticalGap = spacing.xs` (`4.dp`), anchored to `cursorRectInWindow(completionState.triggerIndex)`.
  - **`LinkEditorPopover`**: `BelowCenter`, `verticalGap = spacing.xs` (`4.dp`), anchored to the active `MdSpanStyle.Link` bounding `Rect` (or current selection/caret `Rect` when creating a new link).
  - **`QuadInspectorPopover`**: `BelowStart`, `verticalGap = spacing.xs` (`4.dp`), anchored to the target `Semantic Pill` `Rect` (`SpanTarget`) or `BlockSemanticBadgeRow` `Rect` (`BlockTarget`).
  - **`CodeLanguagePickerPopover`**: `BelowStart`, `verticalGap = spacing.xs` (`4.dp`), anchored to `codeLanguageBadgeCoordinates` of the target `CodeBlock`.

### 4. Overlay Mutual Exclusion, Live Scroll Tracking & Dismissal Rules

- **Single Mutually Exclusive `ActiveEditorOverlay` State**:
  - The editor controller holds a single `val activeOverlay: StateFlow<ActiveEditorOverlay>` sealed hierarchy:
    ```kotlin
    public sealed interface ActiveEditorOverlay {
        public data object None : ActiveEditorOverlay
        public data class InlineActionBar(val selectionRange: IntRange) : ActiveEditorOverlay
        public data class SlashCommandMenu(val state: SlashCommandState) : ActiveEditorOverlay
        public data class MdldCompletion(val state: MdldCompletionState) : ActiveEditorOverlay
        public data class LinkPopover(val state: LinkPopoverState) : ActiveEditorOverlay
        public data class QuadInspector(val state: QuadInspectorState) : ActiveEditorOverlay
        public data class CodeLanguagePicker(val blockId: BlockId, val currentLanguage: String, val query: String = "") : ActiveEditorOverlay
    }
    ```
  - **Mutual Exclusion & Transition Priority**:
    - At most **one** interactive `Popup` overlay is rendered at any time (`PresenceOverlay` is a non-interactive canvas layer and always coexists underneath).
    - Opening any explicit inspector, completion, or picker overlay (`SlashCommandMenu`, `MdldCompletion`, `LinkPopover`, `QuadInspector`, `CodeLanguagePicker`) immediately supersedes `InlineActionBar`.
    - Conversely, `InlineActionBar` only activates after the `150ms` selection-settle debounce when `!selection.isCollapsed` (or on context-menu request) **and** `activeOverlay` is `None` or `InlineActionBar`.
- **Live Scroll Re-Anchoring & Off-Screen Visibility Rules**:
  - Whenever `LazyListState` scrolls or the editor viewport resizes, `VisibleBlockLayoutRegistry` updates the registered block coordinates, which recomputes `anchorRectInWindow` for the active `EditorOverlayPositionProvider` in real time so the popup stays locked to its target glyph, selection, pill, or badge.
  - If the user scrolls such that the anchor block is no longer present in `VisibleBlockLayoutRegistry` or its anchor `Rect` falls completely outside `viewportBoundsInWindow`, the `Popup` is suppressed (`anchorRectInWindow == null`), and transient typing popups (`SlashCommandMenu`, `MdldCompletion`, `InlineActionBar`) automatically dismiss to `ActiveEditorOverlay.None`.
- **Keyboard Focus & Dismissal Rules**:
  - **Non-Focusing Popups (`InlineActionBar`, `SlashCommandMenu`, `MdldCompletion`)**: Use `PopupProperties(focusable = false)` so the outer `EditorTextInputModifierNode` retains keyboard and IME focus; `Up`, `Down`, `Enter`, `Tab`, and `Escape` are intercepted first by the editor's `onPreviewKeyEvent` and routed to `SlashCommandMenu` or `MdldCompletion` when active.
  - **Focusable Form Popovers (`LinkPopover`, `QuadInspector` in `Edit` mode, `CodeLanguagePicker`)**: Use `PopupProperties(focusable = true)` so text inputs inside the popover accept typing; pressing `Escape`, clicking outside (`onDismissRequest`), or switching `EditorMode` between `Edit` and `View` closes the popover (`ActiveEditorOverlay.None`) and returns focus to the editor viewport.
