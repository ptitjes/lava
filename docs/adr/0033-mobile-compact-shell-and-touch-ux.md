# 33. Mobile Compact Shell, Touch UX, Action Sheets, and Cross-Platform iOS/Android Parity

Date: 2026-12-20
Status: Accepted
Related: [0009. Shell Layout, Workbench, and Design System](0009-shell-layout-workbench-and-design-system.md), [0010. Document Tree Navigator and Workspace UX](0010-document-tree-navigator-and-workspace-ux.md), [0021. Nucleus Desktop Shell, Lava UIKit, and Slot-Based Workbench Hosting](0021-nucleus-desktop-shell-and-lava-uikit.md), [0024. Settings UI Architecture](0024-settings-ui-architecture.md), [0025. Enriched Lava UIKit and Islands Jewel Theme](0025-enriched-lava-uikit-and-islands-jewel-theme.md), [0032. QR Generation (`QRose`), Camera Scanning (`KScan`), `ui-kit-qr`, and Compact Contact Card URIs](0032-qr-generation-and-scanning-architecture.md)
Amends: [0021. Nucleus Desktop Shell, Lava UIKit, and Slot-Based Workbench Hosting](0021-nucleus-desktop-shell-and-lava-uikit.md), [0025. Enriched Lava UIKit and Islands Jewel Theme](0025-enriched-lava-uikit-and-islands-jewel-theme.md)

## Context

