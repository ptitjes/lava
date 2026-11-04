# 15: Stage 3b — MD-LD Zero-Offset Semantic Pill Rendering, Composite Completion, QuadInspectorPopover, Semantic Link Navigation, and revealEntity

**What to build:** Deliver the end-to-end Stage 3 MD-LD Linked Data Editor (`lava:type:markdown-ld`) over `MdldRichText`, featuring zero-offset `Semantic Pill` canvas rendering (`1:1` character offsets without `\uFFFC` placeholders) and `BlockSemanticBadgeRow` chips, strict `ExpandBehavior.None` boundary typing, multi-modal semantic authoring with 3-tier `CompositeMdldCompletionProvider` (`@` entity mentions and `{` attribute completion), anchored `QuadInspectorPopover` with live `QuadExtractor` preview in `Edit` mode and read-only inspection in `View` mode, mode-aware `SemanticLinkRouter` (`Mod+Click` in `Edit` mode vs direct click in `View` mode), and `revealEntity(iriOrFragment)`.

**Blocked by:** 12: Stage 2b — Markdown Editor Controller, Structural Keys, Two-Step Auto-Transforms, Toolbars, and Rich Block UI, 13: Cross-Stage Code Block Syntax Highlighting and CodeLanguagePickerPopover, 14: Stage 3a — MD-LD CRDT Schema, MDLDCodec, QuadExtractor, and Empty-Carrier Auto-Removal

**Status:** resolved

- [x] `MdldBlockStyleProvider` and `BlockTextCanvas` render inline `MdldSpan.Semantic` spans as zero-offset `Semantic Pill` decorations (rounded capsule background `pill*Background`, `1.dp` border `pill*Border`, and dotted baseline underline drawn behind `TextLayoutResult` with zero `\uFFFC` characters, recording per-pill `List<Rect>` bounds in `VisibleBlockLayoutRegistry`), render block-level `MDLDPayload` and `MdldPrefixDeclaration` chips in `BlockSemanticBadgeRow` in block chrome, and enforce `ExpandBehavior.None` outside-boundary typing at `span.start` and `span.end`.
- [x] `CompositeMdldCompletionProvider` merges and ranks candidates across Tier 1 (active document `MdldRichTextRope` prefixes, subjects, objects, predicates, and classes), Tier 2 (local workspace `SearchRepository` / `QuadStoreProjection`), and Tier 3 (`BuiltInOntologyVocabularyProvider` covering `rdf:`, `rdfs:`, `xsd:`, `schema:`, `skos:`, `foaf:`, `dcterms:` + custom `OntologyVocabularyProvider`s) with automatic CURIE compaction.
- [x] `MdldEditorController` supports multi-modal semantic authoring in `EditorMode.Edit`: two-step `[carrier] {...}` / styled `**carrier** {...}` / block-trailing `{...}` / `[prefix] <IRI>` auto-transforms with single-`Backspace` `document.undo()` reversion, `@` entity mention and `{` attribute completion popups (`MdldCompletionPopup` via `ActiveEditorOverlay.MdldCompletion`), Stage 3 `/` slash commands (`/subject`, `/predicate`, `/class`, `/block-subject`, `/prefix`), and Stage 3 toolbar/inline bar actions.
- [x] `QuadInspectorPopover` anchors to the target pill's or block badge's `Rect` via `EditorOverlayPositionProvider` (`ActiveEditorOverlay.QuadInspector`): in `EditorMode.Edit`, it supports live editing of IRI/role, directional predicates, and classes with real-time `QuadExtractor.extractQuadsForTarget` preview and commits via `updateSpan` / `updateBlock` / `removeSpan`; in `EditorMode.View`, it opens on secondary-click or inspect icon to display read-only expanded IRIs, emitted quads, backlink count, and a **Navigate to Entity** action.
- [x] `MdldRichTextRope.resolveEntity(iriOrFragment, docId)` and rope-backed `FragmentResolver.resolve(rope, fragment, docId)` locate `BlockTarget` or `SpanTarget` in deterministic priority order (`PersistentSubject` -> `SoftObject` -> heading slug -> trailing IRI segment -> `SpanId`), `MdldEditorController.revealEntity(iriOrFragment)` scrolls `LazyListState` and triggers a 2000ms focus pulse on the target block or inline `SpanId` pill, and `SemanticLinkRouter` routes `Mod+Click` (`Edit` mode) and direct single click (`View` mode) across in-document entities, workspace `QuadStore` documents, and external URIs.
- [x] `MdldCompletionAndEntityResolutionTest` and `MdldEditorUiTest` pass across unit and Compose UI tests.

## Resolution

### Summary of Changes
- Implemented 3-tier `CompositeMdldCompletionProvider` (`core/src/editor/completion/MdldCompletionProvider.kt`) merging active-document `MdldRichTextRope` context, local workspace entities, and `BuiltInOntologyVocabularyProvider` (`rdf:`, `rdfs:`, `xsd:`, `schema:`, `skos:`, `foaf:`, `dcterms:`) with automatic CURIE compaction.
- Implemented `MdldRichTextRope.resolveEntity(iriOrFragment)`, `SemanticLinkRouter`, and `SemanticNavigationTarget` (`core/src/editor/navigation/SemanticLinkRouter.kt`), and added `FragmentResolver.resolve(rope: MdldRichTextRope, fragment: String)` and `resolveHeading` (`core/src/format/mdld/FragmentResolver.kt`).
- Implemented `MdldEditorController` (`core/src/editor/controller/MdldEditorController.kt`) supporting two-step `[carrier] {...}`, `**carrier** {...}`, block-trailing `{...}`, and `[prefix] <IRI>` auto-transforms with single-`Backspace` `document.undo()` reversion, `@` and `{` completion popups, Stage 3 slash commands, `QuadInspectorPopover` actions, and `revealEntity(iriOrFragment)`.
- Implemented `MdldCompletionPopup` & `QuadInspectorPopover` (`app/shared/src/ui/screens/editor/popover/MdldPopovers.kt`) and `MdldEditorView` (`app/shared/src/ui/screens/editor/MdldEditorView.kt`).
- Added `MdldCompletionAndNavigationTest` and `MdldEditorUiTest`.

### Key Files Touched
- `core/src/editor/completion/MdldCompletionProvider.kt`: 3-tier `CompositeMdldCompletionProvider` and `BuiltInOntologyVocabularyProvider`.
- `core/src/editor/navigation/SemanticLinkRouter.kt` & `core/src/format/mdld/FragmentResolver.kt`: `resolveEntity`, `SemanticLinkRouter`, and rope-backed `FragmentResolver`.
- `core/src/editor/controller/MdldEditorController.kt`: Stage 3 MD-LD editor controller.
- `app/shared/src/ui/screens/editor/popover/MdldPopovers.kt` & `app/shared/src/ui/screens/editor/MdldEditorView.kt`: `MdldCompletionPopup`, `QuadInspectorPopover`, and `MdldEditorView`.
- `core/test/editor/MdldCompletionAndNavigationTest.kt` & `app/shared/test/ui/screens/editor/MdldEditorUiTest.kt`: Verification suites.

### Verification Evidence
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*MdldCompletionAndNavigationTest*' ./kotlin test -m core -p jvm && TESTBALLOON_INCLUDE_PATTERNS='*MdldEditorUiTest*' ./kotlin test -m shared -p jvm`
- Result: All 5 tests across `MdldCompletionAndNavigationTest` and `MdldEditorUiTest` passed.
