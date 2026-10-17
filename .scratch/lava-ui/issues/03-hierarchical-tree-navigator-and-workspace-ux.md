# Hierarchical Document Tree Navigator and Workspace Management UX

Type: grilling
Status: resolved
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

---

## Answer

### 1. Decision Summary

To maximize knowledge-worker navigation throughput, minimize visual and cognitive friction, and eliminate accidental structural data corruption in complex multi-root workspaces, Lava establishes a **Virtualized Multi-Root Tree Navigator with Direct Manipulation and Semantic Node Integrity**:

1. **Multi-Root Virtualized Tree Rendering**:
   - **Flattened Projection Pipeline**: Transforms independent hierarchical `MovableTree` instances and companion `LWWMap` metadata registries into a single, linearized `ImmutableList<TreeItemRow>` rendered via Compose Multiplatform `LazyColumn` / JetBrains Jewel `Tree`. This guarantees constant-time layout measurements and consistent 60fps scrolling over tens of thousands of deeply nested tree nodes.
   - **Visual Indentation & Nesting Guidelines**: Uses a compact 16dp horizontal indentation step per depth level with subtle, high-contrast vertical guideline strokes connecting sibling nodes.
   - **Persistent Expansion Geometry**: Per-root expand/collapse states are tracked in local SQLite preferences (`tree_expansion_states`), ensuring folders remain exactly as the author left them across window reloads and restarts.

2. **Direct Manipulation Drag-and-Drop with Real-Time Cycle Prevention**:
   - **Three-Zone Visual Drop Targets**: Every row evaluates pointer hover position into three distinct vertical zones: **Above (0–25%)** for preceding sibling insertion, **Into (25–75%)** for child insertion into Folders/Roots (with 500ms hover auto-expand), and **Below (75–100%)** for succeeding sibling insertion. Leaf `DocRef` and `DocAlias` nodes restrict drops strictly to Above and Below.
   - **Immediate Client-Side Cycle Prevention**: Moving an interior Folder into its own subtree is caught synchronously during hover by traversing the in-memory ancestor path. The cursor transforms into `Cursor.NO_DROP` with an explicit red outline and tooltip (`"Circular move prevented"`), preventing invalid user actions before any CRDT mutation is dispatched.
   - **Cross-Root Relocation & DocAlias Creation**: Dragging a document across distinct Roots executes an atomic cross-root relocation (unlinking from the source Root and linking into the destination Root while retaining the immutable `DocId`). Holding `Option` / `Alt` during drop switches intent to creating a non-canonical `DocAlias` in the destination Root.

3. **Semantic Node Differentiation & Broken Alias Resilience**:
   - **Interior Folders**: Visualized with collapsible folder glyphs, display title from `LWWMap`, and an optional subtle child count badge on hover.
   - **Canonical DocRef Leaves**: Rendered with document type icons derived from `DocTypeId` (e.g. `📄` for Markdown-LD, `🎨` for Canvas), document title, and live collaboration indicators.
   - **Non-Canonical DocAlias Leaves**: Distinguished by a distinct link-arrow overlay badge, subtle italicized title, and target path tooltip (`"Alias to: /Personal/Projects/Notes"`).
   - **Broken Alias Resilience**: If the target document is deleted or unshared, the `DocAlias` gracefully renders with an amber broken-link badge (`🔗⚠️`), strikethrough styling, and contextual repair actions ("Relink..." or "Remove Alias") rather than crashing or disappearing.

4. **Offline Pinned Nodes & Multi-Peer Collaboration Badges**:
   - **Pinned Nodes ("Available Offline")**: Folders or Roots marked for eager offline replication display a solid pin glyph (`📌`). Descendant documents inherit a muted pin indicator to assure users of offline availability.
   - **Shared Root Access Role Overlays**: Shared Roots display a collaboration cluster badge (`👥`) with color-coded role tags: **Owner** (purple/gold shield), **Editor** (blue pencil), and **Viewer** (gray eye).
   - **Real-Time Presence Badges**: Documents currently being viewed or edited by collaborators display compact, colored peer avatar dots on the trailing edge of the tree row with smooth entry/exit animations.

