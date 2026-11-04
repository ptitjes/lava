# 06: Stage 3b — MD-LD Text Editor: Entity Completion, Semantic Link Navigation, and Reveal Entity API

Type: grilling
Status: resolved
Blocked by: 04, 05

## Question

How should the MD-LD text editor support interactive entity/ontology completion, semantic link navigation across Edit and View modes, and the API to reveal linked entities?

Specifically:
1. **Enriched Editing & Entity/Predicate Completion**: How are semantic annotations authored and edited in the MD-LD editor (e.g., inline `{...}` / `@` triggers, slash commands, or toolbar actions), and how does the completion provider query local entities/predicates/classes from `QuadStoreProjection` as well as external known entities/vocabularies?
2. **Interactive Quad Inspector & Live Mutation**: How does clicking or invoking the inspector on a `Semantic Pill` or block LD badge open the anchored `QuadInspectorPopover`, preview emitted RDF quads in real time, and apply updates via `RichTextEditor.updateSpan` / `updateBlock`?
3. **Semantic Link Navigation (`Ctrl+Click` in Edit Mode, Click in View Mode)**: How should pointer hit-testing and modifier key handling implement `Ctrl+Click` (or `Cmd+Click` on macOS) navigation on semantic pills and Markdown links in Edit mode versus single-click navigation in View mode, and how are internal workspace entities vs external URLs routed?
4. **API to Reveal a Linked Entity**: What is the exact API contract on the MD-LD editor/session to reveal a linked entity (`revealEntity(iri)` / fragment resolution to the defining `BlockId` or `SpanId`, scrolling the virtualized `LazyColumn` to bring the entity into view, and triggering the focus highlight pulse)?

## Answer

### 1. Multi-Modal Semantic Authoring & Pluggable Composite Completion (`MdldCompletionProvider`)

- **Four Authoring Entry Points in `EditorMode.Edit`**:
  1. **Live MD-LD Syntax Auto-Transforms (`MdldAutoTransforms`)**:
     - Extends Stage 2's two-step auto-transform pipeline: Step 1 inserts the triggering character (`'}'` or `'>'`) via `document.edit(coalesce = true) { insert(index, triggerChar) }`, and Step 2 immediately applies the structural/span transform via `document.edit(coalesce = false) { ... }` while setting `canRevertLastAutoTransform = true` so an immediate `Backspace` invokes `document.undo()` to restore the literal `{...}` or `[prefix] <IRI>` syntax:
     - **Inline Carrier `[carrier] {...}` or Styled Carrier `**carrier** {...}` / `*carrier* {...}` / `` `carrier` {...}`` / `[label](url) {...}`**: When `'}'` completes a valid `{...}` MD-LD attribute block immediately following `[carrier] ` or an existing inline formatting span in the active block, Step 2 deletes the `[` and `] {...}` delimiters (or the trailing ` {...}` after a styled/link span) and calls `addSpan(carrierRange, MdldSpan.Semantic(parsedPayload), ExpandBehavior.None)`.
     - **Block-Trailing `{...}` Annotation**: When `'}'` is typed at the end of a block matching a trailing `{=IRI .Class ...}` declaration (e.g., `# Project Alpha {=ex:alpha .schema:Project}`), Step 2 deletes the trailing ` {...}` from the block's text and updates `MdldBlock.ldRegister` via `updateBlock(block.id, block.attributes.withLd(parsedPayload))`.
     - **Prefix Declaration Line `[prefix] <namespaceIri>`**: When `'>'` completes `^[prefix] <namespaceIri>$` on a paragraph block, Step 2 updates `MdldBlock.prefixRegister` with `MdldPrefixDeclaration(prefix, namespaceIri)`.
  2. **Inline `@` Entity Mention & `{` Attribute Completion Triggers (`MdldCompletionState`)**:
     - **Inline `@` Entity Mention**: Typing `@` at column `0` or after whitespace (outside `CodeBlock` and `InlineCode`) opens `MdldCompletionPopup` in `CompletionContext.EntityMention` mode anchored via `PopupPositionProvider` to the `@` character's cursor rect in `VisibleBlockLayoutRegistry`. Selecting an `EntityCompletionItem` atomically deletes `@query`, inserts the entity's `label` as the carrier text, wraps it in `MdldSpan.Semantic(MDLDPayload(iri = compactOrFullIri, subjectKind = SubjectDeclarationKind.SoftObject, predicates = defaultPredicates))` (`ExpandBehavior.None`), and places the caret immediately after the pill.
     - **Inside `{...}` Annotation Expressions**: Typing `{=`, `{+`, `{?`, `{!`, `{.`, `{-`, or a space inside an open `{...}` expression opens `MdldCompletionPopup` in the corresponding `SubjectIri`, `ObjectIri`, `PredicateIri`, or `ClassIri` context and inserts the selected CURIE/IRI token on `Enter` or `Tab`.
  3. **`/` Slash Command Palette Extensions (Stage 3 `SlashCommandCatalog`)**:
     - Extends `SlashCommandCatalog` with a `"Linked Data"` category:
       - `/subject` (**Subject Entity `{=IRI}`**): Wraps the current selection (or inserts `"Entity"`) in `MdldSpan.Semantic(MDLDPayload(subjectKind = SubjectDeclarationKind.PersistentSubject))` and opens `QuadInspectorPopover` focused on the IRI input.
       - `/predicate` (**Property / Object Link `{+IRI ?pred}`**): Wraps the selection/placeholder in `MdldSpan.Semantic(MDLDPayload(subjectKind = SubjectDeclarationKind.SoftObject))` and opens `QuadInspectorPopover`.
       - `/class` (**Class Annotation `{.Class}`**): Wraps the selection/placeholder in `MdldSpan.Semantic(MDLDPayload(typeSpecs = setOf(MDLDClassSpec("schema:Thing"))))` and opens `QuadInspectorPopover`.
       - `/block-subject` (**Block Subject `{=IRI .Class}`**): Attaches an `MDLDPayload` to `MdldBlock.ldRegister` on the active block and opens `QuadInspectorPopover` anchored to the block's `BlockSemanticBadgeRow`.
       - `/prefix` (**Namespace Prefix `[prefix] <IRI>`**): Sets `MdldBlock.prefixRegister` on the active block and focuses the prefix declaration editor.
  4. **Top Action Toolbar & Floating Inline Selection Bar (Stage 3 Slots)**:
     - Populates the Stage 3 semantic action slot in `EditorActionToolbar` and `EditorInlineActionBar` (active in `EditorMode.Edit`): one-click actions for **Subject (`{=}`)**, **Property/Link (`{+ ?}`)**, **Class (`{.}`)**, and **Inspect Quads (`Cmd/Ctrl+Shift+I`)**.

