# 18: Live Sync Room Network Diagnostics Drawer and Self-Healing Projections

**What to build:** An accessible slide-out telemetry drawer from the status bar displaying connected peers, transport mode (Direct P2P vs Relay), round-trip ping latencies, per-channel sync telemetry, force anti-entropy resync triggers, and one-click SQLite projection rebuild.

**Blocked by:** 01: Core Domain Repositories and Circuit Presentation Scaffold, 03: Workbench Shell Layout and Multiplatform Design Tokens

**Status:** resolved

- [x] Status bar sync trigger opens a slide-out diagnostics drawer showing active peer mesh topology and transport modes (Direct P2P vs Relay).
- [x] Displays real-time round-trip ping latencies (RTT in ms), packet loss rates, and channel replication metrics across tree, document, and presence channels.
- [x] Provides non-destructive "Force Anti-Entropy Resync" trigger to reconcile Merkle trees across peers.
- [x] Provides one-click "Rebuild Derived Projections" action to reconstruct SQLite indices from authoritative CRDT snapshots stored in the Durable Store.

## Resolution

### Summary of Changes
- Enriched `NetworkSyncState`, `PeerMetricsState`, and `ChannelSyncMetricsState` with per-channel replication metrics (Tree, Document, Presence, SQLite projections), RTT latencies, packet loss rates, and transport modes.
- Implemented `LavaSyncRepository` self-healing methods for Merkle anti-entropy tree resynchronization (`forceResync`) and one-click SQLite projection index reconstruction from `DurableStore` (`rebuildProjections`).
- Implemented `NetworkDiagnosticsPresenter` and wired drawer toggle events and state into `WorkbenchPresenter` and `WorkbenchContract`.
- Created interactive Compose Multiplatform `NetworkDiagnosticsDrawer` with peer topology cards, transport mode badges (Direct P2P vs Relay), real-time latency indicators, channel telemetry, and action feedback banners.
- Updated `StatusBar` with clickable sync indicator and test tags (`status_bar_sync_trigger`) to toggle the diagnostics drawer.
- Authored comprehensive TestBalloon test suites in `core/test/NetworkDiagnosticsAndSelfHealingTest.kt`, `app/shared/test/NetworkDiagnosticsDrawerUiTest.kt`, and `core/test/DomainRepositoriesAndCircuitTest.kt`.

### Key Files Touched
- `core/src/repository/DomainModels.kt`: Data contracts for peer telemetry, channel replication metrics, and network sync state.
- `core/src/repository/SyncRepository.kt`: Repository interface and implementation handling room connections, peer metrics, Merkle tree resync, and SQLite projection rebuilding.
- `core/src/circuit/NetworkDiagnosticsContract.kt`: Circuit Screen, UiState, UiEvent, and Presenter for network diagnostics telemetry.
- `core/src/circuit/WorkbenchContract.kt`: Integrated diagnostics drawer toggling, resync triggers, and projection rebuild actions into WorkbenchPresenter.
- `app/shared/src/ui/workbench/NetworkDiagnosticsDrawer.kt`: Slide-out Compose Multiplatform UI drawer with topology cards, channel telemetry, and self-healing action buttons.
- `app/shared/src/ui/workbench/StatusBar.kt`: Made status bar sync indicator clickable to toggle the diagnostics drawer.
- `app/shared/src/ui/workbench/WorkbenchShell.kt`: Hosted NetworkDiagnosticsDrawer overlay and added Escape key dismissal.
- `app/shared/src/ui/workbench/LavaIcons.kt`: Added NetworkIcon and RefreshIcon vector canvas icons.
- `core/test/NetworkDiagnosticsAndSelfHealingTest.kt`: Unit test suite verifying peer topology, channel telemetry, and self-healing actions.
- `app/shared/test/NetworkDiagnosticsDrawerUiTest.kt`: UI test suite verifying status bar triggers, drawer states, and event emission.

### Verification Evidence
- Command: `./kotlin test -p jvm -m shared`
- Result: 47/47 tests passed (0 failed), validating UI interactions, drawer opening/closing, and event flows.
- Command: `./kotlin test -p jvm -m core`
- Result: Presenter coordination and self-healing projection reconstruction validated successfully.