5. **Contextual Operations & Keyboard-Centric Ergonomics**:
   - **Inline Renaming**: Triggered via `F2` or slow double-click. Opens an inline text editor with auto-selection of the file name excluding the file extension, committing immediately to the companion `LWWMap` on `Enter` and canceling cleanly on `Esc`.
   - **Comprehensive Context Menus**: Rich, role-aware Jewel popup menus providing atomic actions tailored to Roots, Folders, DocRefs, and DocAliases (including "Open in New Split", "Create DocAlias", "Pin Offline", and "Move to Root...").
   - **Full Keyboard Navigation**: Complete keyboard parity including `Arrow` navigation, `Right`/`Left` expand/collapse, `Enter` to open, `Space` for quick preview, `Shift+Arrow` range selection, and `Cmd+C`/`Cmd+X`/`Cmd+V` clipboard-based structural reorganization.

---

### 2. Multi-Root Hierarchy & Virtualized Lazy Tree Architecture

Lava organizes user knowledge into multiple independent Roots (e.g. Personal Root, Team Shared Root, Archive Root). To maximize rendering throughput and eliminate layout thrashing across massive collections, the navigator decouples CRDT domain models from UI rendering via a virtualized flattened list projection.

#### 2.1 Domain Model to Linear Projection Pipeline

Each Root possesses an independent `MovableTree` CRDT hierarchy and an associated `LWWMap<NodeId, NodeMetadata>` metadata registry. Directly rendering recursive tree composables in Compose Multiplatform causes excessive recomposition overhead and breaks virtualized item recycling.

Instead, the `TreePresenter` subscribes to the `TreeRepository` in `core` and transforms active roots into a single linearized `ImmutableList<TreeItemRow>`:

```
[MovableTree (Personal)] ──┐
[LWWMap (Metadata)]      ──┼──► [TreeRepository] ──► [TreePresenter] ──► ImmutableList<TreeItemRow> ──► LazyColumn / Jewel Tree
[MovableTree (Shared)]   ──┤                           ▲
[Expansion Preferences]  ──┘                           │ (Filter collapsed subtrees)
```

1. **Root Header Row**: A top-level section container.
2. **Visible Descendant Rows**: Deeply nested Folders, DocRefs, and DocAliases whose ancestor folders are all present in the user's active expansion set (`expandedNodeIds`).
3. **Collapsed Subtrees**: Descendant nodes of collapsed folders are excluded from the linearized list entirely, ensuring list size scales strictly with the number of *visible* items rather than total database entries.

```kotlin
data class TreeItemRow(
    val nodeId: NodeId,
    val rootId: RootId,
    val parentId: NodeId?,
    val depth: Int, // 0 for Root header, 1+ for nested children
    val nodeType: TreeNodeType,
    val title: String,
    val isExpanded: Boolean,
    val hasChildren: Boolean,
    val isPinned: Boolean,
    val isInheritedPinned: Boolean,
    val collaboratorPresence: ImmutableList<CollaboratorPresenceBadge>,
    val accessRole: AccessRole?, // Applicable to Root nodes
    val aliasTarget: AliasTargetInfo? // Applicable to DocAlias nodes
)

sealed interface TreeNodeType {
    data class RootNode(val isShared: Boolean) : TreeNodeType
    data object FolderNode : TreeNodeType
    data class DocRefNode(val docTypeId: String) : TreeNodeType
    data class DocAliasNode(val docTypeId: String, val isBroken: Boolean) : TreeNodeType
}
```

#### 2.2 Indentation Guidelines and Visual Hierarchy

To ensure instant structural orientation without consuming excessive horizontal space:
- **Indentation Step**: Fixed at **16dp** per depth level (`padding(start = 16.dp * row.depth)`).
- **Indentation Guidelines**: For nodes at `depth > 1`, subtle vertical guideline lines (1dp width, `LavaTheme.colors.borderSubtle` with 40% alpha) are drawn at each ancestor column offset. Guidelines provide continuous visual paths linking siblings to their parent folder, reducing visual ambiguity in deep trees.
- **Expand/Collapse Chevron**:
  - Folders and Roots feature an interactive 16dp chevron icon (`▾` expanded, `▸` collapsed).
  - Smooth 150ms 90-degree rotation animation upon expansion toggle.
  - Hover background circle (20dp hit target) ensures effortless clicking without triggering node selection.

#### 2.3 Expansion State Persistence

- Active expanded folder IDs are tracked in an in-memory `Set<NodeId>` within the `TreePresenter`.
- Updates to this set are debounced (300ms) and persisted to local SQLite storage table `tree_expansion_states(root_id, node_id, is_expanded)`.
- When reopening Lava or re-entering the Document Explorer, the exact expansion topology is restored instantly before the first render frame, preventing visual jumps.

