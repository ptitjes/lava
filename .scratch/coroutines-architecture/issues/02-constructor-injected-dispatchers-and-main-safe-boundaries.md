# 02: Constructor-Injected Dispatchers and Main-Safe DurableStore and Repository Boundaries

**What to build:** Make all `suspend` boundaries across **Durable Store**, `core` repositories, **Document Session** acquisition, and **Projection Pipeline** main-safe and testable via constructor-injected `CoroutineDispatcher`s. Wire `@Inject` constructors to receive `CoroutineDispatcher` through DI rather than hardcoding `Dispatchers.Default`, encapsulate `withContext(ioDispatcher)` inside `FileSystemDurableStore`, replace `Dispatchers.Unconfined` flow collection with `scope.launch(start = CoroutineStart.UNDISPATCHED)` on the repository's configured dispatcher, and move startup identity bootstrap and **Projection Pipeline** catch-up off `runBlocking` onto the application scope.

**Blocked by:** 01: Cooperative Cancellation (`runSuspendCatching`) and Lifecycle Teardown Ordering

**Status:** ready-for-agent

- [ ] `@SingleIn(AppScope::class)` repositories (`TreeRepository`, `DocumentRepository`, `SyncRepository`, `AccessRepository`, `IdentityRepository`, `SearchRepository`), `DocumentSessionManager`, and `ProjectionPipeline` receive their `CoroutineDispatcher` via `@Inject` constructors and own a local `CoroutineScope(SupervisorJob() + dispatcher)` cancelled in `close()`.
- [ ] `DocumentSessionManager` uses its injected `CoroutineDispatcher` / scope hierarchy consistently and **Device Pairing** (`DevicePairingHoster`, `DevicePairingJoiner`) derives completion and hosting coroutines from structured parent scopes rather than detached `CoroutineScope(dispatcher)` instances.
- [ ] `SyncRepository` and `ProjectionPipeline` subscribe to `SharedFlow` events via `scope.launch(start = CoroutineStart.UNDISPATCHED)` without `Dispatchers.Unconfined`, ensuring continuations resume on the configured `CoroutineDispatcher`.
- [ ] `FileSystemDurableStore` wraps all blocking file system operations (`read`, `writeAtomically`, `delete`, `list`) in `withContext(ioDispatcher)` so every **Durable Store** call is inherently main-safe.
- [ ] `IdentityRepository`, `AccessRepository`, and `DocumentSessionManager.acquireSession` execute **Durable Store** reads/writes and cryptographic operations on their injected `CoroutineDispatcher` rather than the caller's thread.
- [ ] Platform `AppGraph` initializers (`JvmAppGraph`, `AndroidAppGraph`, `IosAppGraph`) and `MdnsWebSocketMeshLoom` launch identity bootstrap and `ProjectionPipeline.catchUp()` asynchronously on the graph scope instead of blocking the calling thread with `runBlocking`.
- [ ] Multiplatform tests verify deterministic execution of repositories and `ProjectionPipeline` with `StandardTestDispatcher` and `./kotlin test` passes across modules.
