# 08: Legacy Editor Retirement, Session & Repository Migration, and Verification Architecture

Type: grilling
Status: resolved
Blocked by: 01, 05, 06, 07

## Question

How should the codebase transition from the legacy string/side-table editor pipeline to the new rope-backed 3-stage custom editor architecture, and how should the specification and verification suite be structured?

Specifically:
1. **Retiring Legacy Editor Abstractions**: Which legacy classes and side-tables in `core/src/editor/`, `core/src/repository/`, and `app/shared/src/ui/screens/editor/` (`BlockDecomposer`, `DualCoordinateTranslator`, `AutoTransformRecord`, `EditorBlock` / `EditorSpan` / `SpanStyleType`, `DocumentRepository.documentSpans`, and per-block `BasicTextField` in `BlockViews.kt`) should be deleted vs replaced?
2. **`DocumentRepository`, `ProjectionPipeline` & `DocumentEditorPresenter` Migration**: How should `DocumentRepository` and `DocumentSessionManager` instantiate `Text` vs `MdRichText` vs `MdldRichText` sessions based on `DocTypeId` (e.g., `lava:type:text`, `lava:type:markdown`, `lava:type:markdown-ld`), feed `FTS5SearchProjection` and `QuadStoreProjection` directly from `DocumentSession.rope`, and wire `DocumentEditorPresenter` / `DocumentEditorUi`?
3. **Multiplatform Verification & Testing Strategy**: What deterministic TestBalloon unit/property/convergence test suites in `core/test/` and Compose UI / Circuit test harnesses in `app/shared/test/` are required across Stage 1 (`Text`), Stage 2 (`MdRichText`), and Stage 3 (`MdldRichText`)?
4. **Final Specification (`spec.md`) & ADR 0011 Handoff**: How should `.scratch/custom-editor/spec.md` and `docs/adr/0011-collaborative-rich-text-editor-component.md` be organized so the effort is ready to hand off to implementation ticketing (`/to-tickets` / `/implement`)?

## Answer

### 1. Clean Cutover Retirement of Legacy String & Side-Table Editor Abstractions

The codebase transitions via a **clean cutover replacement** (no deprecated legacy string/side-table adapter layer retained):

- **Deleted Legacy Abstractions & Side-Tables**:
  - `core/src/editor/block/BlockDecomposer.kt`: Deleted completely. Block boundaries, `BlockId`s, `BlockKind`s, and `WrapperProjection` are provided natively by `TextRope.blocks` (`BlockRange`) and `RichTextRope.blocks` (`RichBlockRange<Block>`).
  - `core/src/editor/coords/DualCoordinateTranslator.kt`: Deleted completely. Coordinate translation (`indexToPosition`, `positionToIndex`, `blockAt`, `caretAnchorAt`, `resolveCaretAnchor`, and `resolveInsertEntityIndex(index, bias)`) lives natively in $O(\log N)$ on `BTreeTextRope` and `BTreeRichTextRope`.
  - `core/src/editor/model/EditorBlockModels.kt`:
    - `EditorBlock`, `EditorSpan`, `SpanStyleType`, `BlockType`, `ListItemType`, `CalloutFlavor`, and `AutoTransformRecord` are deleted.
    - Replaced by `BlockRange` / `RichBlockRange<Block>`, `RichSpanRange<Span>`, `BlockAttributes` (`BlockKind`, `BlockWrapper`, `BlockListKind`, `BlockCalloutKind`, `WrapperId`), `MdSpan` / `MdSpanStyle`, and `MdldBlock` / `MdldSpan` (`MDLDPayload`).
  - `DocumentRepository` Span Side-Table (`core/src/repository/DocumentRepository.kt`):
    - Deletes `private val documentSpans`, `getDocumentSpans`, `setDocumentSpans`, `setFormatting`, and `removeFormatting`, as well as full-document `replaceText` round-trips from UI block editing.
  - `app/shared/src/ui/screens/editor/FloatingFormattingToolbar.kt`:
    - Deleted and replaced by the top `EditorActionToolbar` and selection-anchored `EditorInlineActionBar`.
  - Per-Block `BasicTextField` & `pendingLocalTexts` in `app/shared/src/ui/screens/editor/BlockViews.kt`:
    - All per-block `BasicTextField` composables, `FocusRequester` hops, and `pendingLocalTexts` maps are deleted and replaced by `BlockTextCanvas` items inside a single outer `EditorTextInputModifierNode` viewport container.
