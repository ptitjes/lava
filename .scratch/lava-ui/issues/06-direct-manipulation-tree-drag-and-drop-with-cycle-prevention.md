# 06: Direct Manipulation Tree Drag-and-Drop with Synchronous Cycle Prevention

**What to build:** Direct drag-and-drop reordering within and across Roots with three-zone drop targets, instant synchronous detection and visual prevention of circular parent-to-child moves, and modifier key support to toggle between moving items and creating non-canonical document aliases.

**Blocked by:** 05: Virtualized Multi-Root Tree Navigator and Expansion State

**Status:** ready-for-agent

- [ ] Drag-and-drop hit testing accurately partitions target tree nodes into preceding sibling (Above), child insertion with hover auto-expand (Into), and succeeding sibling (Below) drop zones.
- [ ] Dragging an ancestor folder into its own descendant subtree is intercepted synchronously, displaying a forbidden cursor, red error border, and informative tooltip.
- [ ] Cross-root drag operations default to moving the document while retaining its immutable DocId.
- [ ] Holding the Option/Alt modifier during cross-root drag creates a non-canonical DocAlias in the destination Root.
