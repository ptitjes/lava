# 12: Stage 2b — Markdown Editor Controller, Structural Keys, Two-Step Auto-Transforms, Toolbars, and Rich Block UI

**What to build:** Deliver the end-to-end Stage 2 Rich Text Markdown Editor (`lava:type:markdown`) over `MdRichText`, combining `MdEditorController` structural keyboard rules (`Enter`, `Mod+Enter`, `Shift+Enter`, `Backspace` at column 0, `Tab`/`Shift+Tab`), two-step live Markdown prefix and inline delimiter auto-transforms with single-`Backspace` native `document.undo()` reversion, `RichTextBlockStyleProvider` and multi-block `WrapperProjection` container rendering, Stage 2 formatting toolbars, `LinkEditorPopover`, `/` `SlashCommandMenuView`, and `revealHeading(blockId)`.

**Blocked by:** 10: Stage 1 — Pure Text Editor Controller, Single Input Node, BlockTextCanvas, and IME Bridge, 11: Stage 2a — Markdown RichText CRDT Schema, Coalesced Editor Mutations, MarkdownCodec, and MarkdownToc

**Status:** resolved

- [x] `MdEditorController` implements Stage 2 structural key transitions inside `document.edit(coalesce = false) { ... }`:
  - `Enter`: Inserts bare `\n` inside `CodeBlock` (or exits `CodeBlock` on trailing `\n\n`); unwraps one inner wrapper level on an empty wrapped block; splits `Heading` at end into `Paragraph`; splits `ListItem` into a sibling `ListItem` with a fresh `WrapperId` (rebinding trailing contiguous continuation blocks); and continues the same `WrapperId` in `Blockquote`/`Callout`.
  - `Mod+Enter` (`Cmd/Ctrl+Enter`): Splits a wrapped block into a continuation `Paragraph` preserving the exact same `WrapperId` stack (`continuesContainerAt(d) == true`), or exits `CodeBlock`.
  - `Shift+Enter`: Inserts a bare `\n` soft line break without a `BlockMarker`.
  - `Backspace` at column `0`: (1) Reverts immediate auto-transform via `document.undo()`, (2) resets non-`Paragraph` `BlockKind` to `Paragraph`, (3) unwraps innermost `BlockWrapper`, or (4) calls `joinBlock(block.id)`.
  - `Tab` / `Shift+Tab`: Indents/outdents 4 spaces in `CodeBlock`, or calls `indentBlock` / `outdentBlock` on `ListItem` wrappers.
- [x] Live Markdown block-prefix (`# `–`###### `, `- `, `* `, `+ `, `1. `, `- [ ] `, `- [x] `, `> `, `> [!NOTE] `..`> [!DANGER] `, ```` ```lang ````, `---`) and inline-delimiter (`**bold**`, `__bold__`, `*italic*`, `_italic_`, `~~strike~~`, `` `code` ``, `[label](url)`) auto-transforms execute as two sequential transactions—Step 1 (`edit(coalesce = true) { insert(triggerChar) }`) followed by Step 2 (`edit(coalesce = false) { applyTransform() }`)—setting `canRevertLastAutoTransform = true` so an immediate `Backspace` invokes native `document.undo()` to restore the literal Markdown syntax without side-tables.
- [x] `MdEditorController` supports keyboard formatting shortcuts (`Cmd/Ctrl+B`, `I`, `U`, `Shift+X`, `E`, `K`, `\`, `Alt+0..6`, `Shift+7/8/9`), Markdown-aware clipboard operations (`Copy`/`Cut` serializing via `MarkdownSerializer`, `Paste` parsing via `insertMarkdown`, `Paste as Plain Text`), and reactive `toc: StateFlow<List<TocEntry>>`, `tocTree: StateFlow<List<TocNode>>`, `activeTocEntry: StateFlow<TocEntry?>`, and `suspend fun revealHeading(blockId: BlockId): Boolean` (scrolling `LazyListState` and triggering the 2000ms focus pulse).
- [x] `RichTextBlockStyleProvider` and `MdEditorView` render scaled `H1`–`H6` headings, `HorizontalRule` dividers, `CodeBlock` containers, inline `MdSpanStyle` spans (`Bold`, `Italic`, `Underline`, `Strikethrough`, `InlineCode` rounded background, `Link` underline/color), and multi-block `WrapperProjection` containers (`opensContainerAt(d)` rendering list bullets/computed ordered numbers/interactive task checkboxes or callout headers, and `continuesContainerAt(d)` continuing indentation and quote/callout borders without duplicate markers).
- [x] `EditorActionToolbar`, `EditorInlineActionBar`, `LinkEditorPopover`, and `/` `SlashCommandMenuView` are populated with Stage 2 formatting and block actions in `EditorMode.Edit`, while in `EditorMode.View` task checkboxes are strictly read-only and clicking a `Link` span navigates directly via `UriHandler` / link handler.
- [x] `MdEditorControllerTest` and `MdEditorUiTest` pass across unit and Compose UI tests.

## Resolution

### Summary of Changes
- Implemented `MdEditorController` (`RichTextEditorController`) in `core/src/editor/controller/MdEditorController.kt` with Stage 2 structural key transitions (`Enter`, `Mod+Enter`, `Shift+Enter`, `Backspace` at column 0, `Tab`/`Shift+Tab`), two-step live Markdown prefix and inline delimiter auto-transforms with single-`Backspace` native `document.undo()` reversion, `/` `EditorSlashCommandCatalog` filtering and execution, `LinkPopoverState` handling, `MarkdownCodec` rich copy/cut/paste, and reactive `toc`/`tocTree`/`activeTocEntry` + `revealHeading(blockId)`.
- Implemented `MarkdownStyleProvider` and `MdldStyleProvider` in `core/src/editor/style/RichTextStyleProviders.kt`.
- Implemented `RichBlockRow` (`app/shared/src/ui/screens/editor/canvas/RichBlockRow.kt`), `SlashCommandPopup` & `LinkEditorPopover` (`app/shared/src/ui/screens/editor/popover/MarkdownPopovers.kt`), and `MdEditorView` (`app/shared/src/ui/screens/editor/MdEditorView.kt`).
- Added `MdEditorControllerTest` and `MdEditorUiTest`.

### Key Files Touched
- `core/src/editor/controller/MdEditorController.kt`: Stage 2 Markdown editor controller.
- `core/src/editor/style/RichTextStyleProviders.kt`: `MarkdownStyleProvider` and `MdldStyleProvider`.
- `app/shared/src/ui/screens/editor/canvas/RichBlockRow.kt`, `app/shared/src/ui/screens/editor/popover/MarkdownPopovers.kt` & `app/shared/src/ui/screens/editor/MdEditorView.kt`: Rich block container UI, popovers, and Stage 2 editor view.
- `core/test/editor/MdEditorControllerTest.kt` & `app/shared/test/ui/screens/editor/MdEditorUiTest.kt`: Verification suites.

### Verification Evidence
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*MdEditorControllerTest*' ./kotlin test -m core -p jvm && TESTBALLOON_INCLUDE_PATTERNS='*MdEditorUiTest*' ./kotlin test -m shared -p jvm`
- Result: All 7 test cases across `MdEditorControllerTest` and `MdEditorUiTest` passed.
