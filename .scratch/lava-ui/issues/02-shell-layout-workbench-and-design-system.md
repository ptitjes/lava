# Shell Layout, Workbench Topology, and Design System Integration

Type: grilling
Status: resolved
Blocked by: 01

## Question

What design system (Jewel vs Material 3 vs custom styling) and workbench layout topology (dockable panels, multi-tab document splits, status bar, navigation rail) should Lava adopt on Desktop and multiplatform targets to maximize information density, visual ergonomics, and authoring efficiency?

## Context & Objectives

To maximize knowledge-worker throughput and aggregate visual comfort:
1. **Workbench Shell Anatomy**: Specify the core structural zones of the desktop shell: Activity Bar / Navigation Rail, collapsible Sidebar panels (document tree, search, backlinks), central split-screen editor grid, collapsible Inspector panel (document metadata, RDF annotations, outline), and bottom Status Bar (sync status, connected peer count, word count).
2. **Design System & Component Kit**: Evaluate JetBrains Jewel against Material 3 and custom desktop styling. Determine how to achieve IntelliJ-grade information density, keyboard mnemonics, native system frame integrations, and consistent light/dark themes.
3. **Multi-Window & Multi-Tab Topology**: Detail the interaction model for managing document tabs, dragging tabs between editor splits (horizontal and vertical), tearing off tabs into independent desktop windows, and persisting workspace layout geometry across restarts.
4. **Cross-Platform Adaptability**: Establish responsive layout breakpoints allowing the workbench shell to gracefully collapse into single-column or drawer layouts on mobile/tablet platforms while preserving desktop-first keyboard shortcuts.

---

## Answer

### 1. Decision Summary

To maximize knowledge-worker throughput, visual comfort, and long-session authoring endurance while eliminating context-switching waste, Lava establishes a **Desktop-First Workbench Shell powered by JetBrains Jewel with an Adaptive Multiplatform Design Token Architecture (`LavaTheme`)**:

1. **Design System Selection (JetBrains Jewel + Adaptive Tokens)**:
   - **Desktop (JVM)**: Adopts **JetBrains Jewel** (`org.jetbrains.jewel:jewel-int-ui-standalone`), the official Compose Multiplatform implementation of JetBrains New UI. Jewel delivers unmatched information density (compact 24–28dp list items, 13px/14px typography scales), native OS title bar decorations (`TitleBar`), robust keyboard mnemonics, native focus rings, and battle-tested Darcula/IntelliJ Light themes.
   - **Multiplatform (Web, Android, iOS)**: Shares a unified semantic design token layer (`LavaTheme`) built on Compose Foundation and material design primitives, guaranteeing visual coherence across devices while scaling touch targets appropriately without compromising desktop information density.
2. **Five-Zone Workbench Shell Anatomy**:
   - **Window Header / Integrated Title Bar**: Blends window management controls with an active Root selector, Quick Switcher omnibar trigger (`Cmd+P`), and real-time synchronization state badge.
   - **Activity Bar (Navigation Rail)**: Leftmost 48dp vertical bar providing instant one-click and shortcut toggling between functional modes (Document Tree, Search, Backlinks/Graph, Peer Keyring, Settings).
   - **Primary Resizable Sidebar**: Dockable 220–480dp panel housing the active activity view (hierarchical document tree, search results, backlinks index) with a draggable splitter handle and keyboard toggle (`Cmd+B`).
   - **Central Split-Screen Editor Grid**: Binary Space Partitioning (BSP) layout supporting arbitrary horizontal and vertical splits, multi-tab document stacks, pinned tabs, and side-by-side editing.
   - **Secondary Collapsible Inspector**: Right-hand 260–380dp panel exposing contextual document metadata, Linked Data RDF quad assertions, document outline/headings, and active collaborator rosters (`Cmd+Option+B`).
   - **Bottom Status Bar**: Compact 24dp high utility bar displaying non-intrusive status indicators: peer connection mode, active collaborator count, Lamport timestamp / key epoch, cursor line/column offset, word count, and replication queue state.