- **Refactored / Evolved In Place**:
  - `core/src/editor/layout/IncrementalTextLayoutCache.kt` $\to$ Replaced by generic `IncrementalLayoutCache<K : Any, V : Any>` in `core/src/editor/layout/IncrementalLayoutCache.kt` keyed by `BlockId`, paired with `BlockLayoutKey` and `TextLayoutResult` in `app/shared`.
  - `ImeCompositionState` $\to$ Updated to hold `(blockId: BlockId, offsetInBlock: Int, anchor: CaretAnchor, composingText: String, compositionSelection: TextRange)`.
  - `core/src/editor/transform/MarkdownAutoTransforms.kt` $\to$ Rewritten to operate on `MdRichTextRope` / `MdRichTextEditor` (and extended by `MdldAutoTransforms` for `MdldRichTextRope` / `MdldRichTextEditor`) using the two-step native `document.undo()` reversion model.
  - `core/src/editor/command/SlashCommandModels.kt` $\to$ Updated so `SlashAction` and `SlashCommandCatalog` target `BlockKind`, `BlockWrapper`, `MdSpanStyle`, and `MDLDPayload` across Stages 2 and 3.
  - `app/shared/src/ui/screens/editor/QuadInspectorPopover.kt`, `SlashCommandMenuView.kt`, `PresenceOverlay.kt`, `DocumentEditorScreen.kt`, `DocumentEditorPresenter.kt`, and `DocumentEditorUi.kt` $\to$ Migrated to the rope-backed controllers, `VisibleBlockLayoutRegistry`, and `EditorOverlayPositionProvider`.

### 2. `DocTypeId` Sealed Session Dispatch, Repository, Sync & Direct Rope Projection

