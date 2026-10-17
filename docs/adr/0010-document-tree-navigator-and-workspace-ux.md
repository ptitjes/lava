# Hierarchical Document Tree Navigator and Workspace Management UX

Lava establishes a virtualized multi-root sidebar tree navigator powered by Compose Multiplatform and JetBrains Jewel, projecting independent `MovableTree` and companion `LWWMap` instances into a linearized item stream with real-time cycle-safe drag-and-drop feedback, semantic differentiation across node types (`Root`, `Folder`, `DocRef`, `DocAlias`), broken-alias resilience, offline Pinned Node indicators, and keyboard-driven contextual operations.

## Status

Accepted

## Context

Lava organizes personal and collaborative knowledge across multiple independent Roots, each backed by an isolated `MovableTree` CRDT hierarchy and companion `LWWMap<NodeId, NodeMetadata>` registry. In large workspaces with thousands of nested documents, rendering deep recursive composable hierarchies causes excessive layout measurements and frame drops. Furthermore, collaborative tree management introduces specific failure modes: invalid circular parent-child moves, cross-root moves, broken alias references when targets are deleted, and uncertainty regarding offline availability. To maximize knowledge-worker navigation throughput and eliminate accidental structural errors, the sidebar navigator requires a high-performance virtualized architecture paired with unambiguous visual feedback.

## Decisions

1. **Virtualized Multi-Root Linear Projection**:
   - **Linearized Item List**: Rather than rendering recursive composables, `TreePresenter` transforms active Roots into a single `ImmutableList<TreeItemRow>` consumed by `LazyColumn` or Jewel `Tree`. Only nodes whose ancestors are in the user's active expansion set are projected, ensuring constant-time layout measurements and 60fps scrolling over large hierarchies.
   - **Indentation & Guide Lines**: Uses a compact 16dp horizontal indentation step per depth level with 1dp vertical guideline strokes connecting sibling nodes to their parent folder.
   - **Persistent Expansion Geometry**: Per-root expansion sets (`expandedNodeIds`) are debounced (300ms) and persisted to local SQLite storage (`tree_expansion_states`), restoring identical folder topology across application restarts.

2. **Direct Manipulation Drag-and-Drop & Real-Time Cycle Prevention**:
   - **Three-Zone Drop Targets**: Hit testing partitions rows into Above (0–25% Y, preceding sibling insertion), Into (25–75% Y, child insertion for Folders/Roots with 500ms hover auto-expand), and Below (75–100% Y, succeeding sibling insertion). Leaf `DocRef` and `DocAlias` nodes restrict drops strictly to Above and Below.
   - **Immediate Client-Side Cycle Prevention**: Moving a folder into its own subtree is caught synchronously during hover by traversing the in-memory ancestor path. The cursor transforms into `Cursor.NO_DROP`, highlighting the row with a red error border and tooltip (`"Cannot move folder into its own subfolder"`), preventing invalid actions before dispatching mutations.
   - **Cross-Root Movement**: Dragging across Roots defaults to an atomic cross-root relocation (unlinking in source, linking in destination while retaining immutable `DocId`). Holding `Option` / `Alt` switches intent to creating a non-canonical `DocAlias` in the destination Root.

3. **Semantic Node Differentiation & Broken Alias Resilience**:
   - **Interior Folders**: Collapsible folder glyph with open/closed states, display title, and child count badge on hover.
   - **Canonical DocRef Leaves**: Distinct document type icons (`📄` for Markdown-LD, `🎨` for Canvas), clean display title, and live collaboration indicators.
   - **Non-Canonical DocAlias Leaves**: Rendered with an arrow overlay badge, subtle italicized title, and target path tooltip (`"Alias to: /Personal Root/Research/Notes.md"`).
   - **Broken Alias Handling**: If the referenced `DocId` is deleted or unshared, the alias displays an amber broken-link badge (`🔗⚠️`), strikethrough title, and repair actions ("Relink..." or "Remove Alias") without crashing.

4. **Offline Pinned Nodes & Collaboration Indicators**:
   - **Pinned Nodes**: Explicitly pinned Roots or Folders display a solid pin glyph (`📌`). Descendant documents display a muted inherited pin indicator to assure users of offline availability.
   - **Shared Root Role Badges**: Display collaboration indicators (`👥`) with color-coded access roles: Owner (purple/gold shield), Editor (blue pencil), and Viewer (gray eye).
   - **Collaborator Presence**: Active peers currently viewing or editing an open document display compact avatar dots on the trailing edge of the `DocRef` row with typing pulse animations.

5. **Contextual Operations & Keyboard Ergonomics**:
   - **Inline Renaming**: Triggered via `F2` or slow double-click. Replaces label with an inline `BasicTextField` with extension-aware auto-selection (selecting base name excluding extension). `Enter` writes to companion `LWWMap` in `kuilt-ext-tree`; `Esc` cancels cleanly.
   - **Context Menus**: Comprehensive popup menus providing atomic operations tailored to node types ("Open in Horizontal/Vertical Split", "Open in New Window", "Duplicate", "Create DocAlias", "Pin Offline", "Move to Trash").
   - **Keyboard Navigation**: Full arrow key navigation (`Up`/`Down` focus, `Right`/`Left` expand/collapse), `Enter` to open, `Space` for quick preview, `Shift+Arrow` range selection, and `Cmd+X`/`Cmd+V` clipboard-based reorganization.
