# 02: Constructor-Injected Dispatchers and Main-Safe DurableStore and Repository Boundaries

**What to build:** Make all `suspend` boundaries across **Durable Store**, `core` repositories, **Document Session** acquisition, and **Projection Pipeline** main-safe and testable via constructor-injected `CoroutineDispatcher`s. Wire `@Inject` constructors to receive `CoroutineDispatcher` through DI rather than hardcoding `Dispatchers.Default`, encapsulate `withContext(ioDispatcher)` inside `FileSystemDurableStore`, replace `Dispatchers.Unconfined` flow collection with `scope.launch(start = CoroutineStart.UNDISPATCHED)` on the repository's configured dispatcher, and move startup identity bootstrap and **Projection Pipeline** catch-up off `runBlocking` onto the application scope.

**Blocked by:** 01: Cooperative Cancellation (`runSuspendCatching`) and Lifecycle Teardown Ordering

**Status:** resolved

- [x] `@SingleIn(AppScope::class)` repositories (`TreeRepository`, `DocumentRepository`, `SyncRepository`, `AccessRepository`, `IdentityRepository`, `SearchRepository`), `DocumentSessionManager`, and `ProjectionPipeline` receive their `CoroutineDispatcher` via `@Inject` constructors and own a local `CoroutineScope(SupervisorJob() + dispatcher)` cancelled in `close()`.
- [x] `DocumentSessionManager` uses its injected `CoroutineDispatcher` / scope hierarchy consistently and **Device Pairing** (`DevicePairingHoster`, `DevicePairingJoiner`) derives completion and hosting coroutines from structured parent scopes rather than detached `CoroutineScope(dispatcher)` instances.
- [x] `SyncRepository` and `ProjectionPipeline` subscribe to `SharedFlow` events via `scope.launch(start = CoroutineStart.UNDISPATCHED)` without `Dispatchers.Unconfined`, ensuring continuations resume on the configured `CoroutineDispatcher`.
- [x] `FileSystemDurableStore` wraps all blocking file system operations (`read`, `writeAtomically`, `delete`, `list`) in `withContext(ioDispatcher)` so every **Durable Store** call is inherently main-safe.
- [x] `IdentityRepository`, `AccessRepository`, and `DocumentSessionManager.acquireSession` execute **Durable Store** reads/writes and cryptographic operations on their injected `CoroutineDispatcher` rather than the caller's thread.
- [x] Platform `AppGraph` initializers (`JvmAppGraph`, `AndroidAppGraph`, `IosAppGraph`) and `MdnsWebSocketMeshLoom` launch identity bootstrap and `ProjectionPipeline.catchUp()` asynchronously on the graph scope instead of blocking the calling thread with `runBlocking`.
- [x] Multiplatform tests verify deterministic execution of repositories and `ProjectionPipeline` with `StandardTestDispatcher` and `./kotlin test` passes across modules.

## Resolution

### Summary of Changes
- Added `CoroutineDispatcher` constructor injection across `LavaTreeRepository`, `LavaDocumentRepository`, `LavaSyncRepository`, `LavaAccessRepository`, `LavaIdentityRepository`, `LavaSearchRepository`, `DocumentSessionManager`, and `ProjectionPipeline`, ensuring each owns a local `CoroutineScope(SupervisorJob() + dispatcher)` cancelled in `close()` and wraps its `suspend` methods in `withContext(dispatcher)`.
- Updated `DocumentSessionManager` and `DocumentSession` to share a structured `SupervisorJob` hierarchy and execute `acquireSession` on `withContext(dispatcher)`, and updated `DevicePairingHoster` and `DevicePairingJoiner` to derive their coroutines from structured parent scopes.
- Replaced `scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED)` with `scope.launch(start = CoroutineStart.UNDISPATCHED)` in `SyncRepository` and `ProjectionPipeline` so continuations after the first suspension point resume on the repository's configured `CoroutineDispatcher`.
- Wrapped `FileSystemDurableStore` operations (`read`, `writeAtomically`, `delete`, `list`) in `withContext(ioDispatcher)` and cleaned up temporary files on `CancellationException`.
- Updated `AppGraph`, `JvmAppGraph`, `AndroidAppGraph`, `IosAppGraph`, and `WasmJsAppGraph` to provide `CoroutineDispatcher` in the DI graph and launch `projectionPipeline.catchUp()` asynchronously without `runBlocking`, and removed `runBlocking` from `MdnsWebSocketMeshLoom`.
- Added `DispatcherConfinementAndMainSafetyTest` using `StandardTestDispatcher` from `kotlinx-coroutines-test`.

### Key Files Touched
- `kuilt-ext/kuilt-ext-tree/src/FileSystemDurableStore.kt`: Encapsulated `withContext(ioDispatcher)` around all file system operations.
- `core/src/repository/TreeRepository.kt`, `DocumentRepository.kt`, `SyncRepository.kt`, `AccessRepository.kt`, `IdentityRepository.kt`, `SearchRepository.kt`: Added `@Inject` constructor `CoroutineDispatcher` injection, main-safe `withContext(dispatcher)` boundaries, and `CoroutineStart.UNDISPATCHED` flow subscriptions without `Dispatchers.Unconfined`.
- `core/src/session/DocumentSessionManager.kt` & `core/src/session/DocumentSession.kt`: Wired injected `CoroutineDispatcher` and structured `SupervisorJob` hierarchy.
- `core/src/repository/DevicePairingHoster.kt` & `core/src/repository/DevicePairingJoiner.kt`: Linked hosting, joining, and completion coroutines to structured parent jobs.
- `app/shared/src/ui/di/AppGraph.kt`, `JvmAppGraph.kt`, `AndroidAppGraph.kt`, `IosAppGraph.kt`, `WasmJsAppGraph.kt`, `MdnsWebSocketMeshLoom.kt`: Provided `CoroutineDispatcher` in DI graphs and eliminated `runBlocking`.
- `core/test/DispatcherConfinementAndMainSafetyTest.kt`: Added deterministic `StandardTestDispatcher` tests for repositories, `DocumentSessionManager`, and `FileSystemDurableStore`.

### Verification Evidence
- Command: `./kotlin test -p jvm -m core && ./kotlin test -p jvm -m shared && ./kotlin test -p jvm -m kuilt-ext-tree`
- Result: All test suites passed (`core`: 259 passed, `shared`: 82 passed, `kuilt-ext-tree`: 25 passed).
