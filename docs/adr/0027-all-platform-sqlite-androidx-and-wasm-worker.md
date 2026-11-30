# 27. All-Platform SQLite via AndroidX SQLite, BundledSQLiteDriver, and WasmJS OPFS Worker

Date: 2026-11-29
Status: Accepted
Related: [0005. Local Storage Architecture and Incremental Document Projections](0005-local-storage-and-incremental-projection.md), [0015. Metro DI and Multiplatform App Graph](0015-metro-di-and-multiplatform-app-graph.md), [0026. Multi-Module KMP Architecture](0026-multi-module-kmp-architecture.md)
Amends: [0005. Local Storage Architecture and Incremental Document Projections](0005-local-storage-and-incremental-projection.md)

## Context

Under ADR-0005, Lava used SQLDelight's `SqlDriver` interface for local persistence (`lava.db`), but in practice:

1. **No SQLDelight Codegen Used**: The repository contains zero `.sq` files; every storage and projection class (`SqliteDurableStore`, `ProjectionPipeline`, `FTS5SearchProjection`, `QuadStoreProjection`, `TreeProjection`, `ProjectionManager`, `SqliteTreeExpansionStorage`, `SqliteWorkbenchGeometryStorage`) executes handwritten SQL directly through `SqlDriver`.
2. **JVM-Only Wiring & Test Coverage**: Only `JvmAppGraphs` wired a real SQLite driver (`JdbcSqliteDriver` + `sqlite-jdbc`). `AndroidAppGraphs`, `IosAppGraphs`, and `WasmJsAppGraphs` all passed `driver = null`, falling back to `InMemoryDurableStore` with projections disabled, and SQLite tests lived exclusively in `test@jvm`.
3. **Cross-Platform FTS5 & Async Constraints**: Android's framework SQLite omits FTS5 on many API levels, while `wasmJs` requires an asynchronous Web Worker driver (synchronous `.value` cursor access fails on `wasmJs`).
4. **Connection Concurrency Risk**: `SqliteTreeExpansionStorage` and `SqliteWorkbenchGeometryStorage` each created independent single-threaded dispatchers separate from `defaultSqliteDispatcher`, risking concurrent access races on the shared `lava.db` connection.

With `androidx.sqlite:2.7.1`, Jetpack provides first-party KMP SQLite APIs across all five Lava targets (`jvm`, `android`, `iosArm64`, `iosSimulatorArm64`, `wasmJs`), including `sqlite-async` (`suspend` helpers over sync and async drivers), `sqlite-bundled` (`BundledSQLiteDriver` with FTS5 compiled from source), and `sqlite-web` (`WebWorkerSQLiteDriver`).

## Decisions

### 1. Replace SQLDelight with Direct `androidx.sqlite`

Drop all SQLDelight dependencies (`runtime`, `sqlite-driver`, `sqlite-jdbc`) and adopt `androidx.sqlite` (`2.7.1`) directly:
- Common modules (`core-foundation`, `core-tree`, `ui-tree`, `ui-workbench`): `androidx.sqlite:sqlite` and `androidx.sqlite:sqlite-async`.
- Native and JVM targets (`jvm`, `android`, `iosArm64`, `iosSimulatorArm64`): `androidx.sqlite:sqlite-bundled` (`BundledSQLiteDriver`), providing a uniform, up-to-date SQLite engine with FTS5 compiled in across desktop and mobile without requiring an Android `Context` or framework SQLite.
- Web target (`wasmJs`): `androidx.sqlite:sqlite-web` (`WebWorkerSQLiteDriver`).

### 2. Shared `LavaDatabase` Wrapper in `core-foundation`