- **Canonical `DocTypeId` Constants & Sealed `AnyDocumentSession` Hierarchy**:
  - `DocTypeIds` defines the three canonical prose document types:
    - `const val TEXT: String = "lava:type:text"` $\to$ Stage 1 (`Text` / `TextCrdt` / `TextRope` / `TextEditor`)
    - `const val MARKDOWN: String = "lava:type:markdown"` $\to$ Stage 2 (`MdRichText` / `MdRichTextCrdt` / `MdRichTextRope` / `MdRichTextEditor`)
    - `const val MARKDOWN_LD: String = "lava:type:markdown-ld"` $\to$ Stage 3 (`MdldRichText` / `MdldRichTextCrdt` / `MdldRichTextRope` / `MdldRichTextEditor`)
  - `DocumentSession<S : DocumentCrdt<S>, out R : TextRope, E>` implements a sealed `AnyDocumentSession` interface so `DocumentSessionManager` and `DocumentRepository` can manage heterogeneous active sessions while preserving full static type safety:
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

    public sealed class DocumentSession<S : DocumentCrdt<S>, out R : TextRope, E>(...) : AnyDocumentSession {
        abstract override val document: Document<S, R, E>
        override val rope: StateFlow<R> get() = document.rope
        public fun <T> edit(coalesce: Boolean = true, block: E.() -> T): T = document.edit(coalesce, block)
    }

    public class TextDocumentSession(...) : DocumentSession<TextCrdt, TextRope, TextEditor>(...)
    public class MdDocumentSession(...) : DocumentSession<MdRichTextCrdt, MdRichTextRope, MdRichTextEditor>(...)
    public class MdldDocumentSession(...) : DocumentSession<MdldRichTextCrdt, MdldRichTextRope, MdldRichTextEditor>(...)
    ```
- **Multi-Type Persistence (`DocumentPersistence`) & `SyncRepository` Integration**:
  - `DocumentSessionManager.acquireSession(rootId, docId)` resolves `docTypeId` from `TreeRepository` (`DocRef.docTypeId`, defaulting to `DocTypeIds.MARKDOWN_LD` when unspecified) and loads/saves `docs/$docId/content.crdt`, `docs/$docId/content.txt`, and `docs/$docId/frontier.clock`:
    - `lava:type:text`: Encodes/decodes `TextCrdt.serializer()`; writes `rope.text()` to `content.txt`; replicates via `DocumentReplicator.forText`.
    - `lava:type:markdown`: Encodes/decodes `RichTextCrdt.serializer(MdBlock.serializer(), MdSpan.serializer())`; writes `MarkdownSerializer.serialize(rope)` to `content.txt`; replicates via `DocumentReplicator.forRichText(..., MdBlock.serializer(), MdSpan.serializer())`.
    - `lava:type:markdown-ld`: Encodes/decodes `RichTextCrdt.serializer(MdldBlock.serializer(), MdldSpan.serializer())`; writes `MDLDSerializer.serialize(rope)` to `content.txt`; replicates via `DocumentReplicator.forRichText(..., MdldBlock.serializer(), MdldSpan.serializer())`.
    - **Legacy Snapshot Fallback**: If an existing `content.crdt` written before the migration is encoded as `TextCrdt` for a `lava:type:markdown` or `lava:type:markdown-ld` document, the loader falls back to decoding `TextCrdt.text()` (or reading `content.txt`) and parsing it once via `MarkdownParser.parse` or `MDLDParser.parse` into `MdRichText` / `MdldRichText`.
- **Direct Rope-Driven `ProjectionPipeline` (Zero Hot-Path String Re-Parsing)**:
  - `DocumentChangeEvent.ContentChanged` carries `docTypeId: String`, `plainText: String = rope.text()`, and `quads: List<Quad>` (extracted directly from the live `MdldRichTextRope` via `QuadExtractor.extractQuads(rope, docId)` when `session is MdldDocumentSession`, or `emptyList()` for `Text` and `MdRichText` sessions).
  - **`FTS5SearchProjection`**: Indexes `plainText = rope.text()` directly across all three document types without running regex stripping or Markdown/MD-LD parsers.
  - **`QuadStoreProjection` & Primary Document Metadata**: Consumes the `List<Quad>` and primary subject/type/label/comment extracted directly from `MdldRichTextRope.blocks` and `MdldRichTextRope.spans` in $O(B + S)$ without re-running `MDLDParser.parse(peerId, text)` on every edit.
  - **`ProjectionPipeline.rebuildAll()` & `catchUp()`**: Loads each stored document according to its `docTypeId` (`loadDocumentByType`) and projects `rope.text()` and `QuadExtractor.extractQuads(mdldRope, docId)` through the exact same rope-based projection path.
- **`DocumentEditorPresenter` & `DocumentEditorUi` Wiring**:
  - `DocumentEditorPresenter` acquires a `DocumentSessionHandle` for `(screen.rootId, screen.docId)` inside a retained scope (`DisposableEffect` / `RetainedEffect` releasing the handle on disposal) and instantiates the matching stage controller (`TextEditorController`, `MdEditorController`, or `MdldEditorController`) bound directly to `session.document`.
  - `DocumentEditorUi` renders the shared document header (`title`, `EditorActionToolbar` populated with stage-specific toolbar slots, `PresenceDensityToolbar`, and `CollaboratorHeaderRoster`), the shared virtualized `LazyColumn` of `BlockTextCanvas` items wrapped in `EditorTextInputModifierNode`, `PresenceOverlay`, `ScrollbarAwarenessTrack`, and the single mutually exclusive `ActiveEditorOverlay` popup anchored via `EditorOverlayPositionProvider`.

### 3. Stage-Gated Multiplatform Verification & Testing Architecture

All test suites use **TestBalloon** (`testSuite("...")` with `test("...")`) and run across JVM and multiplatform targets (`TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test`):

- **Stage 1 (`Text` / `TextRope` / `TextEditor`) Verification**:
  - `core/test/editor/IncrementalLayoutCacheTest.kt`: Verifies $O(1)$ cache hit/miss counters, `BlockId` invalidation, and `retainAll` pruning.
  - `core/test/crdt/TextCaretAnchorTest.kt`: Property and unit tests for `TextRope.caretAnchorAt` and `resolveCaretAnchor` across concurrent insertions, deletions, undo/redo, and causal compaction.
  - `core/test/editor/TextEditorControllerTest.kt`: Headless controller tests for typing with 750ms coalescing, `Enter` block splitting, `Backspace`/`Delete` block joining, grapheme/word/line caret navigation, `preferredX` vertical movement, `ImeCompositionState` local buffering + atomic commit + concurrent remote patch re-anchoring, clipboard `Copy`/`Cut`/`Paste`, and `EditorMode.Edit` vs `EditorMode.View` transitions.
  - `app/shared/test/ui/screens/editor/TextEditorUiTest.kt`: Compose UI tests verifying `BlockId`-keyed `LazyColumn` virtualization, zero re-measurement of untouched blocks on keystroke, pointer multi-click and cross-block drag selection, and read-only `View` mode behavior.
- **Stage 2 (`MdRichText` / `MdRichTextRope` / `MdRichTextEditor`) Verification**:
  - `core/test/crdt/MdRichTextSchemaAndMutationsTest.kt`: Unit, property, and 3-peer mesh convergence tests for `MdBlock` (`BlockAttributes` + `WrapperId` contiguous equivalence classes), `MdSpan` (`LWWRegister<MdSpanStyle>` + `ExpandBehavior`), `toggleStyle` (full coverage unformat, partial overlap split, adjacent union merge), `setLink`/`updateLink`/`removeLink`, and multi-block `ListItem`/`Blockquote`/`Callout` wrapper rebinding on split, unwrap, indent, and outdent.
  - `core/test/format/markdown/MarkdownCodecTest.kt`: Round-trip parser/serializer property tests across headings, soft breaks (`Shift+Enter` bare `\n`) vs block splits (`\n` + `BlockMarker`), fenced code blocks with internal newlines, callouts, blockquotes, multi-paragraph list items, and nested inline spans.
  - `core/test/format/markdown/MarkdownTocTest.kt`: Tests for `toc()`, `tocTree()`, duplicate heading slug disambiguation, and $O(\log N)$ `activeTocEntryAt(index)` / `activeTocEntryAt(position)`.
  - `core/test/editor/MdEditorControllerTest.kt` & `app/shared/test/ui/screens/editor/MdEditorUiTest.kt`: Tests for structural key rules (`Enter`, `Mod+Enter`, `Shift+Enter`, `Backspace` at column 0, `Tab`/`Shift+Tab`), two-step Markdown auto-transforms with single-`Backspace` `document.undo()` reversion, `/` slash command palette, task checkbox toggling in `Edit` vs read-only `View` mode, and `revealHeading(blockId)`.
- **Stage 3 (`MdldRichText` / `MdldRichTextRope` / `MdldRichTextEditor`) Verification**:
  - `core/test/crdt/MdldRichTextSchemaTest.kt`: Semilattice `piece` laws (commutativity, associativity, idempotence) for `MDLDPayload` (including `Assert`/`Retract` polarity invariants), `MdldBlock`, and `MdldSpan` (`Formatting` + `Semantic`), plus automatic `removeSpan` when a semantic carrier's text is deleted and atomic restoration on `document.undo()`.
  - `core/test/format/mdld/MDLDCodecAndQuadExtractorTest.kt`: Round-trip `MDLDParser` + `MDLDSerializer` tests (`[prefix] <IRI>`, block `{...}`, inline `[carrier] {...}`, and combined styled `**carrier** {...}`) and `QuadExtractor.extractQuads` tests verifying zero phantom quads on empty carriers.
  - `core/test/format/mdld/MdldCompletionAndEntityResolutionTest.kt`: Tests for `CompositeMdldCompletionProvider` (Active Document + Workspace `QuadStoreProjection` + `BuiltInOntologyVocabularyProvider` with CURIE compaction), `MdldRichTextRope.resolveEntity`, and rope-backed `FragmentResolver.resolve`.
  - `app/shared/test/ui/screens/editor/MdldEditorUiTest.kt`: Tests for zero-offset `Semantic Pill` canvas rendering (`1:1` character offset mapping without `\uFFFC`), `ExpandBehavior.None` boundary typing, `@` and `{` completion popups, `QuadInspectorPopover` live preview and mutation in `Edit` mode vs read-only inspection in `View` mode, `Mod+Click` (`Edit`) vs direct click (`View`) routing via `SemanticLinkRouter`, and `revealEntity(iri)`.
- **Cross-Stage Polish & Repository Migration Verification**:
  - `core/test/editor/syntax/CodeSyntaxHighlighterTest.kt`: Tokenization tests across all 10 built-in languages and alias resolution.
  - `app/shared/test/ui/screens/editor/EditorOverlayPositionProviderTest.kt`: Geometry unit tests for `AboveCenter`, `BelowStart`, and `BelowCenter` placement, top/bottom viewport flip, horizontal window clamping, and `ActiveEditorOverlay` mutual exclusion.
  - `core/test/repository/MultiTypeDocumentSessionAndProjectionTest.kt`: End-to-end persistence, 3-peer `DocumentReplicator` sync, causal compaction, and rope-driven `FTS5SearchProjection` / `QuadStoreProjection` tests across `lava:type:text`, `lava:type:markdown`, and `lava:type:markdown-ld`.

### 4. Final Specification (`.scratch/custom-editor/spec.md`) & `ADR 0011` Handoff Structure

- **`.scratch/custom-editor/spec.md`**:
  - Synthesizes all decisions from ADR 0019 and Tickets 01–08 into a self-contained implementation specification structured into:
    1. **Architecture Overview & Core Principles** (CRDT & `MetricBTree` rope foundation, generic `DocumentSession<S, R, E>` / `AnyDocumentSession`, `FugueId` caret anchoring, `BlockStyleProvider`, `IncrementalLayoutCache`, and `EditorMode.Edit` / `View` duality).
    2. **Stage 1 — Pure Text Editor (`lava:type:text` / `Text` / `TextRope` / `TextEditor`)**.
    3. **Stage 2 — Rich Text Markdown Editor (`lava:type:markdown` / `MdRichText` / `MdRichTextRope` / `MdRichTextEditor`)**.
    4. **Stage 3 — MD-LD Linked Data Editor (`lava:type:markdown-ld` / `MdldRichText` / `MdldRichTextRope` / `MdldRichTextEditor`)**.
    5. **Cross-Stage Polish: Headless Syntax Highlighting (`CodeSyntaxHighlighter`) & Overlay Positioning Geometry (`VisibleBlockLayoutRegistry` + `EditorOverlayPositionProvider`)**.
    6. **Legacy Retirement, Session/Repository/Projection Migration & Phased Implementation Plan**.
    7. **Multiplatform Verification & Testing Matrix**.
- **`docs/adr/0011-collaborative-rich-text-editor-component.md`**:
  - Updated to supersede the legacy `BlockDecomposer` / `DualCoordinateTranslator` / per-block `BasicTextField` design with the 3-stage rope-backed custom editor architecture (`Document<S, R, E>`, `BlockId`-keyed `LazyColumn` over `BlockTextCanvas`, single outer `EditorTextInputModifierNode`, `FugueId`-anchored `CaretPosition` + `CaretBias`, two-step `document.undo()` auto-transforms, zero-offset `Semantic Pill` canvas decorations, and `VisibleBlockLayoutRegistry` + `EditorOverlayPositionProvider`).
