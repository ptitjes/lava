# 05: Stage 3a — MD-LD Text Editor: Linked Data CRDT Extensions and Semantic Pill Rendering

Type: grilling
Status: resolved
Blocked by: 03, 04

## Question

How should Stage 3 of the custom editor extend the Markdown CRDTs to represent Linked Data (MD-LD) semantics and render inline `Semantic Pill` inlays?

Specifically:
1. **MD-LD Block & Span CRDT Model**: How should the Block and Span CRDTs be extended (or composed) for the MD-LD editor to represent block-level subject/type declarations (e.g., `# Project Alpha {=ex:alpha .schema:Project}`) and inline semantic annotations (`{=IRI}` subject, `{+IRI ?pred}` object link, `?pred` literal property carrier, `{.Class}` type class), including their `Quilted` join-semilattice semantics and `ExpandBehavior.None` boundary rules?
2. **MD-LD Parser, Serializer & `QuadStoreProjection` Integration**: How should `MDLDParser` and `MDLDSerializer` round-trip between raw MD-LD text and the `RichText` CRDT, and how does `QuadStoreProjection` incrementally extract RDF quads from the `RichTextRope` blocks and spans (including tombstoning empty carriers so zero phantom quads are emitted)?
3. **Zero-Offset Semantic Pill Layout & Rendering**: How should the custom `TextMeasurer` block layout render inline `Semantic Pill` decorations (capsule backgrounds, borders, semantic role colors/icons, and dotted underlines) and block-level LD badges in both Edit and View modes without inserting `\uFFFC` replacement characters that would shift `Unicode Caret Index`?
4. **Caret Navigation & Boundary Bias Around Semantic Pills**: How does `CaretBias` (`Left` vs `Right` in `RichTextRope.resolveInsertEntityIndex`) interact with `ExpandBehavior.None` semantic spans so typing at the edge of a pill stays outside the semantic carrier while arrow-key traversal steps cleanly into and out of the carrier text?

## Answer

### 1. Composed Stage 3 MD-LD Block & Span CRDT Schema (`MdldBlock` & `MdldSpan`)

- **Clean Stage Separation via Composition Over Stage 2 (`MdBlock` & `MdSpan`)**:
  - Stage 2 remains pure Markdown (`RichText<MdBlock, MdSpan>`), while Stage 3 composes `MdBlock` and `MdSpan` inside `MdldBlock` and `MdldSpan` (`RichText<MdldBlock, MdldSpan>`):
    - `public typealias MdldRichTextCrdt = RichTextCrdt<MdldBlock, MdldSpan>`
    - `public typealias MdldRichTextRope = RichTextRope<MdldBlock, MdldSpan>`
    - `public typealias MdldRichTextEditor = RichTextEditor<MdldBlock, MdldSpan>`
    - `public typealias MdldRichText = RichText<MdldBlock, MdldSpan>`