---

### 3. Direct Manipulation Drag-and-Drop & Cycle Prevention Feedback

Direct manipulation drag-and-drop provides the fastest, most intuitive mechanism for knowledge organization. However, in a distributed, cycle-free hierarchical CRDT (`kuilt-ext-tree`), the UI must provide instantaneous, unambiguous feedback to prevent invalid operations.

#### 3.1 Pointer Drag Mechanics & Ghost Representation

1. **Drag Initiation**: A pointer drag begins when a pointer moves beyond a **5dp touch/mouse slop threshold** while pressed on a tree row. This prevents accidental drags during simple single-click selections or double-click renaming.
2. **Visual Drag Ghost**:
   - Displays a floating translucent representation (80% opacity) of the dragged item title and icon.
   - If multiple nodes are selected (`selectedNodeIds.size > 1`), a high-contrast pill badge appears displaying `"+N"` (e.g. `"📄 Architecture.md +3"`), confirming a batch structural move.
   - The original dragged row in the tree displays a dimmed (40% opacity) "in-transit" state.

#### 3.2 Three-Zone Visual Drop Targets

During drag over any tree row, the vertical hit box is partitioned based on relative pointer Y offset:

```
┌──────────────────────────────────────────────────────────────┐
│ [ ● ────────────────────────────────────────────────────── ] │ 0% – 25%   : ABOVE (Insert as preceding sibling)
├──────────────────────────────────────────────────────────────┤
│ 📁  Documents                                                │ 25% – 75%  : INTO (Insert as child; Folders/Roots only)
├──────────────────────────────────────────────────────────────┤
│ [ ────────────────────────────────────────────────────── ● ] │ 75% – 100% : BELOW (Insert as succeeding sibling)
└──────────────────────────────────────────────────────────────┘
```

1. **Above Drop Zone (0% – 25% Y)**:
   - Visualized as a 2dp solid accent line (`LavaTheme.colors.primaryAccent`) rendered at the top boundary of the row with a 6dp circular indicator on the leading edge.
   - Signals that the dropped item will become a preceding sibling of the target node under the same parent.
2. **Into Drop Zone (25% – 75% Y)**:
   - Only active when the target row is a **Folder** or **Root**. (For `DocRef` or `DocAlias` nodes, the vertical space is partitioned 50% Above / 50% Below).
   - Visualized as a subtle accent background fill (`primaryAccent` with 12% opacity) and a 1.5dp rounded border around the entire target row.
   - **Hover Auto-Expand**: If the pointer hovers over a collapsed folder in the Into zone for **500ms**, the folder automatically expands, allowing deep navigation down a nested tree without releasing the drag.
3. **Below Drop Zone (75% – 100% Y)**:
   - Visualized as a 2dp solid accent line at the bottom boundary of the row with a 6dp circular indicator.
   - Signals that the dropped item will become a succeeding sibling.

#### 3.3 Real-Time Cycle Prevention Feedback

Under `MovableTree` rules (ADR 0001), moving a folder `A` into any of its own descendants `D` creates a graph cycle and is mathematically invalid. To maximize user understanding and prevent frustration:

1. **Synchronous Ancestor Check**: While dragging folder `A`, each hovered target row `T` is validated in memory against the known tree hierarchy:
   ```kotlin
   fun isCycleForming(draggedNodeId: NodeId, targetParentId: NodeId, tree: MovableTreeSnapshot): Boolean {
       if (draggedNodeId == targetParentId) return true
       var current: NodeId? = targetParentId
       while (current != null) {
           if (current == draggedNodeId) return true
           current = tree.getParent(current)
       }
       return false
   }
   ```
2. **Interactive Visual Feedback**:
   - If `isCycleForming` returns `true`, the drop zone indicator immediately disappears.
   - The pointer cursor instantly transforms into `Cursor.NO_DROP` (a red diagonal crossed-circle).
   - The target row highlights with a subtle red error border (`LavaTheme.colors.error`).
   - A transient tooltip badge floats near the cursor: `"Cannot move folder into its own subfolder"`.
3. **Concurrent Remote Conflict Handling**:
   - If an invalid cycle-forming move occurs due to a concurrent remote move that arrived over the network while the local drag was executing, `kuilt-ext-tree` deterministically rejects the move upon integration.
   - The UI immediately animates the node back to its original position and emits a non-intrusive warning banner: `"Move canceled: concurrent structural conflict detected."`

