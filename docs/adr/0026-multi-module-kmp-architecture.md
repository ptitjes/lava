# 26. Multi-Module KMP Architecture (`core-*` and `ui-*`), Metro Aggregation, and Scoped Tooling

Date: 2026-11-28
Status: Accepted
Related: [0015. Metro DI and Multiplatform App Graph](0015-metro-di-and-multiplatform-app-graph.md), [0018. Deep Domain Modules and LavaEngine Dissolution](0018-deep-domain-modules-and-lava-engine-dissolution.md), [0020. Single-Responsibility Stores and Mux Seam Replication](0020-single-responsibility-stores-and-mux-seam-replication.md), [0021. Nucleus Desktop Shell and Lava UIKit](0021-nucleus-desktop-shell-and-lava-uikit.md), [0024. Settings UI Architecture](0024-settings-ui-architecture.md), [0025. Enriched Lava UIKit and Islands Jewel Theme](0025-enriched-lava-uikit-and-islands-jewel-theme.md)
Amends: [0015. Metro DI and Multiplatform App Graph](0015-metro-di-and-multiplatform-app-graph.md), [0018. Deep Domain Modules and LavaEngine Dissolution](0018-deep-domain-modules-and-lava-engine-dissolution.md), [0025. Enriched Lava UIKit and Islands Jewel Theme](0025-enriched-lava-uikit-and-islands-jewel-theme.md)

## Context

Lava's codebase grew to ~46k LOC in `core/src` and ~34.5k LOC in `app/shared/src` across just two multiplatform library modules (`core` and `app/shared`). Telemetry from recent local builds revealed severe incremental rebuild latency (~25–30s average on single-line edits, ~40s on Android/WasmJS, and long Desktop Hot Reload stalls):

1. **KMP Incremental Compilation Fallback (`KT-62686`)**: Both `core` and `app/shared` are `kmp/lib` modules targeting `[jvm, android, iosArm64, iosSimulatorArm64, wasmJs]`. Kotlin's incremental compiler disables incremental compilation whenever any non-leaf (`src/`, i.e. `common`) file changes, causing a >91–95% non-incremental full-module rebuild rate on edits in both modules.
2. **Strongly Connected Package Cycles**:
   - In `core/src`, 24 of 31 packages collapsed into a single strongly connected component driven by `CoreGraph` (`di` ↔ stores), `repository/DomainModels.kt` embedding concrete types from 6 domains, `document` mixing pure CRDT/Rope data structures with `DocumentStore`/persistence/sync handlers, `storage/DurableStore.kt` referencing domain metadata models, and reciprocal edges (`editor ↔ format`, `tree ↔ projection`, `identity ↔ net`, `settings ↔ sync`, `presence ↔ sync`).
   - In `app/shared/src/ui`, all 11 screen directories collapsed into a single cycle centered on `screens/workbench` (owning shared chrome, `LavaIcons`, and importing every `*Screen`), `screens/tree` (owning `TreeIcons` and `WorkbenchTreeStateProducer`), `screens/editor` (owning `EditorIcons` and `DocumentStageRegistry`), `screens/access → screens/keyring`, `screens/onboarding ↔ screens/pairing`, and `AppGraph`.
3. **Oversized Static Assets & Over-Applied Compiler Plugins**: 6,308 LOC of hand-written `ImageVector.Builder` files (`EditorIcons.kt`, `LavaIcons.kt`, `TreeIcons.kt`) were recompiled with Compose, Metro DI, Circuit codegen, and `kotlinx.serialization` on every UI change; ~21k LOC of pure CRDT, codec, and editor-controller code was recompiled with Metro and infrastructure dependencies on every `core` change.
4. **Full-Repo Pre-Commit Overhead**: `.githooks/pre-commit` ran `./kotlin check detekt ktfmt` across every module (spawning fresh JVMs per module), which would scale poorly with a modularized graph.

While intra-module KMP incremental compilation remains subject to `KT-62686`, Amper's inter-module cache and Kotlin's ABI classpath snapshotting already skip untouched modules in milliseconds and avoid downstream recompilation when `internal` implementations change.

## Decisions

### 1. Root-Level `core-*` and `ui-*` KMP Library Layout

Replace the monolithic `core/` and `app/shared/` directories with 18 cohesive, acyclic KMP library modules at the project root named `core-*` and `ui-*`, keeping `app/` strictly for the four runnable platform entrypoints (`app/desktopApp`, `app/androidApp`, `app/iosApp`, `app/webApp`) and `build-logic/` for build plugins.

All modules use unique leaf directory names so Kotlin Toolchain / Amper CLI targeting (`-m <module>`) never collides.

