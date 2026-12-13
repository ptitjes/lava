# Coroutines & Structured Concurrency

Invariants for `CoroutineScope` and `CoroutineDispatcher` injection, main-safe `suspend` boundaries, non-cancellable Domain Store mutations, cooperative cancellation, and resource teardown across `core` and `app`.

## 1. Injected Dispatchers & Structured Scopes

- **Constructor-Injected Dispatchers**: Inject `CoroutineDispatcher` via `@Inject` constructors (`AppScope`) so tests can supply `StandardTestDispatcher`.
- **Store-Owned Scope**: `@SingleIn(AppScope::class)` Domain Stores (`*Store`) that implement `AutoCloseable` own a local `private val scope = CoroutineScope(SupervisorJob() + dispatcher)` constructed from their injected dispatcher, cancelling `scope.cancel()` in `close()`.
- **Undispatched Collection on Scope Dispatcher**: Subscribe to `SharedFlow`s before the first suspension point with `scope.launch(start = CoroutineStart.UNDISPATCHED)` so continuations resume on the scope's configured dispatcher rather than `Dispatchers.Unconfined`.

---

## 2. Main-Safety & Dispatcher Selection

Every `suspend` function must be **main-safe**:

- **Disk & Network I/O (`ioDispatcher`)**: Wrap blocking file system (`FileSystemDurableStore`) and socket operations in `withContext(ioDispatcher)` at the storage or transport boundary.
- **Thread-Unsafe External Resources (Single-Thread Dispatcher)**: Confine non-thread-safe stateful resources such as SQLite `SqlDriver` connections (`TreeProjection`, `FTS5SearchProjection`, `QuadStoreProjection`) to a dedicated single-thread `CoroutineDispatcher` (`Dispatchers.IO.limitedParallelism(1)` or a single-thread executor dispatcher) rather than locking with `lavaSynchronized`.
- **CPU-Bound CRDT & Crypto Work (`defaultDispatcher`)**: Run `Fugue` / `RichTextCrdt` merges, causal compaction, Markdown-LD parsing, and Ed25519/P-256 cryptography inside `withContext(defaultDispatcher)`.
- **Asynchronous Graph Bootstrap**: Run startup key generation and `ProjectionPipeline.catchUp()` asynchronously on the application scope rather than blocking the UI thread with `runBlocking` during `AppGraph` creation.
- **No `runBlocking` or `runBlockingPlatform` Shims in Common Code**: Never introduce `expect fun runBlockingPlatform` or any fake/no-op `runBlocking` shim for common multiplatform code. WasmJS is single-threaded and cannot block; a no-op `Unit as T` shim silently breaks WasmJS with `ClassCastException` at runtime. Instead:
  - Keep suspending initialization (`RevocationList.open`, `LavaDatabase.open`, etc.) outside synchronous DI graph factories and pass the opened instance into `CoreGraph.Factory.create(...)`.
  - Keep cryptographic and I/O operations `suspend` (e.g., `DidKey.toReplicaId()`, `DeviceIdentity(deviceKey)`) rather than blocking or rolling custom crypto.
  - In TestBalloon suites, use `testFixture { ... } closeWith { close() }` with a `suspend fun close()` instead of implementing synchronous `AutoCloseable.close()`.

---

## 3. Domain Store Scope for Durable Mutations

Circuit presenters run user actions on `rememberStableCoroutineScope()`, which cancels as soon as the screen leaves composition. Multi-step Domain Store mutations must outlive UI navigation without leaving half-persisted state:

- **Cohesive Store Operations**: Expose single atomic store methods for logical edits (e.g., `replaceRange` rather than sequential `deleteText` + `insertText` calls from a presenter).
- **Mutate on Store `scope`**: Execute multi-step durable mutations (`createRoot`, `moveNodeAcrossRoots`, `revokeAccess`, `hostSharedRoot`, `joinSharedRoot`, `importDelegatedIdentity`) on the store's own `scope` (`scope.async { ... }.await()`, `scope.launch { ... }.join()`, or `withContext(scope.coroutineContext)`). The caller awaits completion while active, and the mutation finishes atomically on the store's `scope` if the UI scope cancels:

