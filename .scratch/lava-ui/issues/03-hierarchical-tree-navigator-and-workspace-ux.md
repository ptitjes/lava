# Hierarchical Document Tree Navigator and Workspace Management UX

Type: grilling
Status: unclaimed
Blocked by: 01

## Question

How should the sidebar tree navigator render and manage multi-root hierarchies (`Root`, `Folder`, `DocRef`, `DocAlias`), and what interaction models should govern drag-and-drop structural moves, cycle prevention feedback, and root-level access/pinning indicators?

## Context & Objectives

To optimize organizational clarity, minimize data navigation friction, and eliminate accidental structural errors:
1. **Tree Rendering & Performance**: Detail Compose Multiplatform lazy virtualized tree rendering backed by `kuilt-ext-tree` (`MovableTree` + `LWWMap` companion metadata registry), supporting deep nesting, indentation guidelines, expand/collapse persistence, and smooth scrolling over thousands of nodes.
2. **Structural Manipulation & Drag-and-Drop**: Define direct manipulation mechanics for moving and reordering tree nodes across folders and roots, rendering visual drop indicator targets, and providing immediate user feedback when an invalid circular move is detected and rejected by the CRDT engine.
3. **Node Types & Semantic Differentiation**: Establish distinct visual treatments for interior Folders, canonical `DocRef` leaves, and non-canonical `DocAlias` leaves (including badges, target document tooltips, and graceful error states for orphaned aliases).
4. **Offline & Collaboration Badges**: Design intuitive visual indicators for Pinned Nodes ("Available Offline"), Shared Root collaboration badges, member access role overlays (Owner, Editor, Viewer), and real-time collaborator presence indicators on active documents.
5. **Contextual Operations**: Define inline renaming interactions, context menus (new document, new folder, duplicate, convert alias to doc, move to root, tombstone delete), and keyboard navigation shortcuts (arrow key navigation, multi-select, batch moves).