```mermaid
flowchart TD
    CF[core-foundation] --> CT[core-text]
    CF --> CI[core-identity]
    CT --> CForm[core-format]
    CForm --> CE[core-editor]
    CForm --> CD[core-document]
    CI --> CS[core-settings]
    CD --> CTr[core-tree]
    CS --> CSy[core-sync]
    CTr --> CSy
    CE --> CR[core-runtime]
    CSy --> CR

    UIc[ui-icons] --> UK[ui-kit]
    CF --> UK
    UK --> UEd[ui-editor]
    UK --> UTr[ui-tree]
    UK --> USt[ui-settings]
    UK --> UId[ui-identity]
    USt --> UId
    UEd --> UWb[ui-workbench]
    UTr --> UWb
    UId --> UWb
    USt --> UWb
    UWb --> UApp[ui-app]
    CR --> UApp
    UApp --> Apps[app/desktopApp, androidApp, iosApp, webApp]
```

#### `core-*` Modules (10 Modules)

| Module | ~LOC | Responsibility & Key Contents | Compiler Plugins |
|---|---:|---|---|
| `core-foundation` | 1.2k | Neutral primitives (`DocId`, `RootId`, `DocTypeId`, `DocTypeIds`, `toReplicaId`), DI scope/config/lifecycle (`CoreScope`, `CoreConfig`, `CoreLifecycle`, `CoreGraphModule`), `DurableStore` + `StoreKey` + `SqliteDurableStore` + `ProfileDirectoryResolver`, shared value/contract types (`LWWRegister`, `CaretAnchor`, `EntityBinding`, `DefaultKeyedQuiltCbor`, `AccessRole`, `ThemeMode`, `CollaboratorPalette`, `IntRangeAsPairSerializer`), `util` (`defaultSqliteDispatcher`, `runBlockingPlatform`, `runSuspendCatching`, `fnv1a64`), `coalescing` | Serialization, Metro |
| `core-text` | 11.0k | Pure CRDT, `Rope`, `Text`, `RichText`, `MdRichText`, `MdLdRichText`, `Document`, `EditorTransaction`, undo/redo | Serialization only |
| `core-format` | 3.3k | `MarkdownCodec`, `MDLDCodec`, `QuadExtractor`, `MarkdownToc`, `FragmentResolver` (absorbing `resolveEntity`) | Serialization only |
| `core-editor` | 6.8k | `TextEditorController`, `MdEditorController`, `MdldEditorController`, completion, syntax highlighter, style, semantic navigation | Serialization only |
| `core-identity` | 6.2k | `IdentityStore` (with public `hasPersistedIdentity` helper), `Bip39Wordlist`, `ContactStore`, `DeviceRegistryStore`, `DevicePairingCoordinator` interface, `AccessPolicyStore`, `KeyManagementService`, `InviteService`, dissolved identity/access DTOs | Serialization, Metro |
| `core-settings` | 3.1k | `SettingsStore`, `SettingsCodec`, `SettingsTree` | Serialization, Metro |
| `core-document` | 2.5k | `DocumentStore`, `DocumentPersister`, `DocumentLeaseManager`, `DocumentMetadataAndOfflineResolver`, `DocumentTypeHandler`s, `DocumentTypeRegistry`, `TextPersistence`, `DurableStoreKeys` document extensions, dissolved document DTOs | Serialization, Metro |
| `core-tree` | 6.9k | `TreeStore`, `LavaRoot`, `DurableStoreKeys.rootManifest`, `ProjectionManager`, `ProjectionPipeline`, `ProjectionService`, `SearchQueryService`, `NavigationHistoryManager`, dissolved tree/search/backlink/semantic DTOs | Serialization, Metro |
| `core-sync` | 5.5k | `SyncCoordinator`, `NetworkRoomManager`, `LavaDevicePairingCoordinator`, `LavaRendezvous`, `PairingMessage`, `PresenceService`, `NetworkDiagnosticsService`, dissolved sync/presence DTOs | Serialization, Metro |
| `core-runtime` | 0.2k | Thin composition root owning `CoreGraph` (`@DependencyGraph(CoreScope::class)`) aggregating all `core-*` Metro contributions | Metro |

#### `ui-*` Modules (8 Modules)