```kotlin
override suspend fun revokeAccess(rootId: String, targetPeerId: String): Unit =
    scope.async {
        // 1. Persist ratcheted content key
        // 2. Persist updated AccessPolicyCrdt
        // 3. Rotate shared root epoch in SharedRootReplicationService
    }.await()
```

- **Delineate Business Mutations vs. Atomic Bootstrapping**: Ongoing Domain Store business operations (such as editing documents, moving nodes, or changing permissions) should run on the store's `scope` rather than `NonCancellable`, so that component teardown or `close()` can cancel work. Conversely, atomic startup and workspace bootstrapping procedures—such as initializing an unseeded default `Root`, welcome `DocRef`, or database tables during app/screen launch (e.g., `DefaultWorkspaceBootstrapper`)—must run under `withContext(NonCancellable)` so that early UI unmounts or navigation cannot cancel the sequence midway and leave partial or corrupted state. Reserve `withContext(NonCancellable)` outside of startup strictly for suspending `finally` cleanup (see Section 5).

---

## 4. Cooperative Cancellation

`CancellationException` is the control-flow signal for structured concurrency. Every catch site around a `suspend` call must propagate it:

- **Rethrow `CancellationException` First**: In `try / catch` blocks around suspending calls (presenter actions, retry loops, transport frames, pairing handshakes), rethrow `CancellationException` before handling domain exceptions:

```kotlin
try {
    sharedRootReplicationService.joinSharedRoot(inviteTicket)
} catch (c: CancellationException) {
    throw c
} catch (e: Exception) {
    joinRootErrorMessage = e.message ?: "Failed to join root"
}
```

- **Cancellable `Result` Capture (`runSuspendCatching`)**: Wrap suspending `Result<T>` boundaries (`awaitCompletion`, `ProjectionPipeline` handlers, replicator broadcasts) with `runSuspendCatching` (`core-foundation/src/util/Coroutines.kt`, package `io.github.ptitjes.lava.core.foundation.util`), which rethrows `CancellationException` and catches `Exception` (leaving fatal `Error` subclasses uncaught):

```kotlin
public inline fun <R> runSuspendCatching(block: () -> R): Result<R> = try {
    Result.success(block())
} catch (c: CancellationException) {
    throw c
} catch (e: Exception) {
    Result.failure(e)
}
```

- **Cooperative Retry Loops**: Guard polling and retry loops with `while (isActive && ...)` and catch `Exception` (rethrowing `CancellationException`) rather than `Throwable`.

---

## 5. Non-Cancellable Teardown & Close Ordering

- **Suspending Cleanup in `finally`**: Wrap suspending teardown calls (`room.leave()`, `seam.close()`, `advertiser.unregister()`, final session flushes) in `withContext(NonCancellable)` inside `finally` blocks.
- **Dispose Children Before `scope.cancel()`**: In `close()` methods (`DocumentSessionManager.close()`, `MdnsWebSocketMeshSeam.close()`), flush or dispose child sessions and unregister listeners *before* cancelling the owning `CoroutineScope`.

---

## 6. Reactive Flows & Shared State

- **Idempotent `observe*` & Snapshot Readers**: Initialize `StateFlow`s in `observeTree`, `observeDocument`, and `observePolicy` once per key without spawning a refresh coroutine on every call, and use dedicated snapshot methods when only reading current state.
- **Atomics over Immutable State**: Store pure in-memory shared state (listener lists, lazy `MutableStateFlow` registries, pinned node sets, pending debounce batches) as immutable collections inside `kotlin.concurrent.atomics.AtomicReference` (mutated via `.update { ... }`, `.updateAndGet { ... }`, or `.exchange(...)`) and update `MutableStateFlow` values via `.update { ... }`.
- **`Mutex` Only for Multi-Step `suspend` Critical Sections**: Reserve `Mutex` strictly for serializing multi-step operations that suspend across I/O or network boundaries (e.g., read-modify-persist on `DurableStore`, session acquisition/eviction, room lifecycle transitions).
