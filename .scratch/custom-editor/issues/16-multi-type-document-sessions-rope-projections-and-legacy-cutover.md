# 16: Multi-Type AnyDocumentSession, Rope-Driven ProjectionPipeline, Circuit DocumentEditorScreen Cutover, and Legacy Editor Retirement

**What to build:** Cut over `DocumentSessionManager`, `DocumentRepository`, `SyncRepository`, `ProjectionPipeline`, and `DocumentEditorPresenter` / `DocumentEditorUi` to the sealed multi-type `AnyDocumentSession` hierarchy (`TextDocumentSession`, `MdDocumentSession`, `MdldDocumentSession`) dispatched by `DocTypeId` (`lava:type:text`, `lava:type:markdown`, `lava:type:markdown-ld`), feed `FTS5SearchProjection` and `QuadStoreProjection` directly from the live rope without hot-path string re-parsing, and delete all retired legacy string/side-table editor classes.

**Blocked by:** 10: Stage 1 — Pure Text Editor Controller, Single Input Node, BlockTextCanvas, and IME Bridge, 12: Stage 2b — Markdown Editor Controller, Structural Keys, Two-Step Auto-Transforms, Toolbars, and Rich Block UI, 13: Cross-Stage Code Block Syntax Highlighting and CodeLanguagePickerPopover, 15: Stage 3b — MD-LD Zero-Offset Semantic Pill Rendering, Composite Completion, QuadInspectorPopover, Semantic Link Navigation, and revealEntity

**Status:** ready-for-agent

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

- [ ] `DocTypeIds` (`lava:type:text`, `lava:type:markdown`, `lava:type:markdown-ld`), sealed `AnyDocumentSession`, and parameterized `DocumentSession<S, R, E>` (`TextDocumentSession`, `MdDocumentSession`, `MdldDocumentSession`) are implemented, passively observing `document.rope` and `document.mutations` to update session state, persist to `DurableStore`, and emit `DocumentChangeEvent.ContentChanged`.
- [ ] `DocumentPersistence`, `DocumentSessionManager`, `DocumentRepository`, and `SyncRepository` load, save, and replicate `TextCrdt`, `MdRichTextCrdt`, and `MdldRichTextCrdt` according to `DocTypeId`, including a one-time fallback migration for legacy `TextCrdt`-encoded Markdown/MD-LD snapshots.
- [ ] `ProjectionPipeline` (both incremental `DocumentChangeEvent.ContentChanged` handling and `rebuildAll()` / `catchUp()`) feeds `FTS5SearchProjection` directly from `rope.text()` and `QuadStoreProjection` directly from `QuadExtractor.extractQuads(mdldRope, docId)` without re-parsing raw strings on every edit.
- [ ] `DocumentEditorPresenter` and `DocumentEditorUi` acquire `DocumentSessionHandle` for `(screen.rootId, screen.docId)`, bind the matching stage controller (`TextEditorController`, `MdEditorController`, or `MdldEditorController`) directly to `session.document`, wire initial fragment/entity reveal (`screen.initialFragment`), and integrate `PresenceOverlay` (via `VisibleBlockLayoutRegistry` and `CaretAnchor`-resolved remote carets), `PresenceDensityToolbar`, `CollaboratorHeaderRoster`, `FollowMode`, and `ScrollbarAwarenessTrack`.
- [ ] All legacy string/side-table editor classes and methods are deleted cleanly (`BlockDecomposer.kt`, `DualCoordinateTranslator.kt`, `EditorBlock`/`EditorSpan`/`SpanStyleType`/`BlockType`/`AutoTransformRecord` in `EditorBlockModels.kt`, `DocumentRepository.documentSpans`/`getDocumentSpans`/`setDocumentSpans`/`setFormatting`/`removeFormatting`, `FloatingFormattingToolbar.kt`, and per-block `BasicTextField` views in `BlockViews.kt`).
- [ ] `MultiTypeDocumentSessionAndProjectionTest`, `DocumentEditorCircuitTest`, and the full multiplatform test suite (`TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test`) pass across `core` and `app/shared`.
