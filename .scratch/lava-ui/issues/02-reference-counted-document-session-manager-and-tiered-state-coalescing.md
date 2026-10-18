# 02: Reference-Counted Document Session Manager and Tiered State Coalescing

**What to build:** A centralized document session lifecycle manager that coordinates active document instances across multiple tabs or windows, accompanied by a tiered state ingestion pipeline that conflates high-frequency presence updates to display refresh rates and debounces secondary disk projections.

**Blocked by:** 01: Core Domain Repositories and Circuit Presentation Scaffold

**Status:** resolved

- [x] Multiple tabs or detached windows viewing the same document share a single underlying Document Session without redundant network subscriptions or duplicate CRDT instances.
- [x] Closing the last tab viewing a document initiates a 30-second graceful eviction timer before releasing the session, avoiding reload churn during rapid tab switching.
- [x] Volatile collaborator presence updates are conflated into a 16ms frame-paced flow aligned with 60fps display refresh cycles.
- [x] Secondary SQLite projection queries are debounced to eliminate disk write-lock contention during rapid user input and background replication.

## Resolution

### Summary of Changes
- Implemented `DocumentSession` and `DocumentSessionHandle` encapsulating authoritative CRDT sequences, undo stacks, network replicators, ephemeral presence channels, and reference counting.
- Implemented `DocumentSessionManager` with multi-window/tab session coordination, reference counting, and 30-second graceful eviction timers to prevent reload churn during rapid tab switching.
- Implemented tiered state coalescing via `Flow.framePaced(16L)` conflating volatile collaborator presence to 60fps display refresh cycles, and `Flow.debounceQuery()` debouncing secondary SQLite queries to eliminate disk write-lock contention.
- Integrated `DocumentSessionManager` with `LavaEngine`, `LavaDocumentRepository`, `LavaSearchRepository`, and `PresenceChannel`.
- Authored comprehensive test suites in `core/test/DocumentSessionManagerAndCoalescingTest.kt` verifying all 4 acceptance criteria.

### Key Files Touched
- `core/src/coalescing/StateCoalescing.kt`: Frame-pacing and query debouncing flow operators.
- `core/src/session/DocumentSession.kt`: Reference-counted document session and handle lifecycle.
- `core/src/session/DocumentSessionManager.kt`: Centralized multi-window session coordinator and 30s graceful eviction timer.
- `core/src/repository/DocumentRepository.kt`: Integration with `DocumentSessionManager` and frame-paced presence observation.
- `core/src/repository/SearchRepository.kt`: Debounced reactive query flows for full-text and semantic graph queries.
- `core/src/PresenceChannel.kt`: Frame-paced presence flow exposure.
- `core/src/LavaEngine.kt`: Session manager lifecycle integration.
- `core/test/DocumentSessionManagerAndCoalescingTest.kt`: TestBalloon verification suite.

### Verification Evidence
- Command: `./kotlin test -p jvm`
- Result: All test suites passed successfully with 0 failures across all project modules.
