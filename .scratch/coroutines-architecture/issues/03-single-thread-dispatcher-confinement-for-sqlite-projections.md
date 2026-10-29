# 03: Single-Thread Dispatcher Confinement for SQLite Projections

**What to build:** Replace monitor locks (`lavaSynchronized`) around thread-unsafe SQLite `SqlDriver` connections in `TreeProjection`, `FTS5SearchProjection`, and `QuadStoreProjection` with confinement to a dedicated single-thread `CoroutineDispatcher` (`Dispatchers.IO.limitedParallelism(1)` or injected single-thread dispatcher), and convert debounce batch queues (`pendingUpdates`) in `FTS5SearchProjection` and `QuadStoreProjection` to lock-free `AtomicReference` exchanges over immutable maps.

**Blocked by:** 02: Constructor-Injected Dispatchers and Main-Safe DurableStore and Repository Boundaries

**Status:** resolved

- [x] `TreeProjection`, `FTS5SearchProjection`, and `QuadStoreProjection` confine all SQLite `SqlDriver` queries, schema initialization, and transactions to a single-thread `CoroutineDispatcher` (`Dispatchers.IO.limitedParallelism(1)` by default, injectable for tests), removing all `lavaSynchronized(driver)` blocks.
- [x] `FTS5SearchProjection` and `QuadStoreProjection` store `pendingUpdates` in `kotlin.concurrent.atomics.AtomicReference<Map<String, ...>>(emptyMap())` and atomically drain batches in `flushPending()` via `.exchange(emptyMap())` without `lavaSynchronized`.
- [x] `ProjectionPipeline` and `SearchRepository` interact with `TreeProjection`, `FTS5SearchProjection`, and `QuadStoreProjection` through main-safe `suspend` calls confined to the SQLite dispatcher.
- [x] Multiplatform concurrent projection and search tests verify race-free FTS5 indexing, RDF quad queries, and tree projection updates under concurrent document and tree events with `./kotlin test` passing.
