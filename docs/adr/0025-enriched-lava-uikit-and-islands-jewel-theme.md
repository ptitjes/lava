# 25. Enriched Lava UIKit, Unified Islands Jewel Theme, and Screen Migration

Date: 2026-11-27
Status: Accepted
Related: [0009. Shell Layout, Workbench, and Design System](0009-shell-layout-workbench-and-design-system.md), [0021. Nucleus Desktop Shell, Lava UIKit, and Slot-Based Workbench Hosting](0021-nucleus-desktop-shell-and-lava-uikit.md), [0024. Settings UI Architecture](0024-settings-ui-architecture.md)
Amends: [0021. Nucleus Desktop Shell, Lava UIKit, and Slot-Based Workbench Hosting](0021-nucleus-desktop-shell-and-lava-uikit.md)

## Context

[ADR-0021](0021-nucleus-desktop-shell-and-lava-uikit.md) introduced `LavaUiKit` (`expect`/`actual` primitives backed by JetBrains Jewel on Desktop JVM and Material 3 elsewhere) alongside `LavaTheme`. Subsequent feature growth created a three-way visual and architectural split across `app/shared` and `app/desktopApp`:

1. **Unwired Jewel Theme & Duplicate `IntUiTheme`**: `LavaTheme.jvm.kt` delegates to bare `IntUiTheme(isDark = isDark)` without configuring Jewel's `ThemeDefinition` or `ComponentStyling` from `LavaColors` or `LavaTypography`, while `LavaDesktopApp.kt` also wraps windows in an outer `IntUiTheme(isDark = isDark)`. Meanwhile `WorkbenchUi` and `IntegratedTitleBar` override `LocalLavaColors` in dark mode with `IslandsDarkLavaColors` (from `IslandsThemeTokens.kt`), leaving onboarding, dialogs, and Jewel widgets visually inconsistent with the main workbench shell.
2. **Incomplete `LavaUiKit` Primitive Set & `String` Shim**: `LavaTextField` exposes `value: String` / `onValueChange` via a `LaunchedEffect` + `snapshotFlow` bridge to Jewel's `TextFieldState`, lacks `undecorated`, `outline` (warning/error), icon slots, and multi-line `TextArea` support, maps `LavaTextButton` to Jewel `ActionButton` (an icon-button style), omits `Checkbox`, `Switch`, `SegmentedControl`, and `IconButton` variants, and implements `LavaDropdownMenu` as a raw `Popup` instead of Jewel `PopupMenu`.
3. **Bypassed Screens & Clipped Sidebar Modals**: Onboarding (`CreateLocalVaultUi`, `RestoreRecoveryPhraseUi`, `OnboardingHubUi`), search (`OmnisearchUi`), inline tree renaming/chips (`TreeItemRowView`), editor popovers, and workbench/toolbar chrome hand-roll `BasicTextField` and `Box.clickable` controls directly. Additionally, `PeerKeyringUi` and `TreeNavigatorUi` render `440dp` modal overlays as inline `Box` scrims inside the `260dp`-wide `PrimarySidebar`.

## Decisions

### 1. Desktop-First Shared `LavaUiKit` & Dependency Placement

- Keep shared Circuit UIs in `app/shared` targeting `jvm`, `android`, `ios`, and `wasmJs`, governed by **Desktop-First Shared** ergonomics rather than splitting per-platform UI screens or dropping Jewel widgets in favor of raw Foundation controls.
- Keep `org.jetbrains.compose.material3:material3` in `app/shared/module.yaml` common dependencies (enforced outside `ui/kit` and `ui/theme` by Detekt) so `src@android`, `src@ios`, and `src@wasmJs` share one `MaterialLava*` fallback implementation in `LavaUiKit.kt` / `LavaTheme.kt` without duplicating files across three source sets.

### 2. Unified Islands Light & Dark Palette in `LavaColors`

- Fold `IslandsDarkLavaColors` and live color slots from `IslandsTokens` directly into `LavaColors.Dark`, and define a matching **Islands Light** palette in `LavaColors.Light` (using `LavaColors`'s outer-canvas vs. elevated-island surface hierarchy—explicitly avoiding Jewel `0.42`'s `DefaultColorPalette.IslandsLight`, whose source contains dark hex values).
- Remove the dark-mode `LocalLavaColors` overrides from `WorkbenchUi` and `IntegratedTitleBar` and align `MainWorkbenchWindow`'s title bar with `LavaTheme.colors`.
- Move live Islands layout dimensions (`IslandCornerRadius`, `IslandGap`, `ToolRailWidth`, etc.) into `LavaSpacing` / workbench tokens, relocate `IslandsRightRail` into `ui/screens/workbench/`, and delete unused static mockup files (`IslandsShellChrome`, `IslandsEditorIsland`, `IslandsInspectorPanel`, `IslandsSidePanels`, `IslandsEditorToolbar`, and sample data in `IslandsThemeTokens.kt`).

### 3. Full Jewel Token Bridge & Single `IntUiTheme` Root

- Replace bare `IntUiTheme(isDark)` in `LavaTheme.jvm.kt` with a custom Jewel `ThemeDefinition` and `ComponentStyling` built from `LavaColors` and `LavaTypography` (`Inter` UI font + `codeMono` where applicable) across buttons, icon buttons, input fields/areas, menus, checkboxes, segmented controls, and tooltips.
- Remove the redundant outer `IntUiTheme` calls in `LavaDesktopApp.kt` so `LavaTheme` is the sole Jewel theme root on Desktop.