3. **Multi-Window & Multi-Tab Topology**:
   - **Tab Drag & Drop**: Smooth reordering within tab strips and cross-pane docking with visual quadrant drop targets (Top, Bottom, Left, Right, Center).
   - **Window Tear-Off**: Dragging a tab outside window bounds detaches the tab into an independent desktop `ComposeWindow`. Detached windows share the underlying reference-counted `DocumentSessionManager` established in ADR 0008, ensuring zero duplicate network peer connections or CRDT state divergence.
   - **Workspace Geometry Persistence**: Workspace layout (split hierarchy, tab orders, active selections, panel widths, and window geometries) is serialized to JSON and persisted to local SQLite storage on a 500ms debounce.
4. **Responsive Breakpoints & Cross-Platform Ergonomics**:
   - Standardized three-tier breakpoints: Compact (<600dp), Medium (600–1024dp), and Expanded (>1024dp).
   - Gracefully transforms sidebars and inspectors into modal navigation drawers or bottom sheets on touch devices while preserving full desktop keyboard workflows on physical hardware keyboards.

---

### 2. Design System & Component Kit Evaluation

A rigorous analysis of UI frameworks on aggregate user utility, operational velocity, and visual ergonomics demonstrates clear trade-offs across desktop and multiplatform environments:

| Evaluation Criteria | JetBrains Jewel | Google Material 3 | Pure Custom Canvas / Styling |
| :--- | :--- | :--- | :--- |
| **Information Density** | **Optimal**: 24–28dp item heights, 13px base typography, compact margins for document-heavy workspaces. | **Low**: 48dp minimum touch targets, excessive whitespace causing unnecessary scrolling on desktop screens. | **Configurable**, but requires manual engineering for hundreds of components. |
| **Desktop OS Integration** | **Native**: Direct integration with macOS, Windows, and Linux custom title bars, menus, and system shortcuts. | **Poor**: Designed primarily for mobile surfaces; lacks native desktop title bars and dockable tabs. | **High Overhead**: Requires writing low-level AWT/Swing platform bridges from scratch. |
| **Component Suite Maturity** | **High**: Rich Tree, Tabs, SplitLayout, Tooltips, MenuBars, Dropdowns, Focus Management. | **Moderate**: Lacks desktop-first components like virtualized trees, resizable splitters, and multi-tab strips. | **None**: Must implement every tree node, splitter drag handle, and caret cursor manually. |
| **Multiplatform Target Support** | Desktop JVM (primary); Wasm/Mobile under active community adaptation. | Multiplatform (Android, iOS, Desktop JVM, Web/Wasm). | Multiplatform (subject to developer engineering effort). |
| **Theme Ergonomics & Contrast** | High-contrast, battle-tested IntelliJ Light & Dark themes optimized for prolonged daily focus. | Opinionated dynamic pastel colors (Material You) that distract in professional editing environments. | Requires custom color science, accessible contrast ratios, and manual theme switching logic. |

#### 2.1 The Architectural Choice: Layered Design Token Architecture (`LavaTheme`)

To maximize aggregate utility across all platforms without compromising desktop efficiency:
- **Desktop (JVM) Layer**: Directly leverages **JetBrains Jewel** (`IntUiTheme`) for all shell chrome, trees, tab strips, toolbars, splitters, menus, and dialogs. This delivers the highest possible productivity for power users and knowledge workers.
- **Unified Design Tokens (`LavaTheme`)**: A platform-agnostic token abstraction layer defined in `app/shared`:
  ```kotlin
  data class LavaColors(
      val background: Color,
      val surface: Color,
      val surfaceElevated: Color,
      val surfaceVariant: Color,
      val border: Color,
      val borderSubtle: Color,
      val textPrimary: Color,
      val textSecondary: Color,
      val textMuted: Color,
      val primaryAccent: Color,
      val selection: Color,
      val success: Color,
      val warning: Color,
      val error: Color,
      val presenceColors: List<Color> // Stable palette for collaborator carets
  )

  data class LavaTypography(
      val windowTitle: TextStyle,
      val paneHeader: TextStyle,
      val bodyRegular: TextStyle,
      val bodyCode: TextStyle,
      val tabLabel: TextStyle,
      val statusItem: TextStyle,
      val proseHeading1: TextStyle,
      val proseHeading2: TextStyle,
      val proseHeading3: TextStyle,
      val proseBody: TextStyle
  )

  data class LavaSpacing(
      val unit2: Dp = 2.dp,
      val unit4: Dp = 4.dp,
      val unit8: Dp = 8.dp,
      val unit12: Dp = 12.dp,
      val unit16: Dp = 16.dp,
      val unit24: Dp = 24.dp
  )
  ```