Android (`app/androidApp`) and iOS (`app/iosApp`) already boot the full KMP stack (SQLite, platform keystores, Hub/mesh sync, `enableEdgeToEdge()` / `.ignoresSafeArea()`, and shared Material 3 `LavaUiKit` primitives), and [ADR-0032](0032-qr-generation-and-scanning-architecture.md) (#224) delivers real QR display and live camera scanning across Android, iOS, and Web. However, the mobile UX remains desktop-first and unusable on phones:

1. **Broken Compact Chrome & Overlays**: `CompactWorkbenchShell` reuses the desktop `WorkbenchTopBarContent` (overlapping UserMenu, omnibar, and Settings on ~360–412dp widths), stacks a bottom navigation bar over `UsageTourPromptCard`, renders all overlays inside a fixed 72%-height `DrawerCard` with no drag handle or insets, and hardcodes desktop widths on `QuickSwitcher` (`560.dp`) and `RootAccessPolicyUi` (`520.dp`). Onboarding and overlays lack `WindowInsets.safeDrawing` and `imePadding()`, and there is no Android system Back handling.
2. **Unreachable Context Menus**: `LavaDropdownMenu` delegates to a floating `DropdownMenu`; there is no bottom-sheet action menu primitive, and `TreeItemRowView` has no long-press or overflow button (rendering 28dp rows with `F2`-only rename and inline 9–10sp action pills).
3. **Unusable Mobile Tab Bar**: `EditorTabBar` places tabs in a non-scrolling `Row` with quadrant-split drag gestures, hover-only close buttons, and desktop `TearOffIcon` floating windows, with no mobile Opened Documents switcher.

We need a cohesive **Mobile & Touch UX architecture** that makes Android usable immediately while sharing 95%+ of its layout and interaction code with iOS.

## Decisions

```mermaid
flowchart TD
    Cap[LavaUiCapabilities: isTouchPlatform + WidthClass] --> Shell[CompactWorkbenchShell]
    Cap --> Sheet[LavaActionSheet]
    Shell --> TopBar[Compact Top Bar: Drawer / Title / N Tabs / Settings]
    Shell --> Left[Left ModalNavigationDrawer: Explorer / Search / Keyring / Backlinks]
    Shell --> Right[Right Inspector Drawer: Metadata / Outline / Roster / Backlinks]
    Shell --> Tabs[Opened Documents Overview: ModalBottomSheet]
    Shell --> Full[OverlayHost Full-Screen Modals + LavaBackHandler]
```

### 1. Viewport + Touch-Trait Capability Model (`LavaUiCapabilities`)

- Introduce `LavaUiCapabilities` / `LocalLavaUiCapabilities` in `ui-kit` combining **viewport width class** (`Compact < 600.dp`, `Medium`, `Expanded`) with **platform touch traits** (`isTouchPlatform: Boolean` — `true` on Android and iOS, `false` on Desktop JVM / pointer-first targets).
- **`isTouchPlatform`** governs touch ergonomics across both phones and tablets: `>= 44–48.dp` row heights and hit targets, long-press + `...` overflow triggers, disabling hover-only affordances/floating tear-off/tab-split drag, and presenting `LavaActionSheet` as a bottom sheet.
- **`Compact (< 600.dp)`** governs single-pane layout: compact top bar, dual slide-in drawers, single-pane editor rendering, and full-screen modal overlays.
- Android (`src@android`) and iOS (`src@ios`) share the same Material 3 `ui-kit` implementations and `CompactWorkbenchShell`, isolating platform-only concerns (Android `BackHandler`, safe-area/IME quirks, future haptics/native share) behind small `expect`/`actual` hooks.

### 2. Compact Mobile Shell: Dual Side Drawers & Compact Top Bar (Removing Bottom Bar)

- **Remove `CompactBottomNavigationBar`**: Maximize vertical space for the document editor and soft keyboard by removing the bottom navigation bar on compact screens.
- **Compact Top Bar**: Replace the overflowing desktop `WorkbenchTopBarContent` and `EditorTabBar` on compact screens with a single compact top bar containing:
  - Leading **Drawer button (`☰`)** opening the left navigation drawer.
  - **Active Document Title** (truncating cleanly).
  - Trailing **`[N]` Opened Documents pill** opening the Opened Documents Overview bottom sheet.
  - Trailing **Settings / Account** button.
- **Left Slide-In Navigation Drawer**: Host `Explorer`, `Search`, `Keyring`, and `Backlinks` inside a left slide-in `ModalNavigationDrawer` (edge-swipeable on Android and iOS) with a top switcher, auto-dismissing when a document is opened.
- **Right Slide-In Inspector Drawer**: Host `SecondaryInspectorPanel` (`Metadata`, `Outline`, `Collaborator Roster`, `Backlinks`) inside a right-side slide-in drawer on compact screens.
- **Compact Empty Editor State**: Replace desktop keyboard-shortcut hints (`⌘K`) with direct touch CTA buttons (`Open Explorer`, `New Document`, `Search`).

### 3. Two-Tier Overlay Presentation via `WorkbenchShellHost.OverlayHost` & `LavaBackHandler`

- **Full-Screen Modal Tier**: Present deep, multi-step, camera, or form-heavy flows (`Settings`, `DevicePairing` with ADR-0032 `LavaQrCode`/`LavaQrScanner`, `Sharing Dialog` / `RootAccessPolicyUi`, `NetworkDiagnostics`, compact `QuickSwitcher`, and Onboarding screens `OnboardingHubUi`/`CreateLocalVaultUi`/`RestoreRecoveryPhraseUi`) as edge-to-edge full-screen modals with `WindowInsets.safeDrawing`, `imePadding()`, vertical scrolling, and a standardized Back/Close header.
  - Host workbench overlays by extending `DefaultWorkbenchShellHost.OverlayHost` with a compact full-screen modal container, preserving `DesktopWorkbenchShellHost` (`JewelDecoratedDialog`) and existing Circuit screen wiring unchanged.
  - Remove hardcoded desktop widths (`560.dp` on `QuickSwitcher`, `520.dp` on `RootAccessPolicyUi`) on compact viewports.
- **Bottom Sheet Tier**: Use Material 3 `ModalBottomSheet` (with drag handle, swipe-to-dismiss, and `navigationBarsPadding()`) for lightweight pickers and contextual flows (`Opened Documents Overview`, `LavaActionSheet`, and `Move to...` folder picker).
- **Retire `DrawerCard`**: Once all compact sheets and overlays migrate to side drawers, `ModalBottomSheet`, and full-screen `OverlayHost` containers, remove `DrawerCard` usage from workbench and overlay hosting.
- **Cross-Platform Back Handling (`LavaBackHandler`)**: Add `expect fun LavaBackHandler(enabled: Boolean, onBack: () -> Unit)` in `ui-kit`, backed by AndroidX `BackHandler` on `src@android` and a no-op on `src@ios`, `src@jvm`, and `src@wasmJs`. Wire it across side drawers, bottom sheets, `OverlayHost` modals, `LavaDialog`, and `CompactSettingsView` drill-down, while requiring visible Back/Close chrome and swipe-to-dismiss everywhere so iOS has complete parity without a hardware back button.

### 4. Dedicated `LavaActionSheet` Context Menu Primitive

- Add `LavaActionSheet(expanded, onDismissRequest, title, subtitle, content: LavaMenuScope.() -> Unit)` to `ui-kit` (reusing `LavaMenuScope`).
- On all touch platforms (`isTouchPlatform = true`, phones and tablets alike), render as a Material 3 `ModalBottomSheet` (width-constrained to `maxWidth = 480.dp` on wide screens) with a drag handle, optional title/subtitle header, 48dp touch rows, destructive styling, and `navigationBarsPadding()`.
- On non-touch pointer platforms (Desktop JVM / pointer Web), delegate to `LavaDropdownMenu` (Jewel `PopupMenu` on JVM), preserving desktop menus and leaving small inline form/toolbar dropdowns untouched.

### 5. Touch-First Tree Navigator (`ui-tree`)

- Enlarge `TreeItemRowView` row height (`>= 44.dp`), expand chevron hit targets, and header controls when `isTouchPlatform` is true.
- Support both **long-press** (`combinedClickable`) and a visible **trailing `...` overflow button** on every touch row, both opening `LavaActionSheet`.
- On touch platforms, consolidate row-level actions (`Share`, `Relink`, `Remove`, `New Document here`, `New Folder here`, `Rename`, `Move to...`, `Pin/Unpin`, `Delete`) inside `LavaActionSheet` rather than rendering tiny inline `StatusBadge` pills on rows.
- **Rename** via `LavaDialog` (with `TextFieldState`, IME Done, and Save/Cancel buttons); **Move** via a `Move to...` folder-picker `ModalBottomSheet` (deferring touch drag-and-drop reordering); **Delete** gated behind a `LavaDialog` confirmation.

### 6. Single-Pane Compact Editor & Non-Destructive Opened Documents Overview (`ui-grid`)

- On compact viewports, hide `EditorTabBar`, suppress floating `DetachedFloatingWindowView` tear-off, disable tab-drag BSP splitting, and render the active `PaneNode.Leaf` full-screen.
- Present **Opened Documents Overview** in a Material 3 `ModalBottomSheet` triggered from the top bar's `[N]` pill:
  - Flatten all open tabs across all BSP leaves **non-destructively** (preserving persisted desktop split geometry untouched).
  - Order pinned tabs first, show active/preview/pinned indicators, support tap-to-switch, per-row pin toggle and `×` close, `+ New Document` in the sheet header, and `Close Others` / `Close All` actions.
- Add `EditorGridScreen.Event.CloseOtherTabs(val keepTabId: String)` and `EditorGridScreen.Event.CloseAllTabs` to `ui-contracts` so both mobile and desktop share canonical bulk-close semantics.

## Considered Options

- **Viewport-only adaptation vs. Viewport + Touch traits**: Rejected viewport-only because touch tablets (`>= 600.dp`) still need touch targets, `LavaActionSheet`, and non-hover interactions while narrow desktop windows remain pointer-driven.
- **Keep `CompactBottomNavigationBar` vs. Dual Side Drawers**: Rejected keeping the bottom bar because it consumes permanent vertical height above the soft keyboard and collides with floating prompts; left/right slide-in drawers mirror native mobile ergonomics and keep the editor canvas full-bleed.
- **Auto-adapt `LavaDropdownMenu` globally vs. Dedicated `LavaActionSheet`**: Rejected global auto-adaptation because small inline dropdowns (e.g., selectors/toolbars) should stay anchored, whereas contextual menus benefit from an explicit title/header and bottom-sheet semantics.
- **Push mobile overlays onto Circuit `Navigator` `BackStack` vs. `OverlayHost` full-screen modals**: Rejected diverging navigation stacks on mobile to keep `WorkbenchUi` and `DesktopWorkbenchShellHost` sharing one overlay contract (`WorkbenchOverlay`).
- **Collapse desktop BSP splits in geometry vs. Non-destructive flat list**: Rejected destructive collapse so users syncing or sharing geometry concepts across form factors don't lose split layouts, and mobile state stays a clean read projection over `rootPane`.

## Consequences

- **Positive**: Makes Android immediately usable across onboarding, editing, tree management, document switching, settings, and ADR-0032 QR pairing/contact flows; iOS inherits virtually all mobile UX automatically through shared `ui-kit` and `CompactWorkbenchShell`; desktop Jewel UX remains unaffected.
- **Negative**: Requires migrating existing `DrawerCard` tests/screenshots (`WorkbenchCircuitTest`, `DrawerCardScreenshotTest`), adding `CloseOtherTabs`/`CloseAllTabs` presenter handling in `ui-grid`, and maintaining dual-drawer gesture coexistence with horizontal text selection inside the editor canvas.
