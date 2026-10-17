# 04: Binary Space Partitioning Editor Grid, Tab Docking, and Multi-Window Tear-Off

**What to build:** A dynamic split-screen editor grid supporting arbitrary horizontal and vertical pane divisions, tab quadrant drag-and-drop docking, multi-window tab tear-off into independent desktop windows sharing underlying document sessions, and automatic restoration of workspace geometry across application restarts.

**Blocked by:** 02: Reference-Counted Document Session Manager and Tiered State Coalescing, 03: Workbench Shell Layout and Multiplatform Design Tokens

**Status:** ready-for-agent

- [ ] Editor grid supports arbitrary recursive horizontal and vertical splits using a binary space partitioning layout.
- [ ] Document tabs support transient preview states, permanent pinned tabs, and visual quadrant docking (top, bottom, left, right, center) for drag-and-drop reorganization.
- [ ] Dragging a document tab outside the window spawns a detached desktop window that shares the active Document Session without duplicate sync connections.
- [ ] Window bounds, splitter ratios, and tab hierarchies persist across restarts and restore automatically upon launching the application.