#### 3.4 Cross-Root Relocation vs. DocAlias Creation

Moving items between distinct Roots requires explicit semantic handling:
1. **Default Drag (Move)**: Drops across different Roots execute a **Cross-Root Relocation**. The node is unlinked from the source Root's `MovableTree` and linked into the target Root's `MovableTree`. The document's immutable `DocId`, rich-text CRDT history, and canonical URL (`lava:doc:<docId>`) are fully preserved.
2. **Modifier Drag (`Option` / `Alt` + Drag)**: Switches intent to creating a **DocAlias**.
   - A `+` badge appears on the drag cursor.
   - Dropping creates a new `DocAlias` leaf node in the destination Root pointing to the source document's `DocId`.
   - The original document remains in its source location, enabling multi-context organization without duplicating content.

---

### 4. Semantic Node Differentiation & Visual Treatments

A high-density sidebar must communicate node capabilities and states at a single glance without relying on text descriptions.

```
┌────────────────────────────────────────────────────────┐
│ ▾ 👥 TEAM WORKSPACE             [Editor] [📌] [12]     │ Shared Root (Header)
│   ▾ 📁 Research                          [📌]          │ Interior Folder (Pinned)
│     📄 LiteratureReview.md               [🟢 👤2]      │ Canonical DocRef (Active Peers)
│     🔗 Methodology.md                    [→ /Personal] │ DocAlias (Valid Reference)
│     🔗⚠️ LegacyNotes.md                  [Broken]      │ DocAlias (Broken Target)
│     🎨 SystemDiagram.canvas                            │ DocRef (Canvas DocType)
└────────────────────────────────────────────────────────┘
```

#### 4.1 Interior Folders
- **Iconography**: 16dp folder glyph. Displays `FolderOpen` when expanded and `FolderClosed` when collapsed.
- **Title**: Rendered in `LavaTypography.bodyRegular` using `LavaColors.textPrimary`.
- **Badges**:
  - Child count badge (e.g. `"[12]"`) appears on hover or when collapsed to indicate content density.
  - Pinned offline indicator (`📌`) if explicitly pinned.

#### 4.2 Canonical DocRef Leaves
- **Iconography**: Distinct 16dp vector icon determined by `DocTypeId`:
  - `lava:type:markdown-ld`: Prose document icon (`📄` / `FileText`).
  - `lava:type:canvas`: Whiteboard diagram icon (`🎨` / `LayoutGrid`).
- **Title**: Clean document title stored in the companion `LWWMap` metadata registry.
- **Unsaved / Sync Indicator**: A small dot next to the title indicates pending local CRDT mutations queued for transport replication.
- **Active Selection**: Selected document row highlights with `LavaColors.selection` background and bold font weight.

#### 4.3 Non-Canonical DocAlias Leaves
- **Iconography**: Document icon embellished with a distinctive bottom-right diagonal link arrow badge (`↗`).
- **Typography**: Display title rendered with subtle italicization and `LavaColors.textSecondary` to distinguish it from the canonical canonical document.
- **Hover Target Tooltip**: Hovering over the row displays a floating tooltip revealing the target document's canonical path:
  `"DocAlias → /Personal Root/Research/Methodology.md"`
- **Broken / Orphaned Alias State**:
  - If the target `DocId` is deleted or resides in an inaccessible Shared Root:
    - Icon displays an amber warning badge (`🔗⚠️`).
    - Title is rendered with a strikethrough effect in `LavaColors.textMuted`.
    - Tooltip clearly states: `"Target document was deleted or access was revoked."`
    - Context menu provides explicit recovery actions: `"Relink to Existing Document..."` or `"Remove Orphaned Alias"`.

---

### 5. Offline & Collaboration Badges

Knowledge workers in local-first systems need clear certainty about offline data availability and collaborative presence.

#### 5.1 Pinned Nodes ("Available Offline")
- **Explicit Pin**: When a user marks a Root or Folder as a Pinned Node, a solid 14dp pin glyph (`📌` / `LavaTheme.colors.primaryAccent`) is affixed to the right edge of the row.
- **Inherited Pin**: All descendant DocRefs within a pinned folder display a subtle, muted outline pin glyph on hover or in row inspection. This visually guarantees that the document's full rich-text CRDT payload is eagerly synchronized into `kuilt-store` (`DurableStore`) and available without network connectivity.
- **Tooltip**: `"Pinned Node: Full content is kept synchronized for offline use (2.4 MB on disk)."`

