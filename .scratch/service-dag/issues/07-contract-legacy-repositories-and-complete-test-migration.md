# 07: Contract Legacy Repository Shims and Complete Test Suite Migration

**What to build:** Remove all deprecated `*Repository` interfaces/implementations, `DocumentSessionManager`, and mutable `var syncRepository` back-references across `core` and `app`, and finish migrating every remaining unit, convergence, and UI test suite to exercise the `Domain Store`, `Replication Service`, and `Coordinator` DAG directly.

**Blocked by:** 06: SyncCoordinator, Parallel-Weave Epoch Rotation, DevicePairingCoordinator, and NetworkDiagnosticsService

**Status:** ready-for-agent

- [ ] Legacy `SyncRepository`, `DocumentRepository`, `TreeRepository`, `AccessRepository`, `IdentityRepository`, `SearchRepository`, and `DocumentSessionManager` declarations and all post-construction mutable `syncRepository` properties are removed from `core` and `app`.
- [ ] All `core` and `app/shared` test suites instantiate and verify the single-responsibility `Domain Store`s, `Replication Service`s, and `Coordinator`s directly without legacy shims.
- [ ] Full multiplatform build and test suites (`TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test`) pass with zero cyclic dependencies in the Metro DI graph.
