# 14: Stage 3a — MD-LD CRDT Schema, MDLDCodec, QuadExtractor, and Empty-Carrier Auto-Removal

**What to build:** Compose the Stage 3 Linked Data CRDT schema (`MdldBlock`, `MdldSpan`, and full `MDLDPayload` grammar with join-semilattice `piece` merge laws) over Stage 2's `MdBlock` and `MdSpan`, enforce automatic removal of `MdldSpan.Semantic` spans when their carrier text becomes empty within `MdldRichText` edit transactions (with atomic undo restoration), and implement `MDLDCodec` (`MDLDParser` + `MDLDSerializer`) layered over `MarkdownCodec` alongside document-order `QuadExtractor`.

**Blocked by:** 11: Stage 2a — Markdown RichText CRDT Schema, Coalesced Editor Mutations, MarkdownCodec, and MarkdownToc

**Status:** resolved

Type shapes from design specification (`ADR 0011` / `spec.md`):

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
) : Quilted<MdldBlock>

@Serializable
public sealed interface MdldSpan : Quilted<MdldSpan> {
    public val expandBehavior: ExpandBehavior

    @Serializable
    public data class Formatting(
        public val mdSpan: MdSpan,
    ) : MdldSpan {
        override val expandBehavior: ExpandBehavior
            get() = mdSpan.style.defaultExpandBehavior
    }

    @Serializable
    public data class Semantic(
        public val payloadRegister: LWWRegister<MDLDPayload>,
    ) : MdldSpan {
        override val expandBehavior: ExpandBehavior
            get() = ExpandBehavior.None
    }
}

public typealias MdldRichTextCrdt = RichTextCrdt<MdldBlock, MdldSpan>
public typealias MdldRichTextRope = RichTextRope<MdldBlock, MdldSpan>
public typealias MdldRichTextEditor = RichTextEditor<MdldBlock, MdldSpan>
public typealias MdldRichText = RichText<MdldBlock, MdldSpan>
```

- [x] `MDLDPayload` is extended to the full MD-LD grammar (`SubjectDeclarationKind.PersistentSubject` `{=IRI}` / `{=#fragment}` vs `SoftObject` `{+IRI}`, directional `MDLDPredicateSpec` `SubjectToLiteral` `p` / `SubjectToObject` `?p` / `ObjectToSubject` `!p`, `MDLDClassSpec` `.Class`, `StatementPolarity` `Assert` / `Retract`, `datatype`, `lang`, `label`, `comment`, and derived `SemanticRole`) with commutative, associative, idempotent `Quilted.piece` merge semantics.
- [x] `MdldBlock`, `MdldSpan` (`Formatting(MdSpan)` and `Semantic(LWWRegister<MDLDPayload>)` with `ExpandBehavior.None`), Stage 3 typealiases (`MdldRichTextCrdt`, `MdldRichTextRope`, `MdldRichTextEditor`, `MdldRichText`), and coalesced semantic mutation helpers on `MdldRichTextEditor` (`setSemanticSpan`, `updateSemanticSpan`, `removeSemanticSpan`, `setBlockLd`, `setBlockPrefix`) are implemented.
- [x] Whenever a deletion or replacement inside `MdldRichText.edit { ... }` empties the carrier text of an `MdldSpan.Semantic` span (`span.start >= span.end`), the transaction automatically invokes `removeSpan(span.spanId)` within the same `UndoGroup`, leaving zero orphan pills and restoring both the carrier text and `MdldSpan.Semantic` atomically on `document.undo()`.
- [x] `MDLDCodec` (`MDLDParser` + `MDLDSerializer`) layers over `MarkdownCodec` to round-trip `[prefix] <namespaceIri>` declarations, block-trailing `{...}` annotations, `[carrier] {...}` inline semantic pills, and combined styled carriers (`**carrier** {...}`, `[label](url) {...}`).
- [x] `QuadExtractor.extractQuads(rope: MdldRichTextRope, docId: String)` and `extractQuadsForTarget` walk `rope.blocks` and `rope.spansIn(block.charRange)` in document order, expanding CURIEs via active `MdldPrefixDeclaration`s, tracking scoped `PersistentSubject` context, applying `Retract` (`-`) polarity removals, and emitting zero phantom quads for empty carriers.
- [x] `MdldRichTextSchemaTest` and `MDLDCodecAndQuadExtractorTest` pass across semilattice law property tests, 3-peer convergence tests, round-trip codec tests, and empty-carrier removal/undo tests.

## Resolution

### Summary of Changes
- Extended `MDLDPayload` (`core/src/format/mdld/MDLDParser.kt`) with `SubjectDeclarationKind` (`PersistentSubject`, `SoftObject`), `PredicateDirection` (`SubjectToLiteral`, `SubjectToObject`, `ObjectToSubject`), `StatementPolarity` (`Assert`, `Retract`), `MDLDPredicateSpec`, `MDLDClassSpec`, `datatype`, `lang`, and derived `SemanticRole`, enforcing polarized join-semilattice `piece` merge laws.
- Created `core/src/crdt/mdld/MdldRichTextSchema.kt` defining `MdldPrefixDeclaration`, `MdldBlock`, `MdldSpan` (`Formatting` and `Semantic` with `ExpandBehavior.None`), Stage 3 typealiases, and coalesced mutation helpers (`setSemanticSpan`, `updateSemanticSpan`, `removeSemanticSpan`, `setBlockLd`, `setBlockPrefix`, and Markdown formatting/wrapper helpers on `MdldRichTextEditor`).
- Updated `RichText.kt` to automatically invoke `removeSpan(span.spanId)` inside `delete` transactions whenever an `MdldSpan.Semantic` span's carrier becomes empty (`span.start >= span.end`), recording it in the same `UndoGroup` so `undo()` restores both text and semantic span atomically.
- Created `core/src/format/mdld/MDLDCodec.kt` implementing `MDLDAttributeGrammar`, `MDLDCodec` (`parse`, `serialize`, `insertMdld`), and `QuadExtractor` (`extractQuads`, `extractQuadsForTarget`, `collectActivePrefixes`, `expandCurieOrIri`).
- Added `MdldRichTextSchemaTest` and `MDLDCodecAndQuadExtractorTest` verifying semilattice laws, 3-peer convergence, empty-carrier auto-removal/undo, round-trip serialization, and document-order quad extraction.

### Key Files Touched
- `core/src/format/mdld/MDLDParser.kt`: Extended `MDLDPayload` and MD-LD attribute model types.
- `core/src/crdt/mdld/MdldRichTextSchema.kt`: Stage 3 `MdldBlock`, `MdldSpan`, and `MdldRichTextEditor` mutation helpers.
- `core/src/crdt/RichText.kt`: Automatic empty-carrier `MdldSpan.Semantic` pruning and `MdldBlock` LWW register stamping/undo/redo.
- `core/src/format/mdld/MDLDCodec.kt`: `MDLDAttributeGrammar`, `MDLDCodec`, `insertMdld`, and `QuadExtractor`.
- `core/test/format/mdld/MdldRichTextSchemaTest.kt` & `core/test/format/mdld/MDLDCodecAndQuadExtractorTest.kt`: Verification suites.

### Verification Evidence
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*MdldRichTextSchemaTest*,*MDLDCodecAndQuadExtractorTest*,*MDLDParserTest*' ./kotlin test -m core -p jvm`
- Result: All 30 tests passed without regressions.
