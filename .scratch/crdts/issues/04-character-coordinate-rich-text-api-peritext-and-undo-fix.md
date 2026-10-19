# 04: Pure Character-Coordinate Rich-Text API, Full Peritext Boundary Resolution, and Undo Fix

**What to build:** Collaborative editor developers and `core` Markdown-LD / fragment-resolution consumers interact with `RichTextCrdt<T>` and `RichText<T>` exclusively through visible character coordinates (`0..length`) and stable identifiers (`FugueId`, `SpanId`), with all internal Paired Anchor storage offsets (`rawIndex` / `entityIndex`) encapsulated inside the module. Span queries return resolved `SpanRange<T>` values with character `start` and `end` offsets for active, well-ordered Paired Anchors; typing at either the left (`Start`) or right (`End`) boundary of a span honors all four Peritext `ExpandBehavior` modes (`None`, `Before`, `After`, `Both`); and deleting characters in `RichText<T>` when anchors precede the caret records and undoes the exact deleted character.

**Blocked by:** 03: Type-Safe `SpanId`, Lattice-Merged `T : Quilted<T>` Payloads, and Delta-Mutator `RichTextCrdt`

**Status:** ready-for-agent

- [ ] Internal entity-index and item-storage methods (`entityLength`, `allItems`, `visibleItems`, `unicodeToEntityIndex`, `entityToUnicodeIndex`) are removed from the public API of `RichTextCrdt` and `RichText`.
- [ ] `RichTextCrdt<T>` and `RichText<T>` expose character-coordinate queries (`text()`, `length`, `charIdAt(index)`, `indexOf(id)`) and resolved span queries (`spans()`, `spansAt(index)`, `span(spanId)`) returning `SpanRange<T>` with `spanId: SpanId`, character `start: Int`, character `end: Int`, `payload: T`, `expand: ExpandBehavior`, `startAnchorId: FugueId`, and `endAnchorId: FugueId`.
- [ ] `spans()`, `spansAt(index)`, and `span(spanId)` only report spans whose `Start` and `End` Paired Anchors are both present, non-deleted, and well-ordered (`start <= end`), gracefully ignoring unpaired or inverted anchors during partial delivery.
- [ ] Character and text insertions at character `index` resolve the contiguous run of non-deleted Paired Anchors between `index - 1` and `index` according to all four Peritext `ExpandBehavior` modes (`None`, `Before`, `After`, `Both`) at both `Start` (left boundary, including index `0`) and `End` (right boundary) anchors.
- [ ] `RichText.removeChar(index)` looks up the character by character coordinate rather than raw entity index, ensuring local `undo()` and `redo()` reliably restore and re-delete the exact character even when Paired Anchors precede `index`.
- [ ] `MDLDParser`, `MDLDSerializer`, `FragmentResolver`, and rich-text editor consumers in `core` are updated to use the pure character-coordinate and `SpanRange<T>` APIs.
- [ ] TestBalloon suites in `kuilt-ext-rich-text` and `core` verify all four `ExpandBehavior` modes at left and right span boundaries, unpaired/deleted anchor filtering in `spans()`, and undo/redo accuracy when deleting characters after Paired Anchors.
