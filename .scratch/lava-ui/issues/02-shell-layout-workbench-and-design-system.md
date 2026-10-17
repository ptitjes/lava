# Shell Layout, Workbench Topology, and Design System Integration

Type: grilling
Status: unclaimed
Blocked by: 01

## Question

What design system (Jewel vs Material 3 vs custom styling) and workbench layout topology (dockable panels, multi-tab document splits, status bar, navigation rail) should Lava adopt on Desktop and multiplatform targets to maximize information density, visual ergonomics, and authoring efficiency?

## Context & Objectives

To maximize knowledge-worker throughput and aggregate visual comfort:
1. **Workbench Shell Anatomy**: Specify the core structural zones of the desktop shell: Activity Bar / Navigation Rail, collapsible Sidebar panels (document tree, search, backlinks), central split-screen editor grid, collapsible Inspector panel (document metadata, RDF annotations, outline), and bottom Status Bar (sync status, connected peer count, word count).
2. **Design System & Component Kit**: Evaluate JetBrains Jewel against Material 3 and custom desktop styling. Determine how to achieve IntelliJ-grade information density, keyboard mnemonics, native system frame integrations, and consistent light/dark themes.
3. **Multi-Window & Multi-Tab Topology**: Detail the interaction model for managing document tabs, dragging tabs between editor splits (horizontal and vertical), tearing off tabs into independent desktop windows, and persisting workspace layout geometry across restarts.
4. **Cross-Platform Adaptability**: Establish responsive layout breakpoints allowing the workbench shell to gracefully collapse into single-column or drawer layouts on mobile/tablet platforms while preserving desktop-first keyboard shortcuts.
