# 08: Virtualized Block-Segmented Rich-Text Editor and Dual-Coordinate Caret Translation

**What to build:** A collaborative rich-text editor that segments documents into independent block composables within a virtualized list, caches layout calculations incrementally, translates bidirectionally between visible Unicode Caret Indices and CRDT Entity Indices, and enforces Peritext style boundary expansion rules.

**Blocked by:** 01: Core Domain Repositories and Circuit Presentation Scaffold, 04: Binary Space Partitioning Editor Grid, Tab Docking, and Multi-Window Tear-Off

**Status:** ready-for-agent

- [ ] Documents decompose into independent block composables (Paragraph, Heading, ListItem, CodeBlock, Blockquote, Callout, Table) rendered within a virtualized list.
- [ ] Keystrokes or remote updates invalidate only the affected block's text layout cache, preserving 60fps rendering regardless of document length.
- [ ] Bidirectional translation accurately maps between visible Unicode Caret Indices and internal CRDT Entity Indices.
- [ ] Formatting styles inherit across contiguous typing boundaries, while semantic annotations strictly prevent style expansion outside anchor boundaries.
