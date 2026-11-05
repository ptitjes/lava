# 10: Workbench Composite Inspector, Breadcrumb Producer & Compose-Native Navigation History

**What to build:** `WorkbenchPresenter` is decomposed into a slim Workbench Shell coordinator by extracting a composite `SecondaryInspectorPresenter` (which lazily observes knowledge-graph flows only when visible and powers the live `Collaborator Roster` tab via `CollaboratorPresenceStateProducer`), extracting a `BreadcrumbStateProducer` and default `Root` bootstrapper, replacing the `historyVersion++` recomposition counter with a Compose-state-backed `NavigationHistoryState`, and modeling modal overlays with a sealed state.

**Blocked by:** 07: Shared CollaboratorPresenceStateProducer & Document Editor Decomposition, 08: Shared WorkspaceTreeStateProducer & Tree Navigator State Holders

**Status:** ready-for-agent

- [ ] A dedicated `SecondaryInspectorPresenter` (or composite state producer) owns inspector tab state, collapsible section state, and the 4 `SearchRepository` knowledge-graph flows (incoming backlinks, outgoing references, semantic assertions, unlinked mentions), subscribing to SQLite queries only when the Secondary Inspector or Backlinks panel is open, and populates the `ROSTER` tab with live collaborators from `CollaboratorPresenceStateProducer`.
- [ ] Active document breadcrumb path resolution and default workspace `Root` / welcome document bootstrapping are extracted out of `WorkbenchPresenter` into focused helpers/producers.
- [ ] Navigation history (`activeRootId`, `activeDocId`, `activeHeading`, `canGoBack`, `canGoForward`) is backed directly by Compose `SnapshotState` inside a retained `NavigationHistoryState` holder, eliminating the manual `historyVersion++` counter and keeping active document coordinates updated atomically across navigation events.
- [ ] Flat modal flags (`isQuickSwitcherOpen`, `isDiagnosticsDrawerOpen`, `activeShareRootId`) and no-op URL copy events on `WorkbenchScreen` are replaced with a sealed `WorkbenchOverlay` state (or Circuit Overlay integration).
- [ ] Workbench Shell UI, Secondary Inspector Panel, and Circuit presenter tests verify shell layout toggles, back/forward navigation history, breadcrumb navigation, lazy knowledge-graph inspection, live collaborator roster rendering, and overlay transitions.
