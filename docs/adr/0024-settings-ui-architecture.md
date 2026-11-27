# 24. Settings UI Architecture: Extensible Tree, Panel Multi-Bindings, and Responsive Layout

Date: 2026-11-27
Status: Accepted
Related: [0009. Shell Layout, Workbench, and Design System](0009-shell-layout-workbench-and-design-system.md), [0015. Metro DI and Multiplatform App Graph](0015-metro-di-and-multiplatform-app-graph.md), [0021. Nucleus Desktop Shell and Lava UIKit](0021-nucleus-desktop-shell-and-lava-uikit.md), [0022. Replicated Settings Architecture](0022-settings-architecture-crdt-and-schema-evolution.md)

## Context

Lava's settings storage (`SettingsStore` and `SettingsSlice<T>`, defined in `ADR-0022`) is decoupled from how settings are presented in the UI:

- Some settings UIs have **no `SettingsSlice`** (e.g., Device Pairing).
- Some settings UIs have **a `SettingsSlice` and a panel** (e.g., Appearance).
- Some `SettingsSlice`s have **no settings UI panel** (e.g., Workbench geometry).

Currently, settings are surfaced as a single activity/sheet (`AppearanceSettingsScreen`). As more features (pairing, sync, editor, AI, keybindings) contribute settings, we need a minimal, composable UI architecture that:

1. Moves the Settings entry point to the **trailing end of the window app bar** (removing it from the activity bar / tool rail).
2. Allows any feature module to contribute **Settings tree nodes** and **Settings panels** independently via Metro DI multi-bindings.
3. Adapts cleanly between **compact** (navigable drill-down tree) and **expanded/desktop** (dual-pane tree + detail dialog).
4. Provides reusable section and individual setting row primitives (`SectionCard` + `SettingBox`).

## Decision

### 1. Entry Point: Trailing Window AppBar

The Settings button is placed at the **trailing end of the top window app bar** in both the desktop (`Nucleus` / `Islands`) and compact shells, and removed from the activity bar / tool rail.

### 2. Minimal Domain Model & Metro DI Multi-Bindings

Settings UI registration is completely independent of `SettingsSlice<T>`. Feature modules contribute two separate `@IntoSet` multi-bindings in Metro DI:

- **`SettingsNode`**: Represents a node in an **arbitrary-depth tree**.
  - `id: SettingsNodeId` (stable string/value-class identifier)
  - `parentId: SettingsNodeId?` (`null` for root-level nodes)
  - `order: Int` (deterministic sibling ordering)
  - `titleKey: String` (translation key, currently the English label)
  - `icon: ImageVector?` (optional icon)
- **`SettingsPanel`**: Represents an individual composable panel attached to a node.
  - `id: SettingsPanelId`
  - `nodeId: SettingsNodeId` (links the panel to its target `SettingsNode`)
  - `order: Int` (deterministic ordering of aggregated panels within a node)
  - `screen: Screen` (a Circuit `Screen` with its own `Presenter` and `Ui`, allowing each panel to own its state, store bindings, or `SettingsSlice`s independently)

Linking `SettingsPanel` to `SettingsNode` via `nodeId` allows multiple independent modules to contribute panels to the same node without coupling to the node's definition.

### 3. Parent Node Behavior & Responsive Navigation

Any `SettingsNode`—whether leaf or parent—can have its own aggregated `SettingsPanel`s **and** child `SettingsNode`s:

- **Compact**: A navigable drill-down tree. Clicking a node with children or panels slides the detail view in (and child rows display a trailing `>`). A parent node's view renders its own aggregated panels (if any) alongside its child node rows.
- **Expanded / Desktop**: A dual-pane dialog with the expandable/collapsible `SettingsNode` tree on the left and the selected node's aggregated `SettingsPanel`s (and child navigation/summary if applicable) on the right.

### 4. Section Container & `SettingBox` Component

- **Section Container**: Reuse/adapt `SectionCard` as the container for grouping related settings within a panel.
- **Individual Setting Row (`SettingBox`)**:
  - Parameters: `labelKey: String`, `descriptionKey: String? = null`, `modifier: Modifier = Modifier`, `content: @Composable () -> Unit`.
  - Uses `FlowRow` so `content` sits to the right of the label/description when it fits on the same row, and wraps cleanly below the label when `content` is wider or taller (e.g., when the caller passes `Modifier.fillMaxWidth()` or `Modifier.weight(...)` on the control).

## Consequences

- **Positive**: Clean separation between `SettingsSlice` persistence and UI structure; zero-coupling extensibility via Metro `@IntoSet` multi-bindings; each panel is a self-contained Circuit `Screen`; responsive UX works naturally on both compact and desktop viewports; `SettingBox` with `FlowRow` handles both compact inline controls (switches, dropdowns) and wide controls (sliders, text fields) without custom layout boilerplate.
- **Negative**: Requires building the `SettingsScreen` tree-aggregation/navigation host, `SettingBox` component, and migrating `AppearanceSettingsScreen` and `DevicePairing` into `SettingsPanel` contributions.