| Module | ~LOC | Responsibility & Key Contents | Compiler Plugins |
|---|---:|---|---|
| `ui-icons` | 5.2k | Leaf module holding pure Compose `ImageVector` definitions (`LavaIcons`, `TreeIcons`, `EditorIcons`) with **zero** `core`, `ui-kit`, Jewel, Metro, or Serialization dependencies | Compose only |
| `ui-kit` | 5.2k | `LavaTheme` (`PlatformTheme`, `LavaColors`, `LavaTypography`, `LavaSpacing`, `CollaboratorThemeColors`), `composeResources` (Inter fonts with `exposedAccessors: true`), `LavaUiKit` (19 `expect`/`actual` primitives), `components` (`SectionCard`, `SettingBox`, `StatusBadge`), shared chrome (`ToolWindowIcons` Jewel `expect`/`actual`, `DraggableSplitter`, `ToolWindowActionButton`, `LocalToolWindowHeaderActions`, `ResizePointerIcons`), `AppLifecycle`/`AppBootstrap`, `util` (`Clipboard`, `DeviceHostname`, `rememberStableCoroutineScope`, `retain`), and composable icon tint wrappers. **Sole module depending on Material 3 and Jewel UI primitives.** | Compose only |
| `ui-settings` | 1.0k | Leaf feature module owning ADR-0024 `SettingsScreen`, `SettingsNode`/`SettingsPanel`/`SettingsGraphModule` extension points, and `AppearanceSettings` panel contribution | Compose, Metro + Circuit |
| `ui-editor` | 9.0k | Leaf feature module owning `DocumentEditorScreen`/presenter/UI, `DocumentStageAdapter`/`DocumentStageRegistry`, `VisibleBlockLayoutRegistry`, `CollaboratorPresenceStateProducer`, canvas, IME, layout, popovers, toolbar (including `MdCalloutKind`/`PresenceDensity` icon lookup), and stage adapters (`@ContributesIntoMap`) | Compose, Metro + Circuit |
| `ui-tree` | 2.7k | Leaf feature module owning `TreeNavigatorScreen`/presenter/UI, `TreeItemRow`/`TreeDropTarget`, `TreeItemRowView`, `TreeViewStateStore`, and `WorkbenchTreeStateProducer`; emits navigation events converted by `ui-workbench` rather than depending on `ui-editor` or `ui-identity` | Compose, Metro + Circuit |
| `ui-identity` | 5.9k | Depends on `ui-kit` and `ui-settings`; owns `onboarding` (`Splash`, `OnboardingHub`, `CreateLocalVault`, `RestoreRecoveryPhrase`), `pairing` (`DevicePairing` + `DevicePairingSettingsModule` `@IntoSet` settings contribution), `keyring` (`PeerKeyring`), and `access` (`RootAccessPolicy`); emits onboarding-completion events via a sink handled by an outer screen in `ui-app` | Compose, Metro + Circuit |
| `ui-workbench` | 9.9k | Top-level feature module depending on `ui-editor`, `ui-tree`, `ui-identity`, and `ui-settings`; owns `Workbench` shell, `EditorGrid` & `DetachedEditorWindow`, `EditorTabBar`, `MultiWindowEditorHost` (`supportsNativeDetachedWindows`), `WorkbenchGeometry`/`PaneNode`/`WorkbenchWindowCoordinator`/`WorkbenchShellHost`, `WorkbenchGeometryStorage`, `Omnisearch`, `NetworkDiagnosticsDrawer`, and `SecondaryInspector`; converts `ui-tree` events into document/access-policy navigation | Compose, Serialization, Metro + Circuit |
| `ui-app` | 1.5k | Thin composition root owning `AppGraph` (`@DependencyGraph(AppScope::class)`), `CircuitGraphModule`, outer root/onboarding host screen converting `ui-identity` completion events to `WorkbenchScreen` navigation, `App.kt`, and platform graph factories (`JvmAppGraphs`, `AndroidAppGraphs`, `IosAppGraphs`, `WasmJsAppGraphs`) | Compose, Metro |

### 2. Seam & Cycle-Breaking Rules

- **Dissolve `repository/DomainModels.kt`**: Relocate each state/event DTO into its owning `core-*` module and retain only neutral cross-cutting primitives in `core-foundation`.
- **Keep `DurableStore` Domain-Agnostic**: Move typed domain store keys (`DurableStoreKeys.rootManifest`, `docMeta`, `docSyncSummary`) as extension functions into `core-tree` and `core-document`.
- **Break `core-format` ↔ `core-editor`**: Move `IntRangeAsPairSerializer` to `core-foundation` and `resolveEntity` to `core-format`, keeping `core-document` and `core-tree` completely decoupled from `core-editor`.
- **Break `core-settings` ↔ `core-sync` & `core-document` ↔ `core-sync`**: Place `DefaultKeyedQuiltCbor` and the narrow `EntityBinding` interface in `core-foundation`; move `LavaDevicePairingCoordinator` into `core-sync` implementing `DevicePairingCoordinator` from `core-identity`.
- **Leaf `ui-icons` Below `ui-kit`**: Keep all 5.2k LOC of static `ImageVector.Builder` definitions in `ui-icons` with zero theme/kit/core dependencies so editing `LavaTheme` or `LavaUiKit` never recompiles icons.
- **Layered UI DAG Without `ui-contracts`**: Each `ui-*` feature module owns its own Circuit `*Screen` contracts and public interfaces directly (`ui-settings`, `ui-editor`, `ui-tree` as independent leaf features; `ui-identity` depending only on `ui-settings`; `ui-workbench` absorbing `ui-grid` and sitting at the top of the feature DAG). Cross-feature navigation upward is inverted via events:
  - `ui-tree` emits navigation events (e.g., open document, open root access policy) that `ui-workbench` converts into navigation.
  - `ui-identity` onboarding/pairing screens emit completion events through a sink that an outer host screen in `ui-app` converts into `WorkbenchScreen` navigation.
  - `AppLifecycle` / `AppBootstrap` live in `ui-kit` so all `ui-*` modules can register closeables without a separate contracts module.
