# 01: Core Domain Repositories and Circuit Presentation Scaffold

**What to build:** A foundational unidirectional presentation layer that isolates user interface components from low-level CRDT stores, cryptographic signing, and disk I/O. Circuit presenters bind to clean Domain Repositories exposing reactive state flows while dispatching user intents asynchronously off the main UI thread.

**Blocked by:** None (can start immediately)

**Status:** resolved

- [x] Domain Repositories provide read-optimized reactive flows and non-blocking mutation operations for documents, tree hierarchies, identity, search, access control, and network synchronization.
- [x] Presenters communicate with repositories without directly referencing low-level CRDT replication actors or raw storage instances.
- [x] User actions and input intents dispatch asynchronously on background coroutine dispatchers, keeping the main UI thread responsive.
- [x] Circuit screen routing contracts and immutable UI state models provide deterministic state emissions verified via coroutine flow testing.

## Resolution

### Summary of Changes
- Implemented comprehensive Domain Repositories (`DocumentRepository`, `TreeRepository`, `IdentityRepository`, `SearchRepository`, `AccessRepository`, `SyncRepository`) backed by `LavaEngine` and Kuilt extension modules.
- Created reactive Circuit presentation scaffold (`CircuitScreen`, `CircuitUiState`, `CircuitUiEvent`, `Presenter`) with screen presenters for `DocumentEditor`, `TreeNavigator`, `Omnisearch`, `PeerKeyring`, `RootAccessPolicy`, `NetworkDiagnostics`, and `Workbench`.
- Ensured background dispatcher scheduling (`Dispatchers.Default`) for non-blocking UI interactions and deterministic reactive `StateFlow` updates.
- Added comprehensive unit tests and flow verification in `DomainRepositoriesAndCircuitTest`.

### Key Files Touched
- `core/src/repository/DomainModels.kt`: Domain state models and entities.
- `core/src/repository/DocumentRepository.kt`: Reactive document editing, presence, and undo/redo operations.
- `core/src/repository/TreeRepository.kt`: Hierarchical navigation, folder/document creation, moving, renaming, and pinning.
- `core/src/repository/IdentityRepository.kt`: User master keys, device certificate issuance, and pairing payload generation.
- `core/src/repository/SearchRepository.kt`: Full-text search and Linked Data quad store relationship queries.
- `core/src/repository/AccessRepository.kt`: Access policy management, member role assignments, and key epoch ratchets.
- `core/src/repository/SyncRepository.kt`: Peer connection status, metrics, and self-healing projection rebuilding.
- `core/src/circuit/CircuitContracts.kt`: Unidirectional UDF Circuit screen, state, event, and presenter contracts.
- `core/src/circuit/*.kt`: Screen-specific presenters and state models.
- `core/test/DomainRepositoriesAndCircuitTest.kt`: Unit tests verifying reactive repository flows and Circuit presenter emissions.

### Verification Evidence
- Command: `./kotlin test -m core -p jvm`
- Result: 192 passed across all test suites without regressions.
