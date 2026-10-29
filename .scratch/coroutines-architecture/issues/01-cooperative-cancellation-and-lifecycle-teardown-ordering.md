# 01: Cooperative Cancellation (`runSuspendCatching`) and Lifecycle Teardown Ordering

**What to build:** Establish cooperative coroutine cancellation and deterministic teardown ordering across **Device Pairing**, **Projection Pipeline**, **Sync Room** replication, **Mesh Loom** transports, **Document Session** management, and Circuit presenters. Introduce `runSuspendCatching` (`io.github.ptitjes.lava.core.util`) that always rethrows `CancellationException` and catches `Exception` (leaving fatal `Error` subclasses uncaught), replace bare `runCatching` and `catch (Exception/Throwable)` blocks around `suspend` calls, and ensure `close()` methods dispose child sessions and unregister network advertisers before cancelling their owning `CoroutineScope`.

```kotlin
package io.github.ptitjes.lava.core.util

import kotlin.coroutines.cancellation.CancellationException

public inline fun <R> runSuspendCatching(block: () -> R): Result<R> = try {
    Result.success(block())
} catch (c: CancellationException) {
    throw c
} catch (e: Exception) {
    Result.failure(e)
}
```

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] `runSuspendCatching` is defined in `core` (`io.github.ptitjes.lava.core.util`) and rethrows `CancellationException` while catching `Exception` into `Result.failure`, leaving `Error` subclasses (`AssertionError`, `OutOfMemoryError`, etc.) uncaught.
- [ ] All `runCatching` calls wrapping `suspend` boundaries in **Device Pairing** (`awaitCompletion`), **Projection Pipeline** event handlers, **Sync Room** / replicator broadcasts, and **Seam** teardown are replaced with `runSuspendCatching`.
- [ ] `try / catch` blocks around `suspend` calls in Circuit presenters (`TreeNavigatorPresenter`, `NetworkDiagnosticsPresenter`) and transport retry loops (`MdnsWebSocketMeshSeam.connectToPeer`) rethrow `CancellationException` before handling `Exception` and check `isActive` in retry loops.
- [ ] `DocumentSessionManager.close()` disposes active **Document Session** instances (flushing pending state) before cancelling `managerScope`, and `MdnsWebSocketMeshSeam.close()` unregisters the mDNS advertiser using `withContext(NonCancellable)` before cancelling its `scope`.
- [ ] Multiplatform tests verify that cancelling `awaitCompletion` or presenter actions propagates `CancellationException`, `Error` subclasses are not swallowed by `runSuspendCatching`, and closing `DocumentSessionManager` flushes and disposes open **Document Session** instances with `./kotlin test` passing.
