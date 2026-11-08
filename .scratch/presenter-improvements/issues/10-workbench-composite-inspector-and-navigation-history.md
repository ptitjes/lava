# 10: Workbench Composite Inspector, Breadcrumb Producer & Compose-Native Navigation History

**What to build:** `WorkbenchPresenter` is decomposed into a slim Workbench Shell coordinator by extracting a composite `SecondaryInspectorPresenter` (which lazily observes knowledge-graph flows only when visible and powers the live `Collaborator Roster` tab via `CollaboratorPresenceStateProducer`), extracting a `BreadcrumbStateProducer` and default `Root` bootstrapper, replacing the `historyVersion++` recomposition counter with a Compose-state-backed `NavigationHistoryState`, and modeling modal overlays with a sealed state.

**Blocked by:** 07: Shared CollaboratorPresenceStateProducer & Document Editor Decomposition, 08: Shared WorkspaceTreeStateProducer & Tree Navigator State Holders

**Status:** resolved

- [x] A dedicated `SecondaryInspectorPresenter` (or composite state producer) owns inspector tab state, collapsible section state, and the 4 `SearchRepository` knowledge-graph flows (incoming backlinks, outgoing references, semantic assertions, unlinked mentions), subscribing to SQLite queries only when the Secondary Inspector or Backlinks panel is open, and populates the `ROSTER` tab with live collaborators from `CollaboratorPresenceStateProducer`.
- [x] Active document breadcrumb path resolution and default workspace `Root` / welcome document bootstrapping are extracted out of `WorkbenchPresenter` into focused helpers/producers.
- [x] Navigation history (`activeRootId`, `activeDocId`, `activeHeading`, `canGoBack`, `canGoForward`) is backed directly by Compose `SnapshotState` inside a retained `NavigationHistoryState` holder, eliminating the manual `historyVersion++` counter and keeping active document coordinates updated atomically across navigation events.
- [x] Flat modal flags (`isQuickSwitcherOpen`, `isDiagnosticsDrawerOpen`, `activeShareRootId`) and no-op URL copy events on `WorkbenchScreen` are replaced with a sealed `WorkbenchOverlay` state (or Circuit Overlay integration).
- [x] Workbench Shell UI, Secondary Inspector Panel, and Circuit presenter tests verify shell layout toggles, back/forward navigation history, breadcrumb navigation, lazy knowledge-graph inspection, live collaborator roster rendering, and overlay transitions.

## Resolution

### Summary of Changes
- Decomposed `WorkbenchPresenter` from a monolithic coordinator into focused domain components: `SecondaryInspectorPresenter`, `BreadcrumbStateProducer`, `DefaultWorkspaceBootstrapper`, and `NavigationHistoryState`.
- Implemented `SecondaryInspectorPresenter` to manage inspector tabs, collapsible sections, live collaborator presence from `CollaboratorPresenceStateProducer`, and lazy SQLite query flows for knowledge-graph connections (incoming backlinks, outgoing references, semantic assertions, unlinked mentions) that only subscribe when the inspector or backlinks sidebar is visible.
- Replaced the manual `historyVersion++` counter and scattered coordinates with `NavigationHistoryState`, backing `activeRootId`, `activeDocId`, `activeHeading`, `canGoBack`, and `canGoForward` with an atomic Compose `SnapshotState` update.
- Extracted hierarchical breadcrumb path computation into `BreadcrumbStateProducer` and workspace initialization into `DefaultWorkspaceBootstrapper` (with `NonCancellable` durable writes).
- Modeled modal overlays with a sealed `WorkbenchOverlay` hierarchy (`QuickSwitcher`, `DiagnosticsDrawer`, `ShareRoot`), removing no-op URL copy events (`CopyCanonicalUrl`, `CopyPathAlias`) while preserving backwards-compatible state accessors.
- Updated `SecondaryInspectorPanel` to render live remote collaborators in the `ROSTER` tab using theme tokens (`spacing.xs`, `spacing.md + spacing.xxs`) and an extracted `CollaboratorItemRow` component.
- Expanded `WorkbenchCircuitTest.kt` with unit and Circuit tests verifying `NavigationHistoryState` atomic updates, `DefaultWorkspaceBootstrapper` resolution, `BreadcrumbStateProducer` segments, `SecondaryInspectorPresenter` lazy query activation and presence roster, and `WorkbenchOverlay` transitions.

### Key Files Touched
- `app/shared/src/ui/screens/workbench/WorkbenchOverlay.kt`: Sealed overlay state model (`QuickSwitcher`, `DiagnosticsDrawer`, `ShareRoot`).
- `app/shared/src/ui/screens/workbench/NavigationHistoryState.kt`: Retained Compose-native state holder managing document navigation history atomically.
- `app/shared/src/ui/screens/workbench/DefaultWorkspaceBootstrapper.kt`: Extracted workspace initialization helper ensuring safe non-cancellable root and welcome doc creation.
- `app/shared/src/ui/screens/workbench/BreadcrumbStateProducer.kt`: Extracted breadcrumb path resolution producer.
- `app/shared/src/ui/screens/workbench/SecondaryInspectorPresenter.kt`: Composite presenter managing lazy knowledge-graph flows and presence integration.
- `app/shared/src/ui/screens/workbench/WorkbenchPresenter.kt`: Streamlined Workbench coordinator delegating to extracted producers and state holders.
- `app/shared/src/ui/screens/workbench/WorkbenchScreen.kt`: Updated screen contract with `WorkbenchOverlay` and removed no-op URL events.
- `app/shared/src/ui/screens/workbench/SecondaryInspectorPanel.kt`: Updated live collaborator roster rendering with theme tokens and extracted rows.
- `app/shared/test/ui/screens/workbench/WorkbenchCircuitTest.kt`: Unit and Circuit integration tests for all decomposed components and workbench shell interactions.

### Verification Evidence
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*WorkbenchCircuitTest*' ./kotlin test -m shared -p jvm`
  - Result: 12/12 tests passed across 4 containers in 1.9 seconds.
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -m core -p jvm`
  - Result: 529/529 tests passed across 275 containers in 14.7 seconds.
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*PlatformCompositeLoomTest*' ./kotlin test -m shared -p jvm`
  - Result: 8/8 end-to-end multi-instance tests passed.

## Comments

### Code Review Findings & Remediation (Commit 4dfc228)
Following implementation in commit `e7cfb77`, `/code-review` identified four refinement areas:
1. **Durable Startup Bootstrapping (`DefaultWorkspaceBootstrapper.kt`)**: Workspace root and welcome document creation ran in the caller's coroutine context. To prevent partial state corruption if the UI scope cancelled prematurely during initial launch, the initialization sequence was wrapped in `withContext(NonCancellable)`.
2. **Component Factoring & Theme Tokens (`SecondaryInspectorPanel.kt`)**: Collaborator rows duplicated layout between local and remote peers and used raw dimension literals (`4.dp`, `10.dp`). Refactored into a reusable `CollaboratorItemRow` component utilizing `LavaTheme.spacing.xs` and `LavaTheme.spacing.md + LavaTheme.spacing.xxs`.
3. **Spec Alignment on Presence Observation (`SecondaryInspectorPresenter.kt`)**: Presence state was being queried unconditionally even when the secondary inspector panel was closed. Adjusted to observe presence only when the inspector is visible and an active document ID is present.
4. **Test Naming Standards (`WorkbenchCircuitTest.kt`)**: TestBalloon test names were missing trailing periods, violating `docs/agents/testing.md` conventions. Trailing periods were appended to all test cases.
