# 04: Pure Character-Coordinate Rich-Text API, Full Peritext Boundary Resolution, and Undo Fix

**What to build:** Collaborative editor developers and `core` Markdown-LD / fragment-resolution consumers interact with `RichTextCrdt<T>` and `RichText<T>` exclusively through visible character coordinates (`0..length`) and stable identifiers (`FugueId`, `SpanId`), with all internal Paired Anchor storage offsets (`rawIndex` / `entityIndex`) encapsulated inside the module. Span queries return resolved `SpanRange<T>` values with character `start` and `end` offsets for active, well-ordered Paired Anchors; typing at either the left (`Start`) or right (`End`) boundary of a span honors all four Peritext `ExpandBehavior` modes (`None`, `Before`, `After`, `Both`); and deleting characters in `RichText<T>` when anchors precede the caret records and undoes the exact deleted character.

**Blocked by:** 03: Type-Safe `SpanId`, Lattice-Merged `T : Quilted<T>` Payloads, and Delta-Mutator `RichTextCrdt`

**Status:** resolved

- [x] Internal entity-index and item-storage methods (`entityLength`, `allItems`, `visibleItems`, `unicodeToEntityIndex`, `entityToUnicodeIndex`) are removed from the public API of `RichTextCrdt` and `RichText`.
- [x] `RichTextCrdt<T>` and `RichText<T>` expose character-coordinate queries (`text()`, `length`, `charIdAt(index)`, `indexOf(id)`) and resolved span queries (`spans()`, `spansAt(index)`, `span(spanId)`) returning `SpanRange<T>` with `spanId: SpanId`, character `start: Int`, character `end: Int`, `payload: T`, `expand: ExpandBehavior`, `startAnchorId: FugueId`, and `endAnchorId: FugueId`.
- [x] `spans()`, `spansAt(index)`, and `span(spanId)` only report spans whose `Start` and `End` Paired Anchors are both present, non-deleted, and well-ordered (`start <= end`), gracefully ignoring unpaired or inverted anchors during partial delivery.
- [x] Character and text insertions at character `index` resolve the contiguous run of non-deleted Paired Anchors between `index - 1` and `index` according to all four Peritext `ExpandBehavior` modes (`None`, `Before`, `After`, `Both`) at both `Start` (left boundary, including index `0`) and `End` (right boundary) anchors.
- [x] `RichText.removeChar(index)` looks up the character by character coordinate rather than raw entity index, ensuring local `undo()` and `redo()` reliably restore and re-delete the exact character even when Paired Anchors precede `index`.
- [x] `MDLDParser`, `MDLDSerializer`, `FragmentResolver`, and rich-text editor consumers in `core` are updated to use the pure character-coordinate and `SpanRange<T>` APIs.
- [x] TestBalloon suites in `kuilt-ext-rich-text` and `core` verify all four `ExpandBehavior` modes at left and right span boundaries, unpaired/deleted anchor filtering in `spans()`, and undo/redo accuracy when deleting characters after Paired Anchors.

## Resolution

### Summary of Changes
- Encapsulated internal entity indices and item-storage methods (`entityLength`, `allItems`, `visibleItems`, `unicodeToEntityIndex`, `entityToUnicodeIndex`) as `internal` in `RichTextCrdt` and `RichText`.
- Exposed pure character-coordinate queries (`text()`, `length`, `charIdAt(index)`, `indexOf(id)`) and resolved span queries (`spans()`, `spansAt(index)`, `span(spanId)`) returning `SpanRange<T>` with character `start` and `end` offsets.
- Implemented full Peritext boundary resolution across all four `ExpandBehavior` modes (`None`, `Before`, `After`, `Both`) at both `Start` (left boundary, including index 0) and `End` (right boundary) Paired Anchors.
- Fixed `removeChar(index)` in `RichText` and `RichTextCrdt` to look up characters by character coordinates, ensuring local undo/redo operations record and restore exact characters even when anchors precede the caret.
- Updated `MDLDParser`, `MDLDSerializer`, `FragmentResolver`, `ProjectionManager`, and tests in `core` to use the character-coordinate and `SpanRange<T>` APIs.
- Added comprehensive TestBalloon suites verifying Peritext boundary expansion, anchor filtering during partial delivery, and undo/redo accuracy.

### Key Files Touched
- `kuilt-ext/kuilt-ext-rich-text/src/RichTextCrdt.kt`: Encapsulated entity indexing, added character queries, Peritext boundary expansion logic, and `SpanRange<T>` resolution.
- `kuilt-ext/kuilt-ext-rich-text/src/RichText.kt`: Updated public character-coordinate APIs and character deletion lookup for undo/redo.
- `core/src/MDLDParser.kt`: Updated to use character coordinates and `start`/`end` anchor bounds.
- `core/src/MDLDSerializer.kt`: Replaced entity iteration with character string and resolved `spans()` queries.
- `core/src/FragmentResolver.kt`: Replaced item inspection with `spans()` queries.
- `core/src/ProjectionManager.kt`: Replaced `visibleItems()` inspection with `spans()` query.
- `kuilt-ext/kuilt-ext-rich-text/test/RichTextTest.kt`: Added TestBalloon test cases covering character queries, all 4 Peritext expansion modes, anchor filtering, and undo/redo.
- `core/test/MDLDParserTest.kt`: Updated assertions to verify `spans()` and `length`.

### Verification Evidence
- Command: `./kotlin test -p jvm`
- Result: All test suites across `kuilt-ext-rich-text` and `core` passed successfully (100% green).
