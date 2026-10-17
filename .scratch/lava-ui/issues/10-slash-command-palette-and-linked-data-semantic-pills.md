# 10: Slash Command Palette and Linked Data Semantic Pill Annotations

**What to build:** An interactive caret-anchored slash command popup for inserting and converting blocks, inline Linked Data semantic pills with interactive quad inspector popovers, and automatic carrier tombstoning when annotated text is deleted.

**Blocked by:** 08: Virtualized Block-Segmented Rich-Text Editor and Dual-Coordinate Caret Translation

**Status:** ready-for-agent

- [ ] Typing `/` at block start or word boundary opens a fuzzy-searchable command menu for inserting and converting document blocks.
- [ ] Linked Data concepts render as colored semantic pills (Subject, Predicate, Class) embedded seamlessly within prose.
- [ ] Clicking a semantic pill opens an anchored quad inspector popover showing full IRIs, ontology classes, and preview of emitted RDF quads.
- [ ] Deleting all characters inside an annotated entity automatically tombstones the carrier, ensuring zero phantom RDF quads are emitted.
