# 17: Extensible Anchor CRDT Payloads and MD-LD Syntactic Translation

**What to build:** Authors can annotate prose with Linked Data semantics (`{=IRI}`, `{+IRI ?pred}`, `{.Class}`), import and export standard CommonMark MD-LD files, and merge concurrent attribute edits deterministically using native CRDT payload logic.

**Blocked by:** 16: Polymorphic RichText Sequence and Intent-Preserving Anchors

**Status:** resolved

- [x] Anchor payload type `T` supports CRDT merge semantics, allowing concurrent edits to anchor attributes to merge deterministically rather than relying on Last-Write-Wins overwrites.
- [x] MD-LD parser in `core` translates CommonMark prose containing `{...}` blocks into `RichTextItem` character sequences and paired anchor payloads.
- [x] MD-LD serializer exports `RichText` sequences back into valid CommonMark MD-LD text files for interoperability with external tools.
- [x] Bidirectional round-trip tests confirm that importing, editing, and exporting MD-LD documents preserves all text and semantic annotations without loss.


## Resolution

### Summary of Changes
- Added `Mergeable` interface to `kuilt-ext-rich-text` for deterministic CRDT merge semantics on anchor payloads
- Added `updateAnchorPayload()` and `mergeAnchorPayloads()` methods to `RichText<T>` for concurrent payload merging
- Created `MDLDPayload` data class implementing `Mergeable` with set-union semantics for predicates and classes
- Created `MDLDParser` in `core` that translates `{=IRI}`, `{.Class}`, `{:label}`, `{#comment}` patterns into `RichTextItem` sequences
- Created `MDLDSerializer` in `core` that exports `RichText` sequences back to CommonMark MD-LD text and extracts RDF quads
- Added 26 new tests covering parser, serializer, round-trip, and merge semantics

### Key Files Touched
- `kuilt-ext/kuilt-ext-rich-text/src/RichText.kt`: Added `Mergeable` interface, `updateAnchorPayload()`, `mergeAnchorPayloads()`
- `kuilt-ext/kuilt-ext-rich-text/test/RichTextTest.kt`: Added 6 CRDT merge semantics tests
- `core/src/MDLDParser.kt`: MD-LD parser with `MDLDPayload` and `MDLDPredicate`
- `core/src/MDLDSerializer.kt`: MD-LD serializer with `Quad` extraction
- `core/test/MDLDParserTest.kt`: 20 tests for parser, serializer, round-trip, and merge
- `core/module.yaml`: Added kuilt-ext-rich-text dependency

### Verification Evidence
- Command: `./kotlin test`
- Result: All 199 JVM tests passed across all modules with 0 regressions (29 kuilt-ext-rich-text, 90 core, 44 kuilt-ext-identity, 27 kuilt-ext-access, 5 kuilt-ext-tree, 3 server).