# 06: Dissolve LavaEngine, Rewire AppGraph, and Migrate Test Suites to Domain Repository Seams

**What to build:** Complete the expand-contract refactoring by deleting `LavaEngine` completely, wiring the multiplatform dependency injection graph (`AppGraph` across Desktop JVM, Android, iOS, and Web `wasmJs`) directly from Category 2 infrastructure seams (**Durable Store**, SQLite driver, and `Loom`) into the deep **Domain Repositories**, and migrating all `core` and `app/shared` tests to exercise behaviour exclusively through the **Domain Repository** interfaces and **Document Session** via a lightweight `TestLavaWorkspace` composition helper.

**Blocked by:** 05: Reactive Sync Room Channel Multiplexing in SyncRepository

**Status:** ready-for-agent

- [ ] `LavaEngine` is completely removed from `core`, leaving zero references in production or test source sets.
- [ ] `AppGraph` (and platform graph bindings across JVM, Android, iOS, and `wasmJs`) wires `DurableStore`, `SqlDriver`, and `Loom` directly into `TreeRepository`, `DocumentRepository`, `DocumentSessionManager`, `AccessRepository`, `SearchRepository`, `SyncRepository`, and `IdentityRepository` as `@SingleIn(AppScope::class)` providers forming a clean DAG.
- [ ] A lightweight `TestLavaWorkspace` test helper in `core` wires the **Domain Repositories** and `DocumentSessionManager` over `InMemoryDurableStore`, in-memory SQLite `SqlDriver`, and `InMemoryMeshLoom` for multi-repository integration tests.
- [ ] All `core` and `app/shared` test suites are migrated off `LavaEngine` to test exclusively through the **Domain Repository** interfaces and **Document Session**, and the full multiplatform verification suite (`./kotlin test`) passes without regressions.
