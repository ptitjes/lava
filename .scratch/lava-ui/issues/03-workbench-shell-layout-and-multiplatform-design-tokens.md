# 03: Workbench Shell Layout and Multiplatform Design Tokens

**What to build:** A high-density desktop-first workbench shell featuring IntelliJ-grade design tokens, an Integrated Window Title Bar, an Activity Bar navigation rail, a resizable primary sidebar, a collapsible secondary inspector panel, and a bottom status bar that adapt responsively across display sizes.

**Blocked by:** 01: Core Domain Repositories and Circuit Presentation Scaffold

**Status:** resolved

- [x] Unified design tokens provide consistent high-density typography, spacing, and accessible dark and light palettes across desktop and touch platforms.
- [x] Integrated Window Title Bar incorporates native window controls, root breadcrumb navigation, Quick Switcher trigger, and real-time sync status indicators.
- [x] Activity Bar rail enables swift switching between tree exploration, search, peer keyring, backlinks, and settings via mouse and keyboard shortcuts.
- [x] Primary sidebar supports continuous width resizing with a draggable splitter handle and global toggle shortcut.
- [x] Secondary inspector panel collapses and expands on demand to provide contextual document metadata, outline, and collaborator rosters.
- [x] Status bar displays real-time network topology, collaborator count, Lamport epoch, cursor offset, and total word count.

## Resolution

### Summary of Changes
- Designed and implemented unified multiplatform design tokens (`LavaTheme`, `LavaColors`, `LavaTypography`, `LavaSpacing`) supporting dark and light accessible palettes with high-density scales for desktop and touch targets.
- Created the 5-zone `WorkbenchShell` responsive layout with breakpoint adaptation across Expanded ($\ge 1024\text{dp}$), Medium ($600..1023\text{dp}$), and Compact ($< 600\text{dp}$) displays.
- Integrated `IntegratedTitleBar` with window controls, interactive breadcrumbs navigation, Quick Switcher trigger, and real-time sync status indicator.
- Created `ActivityBar` navigation rail supporting Explorer, Search, Keyring, Backlinks, and Settings with mouse selection and keyboard shortcut dispatch (`Cmd+1..5`).
- Created `PrimarySidebar` with continuous width resizing via `DraggableSplitter` (clamped 160dp..600dp) and `ToggleSidebar` shortcut (`Cmd+B`).
- Created `SecondaryInspectorPanel` with multi-tab navigation (Info / Metadata, Outline, Peers / Roster, Links / Backlinks), draggable splitter (clamped 180dp..600dp), and toggle shortcut (`Cmd+Alt+B`).
- Built `StatusBar` telemetry displaying real-time network topology, collaborator count, Lamport epoch, cursor offset, and total word count.
- Implemented `QuickSwitcherDialog` modal omnibar overlay (`Cmd+P` / `Cmd+K` / `Escape`).
- Bound the Circuit `WorkbenchPresenter` and updated `App.kt`.
- Authored comprehensive test suites in `WorkbenchShellTest.kt` and updated `DomainRepositoriesAndCircuitTest.kt`.

### Key Files Touched
- `core/src/circuit/WorkbenchContract.kt`: Expanded Circuit UI state, events, and presenter for Activity Bar, breadcrumbs, sync status, and telemetry metrics.
- `core/test/DomainRepositoriesAndCircuitTest.kt`: Unit tests for WorkbenchPresenter state transitions and event handling.
- `app/shared/src/theme/LavaSpacing.kt`: Spacing and dimension design tokens.
- `app/shared/src/theme/LavaColors.kt`: High-contrast accessible dark and light palettes.
- `app/shared/src/theme/LavaTypography.kt`: High-density typography definitions.
- `app/shared/src/theme/LavaTheme.kt`: Composition local providers and MaterialTheme integration.
- `app/shared/src/ui/workbench/LavaIcons.kt`: Multiplatform vector canvas icons.
- `app/shared/src/ui/workbench/DraggableSplitter.kt`: Interactive splitter handle.
- `app/shared/src/ui/workbench/IntegratedTitleBar.kt`: Title bar with breadcrumbs and sync status.
- `app/shared/src/ui/workbench/ActivityBar.kt`: Leading navigation rail with shortcuts.
- `app/shared/src/ui/workbench/PrimarySidebar.kt`: Resizable activity panel.
- `app/shared/src/ui/workbench/SecondaryInspectorPanel.kt`: Collapsible multi-tab inspector.
- `app/shared/src/ui/workbench/StatusBar.kt`: Bottom telemetry bar.
- `app/shared/src/ui/workbench/QuickSwitcherDialog.kt`: Modal Quick Switcher dialog.
- `app/shared/src/ui/workbench/WorkbenchShell.kt`: Responsive 5-zone shell.
- `app/shared/src/App.kt`: Root app entry point.
- `app/shared/test/WorkbenchShellTest.kt`: Design token and workbench interaction test suite.

### Verification Evidence
- Command: `./kotlin test -m shared -p jvm`
  - Result: 12/12 tests passed (PlatformTest, PlatformJvmTest, WorkbenchShellTest).
- Command: `./kotlin test -m core -p jvm`
  - Result: 198/198 tests passed.
- Command: `./kotlin test -p jvm`
  - Result: All project JVM test suites passed with 0 failures.