- **Compile-Time Material 3 Isolation**: Declare `org.jetbrains.compose.material3:material3` and Jewel UI dependencies strictly in `ui-kit/module.yaml` so feature modules cannot import Material 3 primitives at compile time (backed up by `config/detekt/detekt.yml` updated for `**/ui-kit/**`).

### 3. Package Layout, Flat `src/`, & `internal` Visibility

- **1:1 Module-to-Package Mapping**: Packages mirror their owning modules (`io.github.ptitjes.lava.core.<module>` and `io.github.ptitjes.lava.ui.<module>`), dropping the legacy `.screens.` infix from UI feature packages.
- **Flat Module `src/` Convention**: Following the Kotlin Toolchain convention, omit `io/github/ptitjes/lava/{core|ui}/<module>` from directory paths inside each module's `src/` (and `src@*` / `test/`). For example, `package io.github.ptitjes.lava.core.text.base` lives at `core-text/src/base/`, and root-package files for `core-text` live directly in `core-text/src/`.
- **Narrow Implementation Visibility (`internal`)**: Keep concrete store, service, and coordinator implementations `internal` behind public domain interfaces (e.g., `LavaIdentityStore` hidden behind `IdentityStore` with a public `hasPersistedIdentity` helper for `AppBootstrap`) so implementation edits do not alter Kotlin ABI classpath snapshots for downstream modules.

### 4. Metro DI Aggregation & Plugin Scoping

- **Thin Composition Roots**: Domain and UI feature modules depend only on `core-foundation` (`CoreScope`) or `ui-kit` / lower feature modules (`AppScope`) and never on `core-runtime` or `ui-app`.
- **Classpath Visibility**: `core-runtime` depends directly on all `core-*` contributor modules; `ui-app` depends directly on `core-runtime` and all `ui-*` feature modules so Metro 1.5.2 aggregates all `@ContributesBinding`, `@ContributesTo`, `@ContributesIntoMap`, `@IntoSet` (`SettingsNode`/`SettingsPanel`), and `@CircuitInject` factories automatically.
- **Minimal Plugins per Module**: Only modules containing `@CircuitInject` enable Metro's `enable-circuit-codegen: true`; `core-text`, `core-format`, and `core-editor` omit Metro; `ui-icons` and `ui-kit` omit both Metro and `kotlinx.serialization`.

### 5. Testing, Detekt Baselines, & Scoped Pre-Commit

- **Colocated Tests Only**: Move existing unit, convergence, and Circuit UI tests into each owning module's `test/` (and `test@*`) directory without introducing separate test-fixture or benchmark modules.
- **Minimal Per-Module Detekt Baselines**: Generate `detekt/baseline.xml` only in modules that inherit existing baselined issues (such as `LargeClass` in `ui-icons`), keeping clean modules baseline-free.
- **Scoped `.githooks/pre-commit`**: Detect modified modules from `git diff --cached --name-only` and run `detekt` + `ktfmt` only on touched modules; fall back to full-repo `./kotlin check detekt ktfmt` when shared build/config files (`config/`, `project.yaml`, `libs.versions.toml`, `build-logic/`) change; skip cleanly on docs-only commits. Full cross-module verification remains enforced in CI (`.github/workflows/ci.yml`).
- **Local Verification Bar**: Validate JVM, Android, and WasmJS locally while keeping `src@ios*` manifests and `actual`s wired cleanly for CI.

## Consequences

- **Positive**: Cuts single-edit compilation blast radius from ~35–46k LOC down to ~1–11k LOC per module (typically 2–6s rebuilds even when `KT-62686` triggers non-incremental KMP builds); permanently caches 6.3k LOC of static icons and 21k LOC of pure CRDT/format/editor code; enforces ADR-0018 domain boundaries and ADR-0025 Material 3 isolation at compile time; keeps local git commits fast via module-scoped pre-commit checks.
- **Negative**: Increases `project.yaml` and `module.yaml` surface area to 18 library modules plus 4 platform apps; public API changes in leaf UI modules (`ui-editor`, `ui-tree`, `ui-identity`, `ui-settings`) recompile `ui-workbench` (mitigated by `internal` visibility and Kotlin ABI snapshotting); requires keeping `module.yaml` `exported` dependencies aligned with public API signatures.