### 4. `TextFieldState`-Only Text Inputs with UI-Adapted Circuit State

- Make Compose Foundation `TextFieldState` the sole state contract for `LavaTextField` (adding `leadingIcon`, `trailingIcon`, `outline`, `undecorated`, and `onKeyboardAction`) and add multi-line scrollable `LavaTextArea` (backed by Jewel `TextField` / `TextArea` on JVM and Material 3 `OutlinedTextField(state)` / Foundation elsewhere).
- Remove the `value: String` / `onValueChange` overload from `LavaUiKit`, and apply Lava's non-QWERTY desktop clipboard (`SelectAll`/`Copy`/`Cut`/`Paste` + single-line paste normalization) modifier uniformly inside both `LavaTextField` and `LavaTextArea` on JVM.
- Do **not** wrap Jewel's `@ExperimentalJewelApi SearchTextField`; compose search/filter inputs (`OmnisearchUi`, `TreeNavigatorUi`, `PeerKeyringUi`, `CodeLanguagePickerPopover`) from `LavaTextField` slots so dynamic command prefixes (`>`) and custom key handlers work cleanly.
- Keep immutable `String` fields and `Update*` events on existing Circuit `Screen.State` contracts and presenters, adapting inside screens via a shared `rememberSyncedTextFieldState` helper while passing `TextFieldState` directly where input state is already UI-local (`OmnisearchUi`, `TreeItemRowView`, editor popovers).

### 5. Expanded Action, Selection, Chrome & Menu Primitives

- **Chrome Icon Buttons**: Add `LavaIconButton`, `LavaSelectableIconButton`, and `LavaToggleableIconButton` to `LavaUiKit` (backed by Jewel `IconButton` / `SelectableIconButton` / `ToggleableIconButton` on JVM) and migrate workbench rails, tool window headers, editor toolbars, and tab chrome icon buttons onto them. Custom canvas document editors (`TextEditorView`, `MdEditorView`, `MdldEditorView`) and gesture-heavy draggable tabs (`EditorTabItem`) remain custom.
- **`LavaTextButton`**: Back `LavaTextButton` on JVM with a transparent/borderless Jewel `ButtonStyle` tailored for text links (`"Restore from recovery phrase"`, `"Back"`, `"Close"`) rather than Jewel's `ActionButton` icon-button style.
- **Boolean Toggles (`LavaCheckbox` + Custom `LavaSwitch`)**: Add `LavaCheckbox` (backed by Jewel `Checkbox` on JVM) and `LavaSwitch` (custom-drawn using `LavaColors` on JVM because Jewel `0.42` has no `Switch` component; Material 3 `Switch` elsewhere).
- **Segmented Controls (`LavaSegmentedControl`)**: Add `LavaSegmentedControl` backed by Jewel `SegmentedControl` on JVM and Material 3 `SingleChoiceSegmentedButtonRow` elsewhere for mutually exclusive option bars (`AppearanceSettingsUi`, `DevicePairingUi`, `RootAccessPolicyUi`, `EditorToolbars`, `SecondaryInspectorPanel`).
- **Menu DSL (`LavaDropdownMenu` + `LavaMenuScope`)**: Replace `LavaDropdownMenu`'s Material-style `@Composable ColumnScope.() -> Unit` slot with a `LavaMenuScope` DSL (`item`, `selectableItem`, `separator`), backed by Jewel `PopupMenu` on JVM and Material 3 `DropdownMenu` elsewhere. Item-level modifiers are applied inside the item content wrapper on JVM because Jewel's `MenuScope` has no `modifier` parameter.
- **Ultra-Dense Tree Row Actions**: Keep `LavaOutlinedButton(compact = true)` aligned with Jewel `OutlinedSlimButton` (`24dp` height, `60dp` minimum width) for card/popover buttons (`Jump`, `Follow`), and add optional `onClick` support to `StatusBadge` for `9–10sp` inline action pills (`Share`, `Relink`, `Remove`) in `28dp` `TreeItemRowView` rows.

### 6. Standardized `LavaDialog` with Desktop `LocalLavaDialogHost`

- Add `LavaDialog` (`onDismissRequest`, `title`, optional `subtitle`, width/size, content) to replace clipped inline `Box` modal overlays in `PeerKeyringUi`, `TreeNavigatorUi`, and `RootAccessPolicyUi`.
- Introduce `LocalLavaDialogHost` in `app/shared` and provide it from `app/desktopApp` so Desktop JVM presents `LavaDialog` inside native Nucleus `JewelDecoratedDialog` windows (`JewelDialogTitleBar`). When `LocalLavaDialogHost` is absent (Android, iOS, WasmJS, and headless `runComposeUiTest` suites), `LavaDialog` falls back to a Compose modal `Dialog` / scrim container.

## Consequences

- **Positive**: Eliminates visual drift between Jewel controls, `LavaTheme` surfaces, onboarding, dialogs, and the Islands workbench; removes duplicated hover/focus/clipboard boilerplate across screens and toolbars; prevents sidebar dialogs from clipping inside `260dp` panes; and keeps Circuit `Screen.State` contracts and presenter tests intact.
- **Negative**: Requires updating `LavaUiKit` golden screenshots (plus adding coverage for new primitives), rewriting `docs/agents/ui-components.md` alongside the migration, and maintaining a custom `LavaSwitch` and `LavaColors`-to-Jewel `ComponentStyling` builder across Jewel upgrades.
