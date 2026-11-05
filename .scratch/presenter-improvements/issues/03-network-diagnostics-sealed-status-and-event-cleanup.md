# 03: Network Diagnostics Sealed Maintenance Status & Event Consolidation

**What to build:** The Network Diagnostics Drawer presenter exposes a single sealed maintenance status model instead of overlapping boolean flags and status strings, consolidates duplicate anti-entropy resync and Derived Projection rebuild events, and removes redundant drawer-visibility and no-op transport events.

**Blocked by:** 01: Metro CircuitInject Factory Cleanup & Repository Contract Prefactor

**Status:** ready-for-agent

- [ ] Duplicate maintenance events (`ForceResync` vs `ForceAntiEntropyResync`, and `RebuildProjections` vs `RebuildDerivedProjections`) are consolidated into a single canonical event per action, and the no-op transport mode and redundant internal drawer open/toggle events are removed.
- [ ] The flat `isResyncing`, `isRebuildingProjections`, and `lastActionStatus` properties on the Network Diagnostics screen state are replaced by a sealed `MaintenanceStatus` state (`Idle`, `Resyncing`, `RebuildingProjections`, `Completed`, `Failed`).
- [ ] Repeated coroutine launch and error-handling boilerplate in the presenter is replaced with a single cancellation-safe maintenance runner helper that transitions `MaintenanceStatus` deterministically.
- [ ] The Network Diagnostics Drawer UI and Circuit presenter tests verify in-flight, completion, and failure transitions for anti-entropy resync and Derived Projection rebuilds.
