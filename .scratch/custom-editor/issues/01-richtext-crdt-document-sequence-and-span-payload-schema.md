# 01: RichTextCrdt DocumentSequence Migration and LavaSpanPayload Schema

Type: grilling
Status: open
Blocked by: None

## Question

How should `core`'s `DocumentSequence`, `DocumentReplicator`, `DocumentSession`, and `DurableStore` persistence migrate from plain `TextCrdt` (`Fugue<Char>`) to `RichTextCrdt<LavaSpanPayload>` (`Fugue<RichTextItem>`)?

Specifically:
1. What is the exact `Quilted<LavaSpanPayload>` algebraic data type and join-semilattice (`piece`) semantics representing inline formatting (`Bold`, `Italic`, `Underline`, `Strikethrough`, `InlineCode`, `Link`) and MD-LD semantic annotations (`Subject`, `Predicate`, `ClassAnnotation`)?
2. How should `ExpandBehavior` be assigned per payload kind (`ExpandBehavior.Both` / `After` for formatting vs `ExpandBehavior.None` for MD-LD semantic carriers and links), and how are overlapping or toggled formatting spans split, merged, or tombstoned via `RichTextCrdt` paired anchors?
3. How should `MDLDParser` and `MDLDSerializer` round-trip between raw Markdown-LD text (`**bold**`, `[carrier]{+iri ?pred}`, `{=iri}`, `{.Class}`) and `RichTextCrdt<LavaSpanPayload>` for import, export, FTS5 indexing, and `QuadStoreProjection`?
4. How should `DocumentSequence` unify its undo/redo stack with `RichText<LavaSpanPayload>` (including 750ms typing burst coalescing, formatting undo groups, and empty semantic carrier tombstoning)?