- **Pluggable Composite `MdldCompletionProvider` in `core/src/format/mdld/`**:
  - Defined as a composable/composite interface in `core`:
    ```kotlin
    @Serializable
    public enum class CompletionContext {
        EntityMention,
        SubjectIri,
        ObjectIri,
        PredicateIri,
        ClassIri,
        PrefixNamespace,
    }

    @Serializable
    public enum class CompletionSource {
        ActiveDocument,
        WorkspaceGraph,
        ExternalVocabulary,
    }

    @Serializable
    public data class MdldCompletionCandidate(
        public val iri: String,
        public val compactCurie: String,
        public val label: String,
        public val description: String = "",
        public val typeIri: String? = null,
        public val source: CompletionSource,
        public val score: Double = 0.0,
    )

    public interface OntologyVocabularyProvider {
        public val prefixes: Map<String, String>
        public suspend fun suggestClasses(query: String): List<MdldCompletionCandidate>
        public suspend fun suggestPredicates(query: String, domainClassIri: String? = null): List<MdldCompletionCandidate>
        public suspend fun suggestEntities(query: String): List<MdldCompletionCandidate>
    }

    public interface MdldCompletionProvider {
        public suspend fun complete(
            context: CompletionContext,
            query: String,
            rope: MdldRichTextRope,
            activeDocId: String = "",
            activeSubjectTypeIri: String? = null,
        ): List<MdldCompletionCandidate>
    }
    ```
  - `CompositeMdldCompletionProvider` merges and deduplicates candidates across three tiers:
    1. **Tier 1 — Active Document (`MdldRichTextRope`)**: Scans `rope.blocks` and `rope.spans` for active `MdldPrefixDeclaration`s (`prefix -> namespaceIri`), in-document `PersistentSubject` (`=IRI` / `=#fragment`) and `SoftObject` (`+IRI`) declarations, predicates, and `.Class` tags.
    2. **Tier 2 — Local Workspace Graph (`SearchRepository` / `QuadStoreProjection`)**: Queries `SearchRepository.getEntities(query)` and `SearchRepository.queryQuads(...)` for workspace subjects, `rdfs:label`s, `rdf:type` classes, and distinct predicates across `ld_quads`.
    3. **Tier 3 — Pluggable External Vocabularies (`OntologyVocabularyProvider`)**: Includes `BuiltInOntologyVocabularyProvider` (covering `rdf:`, `rdfs:`, `xsd:`, `schema:`, `skos:`, `foaf:`, and `dcterms:`) plus any user- or plugin-registered external vocabulary providers.
  - Every candidate's `iri` is automatically compacted into `compactCurie` when its namespace matches an active `MdldPrefixDeclaration` in `rope` or a built-in prefix.