- **Platform Bridging**: On Desktop, `LavaTheme` maps 1:1 into Jewel's `IntUiTheme.defaultPalette`. On Android, iOS, and Web, `LavaTheme` provides matching styling via Compose Foundation primitives, ensuring uniform branding, typography scale, and color harmony across all devices.

---

### 3. Workbench Shell Anatomy & Layout Architecture

The desktop shell is organized into five coordinated zones designed to eliminate visual clutter, optimize editor surface area, and provide instant keyboard access to navigation:

```
┌────────────────────────────────────────────────────────────────────────────────────────┐
│ [● ● ●]  Lava: Personal Root  /  Projects / DesignSpec.md      [ 🔍 Quick Switcher (⌘P) ]  [🟢 Sync] │ Title Bar (36dp)
├──────┬──────────────────────┬───────────────────────────────────────────┬──────────────┤
│ 📁   │ ▾ PERSONAL ROOT      │ ┌──────────────────────┬────────────────┐ │ ▾ PROPERTIES │
│ 🔍   │   ▾ Documents        │ │ DesignSpec.md      ✕ │ Architecture.md│ │ Type: DocRef │
│ 🔗   │     📄 DesignSpec.md │ ├──────────────────────┴────────────────┤ │ DocId: d_89f │
│ 👥   │     📄 RoadMap.md    │ │ # System Design Specification         │ │              │
│ ⚙️   │   ▸ Archive          │ │ Collaborative rich-text editor...     │ │ ▾ OUTLINE    │
│      │                      │ │                                       │ │ H1 Overview  │
│      │                      │ │                                       │ │ H2 Layout    │
├──────┴──────────────────────┴───────────────────────────────────────────┴──────────────┤
│ 🟢 Direct P2P (3 peers) | Lamport: 1420 | Col: 42, Line: 12 | 1,240 words | UTF-8     │ Status Bar (24dp)
└────────────────────────────────────────────────────────────────────────────────────────┘
  ▲             ▲                                   ▲                            ▲
Activity     Sidebar                            Editor Grid                  Inspector
Bar (48dp)  (240–480dp)                       (Dynamic Splits)              (260–380dp)
```

#### 3.1 Window Header / Integrated Title Bar (36dp Height)
- Integrates seamlessly with native window decorations (macOS traffic lights, Windows min/max/close controls) via Jewel's `TitleBar`.
- **Center**: Displays the active workspace root selector and current document breadcrumb (`Root / Folder / Document`).
- **Right Center**: Global **Quick Switcher / Omnibar** entry button (`Cmd+P` / `Ctrl+P`) with placeholder `"Search or jump to... (⌘P)"`.
- **Right Edge**: Replicated synchronization badge (Green: synchronized, Pulsing Blue: syncing, Amber: offline/local only) and device identity avatar.

#### 3.2 Activity Bar / Navigation Rail (48dp Width)
- Fixed vertical rail on the leading edge.
- Provides discrete, one-click access to major tool windows:
  - `Cmd+1`: **Document Explorer** (hierarchical tree of roots, folders, and documents).
  - `Cmd+2`: **Omnisearch** (full-text search across local FTS5 index and quad store).
  - `Cmd+3`: **Peer Keyring & Sharing** (trusted collaborators, pairing QR code, access control policies).
  - `Cmd+4`: **Backlinks & Graph** (two-way link index and Linked Data predicates).
  - `Cmd+,`: **Settings & Preferences** (at bottom edge).
- Clicking the active activity icon collapses the Primary Sidebar, reclaiming full horizontal width for authoring.

