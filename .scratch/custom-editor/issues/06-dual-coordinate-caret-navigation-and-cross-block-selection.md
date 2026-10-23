# 06: Dual-Coordinate Caret Navigation, Peritext Boundaries, and Cross-Block Selection

Type: grilling
Status: open
Blocked by: 03, 04, 05

## Question

How should dual-coordinate caret navigation, Peritext boundary affiliation, cross-block selection, and rich clipboard operations work across the custom block, table, and code editor?

Specifically:
1. How does `DualCoordinateTranslator` integrate with the Tier 2 Metric B-Tree and `RichTextCrdt` anchor topology to resolve `Caret Bias` (`Backward`/`Forward`) at span boundaries, ensuring typing after an MD-LD `Semantic Pill` (`ExpandBehavior.None`) always inserts outside `AnchorEnd` while arrow-key traversal cleanly steps into and out of pills and across block/cell boundaries?
2. How does unified cross-block (and cross-table-cell) selection state track anchor and focus coordinates across `LazyColumn` items (including off-screen virtualized blocks during auto-scrolling drag selection), and how do bulk deletion, formatting toggles, and Cut/Copy/Paste serialize and restore both plain text and `LavaSpanPayload` anchors?
3. How do remote collaborator carets and selections on the `PresenceChannel` bind to stable `FugueId` topological anchors, translate through the Tier 2 B-Tree to block-local pixel coordinates in `TextLayoutResult`, and render in the decoupled `PresenceOverlay` canvas?
