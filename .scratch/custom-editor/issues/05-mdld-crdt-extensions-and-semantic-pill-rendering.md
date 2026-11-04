# 05: Stage 3a — MD-LD Text Editor: Linked Data CRDT Extensions and Semantic Pill Rendering

Type: grilling
Status: open
Blocked by: 03, 04

## Question

How should Stage 3 of the custom editor extend the Markdown CRDTs to represent Linked Data (MD-LD) semantics and render inline `Semantic Pill` inlays?

Specifically:
1. **MD-LD Block & Span CRDT Model**: How should the Block and Span CRDTs be extended (or composed) for the MD-LD editor to represent block-level subject/type declarations (e.g., `# Project Alpha {=ex:alpha .schema:Project}`) and inline semantic annotations (`{=IRI}` subject, `{+IRI ?pred}` object link, `?pred` literal property carrier, `{.Class}` type class), including their `Quilted` join-semilattice semantics and `ExpandBehavior.None` boundary rules?
2. **MD-LD Parser, Serializer & `QuadStoreProjection` Integration**: How should `MDLDParser` and `MDLDSerializer` round-trip between raw MD-LD text and the `RichText` CRDT, and how does `QuadStoreProjection` incrementally extract RDF quads from the `RichTextRope` blocks and spans (including tombstoning empty carriers so zero phantom quads are emitted)?
3. **Zero-Offset Semantic Pill Layout & Rendering**: How should the custom `TextMeasurer` block layout render inline `Semantic Pill` decorations (capsule backgrounds, borders, semantic role colors/icons, and dotted underlines) and block-level LD badges in both Edit and View modes without inserting `\uFFFC` replacement characters that would shift `Unicode Caret Index`?
4. **Caret Navigation & Boundary Bias Around Semantic Pills**: How does `CaretBias` (`Left` vs `Right` in `RichTextRope.resolveInsertEntityIndex`) interact with `ExpandBehavior.None` semantic spans so typing at the edge of a pill stays outside the semantic carrier while arrow-key traversal steps cleanly into and out of the carrier text?
