# Shell Layout, Workbench Topology, and Design System Integration

Lava establishes a desktop-first workbench shell topology powered by JetBrains Jewel on Desktop JVM and unified multiplatform design tokens (`LavaTheme`), structured into five coordinated ergonomic zones with a Binary Space Partitioning (BSP) split-screen editor grid, multi-window tab tear-off, and persistent workspace geometry.

## Status

Accepted

## Context

Lava is a local-first, peer-to-peer collaborative knowledge workspace and rich-text editing system. High-throughput knowledge work requires high information density, low visual latency, keyboard-centric navigation, and distraction-free editing. Standard mobile-first design systems (such as Material 3) impose excessive whitespace, large touch paddings, and lack native desktop window frame integrations and docking panels, leading to significant utility loss on desktop displays. Furthermore, complex authoring workflows demand flexible multi-document arrangements (side-by-side splits, detached windows across multiple monitors) with deterministic workspace persistence across restarts.

## Decisions

1. **Design System Integration (JetBrains Jewel + Unified Design Tokens)**:
   - **Desktop (JVM)**: Adopts **JetBrains Jewel** (`org.jetbrains.jewel:jewel-int-ui-standalone`) to provide IntelliJ-grade information density (compact 24–28dp item heights, 13px base typography), native custom title bar styling (`TitleBar`), robust keyboard mnemonics, and ergonomic Darcula/IntelliJ Light themes.
   - **Multiplatform (Web, Android, iOS)**: Backed by a platform-agnostic token abstraction layer (`LavaTheme`, `LavaColors`, `LavaTypography`, `LavaSpacing`) using Compose Foundation and adaptive touch targets (minimum 44–48dp on mobile/tablet) without compromising desktop density.

2. **Five-Zone Workbench Shell Anatomy**:
   - **Integrated Window Title Bar (36dp)**: Combines OS window controls, workspace root breadcrumb, Quick Switcher omnibar trigger (`Cmd+P`), and real-time P2P sync status badge.
   - **Activity Bar / Navigation Rail (48dp)**: Fixed vertical rail on the leading edge for one-click and shortcut switching between Document Explorer (`Cmd+1`), Omnisearch (`Cmd+2`), Peer Keyring & Sharing (`Cmd+3`), Backlinks & Graph (`Cmd+4`), and Settings.
   - **Primary Resizable Sidebar (240–480dp)**: Collapsible tool window hosting the active activity view with a draggable splitter handle and global toggle shortcut (`Cmd+B`).
   - **Central Split-Screen Editor Grid**: Dynamic Binary Space Partitioning (BSP) tree container (`PaneNode.Split`, `PaneNode.Leaf`) supporting arbitrary horizontal and vertical splits, tab stacks, and side-by-side editing.
   - **Secondary Collapsible Inspector (260–380dp)**: Collapsible trailing panel (`Cmd+Option+B`) exposing document properties, Linked Data RDF quad assertions, outline table of contents, and collaborator rosters.
   - **Bottom Status Bar (24dp)**: Fixed utility strip displaying P2P network topology, active collaborator count, Lamport clock / epoch, cursor offset, and total word count.

3. **Multi-Window & Multi-Tab Interaction Topology**:
   - **Tab Lifecycle**: Supports transient single-click preview tabs, permanent pinned tabs, and middle-click closing.
   - **Tab Drag & Drop**: Visual quadrant docking targets (Top, Bottom, Left, Right, Center) allow dynamic pane splitting and tab reordering.
   - **Multi-Window Tear-Off**: Dragging a tab outside window bounds spawns an independent desktop `ComposeWindow` bound strictly to the centralized `DocumentSessionManager` (ADR 0008), ensuring identical shared CRDT states and zero duplicate network connections.
   - **Workspace Geometry Persistence**: Debounced (500ms) serialization of window bounds, splitter ratios, and tab hierarchies to local storage (`workspace_layout.json` / SQLite), restored automatically upon startup.

4. **Responsive Breakpoints & Cross-Platform Adaptability**:
   - Three layout tiers: **Expanded** ($\ge 1024\text{dp}$, full 5-zone workbench), **Medium** ($600\text{dp} \le W < 1024\text{dp}$, collapsible drawer sidebars, single or dual split grid), and **Compact** ($<600\text{dp}$, single-column editor, modal bottom sheet navigation, bottom navigation bar).
   - Desktop keyboard shortcuts remain fully functional when physical hardware keyboards are attached to mobile or tablet devices.
