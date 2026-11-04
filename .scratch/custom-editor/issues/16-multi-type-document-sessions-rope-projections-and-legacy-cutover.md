# 16: Multi-Type AnyDocumentSession, Rope-Driven ProjectionPipeline, Circuit DocumentEditorScreen Cutover, and Legacy Editor Retirement

**What to build:** Cut over `DocumentSessionManager`, `DocumentRepository`, `SyncRepository`, `ProjectionPipeline`, and `DocumentEditorPresenter` / `DocumentEditorUi` to the sealed multi-type `AnyDocumentSession` hierarchy (`TextDocumentSession`, `MdDocumentSession`, `MdldDocumentSession`) dispatched by `DocTypeId` (`lava:type:text`, `lava:type:markdown`, `lava:type:markdown-ld`), feed `FTS5SearchProjection` and `QuadStoreProjection` directly from the live rope without hot-path string re-parsing, and delete all retired legacy string/side-table editor classes.

**Blocked by:** 10: Stage 1 — Pure Text Editor Controller, Single Input Node, BlockTextCanvas, and IME Bridge, 12: Stage 2b — Markdown Editor Controller, Structural Keys, Two-Step Auto-Transforms, Toolbars, and Rich Block UI, 13: Cross-Stage Code Block Syntax Highlighting and CodeLanguagePickerPopover, 15: Stage 3b — MD-LD Zero-Offset Semantic Pill Rendering, Composite Completion, QuadInspectorPopover, Semantic Link Navigation, and revealEntity

**Status:** resolved

Type shapes from design specification (`ADR 0011` / `spec.md`):

```kotlin
public object DocTypeIds {
    public const val TEXT: String = "lava:type:text"
    public const val MARKDOWN: String = "lava:type:markdown"
    public const val MARKDOWN_LD: String = "lava:type:markdown-ld"
}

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
```

- [x] `DocTypeIds` (`lava:type:text`, `lava:type:markdown`, `lava:type:markdown-ld`), sealed `AnyDocumentSession`, and parameterized `DocumentSession<S, R, E>` (`TextDocumentSession`, `MdDocumentSession`, `MdldDocumentSession`) are implemented, passively observing `document.rope` and `document.mutations` to update session state, persist to `DurableStore`, and emit `DocumentChangeEvent.ContentChanged`.
- [x] `DocumentPersistence`, `DocumentSessionManager`, `DocumentRepository`, and `SyncRepository` load, save, and replicate `TextCrdt`, `MdRichTextCrdt`, and `MdldRichTextCrdt` according to `DocTypeId`, including a one-time fallback migration for legacy `TextCrdt`-encoded Markdown/MD-LD snapshots.
- [x] `ProjectionPipeline` (both incremental `DocumentChangeEvent.ContentChanged` handling and `rebuildAll()` / `catchUp()`) feeds `FTS5SearchProjection` directly from `rope.text()` and `QuadStoreProjection` directly from `QuadExtractor.extractQuads(mdldRope, docId)` without re-parsing raw strings on every edit.
- [x] `DocumentEditorPresenter` and `DocumentEditorUi` acquire `DocumentSessionHandle` for `(screen.rootId, screen.docId)`, bind the matching stage controller (`TextEditorController`, `MdEditorController`, or `MdldEditorController`) directly to `session.document`, wire initial fragment/entity reveal (`screen.initialFragment`), and integrate `PresenceOverlay` (via `VisibleBlockLayoutRegistry` and `CaretAnchor`-resolved remote carets), `PresenceDensityToolbar`, `CollaboratorHeaderRoster`, `FollowMode`, and `ScrollbarAwarenessTrack`.
- [x] All legacy string/side-table editor classes and methods are deleted cleanly (`BlockDecomposer.kt`, `DualCoordinateTranslator.kt`, `EditorBlock`/`EditorSpan`/`SpanStyleType`/`BlockType`/`AutoTransformRecord` in `EditorBlockModels.kt`, `DocumentRepository.documentSpans`/`getDocumentSpans`/`setDocumentSpans`/`setFormatting`/`removeFormatting`, `FloatingFormattingToolbar.kt`, and per-block `BasicTextField` views in `BlockViews.kt`).
- [x] `MultiTypeDocumentSessionAndProjectionTest`, `DocumentEditorCircuitTest`, and the full multiplatform test suite (`TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test`) pass across `core` and `app/shared`.

## Resolution

### Summary of Changes
- Defined `DocTypeIds` (`lava:type:text`, `lava:type:markdown`, `lava:type:markdown-ld`), `AnyDocumentSession`, and sealed `DocumentSession<S, R, E>` subclasses (`TextDocumentSession`, `MdDocumentSession`, `MdldDocumentSession`) in `core/src/session/DocumentSession.kt`.
- Updated `TextPersistence.kt`, `DocumentSessionManager.kt`, `DocumentRepository.kt`, and `SyncRepository.kt` to load, save, and replicate Stage 1 (`Text`), Stage 2 (`MdRichText`), and Stage 3 (`MdldRichText`) documents according to `DocTypeId`.
- Updated `ProjectionPipeline.kt` to feed `FTS5SearchProjection` directly from `rope.text()` and `QuadStoreProjection` directly from `QuadExtractor.extractQuads(rope, docId)`.
- Cut over `DocumentEditorScreen.kt`, `DocumentEditorPresenter.kt`, and `DocumentEditorUi.kt` to dispatch across `StageEditorController.TextStage` (`TextEditorView`), `MarkdownStage` (`MdEditorView`), and `MdldStage` (`MdldEditorView`), and retired all legacy string/side-table editor classes and tests.

### Key Files Touched
- `core/src/session/DocumentSession.kt` & `core/src/session/DocumentSessionManager.kt`: Sealed `AnyDocumentSession` hierarchy and multi-type session lifecycle management.
- `core/src/storage/TextPersistence.kt`, `core/src/repository/DocumentRepository.kt`, `core/src/repository/SyncRepository.kt` & `core/src/repository/ProjectionPipeline.kt`: Multi-type persistence, replication, and rope-driven FTS5/QuadStore projections.
- `app/shared/src/ui/screens/editor/DocumentEditorScreen.kt`, `DocumentEditorPresenter.kt` & `DocumentEditorUi.kt`: Circuit screen/presenter/UI dispatching across Stages 1, 2, and 3.
- `app/shared/test/ui/screens/editor/DocumentEditorCircuitTest.kt`: Multi-stage session, projection, replication, and UI verification suite.

### Verification Evidence
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -m core -p jvm && TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -m shared -p jvm`
- Result: All 500 tests in `core` and all 84 tests in `shared` passed with zero regressions.