#### 3.3 Primary Resizable Sidebar (240–480dp Width)
- Houses the active tool panel selected in the Activity Bar.
- Bound by a draggable splitter handle with hover visual feedback and cursor changes (`Cursor.E_RESIZE_CURSOR`).
- Supports double-clicking the splitter to toggle between default width (280dp) and collapsed state.
- Global shortcut `Cmd+B` toggles sidebar visibility without losing internal scroll position or expanded node state.

#### 3.4 Central Split-Screen Editor Grid (Binary Space Partitioning)
- Dynamic editor container supporting arbitrary horizontal and vertical splits.
- Governed by a recursive Binary Space Partitioning (BSP) tree structure (`PaneNode`).
- Each leaf pane hosts a tab strip and active document editor:
  - Dragging a tab to pane borders displays interactive docking quadrant overlays (Left 50%, Right 50%, Top 50%, Bottom 50%, Center Tab Stack).
  - Splits can be resized dynamically via embedded splitter dividers.
  - Split layout contracts enforce a minimum pane width (320dp) to prevent unreadable, cramped editor surfaces.

#### 3.5 Secondary Collapsible Inspector (260–380dp Width)
- Positioned on the trailing edge; toggled via `Cmd+Option+B` or through header icon.
- Features segmented sub-tabs:
  1. **Properties**: Document ID (`DocId`), Document Type URN (`DocTypeId`), Canonical URL (`lava:doc:<docId>`), creation/mutation timestamps, key epoch.
  2. **Linked Data Annotations**: Replicated RDF quads extracted from prose value carriers (`{=IRI}`, `{+soft-object ?predicate}`, `{.Class}`).
  3. **Outline**: Dynamic table of contents parsed from markdown headings (`#`, `##`, `###`) with one-click smooth scrolling to section anchors.
  4. **Active Collaborators**: Detailed participant roster showing connected peer keys, role assignments, and active cursor locations.

#### 3.6 Bottom Status Bar (24dp Height)
- Persistent horizontal strip at the bottom of the window, providing immediate operational awareness without interrupting editing flow:
  - **P2P Topology & Sync Indicator**: Direct P2P connection count, relay fallback indicator, and background replication sync progress.
  - **Causal State Metrics**: Current Lamport clock generation and active root key epoch number.
  - **Editor Diagnostics**: Current caret cursor line/column offset, selection character count, and total document word count.
  - **Encoding & Line Endings**: Document format (`MD-LD / Fugue`), character encoding (`UTF-8`), and newline style (`LF`).

---

### 4. Multi-Window & Multi-Tab Topology

To support intense research workflows and multi-monitor setups, Lava treats document tabs and windows as dynamic projections over the underlying reference-counted document sessions.

#### 4.1 Split Layout Tree Data Structures (BSP Model)

```kotlin
sealed interface PaneNode {
    val id: String

    data class Split(
        override val id: String,
        val orientation: SplitOrientation,
        val splitRatio: Float = 0.5f, // Proportional split between 0.1f and 0.9f
        val first: PaneNode,
        val second: PaneNode
    ) : PaneNode

    data class Leaf(
        override val id: String,
        val tabs: List<EditorTab>,
        val activeTabId: String
    ) : PaneNode
}

enum class SplitOrientation { Horizontal, Vertical }

data class EditorTab(
    val tabId: String,
    val rootId: String,
    val docId: String,
    val title: String,
    val isPinned: Boolean = false,
    val isDirty: Boolean = false, // Optimistic local edit awaiting CRDT causality commit
    val previewMode: Boolean = false // Single-click transient tab vs double-click persistent tab
)
```

#### 4.2 Tab Strip Interactions & Ergonomics
- **Transient vs Persistent Tabs**: Single-clicking a document in the tree opens it in a *preview tab* (italic title). Opening another document replaces the preview tab. Double-clicking or editing any character permanently pins the tab in the strip.
- **Tab Actions**:
  - Close tab: `Cmd+W` / middle-click / hover `✕` icon.
  - Reopen closed tab: `Cmd+Shift+T`.
  - Next / previous tab: `Ctrl+Tab` / `Ctrl+Shift+Tab` or `Cmd+Shift+[` / `Cmd+Shift+]`.
  - Pin tab: Right-click $\to$ "Pin Tab" or shortcut `Cmd+Shift+P` (pinned tabs shrink to compact icon/title badges on the left of the strip).
