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

**Status:** resolved

- [x] `runSuspendCatching` is defined in `core` (`io.github.ptitjes.lava.core.util`) and rethrows `CancellationException` while catching `Exception` into `Result.failure`, leaving `Error` subclasses (`AssertionError`, `OutOfMemoryError`, etc.) uncaught.
- [x] All `runCatching` calls wrapping `suspend` boundaries in **Device Pairing** (`awaitCompletion`), **Projection Pipeline** event handlers, **Sync Room** / replicator broadcasts, and **Seam** teardown are replaced with `runSuspendCatching`.
- [x] `try / catch` blocks around `suspend` calls in Circuit presenters (`TreeNavigatorPresenter`, `NetworkDiagnosticsPresenter`) and transport retry loops (`MdnsWebSocketMeshSeam.connectToPeer`) rethrow `CancellationException` before handling `Exception` and check `isActive` in retry loops.
- [x] `DocumentSessionManager.close()` disposes active **Document Session** instances (flushing pending state) before cancelling `managerScope`, and `MdnsWebSocketMeshSeam.close()` unregisters the mDNS advertiser using `withContext(NonCancellable)` before cancelling its `scope`.
- [x] Multiplatform tests verify that cancelling `awaitCompletion` or presenter actions propagates `CancellationException`, `Error` subclasses are not swallowed by `runSuspendCatching`, and closing `DocumentSessionManager` flushes and disposes open **Document Session** instances with `./kotlin test` passing.

## Resolution

### Summary of Changes
- Defined `runSuspendCatching` in `core/src/util/Coroutines.kt` (`io.github.ptitjes.lava.core.util`) to rethrow `CancellationException`, capture `Exception` into `Result.failure`, and leave fatal `Error` subclasses uncaught.
- Replaced bare `runCatching` calls around suspending boundaries across `DevicePairingHoster`, `DevicePairingJoiner`, `ProjectionPipeline`, `SyncRepository`, `DocumentRepository`, `IdentityRepository`, `PresenceChannel`, and `MdnsWebSocketMeshLoom` with `runSuspendCatching`.
- Updated `try / catch` blocks in `NetworkDiagnosticsPresenter`, `TreeNavigatorPresenter`, `BlockViews`, and `MdnsWebSocketMeshSeam` to rethrow `CancellationException` and check `isActive` in retry loops.
- Ordered `DocumentSessionManager.close()` to flush and dispose active `DocumentSession` instances before cancelling `managerScope`, and updated `MdnsWebSocketMeshSeam.close()` to unregister the mDNS advertiser inside `withContext(NonCancellable + Dispatchers.IO)` before cancelling its `scope`.
- Added unit and presenter tests in `CooperativeCancellationTest` and `NetworkDiagnosticsCircuitTest`.

### Key Files Touched
- `core/src/util/Coroutines.kt`: Added `runSuspendCatching`.
- `core/src/repository/DevicePairingHoster.kt` & `core/src/repository/DevicePairingJoiner.kt`: Propagated caller `CancellationException` in `awaitCompletion` and wrapped `seam.close()` in `withContext(NonCancellable)`.
- `core/src/repository/ProjectionPipeline.kt` & `core/src/repository/SyncRepository.kt`: Replaced `runCatching` around suspending handlers, replicator broadcasts, and room teardown with `runSuspendCatching`.
- `core/src/session/DocumentSessionManager.kt` & `core/src/session/DocumentSession.kt`: Flushed and disposed active sessions prior to scope cancellation in `close()`.
- `app/shared/src@jvm/net/MdnsWebSocketMeshLoom.kt`: Checked `isActive`, rethrew `CancellationException`, and unregistered the mDNS advertiser in `withContext(NonCancellable)` before cancelling `scope`.
- `app/shared/src/ui/screens/diagnostics/NetworkDiagnosticsPresenter.kt` & `app/shared/src/ui/screens/tree/TreeNavigatorPresenter.kt`: Rethrew `CancellationException` in presenter action `try / catch` blocks.
- `core/test/CooperativeCancellationTest.kt` & `app/shared/test/ui/screens/diagnostics/NetworkDiagnosticsCircuitTest.kt`: Added verification tests for `runSuspendCatching`, pairing cancellation, presenter cancellation, and `DocumentSessionManager.close()`.

### Verification Evidence
- Command: `./kotlin test -p jvm -m core` & `./kotlin test -p jvm -m shared`
- Result: All test suites passed without regressions.
