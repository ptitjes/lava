package io.github.ptitjes.lava.core.util

import kotlin.coroutines.cancellation.CancellationException

public inline fun <R> runSuspendCatching(block: () -> R): Result<R> = try {
    Result.success(block())
} catch (c: CancellationException) {
    throw c
} catch (e: Exception) {
    Result.failure(e)
}
