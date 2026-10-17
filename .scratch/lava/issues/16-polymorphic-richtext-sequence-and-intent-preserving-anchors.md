# 16: Polymorphic RichText Sequence and Intent-Preserving Anchors

**What to build:** Writers can format text (bold, italic) and attach entity annotations without syntax delimiter corruption during concurrent editing, with formatting expanding naturally to new typing while entity boundaries remain strictly non-expanding.

**Blocked by:** 06: Document CRDT Sequence Replication over Kuilt Room

**Status:** resolved

- [x] `kuilt-ext-rich-text` implements polymorphic `RichText<T>` over `Fugue<RichTextItem<T>>` with text characters and paired zero-length `StartAnchor` and `EndAnchor` tokens.
- [x] Peritext boundary expansion rules are enforced: formatting styles (`bold`, `italic`) configure `ExpandBehavior.Both` or `ExpandBehavior.After`, while entity annotations configure `ExpandBehavior.None`.
- [x] Characters typed at the boundary of an entity annotation remain strictly outside the entity, preventing adjacent prose from being swallowed into links or semantic tags.
- [x] Dual coordinate indexing is maintained: Unicode index (length 1 for text, 0 for anchors) for UI carets and Entity index (length 1 for all items) for CRDT positioning.
- [x] Multi-peer tests verify that concurrent formatting and typing preserve author intent without delimiter interleaving.

## Resolution

### Summary of Changes
- Created `kuilt-ext/kuilt-ext-rich-text` module implementing polymorphic `RichText<T>` over `Fugue<RichTextItem<T>>` with paired zero-length anchors, boundary expansion rules, and dual coordinate indexing.
- `RichTextItem<T>` sealed interface provides `Text(Char)` and `Anchor<T>` variants with `spanId`, `AnchorType`, `ExpandBehavior`, Lamport timestamp, and peer ID.
- Boundary expansion enforces `ExpandBehavior.None` for entity annotations, ensuring characters typed at entity boundaries stay outside the span.
- Dual indexing converts between Unicode indices (visible characters only) and entity indices (all Fugue elements including anchors).

### Key Files Touched
- `kuilt-ext/kuilt-ext-rich-text/module.yaml`: Module configuration for KMP library with TestBalloon test framework
- `kuilt-ext/kuilt-ext-rich-text/src/RichText.kt`: Core implementation — `RichTextItem<T>`, `AnchorType`, `ExpandBehavior`, `RichText<T>` with insert/remove/anchor pair/merge/dual indexing
- `kuilt-ext/kuilt-ext-rich-text/test/RichTextTest.kt`: 23 tests covering basic operations, dual indexing, anchor pairs, boundary expansion, multi-peer convergence, and anchor metadata
- `project.yaml`: Registered new module alphabetically

### Verification Evidence
- Command: `./kotlin test -m kuilt-ext-rich-text`
- Result: All 23 JVM tests passed without regressions. WASM tests failed due to missing Playwright/Chromium (environmental issue, consistent across all modules).