### 2. Interactive `QuadInspectorPopover` & Live CRDT Mutation Across `Edit` and `View` Modes

- **Target Model (`QuadInspectorTarget` & `QuadInspectorState`)**:
  - `QuadInspectorPopover` inspects either an inline `MdldSpan.Semantic` pill or a block-level `MdldBlock` annotation:
    ```kotlin
    @Serializable
    public sealed interface QuadInspectorTarget {
        public val blockId: BlockId
        public val payload: MDLDPayload

        @Serializable
        public data class SpanTarget(
            override val blockId: BlockId,
            public val spanId: SpanId,
            public val docRange: IntRange,
            public val carrierText: String,
            override val payload: MDLDPayload,
        ) : QuadInspectorTarget

        @Serializable
        public data class BlockTarget(
            override val blockId: BlockId,
            public val blockText: String,
            override val payload: MDLDPayload,
            public val prefixDeclaration: MdldPrefixDeclaration? = null,
        ) : QuadInspectorTarget
    }
    ```
  - Anchored via `PopupPositionProvider` to the target pill's bounding `Rect` or the block's `BlockSemanticBadgeRow` in `VisibleBlockLayoutRegistry`.
- **Live Editing & Real-Time Quad Preview in `EditorMode.Edit`**:
  - **Opening**: Triggered by single-clicking a `Semantic Pill` or `BlockSemanticBadgeRow` chip, pressing `Cmd/Ctrl+Shift+I` with the caret on a pill/annotated block, or creating a pill via `/` slash command or toolbar button.
  - **Editable Fields (with `MdldCompletionProvider` Autocomplete)**:
    - **Subject / Object Role & IRI**: Segmented selector (`Persistent Subject {=}`, `Soft Object {+}`, `None`) + CURIE/IRI input with entity completion.
    - **Predicates (`List<MDLDPredicateSpec>`)**: Add, edit, or remove predicates with direction selector (`Literal p`, `Object ?p`, `Reverse !p`), polarity toggle (`Assert +` / `Retract -`), and optional `datatype` / `@lang` inputs.
    - **Classes (`Set<MDLDClassSpec>`)**: Chip input to add or remove `.Class` / `-.Class` ontology types.
  - **Real-Time Emitted Quad Preview**:
    - As the user edits draft fields in `QuadInspectorPopover`, `QuadExtractor.extractQuadsForTarget(rope, docId, target, draftPayload)` computes the exact `List<Quad>` emitted by this carrier (resolving the active `currentSubject` in document order and expanding CURIEs), displaying live `(S, P, O, G)` rows in the popover.
  - **Transactional CRDT Mutations**:
    - Applying changes to a `SpanTarget` runs `document.edit(coalesce = false) { updateSpan(target.spanId, MdldSpan.Semantic(newPayload, nextLamport, replicaId)) }`.
    - Applying changes to a `BlockTarget` runs `document.edit(coalesce = false) { updateBlock(target.blockId, currentBlockAttrs.withLd(newPayload, nextLamport, replicaId)) }`.
    - Clicking **Remove Annotation** runs `document.edit(coalesce = false) { removeSpan(target.spanId) }` (leaving the visible carrier text intact) or `updateBlock(target.blockId, currentBlockAttrs.withLd(null))`.
- **Read-Only Inspector in `EditorMode.View`**:
  - Opened via secondary-click (right-click / long-press) on a `Semantic Pill` or clicking the inspect icon on a `BlockSemanticBadgeRow` chip.
  - Displays the carrier text, resolved `SemanticRole` badge, expanded full IRIs with a **Copy IRI** button, the live list of emitted `(S, P, O, G)` RDF quads, incoming backlink count from `SearchRepository`, and a **Navigate to Entity** button, while hiding all mutation controls.

