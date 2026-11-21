# Nucleus Desktop Shell, LavaUiKit, and Slot-Based Workbench Hosting

Lava migrates its Desktop JVM shell to Nucleus Desktop (`dev.nucleusframework`), isolates platform UI primitives behind `expect`/`actual` `LavaUiKit` composables (`src@jvm` backed by JetBrains Jewel), centralizes multi-window state in `WorkbenchWindowCoordinator`, and adapts the responsive `Workbench Shell` via `WorkbenchShellHost` slots.

## Status

Accepted — Supersedes conflicting sections of [ADR 0009](0009-shell-layout-workbench-and-design-system.md) (which remains historical).

## Context

[ADR 0009](0009-shell-layout-workbench-and-design-system.md) established the five-zone `Workbench Shell` and desktop-first design tokens (`LavaTheme`), but left platform-specific windowing, overlay hosting, and widget implementations coupled to ad-hoc desktop code and direct Material 3 usage in `app/shared`. As the application evolved to support native desktop window chrome, detached editor windows, deep-link routing, and multiplatform targets (`jvm`, `android`, `ios`, `wasmJs`), three gaps emerged:

1. **Direct Material 3 Coupling**: `app/shared` screens imported `androidx.compose.material3` directly, preventing desktop screens from rendering with native JetBrains Jewel widgets without duplicating screen logic.
2. **Window & Lease Lifecycle**: Multi-window geometry, debounced persistence, `ThemeMode`, deep-link queuing, and `DocumentLease` retention across main and detached windows needed a single app-scoped coordinator.
3. **Host-Specific Shell Slots**: Desktop hosts embed the top bar in native window title-bar chrome and open `ShareRoot` / `DiagnosticsDrawer` overlays in native dialogs, whereas non-desktop hosts embed the top bar inside window content and render overlays in-window.

## Decisions

1. **`LavaUiKit` Platform-Split Primitives (`src@jvm` + Multiplatform `expect`/`actual`)**:
   - `app/shared/src/ui/kit/LavaUiKit.kt` declares `expect` `@Composable` primitives (`LavaText`, `LavaButton`, `LavaOutlinedButton`, `LavaTextButton`, `LavaTextField`, `LavaDropdownMenu`, `LavaDropdownMenuItem`, `LavaProgressIndicator`, `LavaSurface`, `LavaIcon`, `LavaTooltip`, etc.).
   - On Desktop JVM (`app/shared/src@jvm/ui/kit/LavaUiKit.jvm.kt`), `actual` implementations delegate to JetBrains Jewel (`org.jetbrains.jewel.ui.component.*`) and `LavaTheme` tokens.
   - On Android, iOS, and WasmJS (`src@android`, `src@ios`, `src@wasmJs`), `actual` implementations delegate to Compose Material 3 / Foundation.
   - `app/shared` screens must use `Lava*` primitives rather than importing `androidx.compose.material3` directly.

2. **`WorkbenchWindowCoordinator` (`@SingleIn(AppScope::class)`)**:
   - Replaces ad-hoc window state management with an app-scoped coordinator (`io.github.ptitjes.lava.ui.workbench.WorkbenchWindowCoordinator`) implementing `AutoCloseable`.
   - Owns `StateFlow<WorkbenchGeometry>` (BSP `PaneNode` layout, main/detached `WindowBounds`, `ThemeMode`), debounced persistence to `WorkbenchGeometryStorage`, `pendingDeepLinks` queuing/consumption, detached window lifecycle, and multi-window `DocumentLease` retention.
   - Flushed and closed deterministically during desktop application shutdown (`workbenchWindowCoordinator.flush()`, `appGraph.close()`, `coreGraph.close()`).

3. **Slot-Based Responsive `Workbench Shell` & `WorkbenchShellHost`**:
   - `WorkbenchUi` delegates host-specific chrome and overlay presentation to `WorkbenchShellHost` (`io.github.ptitjes.lava.ui.screens.workbench.WorkbenchShellHost`):
     - `embedsTopBarInWindowContent: Boolean` — `false` when the host renders the top bar in native window chrome (Desktop), `true` otherwise (`DefaultWorkbenchShellHost`).
     - `supportsNativeDetachedWindows: Boolean` — `true` on Desktop, `false` on single-window targets.
     - `OverlayHost(overlay: WorkbenchOverlay?, onDismiss: () -> Unit, content: @Composable (WorkbenchOverlay) -> Unit)` — renders `QuickSwitcher`, `ShareRoot`, and `DiagnosticsDrawer` according to host capabilities.
   - Responsive layout tiers (`Expanded`, `Medium`, `Compact`) adapt the five-zone workbench across desktop and mobile/web viewports.

4. **Nucleus Desktop Windowing & Lifecycle**:
   - `app/desktopApp` hosts the main workbench window and `DetachedEditorWindowHost` instances inside `NucleusApplicationScope`, using `IntUiTheme` / `LavaTheme` and Nucleus Jewel window/dialog primitives (`JewelDecoratedDialog`, `JewelDialogTitleBar`).
   - `DesktopWorkbenchShellHost` sets `embedsTopBarInWindowContent = false`, `supportsNativeDetachedWindows = true`, and hosts `ShareRoot` and `DiagnosticsDrawer` overlays in `JewelDecoratedDialog` windows while keeping `QuickSwitcher` as an in-window modal overlay.

## Superseded Parts of ADR 0009

- **Supersedes**: ADR 0009's assumption of raw `ComposeWindow` tear-off bound directly to `DocumentSessionManager`, and any implication that `app/shared` screens use Material 3 directly on non-desktop or shared paths.
- **Preserves**: The five-zone `Workbench Shell` anatomy, BSP `PaneNode` split-screen editor grid, `LavaTheme` semantic token system, and responsive breakpoint tiers.
