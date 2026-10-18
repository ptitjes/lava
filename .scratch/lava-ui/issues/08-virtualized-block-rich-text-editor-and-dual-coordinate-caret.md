# 08: Virtualized Block-Segmented Rich-Text Editor and Dual-Coordinate Caret Translation

**What to build:** A collaborative rich-text editor that segments documents into independent block composables within a virtualized list, caches layout calculations incrementally, translates bidirectionally between visible Unicode Caret Indices and CRDT Entity Indices, and enforces Peritext style boundary expansion rules.

**Blocked by:** 01: Core Domain Repositories and Circuit Presentation Scaffold, 04: Binary Space Partitioning Editor Grid, Tab Docking, and Multi-Window Tear-Off

**Status:** resolved

- [x] Documents decompose into independent block composables (Paragraph, Heading, ListItem, CodeBlock, Blockquote, Callout, Table) rendered within a virtualized list.
- [x] Keystrokes or remote updates invalidate only the affected block's text layout cache, preserving 60fps rendering regardless of document length.
- [x] Bidirectional translation accurately maps between visible Unicode Caret Indices and internal CRDT Entity Indices.
- [x] Formatting styles inherit across contiguous typing boundaries, while semantic annotations strictly prevent style expansion outside anchor boundaries.

## Resolution

### Summary of Changes
- Implemented `BlockType` and `EditorBlock` models decomposing markdown into 7 independent block types: Paragraph, Heading (levels 1-6), ListItem (bullet, ordered, task), CodeBlock, Blockquote, Callout (Note, Tip, Info, Warning, Danger), and Table.
- Implemented `IncrementalTextLayoutCache` ensuring keystrokes and remote updates invalidate strictly the affected block's layout cache in O(1) time while keeping unaffected blocks cached.
- Implemented `DualCoordinateTranslator` providing bidirectional translation between visible Unicode indices and CRDT Entity indices, mapping document/block coordinates, and enforcing Peritext boundary expansion rules (inheriting formatting styles for contiguous typing, strictly preventing expansion for semantic annotations).
- Updated `DocumentEditorContract` and `DocumentEditorPresenter` to manage block decomposition, spans, layout caching, dual coordinates, and editor UI events (insert, delete, format, task toggle, block split/type change).
- Built Compose UI block composables (`BlockViews.kt`) and virtualized `DocumentEditorView` with collaborator presence overlays.
- Added comprehensive unit and UI test suites in `core/test/` and `app/shared/test/`.

### Key Files Touched
- `core/src/editor/EditorBlockModels.kt`: Block types, span styles, and `EditorBlock` models.
- `core/src/editor/IncrementalTextLayoutCache.kt`: Incremental layout calculation cache with reconciliation and invalidation.
- `core/src/editor/BlockDecomposer.kt`: Parser decomposing raw markdown into structured blocks and projecting spans.
- `core/src/editor/DualCoordinateTranslator.kt`: Bidirectional caret translation and Peritext boundary expansion rules.
- `core/src/circuit/DocumentEditorContract.kt`: Circuit UI contracts and presenter implementation.
- `app/shared/src/ui/editor/BlockViews.kt`: Compose block composables for all 7 block types and formatted text rendering.
- `app/shared/src/ui/editor/DocumentEditorView.kt`: Virtualized `LazyColumn` document editor and presence overlay.
- `core/test/BlockDecompositionAndLayoutCacheTest.kt`: Unit tests for block decomposition and incremental cache invalidation.
- `core/test/DualCoordinateTranslationAndPeritextTest.kt`: Tests for dual-coordinate translation and boundary expansion rules.
- `app/shared/test/DocumentEditorUiTest.kt`: Circuit presenter and UI interaction test suite.

### Verification Evidence
- Command: `./kotlin test -p jvm -m core`
- Result: 221 tests passed (128 containers, 0 failed).
- Command: `./kotlin test -p jvm -m shared`
- Result: 31 tests passed (22 containers, 0 failed).
- Command: `./kotlin build`
- Result: Multiplatform compilation and test builds successful across all targets.