- **Split Management**:
  - `Cmd+\`: Split editor vertically (side-by-side).
  - `Cmd+Shift+\`: Split editor horizontally (top/bottom).
  - Closing the last tab in a split automatically collapses the leaf pane and reclaims space for the adjacent sibling pane.

#### 4.3 Multi-Window Tear-Off & Session Sharing
- Users can drag any tab outside the application window boundaries to spawn a detached desktop window (`LavaWindow`).
- **Session Sharing Guarantees**:
  - Detached windows instantiate an independent Circuit presenter and UI tree, but retrieve their CRDT state directly from the centralized `DocumentSessionManager` (ADR 0008).
  - Both windows observe identical `StateFlow` streams from the shared `DocumentSession`. Typing in Window A instantaneously reflects in Window B without traversing network sockets or disk I/O.
  - Tearing off or closing detached windows strictly increments/decrements the session reference count, preventing premature resource deallocation or redundant network room connections.

#### 4.4 Workspace Geometry Persistence

Layout state is debounced (500ms) and saved to local SQLite persistence (`workspace_layout` table) or `workspace_layout.json`:

```json
{
  "version": 1,
  "windows": [
    {
      "windowId": "main",
      "bounds": { "x": 100, "y": 100, "width": 1440, "height": 900 },
      "isMaximized": false,
      "sidebar": { "visible": true, "width": 280, "activeTab": "documents" },
      "inspector": { "visible": true, "width": 300, "activeTab": "properties" },
      "rootPane": {
        "type": "split",
        "orientation": "horizontal",
        "ratio": 0.5,
        "first": {
          "type": "leaf",
          "tabs": [
            { "docId": "d_101", "rootId": "r_1", "pinned": true },
            { "docId": "d_102", "rootId": "r_1", "pinned": false }
          ],
          "activeTabId": "d_101"
        },
        "second": {
          "type": "leaf",
          "tabs": [
            { "docId": "d_205", "rootId": "r_1", "pinned": false }
          ],
          "activeTabId": "d_205"
        }
      }
    }
  ]
}
```

Upon application restart, Lava reconstructs the exact window topology, pane splits, and active tab states instantly, restoring immediate authoring focus.

---

### 5. Cross-Platform Adaptability & Responsive Breakpoints

To preserve high utility across heterogeneous hardware (large multi-monitor desktop setups, laptops, tablets, and mobile devices), the workbench dynamically adapts layout zones according to window width breakpoints:

| Breakpoint Tier | Screen Width ($W$) | Layout Adaptations & Interaction Modes |
| :--- | :--- | :--- |
| **Expanded (Desktop)** | $W \ge 1024\text{dp}$ | Full 5-zone layout. Persistent Activity Bar, resizable Sidebar, multi-pane Editor Grid (arbitrary splits), and dockable Inspector. Native title bar integrations and full keyboard shortcuts. |
| **Medium (Tablet / Split Screen)** | $600\text{dp} \le W < 1024\text{dp}$ | Activity Bar remains visible or converts to compact bottom navigation rail. Sidebar and Inspector become auto-collapsing overlays (sliding drawers) that close on outside tap. Editor grid defaults to single pane or maximum 2 splits. |
| **Compact (Mobile Phone)** | $W < 600\text{dp}$ | Single-column view. Top App Bar replaces Title Bar. Activity Bar moves to a 4-item Bottom Navigation Bar. Sidebar and Inspector become modal full-screen or bottom sheet drawers. Editor displays a single active document without splits. |

#### 5.1 Touch vs Keyboard Input Ergonometrics
- On Desktop ($W \ge 1024\text{dp}$), hit targets maintain compact desktop density (24–28dp) to maximize visible documents and outline items.
- On Mobile/Tablet ($W < 1024\text{dp}$), interactive list items, tab close targets, and navigation buttons automatically scale to minimum 44–48dp touch targets via `LavaSpacing` adaptive multipliers, eliminating mis-taps and touch frustration.
- Hardware keyboard shortcuts (`Cmd+P`, `Cmd+B`, `Cmd+W`) remain fully operational on iPadOS and Android tablets with attached keyboards.

---

### 6. Circuit Presentation Contracts

The workbench shell is governed by a dedicated Circuit component architecture enforcing unidirectional data flow:

```kotlin
@Parcelize
data class WorkbenchScreen(
    val initialRootId: String? = null
) : Screen