#### 5.2 Shared Root Collaboration & Role Badges
- **Collaboration Icon**: Shared Roots display a multi-peer icon (`👥`) adjacent to the root chevron.
- **Role Overlay Badges**: Rendered as compact, high-contrast pills on the Root header row:
  - **Owner**: Purple/Gold badge with shield icon (`👑 Owner`) — Full structural and access policy administration.
  - **Editor**: Blue badge with pencil icon (`✏️ Editor`) — Can create, edit, move, and delete documents and folders.
  - **Viewer**: Slate/Gray badge with eye icon (`👁 Viewer`) — Read-only access; structural drag-and-drop and renaming operations are disabled in the UI.

#### 5.3 Real-Time Collaborator Presence Badges
- When peers are connected to a document's active Kuilt Sync Room, presence updates arriving over the ephemeral Presence Channel (`lava:doc:<docId>:presence`) are aggregated into the tree row.
- **Presence Avatars**: Up to 3 circular avatar pills (16dp diameter, bordered by row background) rendered on the trailing edge of the `DocRef` row:
  - Display peer initials (e.g. `"JD"`, `"AL"`).
  - Background color matches the peer's assigned collaborator caret color in the editor.
  - If more than 3 peers are present, a `"+N"` badge is appended.
- **Typing Pulse**: When a collaborator emits active typing mutations, a gentle 1-second pulse animation rings the avatar circle, signaling live collaboration without opening the document.

---

### 6. Contextual Operations & Interaction Model

Lava prioritizes keyboard-centric workflows, ensuring every organizational action can be executed in sub-second time without lifting hands from the keyboard.

#### 6.1 Inline Renaming Interaction
- **Triggers**:
  1. Pressing `F2` with a tree node focused.
  2. Slow double-click on the row title (first click selects, second click initiates rename).
  3. Context menu item `"Rename"`.
- **Inline Editing State**:
  - The row title is replaced with an inline, borderless `BasicTextField` matching the row's typography.
  - **Extension-Aware Auto-Selection**: If the title contains an extension (e.g. `ProjectRoadmap.md`), the text selection defaults strictly to the base name (`ProjectRoadmap`), allowing instant renaming without accidentally destroying the file type extension.
- **Commit & Cancellation**:
  - `Enter`: Commits the new name immediately. Updates the companion `LWWMap<NodeId, NodeMetadata>` in `kuilt-ext-tree` with the new title. The underlying immutable `NodeId` and `DocId` remain completely untouched.
  - `Esc`: Reverts the text field and exits renaming mode without generating any CRDT mutations.
  - Clicking outside the row automatically commits the current text.

#### 6.2 Context Menu Taxonomy

Right-clicking or pressing `Shift+F10` / `Menu` opens a context menu tailored to the selected node type:

| Context Menu Action | Target Node Type | Shortcut | Behavioral Effect |
| :--- | :--- | :--- | :--- |
| **New Document** | Root, Folder | `Cmd+N` / `Ctrl+N` | Creates a new `DocRef` under the folder with default title `"Untitled"` and begins inline renaming. |
| **New Folder** | Root, Folder | `Cmd+Shift+N` | Creates a new interior `Folder` node and begins inline renaming. |
| **Open in Horizontal Split** | DocRef, DocAlias | `Cmd+Option+Enter` | Opens document in a new horizontal editor split pane. |
| **Open in Vertical Split** | DocRef, DocAlias | `Cmd+Shift+Enter` | Opens document in a new vertical editor split pane. |
| **Open in New Window** | DocRef, DocAlias | `Cmd+Option+W` | Tears off document into a new independent `ComposeWindow`. |
| **Rename** | All Nodes (except Viewers) | `F2` | Initiates inline renaming. |
| **Duplicate Document** | DocRef | `Cmd+D` | Creates a new independent document copying rich-text content, assigned a fresh `DocId`. |
| **Create DocAlias...** | DocRef | `Cmd+Shift+A` | Spawns a destination picker to place a `DocAlias` pointing to this document in another folder. |
| **Convert to Independent Document** | DocAlias | — | Unlinks alias and clones the target document into a new canonical `DocRef`. |
| **Copy Canonical URL** | DocRef, DocAlias | `Cmd+Option+C` | Copies immutable URI (`lava:doc:<docId>`) to system clipboard. |
| **Copy Path Alias** | DocRef, DocAlias | `Cmd+Shift+C` | Copies human-readable path (`lava:<userId>/<root>/<path>`) to clipboard. |
| **Pin Offline (Toggle)** | Root, Folder, DocRef | `Cmd+Shift+P` | Toggles eager offline replication flag in local configuration. |
| **Move to Root...** | Folder, DocRef | — | Opens modal dialog to relocate subtree to another Root. |
| **Sharing & Access Policy...** | Shared Root | `Cmd+Shift+S` | Opens Root Access Policy manager dialog. |
| **Delete / Move to Trash** | All Nodes | `Cmd+Backspace` | Removes node from `MovableTree`. Tombstoned documents can be recovered via Trash. |

