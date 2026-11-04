# 11: Stage 2a — Markdown RichText CRDT Schema, Coalesced Editor Mutations, MarkdownCodec, and MarkdownToc

**What to build:** Define the Stage 2 Markdown CRDT schema (`MdBlock = BlockAttributes` and `MdSpan` wrapping `LWWRegister<MdSpanStyle>` with Peritext `ExpandBehavior` rules), coalesced formatting and structural mutation extensions on `RichTextEditor<MdBlock, MdSpan>`, CommonMark + GFM round-trip parsing and serialization (`MarkdownCodec`) supporting multi-paragraph/multi-block list items via `WrapperId` contiguous equivalence classes and soft line breaks vs block splits, and the hierarchical Table of Contents query API (`MarkdownToc`).

**Blocked by:** 09: FugueId Caret Anchoring, EditorSelection, IncrementalLayoutCache, and BlockStyleProvider Foundation

**Status:** resolved

Type shapes from design specification (`ADR 0011` / `spec.md`):

```kotlin
public typealias MdBlock = BlockAttributes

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
) : Quilted<MdSpan>

public typealias MdRichTextCrdt = RichTextCrdt<MdBlock, MdSpan>
public typealias MdRichTextRope = RichTextRope<MdBlock, MdSpan>
public typealias MdRichTextEditor = RichTextEditor<MdBlock, MdSpan>
public typealias MdRichText = RichText<MdBlock, MdSpan>
```

- [x] `MdBlock = BlockAttributes`, `MdSpanStyle`, `MdSpan`, and the Stage 2 typealiases (`MdRichTextCrdt`, `MdRichTextRope`, `MdRichTextEditor`, `MdRichText`) are defined in `core`, assigning `ExpandBehavior.Both` to `Bold`/`Italic`/`Underline`/`Strikethrough` and `ExpandBehavior.None` to `InlineCode`/`Link`.
- [x] Coalesced mutation extension functions on `RichTextEditor<MdBlock, MdSpan>` are implemented and execute within a single atomic `UndoGroup`: `toggleStyle(range, style)` (unformatting with leading/trailing span splits when `range` is fully covered, or merging overlapping/adjacent matching spans into a single unified `SpanId` over `[unionStart, unionEnd)` otherwise), `setLink`, `updateLink`, `removeLink`, `clearFormatting`, `setBlockKind`, `toggleHeading`, `toggleQuoteWrapper`, `wrapInCallout`, `toggleListItem`, `indentBlock`, `outdentBlock`, and `toggleTaskChecked` (automatically invoking `WrapperProjection.rebindTrailingContiguousWrappers` when unwrapping or splitting a multi-block container).
- [x] `MarkdownCodec` (`MarkdownParser` + `MarkdownSerializer` + `RichTextEditor<MdBlock, MdSpan>.insertMarkdown`) round-trips CommonMark + GFM constructs—including `H1`–`H6` headings, paragraphs, soft line breaks (`Shift+Enter` bare `\n` without `BlockMarker`) vs block splits (`\n` + `BlockMarker`), fenced code blocks with bare internal `\n`s, horizontal rules, blockquotes, callouts (`Note`, `Tip`, `Info`, `Warning`, `Danger`), bullet/ordered/task list items containing multiple paragraphs or nested blocks sharing a `WrapperId`, and inline formatting/link spans—while `rope.text()` yields clean plain text.
- [x] `MarkdownToc` exposes `RichTextRope<BlockAttributes, *>.toc(): List<TocEntry>`, `tocTree(): List<TocNode>`, deterministic duplicate heading slug disambiguation (`slug`, `slug-1`, `slug-2`), and $O(\log N)$ `activeTocEntryAt(index: Int): TocEntry?` / `activeTocEntryAt(position: Position): TocEntry?`.
- [x] `MdRichTextSchemaAndMutationsTest` (including 3-peer mesh convergence and undo/redo invariants), `MarkdownCodecTest`, and `MarkdownTocTest` pass.

## Resolution

### Summary of Changes
- Defined `MdBlock = BlockAttributes`, `MdSpanStyle`, `MdSpan`, and Stage 2 typealiases (`MdRichTextCrdt`, `MdRichTextRope`, `MdRichTextEditor`, `MdRichText`) in `core/src/crdt/markdown/MdRichTextSchema.kt`.
- Implemented coalesced inline and structural mutation extensions on `RichTextEditor<MdBlock, MdSpan>`: `toggleStyle`, `setLink`, `updateLink`, `removeLink`, `clearFormatting`, `setBlockKind`, `toggleHeading`, `toggleQuoteWrapper`, `wrapInCallout`, `toggleListItem`, `indentBlock`, `outdentBlock`, and `toggleTaskChecked` with automatic `WrapperProjection.rebindTrailingContiguousWrappers` propagation.
- Implemented CommonMark + GFM `MarkdownParser`, `MarkdownSerializer`, and `MdRichTextEditor.insertMarkdown` in `core/src/format/markdown/MarkdownCodec.kt`, preserving multi-paragraph/multi-block list items via `WrapperId` contiguous equivalence classes and soft line breaks vs block splits.
- Implemented `TocEntry`, `TocNode`, `toc()`, `tocTree()`, `activeTocEntryAt(index/position)`, `tocEntryBySlug`, and `tocEntryByBlockId` in `core/src/format/markdown/MarkdownToc.kt`.
- Added `MdRichTextSchemaAndMutationsTest` and `MarkdownCodecAndTocTest` verifying schema merge laws, coalesced mutations, 3-peer convergence, round-trip parsing/serialization, and TOC queries.

### Key Files Touched
- `core/src/crdt/markdown/MdRichTextSchema.kt`: Stage 2 Markdown CRDT schema and coalesced `RichTextEditor` mutation helpers.
- `core/src/format/markdown/MarkdownCodec.kt`: `MarkdownParser`, `MarkdownSerializer`, and `insertMarkdown`.
- `core/src/format/markdown/MarkdownToc.kt`: Flat and hierarchical Table of Contents extraction and active heading lookup.
- `core/test/format/markdown/MdRichTextSchemaAndMutationsTest.kt` & `core/test/format/markdown/MarkdownCodecAndTocTest.kt`: Verification suites.

### Verification Evidence
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*MdRichTextSchemaAndMutationsTest*,*MarkdownCodecAndTocTest*' ./kotlin test -m core -p jvm`
- Result: All 9 test cases across both suites passed.