### 3. Semantic Link Navigation (`Mod+Click` in `Edit` Mode, Direct `Click` in `View` Mode) & Target Routing

- **Mode-Aware Pointer Hit-Testing & Modifier Gestures**:
  - `BlockTextCanvas` and `BlockSemanticBadgeRow` resolve pointer hits against `SemanticPillDecoration` `Rect`s (`MdldSpan.Semantic`), `MdSpanStyle.Link` character ranges, and block LD badges:
  - **In `EditorMode.Edit`**:
    - **Plain Single Click (no `Ctrl` / `Cmd` modifier)**: Places the collapsed caret at the clicked offset and opens `QuadInspectorPopover` (for `MdldSpan.Semantic` / `MdldBlock.ld`) or the inline Link popover (for `MdSpanStyle.Link`).
    - **`Mod+Click` (`Ctrl+Click` on Desktop/Web/Android, `Cmd+Click` on macOS)**: Holding `Ctrl` / `Cmd` switches the pointer cursor over navigable pills/links to `PointerIcon.Hand`, and clicking immediately invokes `SemanticLinkRouter.navigate(...)` without opening the edit popover.
  - **In `EditorMode.View`**:
    - **Direct Single Click**: Hovering over any navigable `Semantic Pill`, block LD badge, or `MdSpanStyle.Link` shows `PointerIcon.Hand`, and a single click immediately invokes `SemanticLinkRouter.navigate(...)`.
    - **Secondary Click (Right-Click / Long-Press)**: Opens `QuadInspectorPopover` in read-only mode.
- **Three-Tier Target Resolution & Routing (`SemanticLinkRouter`)**:
  - Determines the navigation target string from `MDLDPayload` (preferring `payload.iri` if non-empty, otherwise the first `explicitObject`, first `predicate`, or first `classIri`) or `MdSpanStyle.Link.url`, expands any compact CURIE using the active `MdldRichTextRope` prefix map, and routes in strict priority order:
    1. **Tier 1 — In-Document Entity or Fragment (`MdldRichTextRope`)**:
       - If the target is a local fragment (`#fragment`, `=#fragment`, `+#fragment`), a `lava:doc:<currentDocId>#<fragment>` URI targeting the active document, or an expanded IRI that matches a `PersistentSubject` (`{=IRI}`) declared in `currentRope`, invokes `controller.revealEntity(target)` to scroll and pulse the target in place.
    2. **Tier 2 — Workspace Document / Knowledge Graph Entity (`SearchRepository` / `QuadStoreProjection` / `TreeRepository`)**:
       - If `DocumentUrlHelper.parseUrl(target)` parses a `ParsedLavaUrl.Canonical(docId, fragment)` or `ParsedLavaUrl.PathAlias(...)`, resolves `(targetRootId, targetDocId, fragment)` via `TreeRepository` and navigates the active editor pane to `DocumentEditorScreen(targetRootId, targetDocId, initialFragment = fragment)`.
       - Otherwise queries `SearchRepository.getEntities(expandedIri)` / `SearchRepository.queryQuads(subject = expandedIri)` to locate the workspace document (`docId`) that defines `expandedIri` as a subject. If found, navigates to `DocumentEditorScreen(targetRootId, targetDocId, initialFragment = expandedIri)`, which reveals the entity on load.
    3. **Tier 3 — External Web / Ontology URI (`UriHandler`)**:
       - If `expandedIri` is an `http://`, `https://`, or `mailto:` URI not defined as an internal workspace document/subject, opens it via the platform `UriHandler.openUri(expandedIri)`.

### 4. Reveal Linked Entity API (`MdldRichTextRope.resolveEntity`, `FragmentResolver`, and `MdldEditorController.revealEntity`)