- **Full MD-LD Semantic Payload Model (`MDLDPayload`)**:
  - `MDLDPayload` models the complete MD-LD specification grammar (Research 01) with deterministic join-semilattice (`Quilted.piece`) merge semantics:
    ```kotlin
    @Serializable
    public enum class SubjectDeclarationKind {
        /** `{=IRI}` or `{=#fragment}` — sets the persistent subject for subsequent statements. */
        PersistentSubject,
        /** `{+IRI}` or `{+#fragment}` — declares a soft/temporary object resource for the carrier. */
        SoftObject,
    }

    @Serializable
    public enum class PredicateDirection {
        /** `p` (S -> L): Subject to Literal value extracted from the attached value carrier. */
        SubjectToLiteral,
        /** `?p` (S -> O): Subject to Object resource IRI (`+IRI` or link target). */
        SubjectToObject,
        /** `!p` (O -> S): Object resource IRI (`+IRI`) to active Subject (reverse relationship). */
        ObjectToSubject,
    }

    @Serializable
    public enum class StatementPolarity {
        /** `+` (default): Asserts the quad into the knowledge graph. */
        Assert,
        /** `-`: Retracts the quad (`-p`, `-?p`, `-!p`, `-.Class`). */
        Retract,
    }

    @Serializable
    public data class MDLDPredicateSpec(
        public val predicate: String,
        public val direction: PredicateDirection = PredicateDirection.SubjectToLiteral,
        public val explicitObject: String = "",
        public val datatype: String = "",
        public val lang: String = "",
        public val polarity: StatementPolarity = StatementPolarity.Assert,
    ) : Comparable<MDLDPredicateSpec> {
        override fun compareTo(other: MDLDPredicateSpec): Int =
            compareValuesBy(this, other, { it.predicate }, { it.direction }, { it.explicitObject }, { it.datatype }, { it.lang }, { it.polarity })
    }

    @Serializable
    public data class MDLDClassSpec(
        public val classIri: String,
        public val polarity: StatementPolarity = StatementPolarity.Assert,
    ) : Comparable<MDLDClassSpec> {
        override fun compareTo(other: MDLDClassSpec): Int =
            compareValuesBy(this, other, { it.classIri }, { it.polarity })
    }

    @Serializable
    public data class MDLDPayload(
        public val iri: String = "",
        public val subjectKind: SubjectDeclarationKind? = null,
        public val predicates: List<MDLDPredicateSpec> = emptyList(),
        public val typeSpecs: Set<MDLDClassSpec> = emptySet(),
        public val datatype: String = "",
        public val lang: String = "",
        public val label: String = "",
        public val comment: String = "",
    ) : Quilted<MDLDPayload>
    ```
  - **Join-Semilattice Merge (`MDLDPayload.piece`)**:
    - `iri` and `subjectKind`, `datatype`, `lang`, `label`, and `comment` merge via non-empty preference with deterministic lexicographical tie-breaking.
    - `predicates` and `typeSpecs` merge via set-union (`distinct().sorted()`), enforcing the MD-LD polarity invariant (`asserts ∩ retracts = ∅`, where an explicit `Retract` for the same predicate/class wins over `Assert` or is resolved via LWW when updated through `MdldSpan` / `MdldBlock` registers).
  - **Primary Semantic Role Classification (`SemanticRole`)**:
    - Derived deterministically from `MDLDPayload` for UI styling and badge rendering:
      - `SemanticRole.Subject`: `subjectKind == SubjectDeclarationKind.PersistentSubject` (`{=IRI}` / `{=#fragment}`).
      - `SemanticRole.Predicate`: `subjectKind == SubjectDeclarationKind.SoftObject` or `predicates.isNotEmpty()` (`{+IRI ?pred}`, `{?pred}`, `{!pred}`, `{pred}`).
      - `SemanticRole.ClassAnnotation`: `typeSpecs.isNotEmpty()` without subject/predicate (`{.Class}`).
- **Block-Level CRDT Composition (`MdldBlock`)**:
  - `MdldBlock` composes Stage 2's `MdBlock` (`BlockAttributes`) with optional block-level Linked Data annotations (e.g., `# Project Alpha {=ex:alpha .schema:Project label}`) and optional `[prefix] <IRI>` context declarations:
    ```kotlin
    @Serializable
    public data class MdldPrefixDeclaration(
        public val prefix: String,
        public val namespaceIri: String,
    )

    @Serializable
    public data class MdldBlock(
        public val markdown: MdBlock = MdBlock.DEFAULT,
        public val ldRegister: LWWRegister<MDLDPayload?> = LWWRegister(null),
        public val prefixRegister: LWWRegister<MdldPrefixDeclaration?> = LWWRegister(null),
    ) : Quilted<MdldBlock> {
        public val kind: BlockKind get() = markdown.kind
        public val wrappers: List<BlockWrapper> get() = markdown.wrappers
        public val ld: MDLDPayload? get() = ldRegister.value
        public val prefixDeclaration: MdldPrefixDeclaration? get() = prefixRegister.value

        override fun piece(other: MdldBlock): MdldBlock = MdldBlock(
            markdown = markdown.piece(other.markdown),
            ldRegister = ldRegister.piece(other.ldRegister),
            prefixRegister = prefixRegister.piece(other.prefixRegister),
        )
        override fun causalDots(): Set<Dot> = emptySet()
        override fun causalFloor(): VersionVector = VersionVector()

        public companion object {
            public val DEFAULT: MdldBlock = MdldBlock()
        }
    }
    ```
  - Because `markdown`, `ldRegister`, and `prefixRegister` are independent registers, concurrent edits to a block's heading level/list wrapper and its `{=ex:alpha .schema:Project}` block annotation merge without conflict.
- **Span-Level CRDT Composition (`MdldSpan`)**:
  - Each `SpanId` in `MdldRichText` carries a single `MdldSpan`, representing **either** a Stage 2 Markdown formatting mark (`Formatting`) **or** a Stage 3 Linked Data semantic annotation (`Semantic`):
    ```kotlin
    @Serializable
    public sealed interface MdldSpan : Quilted<MdldSpan> {
        public val defaultExpandBehavior: ExpandBehavior

        @Serializable
        public data class Formatting(
            public val mdSpan: MdSpan,
        ) : MdldSpan {
            public val style: MdSpanStyle get() = mdSpan.style
            override val defaultExpandBehavior: ExpandBehavior
                get() = mdSpan.style.defaultExpandBehavior

            override fun piece(other: MdldSpan): MdldSpan = when (other) {
                is Formatting -> Formatting(mdSpan.piece(other.mdSpan))
                is Semantic -> other // Semantic takes precedence on cross-variant collision
            }
            override fun causalDots(): Set<Dot> = emptySet()
            override fun causalFloor(): VersionVector = VersionVector()
        }

        @Serializable
        public data class Semantic(
            public val payloadRegister: LWWRegister<MDLDPayload>,
        ) : MdldSpan {
            public constructor(
                payload: MDLDPayload,
                lamport: Long = 0L,
                replicaId: ReplicaId = ReplicaId(""),
            ) : this(LWWRegister(payload, lamport, replicaId))

            public val payload: MDLDPayload get() = payloadRegister.value
            override val defaultExpandBehavior: ExpandBehavior get() = ExpandBehavior.None

            override fun piece(other: MdldSpan): MdldSpan = when (other) {
                is Semantic -> {
                    if (payloadRegister.lamport == other.payloadRegister.lamport &&
                        payloadRegister.replicaId == other.payloadRegister.replicaId
                    ) {
                        Semantic(LWWRegister(payload.piece(other.payload), payloadRegister.lamport, payloadRegister.replicaId))
                    } else {
                        Semantic(payloadRegister.piece(other.payloadRegister))
                    }
                }
                is Formatting -> this
            }
            override fun causalDots(): Set<Dot> = emptySet()
            override fun causalFloor(): VersionVector = VersionVector()
        }
    }
    ```
  - Because Markdown styles (`Formatting`) and Linked Data annotations (`Semantic`) live on separate `SpanId` anchor pairs, a range of text can simultaneously be `**Bold**` (`ExpandBehavior.Both`) and a `{+ex:didier ?schema:lead}` `Semantic Pill` (`ExpandBehavior.None`), while in-place inspector edits to a semantic pill's `SpanId` update `MdldSpan.Semantic` via `updateSpan(spanId, MdldSpan.Semantic(newPayload, nextLamport, replicaId))`.

### 2. Layered `MDLDCodec` (`MDLDParser` + `MDLDSerializer`), `QuadExtractor`, and Automatic Empty-Carrier Removal

- **`MDLDCodec` Layered Over `MarkdownCodec` in `core/src/format/mdld/`**:
  - **`MDLDParser`**:
    - `fun parse(replicaId: ReplicaId, mdldText: String): MdldRichText` and extension `fun MdldRichTextEditor.insertMdld(index: Int, mdldText: String)`.
    - Extends `MarkdownParser` to recognize standard MD-LD syntax (`davay42/mdld-parse`, Research 01):
      1. **Prefix Declarations**: Lines matching `^[prefix] <namespaceIri>$` parse into `MdldBlock(prefixRegister = LWWRegister(MdldPrefixDeclaration(prefix, namespaceIri)))`.
      2. **Block-Level `{...}` Annotations**: Trailing `{...}` blocks on headings (`# Project Alpha {=ex:alpha .schema:Project label}`), list items (`- Task item {+#task-1 .ex:Task}`), blockquotes, or code fences strip the trailing `{...}` syntax from the visible block text and populate `MdldBlock.ldRegister` with the parsed `MDLDPayload`.
      3. **Inline Carrier `{...}` Annotations**:
         - `[carrier text] {...}`: Strips the `[` and `] {...}` brackets so only `carrier text` is inserted into `RichTextItem.Text`, and wraps `carrierRange` in `addSpan(carrierRange, MdldSpan.Semantic(payload), ExpandBehavior.None)`.
         - Styled or link carriers immediately followed by `{...}` (e.g., `**carrier** {...}`, `*carrier* {...}`, `` `carrier` {...}``, `[label](url) {...}`): Creates both the `MdldSpan.Formatting` span (`Bold`, `Italic`, `InlineCode`, `Link`) and the `MdldSpan.Semantic(payload)` span over the exact same `carrierRange`.
         - Legacy compatibility: Also accepts `{=IRI}carrier{/}` brace-tag spans when importing older snapshots.
  - **`MDLDSerializer`**:
    - `fun serialize(rope: MdldRichTextRope, range: IntRange = 0..<rope.length): String`
    - Layers over `MarkdownSerializer`:
      - Emits `[prefix] <namespaceIri>` lines for prefix declaration blocks.
      - For blocks with `block.attributes.ld != null`, appends the canonical `{...}` tag (`{=IRI .Class prop ?objPred ...}`) at the end of the serialized heading/block line.
      - For inline `MdldSpan.Semantic` spans: if the exact same range already has an inline Markdown delimiter carrier (`**...**`, `*...*`, `` `...` ``, `[label](url)`), appends ` {...}` immediately after the closing Markdown delimiter; otherwise wraps the plain carrier text as `[carrier] {...}`.
- **Rope-Driven `QuadExtractor` & `QuadStoreProjection` Integration**:
  - `QuadExtractor.extractQuads(rope: MdldRichTextRope, docId: String): List<Quad>` walks `rope.blocks` in document order (`0 until rope.blockCount`):
    1. **Prefix Map**: Collects active `MdldPrefixDeclaration`s from blocks (merged with standard built-in prefixes `rdf:`, `rdfs:`, `xsd:`, `schema:`) to expand compact CURIEs (`ex:alpha` $\to$ `tag:didier@example.com,2026:notes/alpha`) into full IRIs.
    2. **Active Subject Scoping**: Initializes `currentSubject = "lava:doc:$docId"`. Whenever a block (`block.attributes.ld`) or inline span (`MdldSpan.Semantic`) with non-empty visible carrier text declares `subjectKind == PersistentSubject`:
       - If `iri.startsWith("#")`, resolves `currentSubject = "$currentSubjectBase$iri"`.
       - Otherwise updates `currentSubject = expandIri(iri)` and `currentSubjectBase = currentSubject.substringBefore('#')`.
    3. **Block Carrier Quad Emission**: If `block.attributes.ld != null`, extracts `blockCarrier = rope.text(block.charRange).trim()`. If `blockCarrier.isNotEmpty()`, emits `rdf:type` quads for `typeSpecs`, literal/object/reverse quads for `predicates` (using `blockCarrier` as the literal value when `direction == SubjectToLiteral`), and `rdfs:label` / `rdfs:comment` quads when requested.
    4. **Inline Span Carrier Quad Emission**: Queries `rope.spansIn(block.charRange)` for `MdldSpan.Semantic` spans starting in the block. Extracts `carrierText = rope.text(span.start..<span.end).trim()`.
       - **Empty-Carrier Guard**: If `carrierText.isEmpty()`, emits **zero** quads (and does not advance `currentSubject`).
       - Otherwise resolves the statement subject/object (`SoftObject` `+IRI` binds the object resource for `?p` / `!p` or the temporary subject for `.Class` without mutating `currentSubject`) and emits the resulting `Quad(subject, predicate, obj, graph = docId)` tuples, applying any `Retract` (`-`) polarity removals before returning the final quad set.
  - **Automatic Empty-Carrier `SpanId` Removal on Text Deletion**:
    - Inside `MdldRichTextEditor` (and the editor controller's `delete` / `replace` / `Backspace` / `Delete` pipeline), after any text deletion or replacement across `deletedRange`, the transaction inspects semantic spans overlapping `deletedRange`:
      - Any `RichSpanRange<MdldSpan>` with `payload is MdldSpan.Semantic` whose resulting range has become empty (`span.start >= span.end`) is immediately tombstoned via `removeSpan(span.spanId)` within the **same** `document.edit { ... }` transaction.
      - Because both the character deletion and `removeSpan(span.spanId)` are recorded in the same `UndoGroup`, pressing `Cmd/Ctrl+Z` (`document.undo()`) atomically restores both the carrier text and its `MdldSpan.Semantic` anchor pair, while deleting all text inside a pill leaves zero orphan zero-width pills in the UI and zero phantom quads in `QuadStoreProjection`.

### 3. Zero-Offset `Semantic Pill` Layout & Block LD Badge Rendering

- **Zero-Offset `BlockStyledRuns` Projection (`MdldBlockStyleProvider`)**:
  - `MdldBlockStyleProvider : BlockStyleProvider<MdldRichTextRope, RichBlockRange<MdldBlock>>` extends `RichTextBlockStyleProvider` without inserting any synthetic `\uFFFC` replacement characters into the `AnnotatedString` passed to `TextMeasurer`:
    - Every character index in the block's `TextLayoutResult` (`0..blockText.length`) maps **1:1** to `block.charRange` (`Unicode Caret Index = block.charRange.first + localOffset`), eliminating `OffsetMapping` tables and preserving native multi-line word wrapping across pills.
    - For each `RichSpanRange<MdldSpan>` overlapping `block.charRange` where `span.payload is MdldSpan.Semantic` and `localStart < localEnd`:
      1. Applies a foreground `SpanStyle` to `AnnotatedString` over `localStart..<localEnd` using the role's theme token (`pillSubjectForeground` for `Subject`, `pillPredicateForeground` for `Predicate`, `pillClassForeground` for `ClassAnnotation`, with `FontWeight.Medium`).
      2. Appends a `SemanticPillDecoration` entry to `BlockStyledRuns.semanticPills`:
         ```kotlin
         public data class SemanticPillDecoration(
             public val spanId: SpanId,
             public val localRange: IntRange,
             public val docRange: IntRange,
             public val role: SemanticRole,
             public val payload: MDLDPayload,
         )
         ```
- **Canvas Drawing in `BlockTextCanvas` (Behind & Around `TextLayoutResult`)**:
  - During `BlockTextCanvas` draw phase for a block:
    1. For each `pill in styledRuns.semanticPills`, computes the per-line glyph bounding boxes covering `pill.localRange` from the cached `TextLayoutResult` (grouping contiguous characters on the same visual line `lineIndex` into a horizontal segment `Rect(left, lineTop + verticalInset, right, lineBottom - verticalInset)`).
    2. Draws the rounded capsule fill (`drawRoundRect` with `pill*Background` and `CornerRadius(4.dp)`), the `1.dp` capsule border (`pill*Border`), and the subtle dotted bottom underline along the baseline of the segment **before** calling `drawText(textLayoutResult)`.
    3. Records the computed screen-space `List<Rect>` for each `SpanId` in `VisibleBlockLayoutRegistry` so pointer hit-testing, hover tooltips, and `QuadInspectorPopover` anchoring know the exact visual bounds of every visible `Semantic Pill` in both `EditorMode.Edit` and `EditorMode.View`.
- **Block-Level LD Badge Rendering in Block Chrome**:
  - When a block carries `block.attributes.ld != null` (e.g., `# Project Alpha {=ex:alpha .schema:Project}`) or `block.attributes.prefixDeclaration != null`:
    - The block composable renders a compact, non-intrusive `BlockSemanticBadgeRow` in the block's trailing header/gutter chrome **outside** `BlockTextCanvas` (displaying compact chips such as `=ex:alpha` in subject purple and `.schema:Project` in class green).
    - Because block badges live in the block's Compose chrome row rather than inside the `AnnotatedString`, they never shift `Unicode Caret Index` offsets while remaining clickable in both `Edit` and `View` modes to inspect or edit the block's `MDLDPayload`.

### 4. Caret Navigation & `ExpandBehavior.None` Boundary Semantics Around Semantic Pills

- **Strict Peritext `ExpandBehavior.None` Boundary Insertion**:
  - Every `MdldSpan.Semantic` span is created with `ExpandBehavior.None`.
  - By `BTreeRichTextRope.resolveInsertEntityIndex(index, bias)`:
    - **At the leading edge (`index == span.start`)**: `AnchorType.Start(expand = None)` is **not** stepped past under either `CaretBias.Left` or `CaretBias.Right`. Typing at `span.start` always inserts **before** `AnchorType.Start` (outside the pill in plain text).
    - **At the trailing edge (`index == span.end`)**: `AnchorType.End(expand = None)` **is** stepped past under both `CaretBias.Left` and `CaretBias.Right`. Typing at `span.end` always inserts **after** `AnchorType.End` (outside the pill in plain text), guaranteeing that typing a space or punctuation after a pill never gets swallowed into the semantic carrier.
    - **Strictly inside the carrier (`index in (span.start + 1)..<span.end`)**: The caret sits between `AnchorType.Start` and `AnchorType.End`, so typing inserts directly into the carrier text and updates the emitted RDF literal/label on debounce.
- **1:1 Character Arrow-Key Traversal & Active Pill Resolution**:
  - `Left` and `Right` arrow keys advance `selection.focus.index` by `1` visible character offset (`Unicode Caret Index`) across pill boundaries without artificial zero-width cursor stops.
  - A semantic pill is considered the **active caret pill** (`activeSemanticSpan: RichSpanRange<MdldSpan.Semantic>?`) when:
    - The collapsed caret is strictly inside the pill (`index in (span.start + 1)..<span.end`), **or**
    - The user explicitly clicked inside the pill's visual bounds or selected a range contained within `span.start..span.end`.
  - To edit or replace the very first character of a pill without splitting it out of the span, the user can select the character (or double-click the carrier word) and type to `replace(range, newText)` (which preserves the bounding `AnchorType.Start` at `span.start` and `AnchorType.End` at `span.end` as long as the span is not completely emptied, or re-wraps the replacement if the full carrier range `span.start..<span.end` is replaced in a single `replace` call).