data class WorkbenchUiState(
    val windowTitle: String,
    val activeActivity: ActivityView,
    val isSidebarVisible: Boolean,
    val sidebarWidth: Dp,
    val isInspectorVisible: Boolean,
    val inspectorWidth: Dp,
    val activeInspectorTab: InspectorTab,
    val rootPane: PaneNode,
    val activePaneId: String,
    val statusState: StatusBarState,
    val eventSink: (WorkbenchUiEvent) -> Unit
) : CircuitUiState

sealed interface WorkbenchUiEvent : CircuitUiEvent {
    data class SelectActivity(val activity: ActivityView) : WorkbenchUiEvent
    object ToggleSidebar : WorkbenchUiEvent
    data class ResizeSidebar(val newWidth: Dp) : WorkbenchUiEvent
    object ToggleInspector : WorkbenchUiEvent
    data class SelectInspectorTab(val tab: InspectorTab) : WorkbenchUiEvent
    data class ResizeInspector(val newWidth: Dp) : WorkbenchUiEvent
    
    // Tab and split management
    data class SelectTab(val paneId: String, val tabId: String) : WorkbenchUiEvent
    data class CloseTab(val paneId: String, val tabId: String) : WorkbenchUiEvent
    data class MoveTab(val sourcePaneId: String, val targetPaneId: String, val tabId: String, val targetIndex: Int) : WorkbenchUiEvent
    data class SplitPane(val paneId: String, val orientation: SplitOrientation, val tabId: String) : WorkbenchUiEvent
    data class ResizeSplit(val splitId: String, val ratio: Float) : WorkbenchUiEvent
    data class TearOffTab(val paneId: String, val tabId: String) : WorkbenchUiEvent
    
    // Navigation & shortcuts
    object OpenQuickSwitcher : WorkbenchUiEvent
}
```

---

### 7. Phased Implementation Roadmap

1. **Phase 1 (MVP — Single-Window Desktop Shell with Split Grid)**:
   - Integrate JetBrains Jewel standalone library into `app/desktopApp`.
   - Implement fixed-width TitleBar, Activity Bar, Primary Sidebar, and 24dp Status Bar.
   - Implement BSP editor grid supporting horizontal and vertical splits with tab reordering.
   - Implement persistent workspace layout serialization to local storage on shutdown.
2. **Phase 2 (Production — Tab Tear-Off, Docking Overlays & Responsive Mobile)**:
   - Implement interactive drag-and-drop docking quadrant overlays for editor panes.
   - Implement multi-window tab tear-off using Compose Multiplatform `Window` and shared `DocumentSessionManager`.
   - Implement responsive layout breakpoints for tablet and mobile targets using shared `LavaTheme` design tokens.

---

### 8. Trade-Off Evaluation

- **Maximizing Knowledge-Worker Throughput**: Combining IntelliJ-grade information density (Jewel) with keyboard-centric navigation (`Cmd+P`, `Cmd+B`, `Cmd+\`) maximizes continuous cognitive flow and authoring velocity.
- **Eliminating Context-Switching Fatigue**: The 5-zone workbench topology ensures that document structure, full-text search, semantic annotations, and collaborator awareness are accessible within a single keystroke without leaving the active editor surface.
- **Minimizing Engineering Waste and UI Flaws**: Utilizing JetBrains Jewel eliminates the need to reinvent complex desktop UI components (trees, splitters, native title bars, focus management), allowing engineering efforts to focus on core collaborative features.
- **Preserving Collaborative Integrity**: Tab tear-off windows bind strictly to the shared `DocumentSessionManager`, eliminating duplicate network traffic, redundant memory allocation, and synchronization divergence.
