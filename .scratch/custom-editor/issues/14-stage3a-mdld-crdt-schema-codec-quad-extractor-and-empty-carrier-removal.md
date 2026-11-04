# 14: Stage 3a — MD-LD CRDT Schema, MDLDCodec, QuadExtractor, and Empty-Carrier Auto-Removal

**What to build:** Compose the Stage 3 Linked Data CRDT schema (`MdldBlock`, `MdldSpan`, and full `MDLDPayload` grammar with join-semilattice `piece` merge laws) over Stage 2's `MdBlock` and `MdSpan`, enforce automatic removal of `MdldSpan.Semantic` spans when their carrier text becomes empty within `MdldRichText` edit transactions (with atomic undo restoration), and implement `MDLDCodec` (`MDLDParser` + `MDLDSerializer`) layered over `MarkdownCodec` alongside document-order `QuadExtractor`.

**Blocked by:** 11: Stage 2a — Markdown RichText CRDT Schema, Coalesced Editor Mutations, MarkdownCodec, and MarkdownToc

**Status:** ready-for-agent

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

- [ ] `MDLDPayload` is extended to the full MD-LD grammar (`SubjectDeclarationKind.PersistentSubject` `{=IRI}` / `{=#fragment}` vs `SoftObject` `{+IRI}`, directional `MDLDPredicateSpec` `SubjectToLiteral` `p` / `SubjectToObject` `?p` / `ObjectToSubject` `!p`, `MDLDClassSpec` `.Class`, `StatementPolarity` `Assert` / `Retract`, `datatype`, `lang`, `label`, `comment`, and derived `SemanticRole`) with commutative, associative, idempotent `Quilted.piece` merge semantics.
- [ ] `MdldBlock`, `MdldSpan` (`Formatting(MdSpan)` and `Semantic(LWWRegister<MDLDPayload>)` with `ExpandBehavior.None`), Stage 3 typealiases (`MdldRichTextCrdt`, `MdldRichTextRope`, `MdldRichTextEditor`, `MdldRichText`), and coalesced semantic mutation helpers on `MdldRichTextEditor` (`setSemanticSpan`, `updateSemanticSpan`, `removeSemanticSpan`, `setBlockLd`, `setBlockPrefix`) are implemented.
- [ ] Whenever a deletion or replacement inside `MdldRichText.edit { ... }` empties the carrier text of an `MdldSpan.Semantic` span (`span.start >= span.end`), the transaction automatically invokes `removeSpan(span.spanId)` within the same `UndoGroup`, leaving zero orphan pills and restoring both the carrier text and `MdldSpan.Semantic` atomically on `document.undo()`.
- [ ] `MDLDCodec` (`MDLDParser` + `MDLDSerializer`) layers over `MarkdownCodec` to round-trip `[prefix] <namespaceIri>` declarations, block-trailing `{...}` annotations, `[carrier] {...}` inline semantic pills, and combined styled carriers (`**carrier** {...}`, `[label](url) {...}`).
- [ ] `QuadExtractor.extractQuads(rope: MdldRichTextRope, docId: String)` and `extractQuadsForTarget` walk `rope.blocks` and `rope.spansIn(block.charRange)` in document order, expanding CURIEs via active `MdldPrefixDeclaration`s, tracking scoped `PersistentSubject` context, applying `Retract` (`-`) polarity removals, and emitting zero phantom quads for empty carriers.
- [ ] `MdldRichTextSchemaTest` and `MDLDCodecAndQuadExtractorTest` pass across semilattice law property tests, 3-peer convergence tests, round-trip codec tests, and empty-carrier removal/undo tests.