- **Rope-Level Entity Target Model & Lookup in `core/src/format/mdld/`**:
  ```kotlin
  @Serializable
  public sealed interface MdldEntityTarget {
      public val blockId: BlockId
      public val blockIndex: Int
      public val charRange: IntRange
      public val matchedIri: String
      public val label: String

      @Serializable
      public data class BlockTarget(
          override val blockId: BlockId,
          override val blockIndex: Int,
          override val charRange: IntRange,
          override val matchedIri: String,
          override val label: String,
          public val payload: MDLDPayload,
      ) : MdldEntityTarget

      @Serializable
      public data class SpanTarget(
          override val blockId: BlockId,
          override val blockIndex: Int,
          public val spanId: SpanId,
          override val charRange: IntRange,
          override val matchedIri: String,
          override val label: String,
          public val payload: MDLDPayload,
      ) : MdldEntityTarget
  }

  public fun MdldRichTextRope.resolveEntity(
      iriOrFragment: String,
      docId: String = "",
  ): MdldEntityTarget?
  ```
  - `MdldRichTextRope.resolveEntity(iriOrFragment, docId)` normalizes `iriOrFragment` (stripping leading `#`, `=`, or `+` and expanding CURIEs against active `MdldPrefixDeclaration`s in `blocks`) and searches the rope in deterministic priority order:
    1. **Exact `PersistentSubject` Match (`{=IRI}` / `{=#fragment}`)**: Scans `blocks` (`block.attributes.ld`) and `spans` (`MdldSpan.Semantic`) where `payload.subjectKind == SubjectDeclarationKind.PersistentSubject` and the expanded subject IRI (or `#fragment` suffix) equals the query.
    2. **Exact `SoftObject` or `explicitObject` Match (`{+IRI}`)**: Scans `blocks` and `spans` where `payload.subjectKind == SubjectDeclarationKind.SoftObject` (or any `MDLDPredicateSpec.explicitObject`) matches the query.
    3. **Trailing Segment / Slugified Label Fallback**: Matches the last IRI path/hash segment (`substringAfterLast('#')` / `substringAfterLast('/')`) or `slugify(carrierText)` against `PersistentSubject` and `SoftObject` carriers.
- **Upgraded Rope-Backed `FragmentResolver` (`core/src/format/mdld/FragmentResolver.kt`)**:
  - Operates directly on `MdldRichTextRope` without re-parsing document text:
    ```kotlin
    @Serializable
    public data class FragmentResolution(
        public val type: FragmentType,
        public val blockId: BlockId,
        public val blockIndex: Int,
        public val spanId: SpanId? = null,
        public val charRange: IntRange,
        public val label: String,
    ) {
        public val unicodePosition: Int get() = charRange.first
    }

    public object FragmentResolver {
        public fun resolve(
            rope: MdldRichTextRope,
            fragment: String,
            docId: String = "",
        ): FragmentResolution?
    }
    ```
  - Resolves `<docId>#<fragment>` in strict priority order:
    1. **`FragmentType.ENTITY_IRI`**: Delegates to `rope.resolveEntity(fragment, docId)` and maps `BlockTarget` / `SpanTarget` to `FragmentResolution`.
    2. **`FragmentType.HEADING_SLUG`**: Delegates to Stage 2's `rope.tocEntryBySlug(fragment)` and returns the heading's `blockId`, `blockIndex`, and `charRange`.
    3. **`FragmentType.SPAN_ID`**: Matches `SpanId` (`#a:peer-seq` or raw `SpanId.value`) in `rope.spans`, resolves `val block = rope.blockAt(span.start)`, and returns `FragmentResolution(FragmentType.SPAN_ID, block.id, block.blockIndex, span.spanId, span.start..<span.end, label)`.
- **`MdldEditorController.revealEntity` & `revealFragment` Execution Contract**:
  - Exposes on `MdldEditorController` (and delegated via `DocumentEditorScreen.Event.NavigateToFragment` / `RevealEntity`):
    ```kotlin
    public suspend fun revealEntity(iriOrFragment: String): Boolean
    public suspend fun revealFragment(fragment: String): Boolean
    ```
  - When `revealEntity(iriOrFragment)` is called:
    1. Calls `val target = document.currentRope.resolveEntity(iriOrFragment, docId) ?: return false`.
    2. Scrolls the virtualized `LazyColumn` so `target.blockIndex` is visible (`lazyListState.animateScrollToItem(target.blockIndex)`).
    3. In `EditorMode.Edit`, places a collapsed caret at `target.charRange.first` with `CaretBias.Right`.
    4. Sets `jumpTargetBlockId = target.blockId`, `highlightedSpanId = (target as? MdldEntityTarget.SpanTarget)?.spanId`, and `focusPulseTimestamp = clock()`, rendering an animated accent highlight pulse on the specific `Semantic Pill` capsule (when `SpanTarget`) or block row (when `BlockTarget`) in both `EditorMode.Edit` and `EditorMode.View`.
