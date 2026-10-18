# 15: Secondary Backlinks and Linked Data Quad Store Inspector

**What to build:** A secondary inspector panel displaying incoming backlinks with context snippets, outgoing references, semantic RDF assertions grouped by predicate, and unlinked fuzzy mentions with one-click conversion to canonical links or semantic entities.

**Blocked by:** 03: Workbench Shell Layout and Multiplatform Design Tokens, 08: Virtualized Block-Segmented Rich-Text Editor and Dual-Coordinate Caret Translation, 10: Slash Command Palette and Linked Data Semantic Pill Annotations

**Status:** resolved

- [x] Inspector sidebar displays incoming backlinks linking to the active document or its declared entities, grouped with collapsible block snippets.
- [x] Outgoing references enumerate all explicit document links, canonical URLs, and external web links in the active document.
- [x] Semantic assertions group RDF quads where the document or internal entity acts as subject or object, categorized by predicate.
- [x] Unlinked mentions detect plain-text occurrences of document titles across the workspace with one-click actions to convert them into canonical links or semantic entities.

## Verification Log
- Added `SecondaryBacklinksAndQuadInspectorTest` covering incoming backlinks discovery, outgoing reference classification, predicate-grouped semantic RDF assertions, and atomic unlinked mention conversion with undo support.
- Added `SecondaryInspectorPanelUiTest` covering secondary inspector UI state structure and event sinks.
- Verified `./kotlin build` compiles cleanly across all multiplatform targets (JVM, Android, Wasm).
