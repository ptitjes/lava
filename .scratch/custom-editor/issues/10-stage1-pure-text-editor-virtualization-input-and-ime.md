# 10: Stage 1 — Pure Text Editor Controller, Single Input Node, BlockTextCanvas, and IME Bridge

**What to build:** Deliver the standalone, end-to-end Stage 1 Pure Text Editor (`lava:type:text`) bound directly to `Text` (`Document<TextCrdt, TextRope, TextEditor>`), featuring `BlockId`-keyed `LazyColumn` block virtualization over lightweight `BlockTextCanvas` items, a single outer `EditorTextInputModifierNode` (`PlatformTextInputModifierNode`) with local-only `ImeCompositionState` buffering, full keyboard editing and cross-block navigation with `preferredX` memory, multi-click and auto-scrolling cross-block drag selection, clipboard and undo/redo support, extensible top and inline selection toolbars, unified `EditorOverlayPositionProvider` popup geometry, and toggled `EditorMode.Edit` / `EditorMode.View`.

**Blocked by:** 09: FugueId Caret Anchoring, EditorSelection, IncrementalLayoutCache, and BlockStyleProvider Foundation

**Status:** ready-for-agent

Type shapes from design specification (`ADR 0011` / `spec.md`):

```kotlin
public data class ImeCompositionState(
    public val blockId: BlockId,
    public val offsetInBlock: Int,
    public val anchor: CaretAnchor,
    public val composingText: String,
    public val compositionSelection: IntRange = composingText.length..composingText.length,
)

public sealed interface ActiveEditorOverlay {
    public data object None : ActiveEditorOverlay
    public data object InlineActionBar : ActiveEditorOverlay
    public data object SlashCommandMenu : ActiveEditorOverlay
    public data object MdldCompletion : ActiveEditorOverlay
    public data object LinkPopover : ActiveEditorOverlay
    public data object QuadInspector : ActiveEditorOverlay
    public data object CodeLanguagePicker : ActiveEditorOverlay
}
```

- [ ] `TextEditorController` binds directly to `Text` (`document.rope` and `document.edit(coalesce = true)` / `undo()` / `redo()`), implementing 750ms coalesced character typing, `Enter` block splitting (`coalesce = false`), `Backspace`/`Delete` (selection deletion, grapheme cluster deletion, word/line deletion, and cross-block `\n` joining), `Undo`/`Redo`, and automatic `CaretAnchor` re-resolution when `document.rope` emits remote merges or compactions.
- [ ] `TextEditorController` supports intra- and cross-block caret navigation (`Left`, `Right`, `Home`, `End`, word/line jumps, and `Up`/`Down`/`PageUp`/`PageDown` preserving `preferredX: Float` across soft-wrapped visual lines and adjacent blocks), `Shift` selection extension, and clipboard `Copy` (`Cmd/Ctrl+C`), `Cut` (`Cmd/Ctrl+X`), `Paste` (`Cmd/Ctrl+V` with `\r\n`/`\r` to `\n` normalization), and `Select All` (`Cmd/Ctrl+A`).
- [ ] `ImeCompositionState` buffers uncommitted platform IME compositions (`SetComposingText`, dead keys) strictly in local controller state with zero intermediate CRDT mutations, commits finalized text atomically via `document.edit(coalesce = true) { replace(...) }`, and re-anchors `imeComposition.anchor` via `rope.resolveCaretAnchor(...)` during concurrent remote patches without interrupting the active IME session.
- [ ] The Compose UI (`TextEditorView`) virtualizes `rope.blocks` in a `LazyColumn` keyed by `BlockId` using `IncrementalLayoutCache<BlockLayoutKey, TextLayoutResult>`, mounts a single outer focus target, hardware key handler, pointer selection gesture detector (single-click caret placement, double-click word selection, triple-click block selection, and cross-block drag selection with `32.dp` viewport edge auto-scroll), and `EditorTextInputModifierNode` (`PlatformTextInputModifierNode`), and renders each block via `BlockTextCanvas` registered in `VisibleBlockLayoutRegistry`.
- [ ] `VisibleBlockLayoutRegistry`, `EditorOverlayPositionProvider` (supporting `AboveCenter`, `BelowStart`, and `BelowCenter` with automatic vertical above/below viewport flip and horizontal window clamping), mutually exclusive `ActiveEditorOverlay`, `EditorActionToolbar`, and selection-anchored `EditorInlineActionBar` (150ms settle debounce) operate across `EditorMode.Edit` and read-only selectable `EditorMode.View` (where the caret and mutations are disabled while selection and `Copy` remain active).
- [ ] `TextEditorControllerTest`, `EditorOverlayPositionProviderTest`, and `TextEditorUiTest` pass across unit and Compose UI tests (verifying $O(1)$ layout cache hits on untouched blocks during typing, IME isolation, `preferredX` vertical navigation, cross-block selection, overlay viewport flipping, and `Edit`/`View` mode switching).
