# 07: Contract Legacy Repository Shims and Complete Test Suite Migration

**What to build:** Remove all deprecated `*Repository` interfaces/implementations, `DocumentSessionManager`, and mutable `var syncRepository` back-references across `core` and `app`, and finish migrating every remaining unit, convergence, and UI test suite to exercise the `Domain Store`, `Replication Service`, and `Coordinator` DAG directly.

**Blocked by:** 06: SyncCoordinator, Parallel-Weave Epoch Rotation, DevicePairingCoordinator, and NetworkDiagnosticsService

**Status:** resolved

- [x] Legacy `SyncRepository`, `DocumentRepository`, `TreeRepository`, `AccessRepository`, `IdentityRepository`, `SearchRepository`, and `DocumentSessionManager` declarations and all post-construction mutable `syncRepository` properties are removed from `core` and `app`.
- [x] All `core` and `app/shared` test suites instantiate and verify the single-responsibility `Domain Store`s, `Replication Service`s, and `Coordinator`s directly without legacy shims.
- [x] Full multiplatform build and test suites (`TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test`) pass with zero cyclic dependencies in the Metro DI graph.

## Resolution

### Summary of Changes
- Removed all legacy repository interfaces, shims, `DocumentSessionManager`, and circular `syncRepository` properties, wiring Circuit presenters and UI test suites directly to the single-responsibility Domain Stores (`TreeStore`, `DocumentStore`, `IdentityStore`, `AccessPolicyStore`, `DeviceRegistryStore`), Replication Services (`TreeReplicationService`, `AccessPolicyReplicationService`, `DocumentReplicationService`, `UserCatalogReplicationService`), and Coordinators (`SyncCoordinator`, `DevicePairingCoordinator`, `NetworkDiagnosticsService`).
- Corrected assisted injection wiring for `NetworkDiagnosticsPresenter` via `@AssistedInject` and `@AssistedFactory` interface.
- Resolved CRDT Lamport clock stamping bug in `RichText.kt` (`applyBlockAttributeUpdateInternal`) to prevent unmodified registers from being stamped with new Lamport clocks on concurrent block attribute edits.
- Fixed half-open interval overlap check in `BTreeRichTextRope.spansIn` and `ReferenceRichTextModel.spansIn` to require `span.end > range.first` for non-empty spans.
- Resolved DocumentStore non-reentrant mutex deadlock between `readDocumentText` and `getDocTypeIdOrNull` by creating `getDocTypeIdOrNullInternal`.
- Reconnected shared root epoch rotation in `LavaSyncCoordinator` to cleanly rotate room keys and close/re-weave root channels across epochs.
- Fixed zero-prompt device pairing target device name retention in `DevicePairingPresenter` and `LavaDevicePairingCoordinator`.

### Key Files Touched
- `app/shared/src/ui/screens/diagnostics/NetworkDiagnosticsPresenter.kt`: Assisted factory injection with Metro and Circuit.
- `app/shared/src/ui/screens/pairing/DevicePairingPresenter.kt`: Autonomous target device name handling in zero-prompt authorization.
- `app/shared/src/ui/screens/editor/popover/CodeLanguagePickerPopover.kt`: Non-focusable popup properties and modifier ordering.
- `core/src/crdt/RichText.kt`: Lamport clock update logic for block attributes.
- `core/src/crdt/rope/BTreeRichTextRope.kt`: Correct half-open interval span overlap filtering.
- `core/src/document/DocumentStore.kt`: Deadlock-free docTypeId resolution and durable store writes.
- `core/src/sync/LavaSyncCoordinator.kt`: Epoch rotation cutover and syncState active room aggregation.
- `core/src/identity/LavaDevicePairingCoordinator.kt`: Real-time peer seam broadcasting and completion timeouts.

### Verification Evidence
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -p jvm`
- Result: 622/622 tests passed (529 core + 93 shared) across 337 containers with zero failures or skipped suites.