Introduce `LavaDatabase` in `core-foundation` as the single owner of the `lava.db` `SQLiteConnection` across all core and UI storage consumers:
- **Async Lifecycle**: Opened via `suspend fun LavaDatabase.open(...)` and closed via `AutoCloseable` / `close()`.
- **Serialized Concurrency**: All access goes through a single `Mutex`-serialized gate (`withConnection { ... }` and `transaction { ... }`), dispatching blocking native/JVM I/O onto an I/O dispatcher while staying safe on single-threaded `wasmJs`. Remove per-class `limitedParallelism(1)` dispatchers from UI storage classes.
- **Direct `SQLiteConnection` Surface**: Expose `androidx.sqlite.SQLiteConnection` directly inside `withConnection` and `transaction` blocks (using `androidx.sqlite:sqlite-async`'s `prepare`, `step`, and `executeSQL` helpers) rather than building custom statement/cursor wrappers.
- **Filesystem Operations**: Use `kotlinx-io` (`SystemFileSystem`, `Path`, `SystemTemporaryDirectory`) wherever directory creation, path construction, or file deletion is needed on native/JVM targets.
- **Non-Null `CoreGraph.database`**: Replace nullable `CoreGraph.projectionDriver: SqlDriver?` with non-null `CoreGraph.database: LavaDatabase`. Production graphs wire persistent `lava.db`; test graphs wire an in-memory `LavaDatabase`.

### 3. Production Wiring Across All Four App Graphs

Wire real `LavaDatabase` instances into all four platform app graphs:
- **`JvmAppGraphs`**: `BundledSQLiteDriver` backed by `lava.db` inside the resolved profile directory via `kotlinx-io`.
- **`AndroidAppGraphs`**: `BundledSQLiteDriver` backed by `lava.db` inside `filesDir` via `kotlinx-io`.
- **`IosAppGraphs`**: `BundledSQLiteDriver` backed by `lava.db` inside the iOS app data directory via `kotlinx-io`.
- **`WasmJsAppGraphs`**: `WebWorkerSQLiteDriver` backed by `opfs-sahpool` (`lava.db`). Make `WasmJsAppGraphs.create(...)` a `suspend fun` launched from `app/webApp/src/main.kt` before mounting Compose, allowing `WasmJsAppGraphs` to read the persisted `peerId` from `SqliteDurableStore` cleanly without `runBlocking`.

### 4. Vendored `@sqlite.org/sqlite-wasm` Web Worker in `core-foundation/resources@wasmJs/`

Because Amper serves static resources over HTTP (for both `app/webApp` and browser-based `wasmJs` tests) without a Gradle `kotlinNpmInstall`/webpack pipeline:
- Vendor prebuilt `@sqlite.org/sqlite-wasm` assets (`sqlite3.mjs`, `sqlite3.wasm`) alongside our custom `lava-sqlite-worker.mjs` implementing `WebWorkerSQLiteDriver`'s JSON protocol (`open`, `prepare`, `step`, `close`, plus file unlink for test cleanup) in `core-foundation/resources@wasmJs/`.
- Use the `opfs-sahpool` VFS for persistent named databases so browser persistence works without requiring `Cross-Origin-Opener-Policy` / `Cross-Origin-Embedder-Policy` (`SharedArrayBuffer`) headers, and `:memory:` for ephemeral databases.
- **Single-Tab Assumption (Deferred Multi-Tab Coordination)**: `opfs-sahpool` holds an exclusive lock per origin. Multi-tab coordination (`BroadcastChannel` leader election / proxy) is explicitly deferred; it can be added inside `lava-sqlite-worker.mjs` later without changing any Kotlin API.

### 5. All-Platform SQLite Test Suite

Move SQLite-backed tests (`SqliteDurableStoreTest` in `core-foundation` and all 12 tests in `core-tree`, including `FTS5SearchProjectionTest`, `QuadStoreProjectionTest`, `ProjectionPipelineWatermarkTest`, `ReactiveProjectionPipelineAndSearchRepositoryTest`, and `ProjectionManagerDisasterRecoveryTest`) into common `test/` so they execute on all five targets:
- Provide a multiplatform `TestDatabaseFactory` (`expect`/`actual`) offering:
  - `openInMemoryDatabase()`: `:memory:` on all five targets for fast ephemeral tests.
  - `openTempFileDatabase()`: a temp path in `kotlinx-io` `SystemTemporaryDirectory` on JVM/Android/iOS, and a unique named file in `opfs-sahpool` with worker-side unlink cleanup on `wasmJs`, enabling full close-and-reopen persistence and disaster-recovery verification in browser tests.

## Considered Options

- **Keep SQLDelight via `com.eygraber:sqldelight-androidx-driver`**: Rejected because the repo has no `.sq` files, still requires migrating all call sites to async `.await()`, and would introduce a third-party alpha adapter (`0.5.0-alpha.11`) on top of `androidx.sqlite`.
- **`wa-sqlite` with IndexedDB fallback**: Rejected in favor of the official `@sqlite.org/sqlite-wasm` build with `opfs-sahpool` and built-in FTS5.
- **CDN or external npm script for SQLite WASM assets**: Rejected because vendoring in `resources@wasmJs/` keeps `./kotlin test -p wasmJs` and `app/webApp` completely offline and reproducible with zero Node/npm toolchain prerequisites.
- **Custom Lava statement/cursor wrapper interfaces**: Rejected as unnecessary boilerplate when `androidx.sqlite:sqlite-async` already provides a minimal, uniform `suspend` API across all targets.
- **Nullable `CoreGraph.database: LavaDatabase?`**: Rejected in favor of non-null `LavaDatabase` so consumers never branch on missing persistence/projections and test graphs exercise the real SQLite path via `:memory:`.

## Consequences

- **Positive**: Identical SQLite + FTS5 engine across JVM, Android, and iOS; real persistent SQLite + FTS5 in `app/webApp` without COOP/COEP headers; single serialized connection owner eliminating cross-dispatcher races; full SQLite and disaster-recovery test coverage in common `test/` across all five targets; removal of SQLDelight and `sqlite-jdbc` dependencies.
- **Negative**: Commits ~800KB of vendored `@sqlite.org/sqlite-wasm` assets to `core-foundation/resources@wasmJs/`; opening Lava simultaneously in two browser tabs on the same origin is unsupported until multi-tab OPFS coordination is added to the worker; all `CoreGraph` test setups must provide an in-memory `LavaDatabase` (slightly heavier than `null` for non-storage tests, though `:memory:` open is fast).