#### 6.3 Keyboard Navigation Contracts

- **Arrow Navigation**:
  - `Up` / `Down`: Move single-selection focus to preceding/succeeding visible row.
  - `Right`: If on a collapsed folder, expands the folder; if on an expanded folder, moves focus to its first child; if on a leaf node, does nothing.
  - `Left`: If on an expanded folder, collapses the folder; if on a collapsed folder or leaf node, moves focus to its parent folder.
- **Selection & Multi-Select**:
  - `Shift+Up` / `Shift+Down`: Expands continuous selection range.
  - `Cmd+Click`: Toggles individual node selection (disjoint multi-select).
  - `Cmd+A`: Selects all visible nodes within the active Root.
- **Execution & Preview**:
  - `Enter`: Opens the selected document in the currently active editor pane and shifts keyboard focus to the editor.
  - `Space`: Transient Quick Look preview: opens the document in preview mode without shifting keyboard focus away from the tree.
- **Clipboard-Based Structural Moves**:
  - `Cmd+X` / `Ctrl+X`: Cuts selected node(s), dimming them in the tree.
  - `Cmd+C` / `Ctrl+C`: Copies selected node(s).
  - `Cmd+V` / `Ctrl+V`: Pastes cut node(s) into the currently focused folder or root. Executes clean structural move without dragging.

---

### 7. Circuit Presentation Contracts & Architecture

Following the unidirectional Circuit architecture established in ADR 0008, the tree navigator UI is strictly decoupled from storage and network coordination via `TreeScreen.State` and `TreeScreen.Event`.

```kotlin
// UI Screen definition
@Parcelize
data class TreeScreen(val activeRootId: String? = null) : Screen {

    data class State(
        val visibleItems: ImmutableList<TreeItemRow>,
        val selectedNodeIds: ImmutableSet<NodeId>,
        val expandedNodeIds: ImmutableSet<NodeId>,
        val inlineRenamingNodeId: NodeId?,
        val activeDropTarget: DropTargetState?,
        val searchQuery: String,
        val eventSink: (Event) -> Unit
    ) : CircuitUiState

    sealed interface Event : CircuitUiEvent {
        data class SelectNode(val nodeId: NodeId, val isMultiSelect: Boolean, val isRangeSelect: Boolean) : Event
        data class ToggleExpand(val nodeId: NodeId) : Event
        data class OpenDocument(val docId: String, val splitTarget: SplitTarget = SplitTarget.Active) : Event
        data class PreviewDocument(val docId: String) : Event
        data class StartRename(val nodeId: NodeId) : Event
        data class CommitRename(val nodeId: NodeId, val newTitle: String) : Event
        data class CancelRename(val nodeId: NodeId) : Event
        data class DragHover(val draggedNodeIds: Set<NodeId>, val targetNodeId: NodeId, val zone: DropZone) : Event
        data class DropNodes(val draggedNodeIds: Set<NodeId>, val targetNodeId: NodeId, val zone: DropZone, val isCopyAlias: Boolean) : Event
        data class ClearDrag(val canceled: Boolean) : Event
        data class CreateNode(val parentId: NodeId, val type: TreeNodeType, val title: String) : Event
        data class DeleteNodes(val nodeIds: Set<NodeId>) : Event
        data class TogglePin(val nodeId: NodeId) : Event
        data class FilterTree(val query: String) : Event
    }
}

enum class DropZone { Above, Into, Below }

data class DropTargetState(
    val targetNodeId: NodeId,
    val zone: DropZone,
    val isValid: Boolean,
    val rejectionReason: String? = null
)

enum class SplitTarget { Active, HorizontalSplit, VerticalSplit, NewWindow }
```
