# 05: Lock-Free AtomicReference State, Idempotent observe* Flows, and Removal of lavaSynchronized

**What to build:** Migrate remaining in-memory shared mutable collections and state flags across `DocumentSequence`, `LavaRoot`, `TreeRepository`, `DocumentRepository`, `AccessRepository`, `SyncRepository`, and `NonClosingSeamView` to `kotlin.concurrent.atomics.AtomicReference` holding immutable collections (`List`, `Set`, `Map`) updated via `.update`, `.updateAndGet`, or `.exchange` (and `MutableStateFlow.update`), while reserving `Mutex` strictly for multi-step `suspend` critical sections. Make `observeTree`, `observeDocument`, and `observeAccessPolicy` idempotent so observing or reading snapshots does not spawn redundant background refresh coroutines on every call, and delete `core/src/util/Synchronized.kt` (`lavaSynchronized`).

**Blocked by:** 03: Single-Thread Dispatcher Confinement for SQLite Projections, 04: Repository-Scoped Durable Mutations and Cohesive Document Range Replacement

**Status:** ready-for-agent

- [ ] Listener and replicator registries in `DocumentSequence`, `LavaRoot`, `TreeRepository`, and `DocumentRepository` use `AtomicReference<List<...>>` / `AtomicReference<Set<...>>` with lock-free `.update { it + listener }` / `.update { it - listener }` and allocation-free `.load()` iteration.
- [ ] Lazy `MutableStateFlow` maps (`treeFlows`, `documentFlows`, `presenceFlows`, `policyFlows`, `docPresenceFlows`), `pinnedNodes`, `localCarets`, `documentSpans`, and `boundSessionFlows` use `AtomicReference<Map<...>>` / `AtomicReference<Set<...>>` and all `MutableStateFlow` mutations use `.update { ... }`.
- [ ] `NonClosingSeamView` encapsulates its generation channel and active flag in an immutable state holder inside an `AtomicReference`, eliminating `lavaSynchronized`.
- [ ] Multi-step `suspend` critical sections in `SyncRepository` (`activeRooms`, `roomJobs`) and `DocumentSessionManager` (`sessions`, `evictionJobs`) guard state transitions via `Mutex` or `AtomicReference` without unprotected concurrent map access.
- [ ] `TreeRepository.observeTree(rootId)`, `DocumentRepository.observeDocument(rootId, docId)`, and `AccessRepository.observeAccessPolicy(rootId)` initialize their `StateFlow` once per key without launching a redundant refresh coroutine on subsequent calls, and internal snapshot callers read current state without triggering background launches.
- [ ] `core/src/util/Synchronized.kt` (`lavaSynchronized`) has zero remaining usages across the codebase and is removed.
- [ ] All multiplatform unit and integration tests pass via `./kotlin test`.
