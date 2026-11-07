# 03: Network Diagnostics Sealed Maintenance Status & Event Consolidation

**What to build:** The Network Diagnostics Drawer presenter exposes a single sealed maintenance status model instead of overlapping boolean flags and status strings, consolidates duplicate anti-entropy resync and Derived Projection rebuild events, and removes redundant drawer-visibility and no-op transport events.

**Blocked by:** 01: Metro CircuitInject Factory Cleanup & Repository Contract Prefactor

**Status:** resolved

- [x] Duplicate maintenance events (`ForceResync` vs `ForceAntiEntropyResync`, and `RebuildProjections` vs `RebuildDerivedProjections`) are consolidated into a single canonical event per action, and the no-op transport mode and redundant internal drawer open/toggle events are removed.
- [x] The flat `isResyncing`, `isRebuildingProjections`, and `lastActionStatus` properties on the Network Diagnostics screen state are replaced by a sealed `MaintenanceStatus` state (`Idle`, `Resyncing`, `RebuildingProjections`, `Completed`, `Failed`).
- [x] Repeated coroutine launch and error-handling boilerplate in the presenter is replaced with a single cancellation-safe maintenance runner helper that transitions `MaintenanceStatus` deterministically.
- [x] The Network Diagnostics Drawer UI and Circuit presenter tests verify in-flight, completion, and failure transitions for anti-entropy resync and Derived Projection rebuilds.

## Resolution

### Summary of Changes
- Consolidated duplicate maintenance events (`ForceResync` into `ForceAntiEntropyResync`, `RebuildProjections` into `RebuildDerivedProjections`) and removed redundant internal drawer events (`OpenDrawer`, `ToggleDrawer`) and the no-op transport event (`SetTransportMode`).
- Replaced flat boolean flags (`isResyncing`, `isRebuildingProjections`) and nullable status string (`lastActionStatus`) on `NetworkDiagnosticsScreen.State` with a sealed `MaintenanceStatus` hierarchy (`Idle`, `Resyncing`, `RebuildingProjections`, `Completed`, `Failed`) providing `isBusy` and `statusText` helpers.
- Replaced duplicated presenter coroutine launches with a reusable, cancellation-safe `runMaintenance` helper that deterministically updates `MaintenanceStatus` through in-flight, completed, and failed transitions while properly propagating `CancellationException`.
- Updated `NetworkDiagnosticsUi` and expanded `NetworkDiagnosticsCircuitTest` to verify in-flight, completion, failure, and cancellation behavior across presenter emissions and UI rendering.

### Key Files Touched
- `app/shared/src/ui/screens/diagnostics/NetworkDiagnosticsScreen.kt`: Defined `MaintenanceStatus` sealed interface and pruned duplicate/no-op events.
- `app/shared/src/ui/screens/diagnostics/NetworkDiagnosticsPresenter.kt`: Implemented `runMaintenance` runner and bound state to `MaintenanceStatus`.
- `app/shared/src/ui/screens/diagnostics/NetworkDiagnosticsUi.kt`: Updated feedback banner and action buttons to use sealed maintenance status and busy states.
- `app/shared/test/ui/screens/diagnostics/NetworkDiagnosticsCircuitTest.kt`: Added tests for in-flight, completion, failure, and cancellation transitions and verified UI rendering.

### Verification Evidence
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*NetworkDiagnostics*' ./kotlin test -m shared -p jvm`
  Result: 16/16 tests passed.
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -m shared -p jvm`
  Result: 105/105 tests passed across all Circuit screens and presenters.
