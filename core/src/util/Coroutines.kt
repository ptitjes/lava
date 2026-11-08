package io.github.ptitjes.lava.core.util

import kotlinx.coroutines.CoroutineDispatcher
import kotlin.coroutines.cancellation.CancellationException

internal expect val defaultSqliteDispatcher: CoroutineDispatcher

@Suppress("TooGenericExceptionCaught")
public inline fun <R> runSuspendCatching(block: () -> R): Result<R> = try {
    Result.success(block())
} catch (c: CancellationException) {
    throw c
} catch (e: Exception) {
    Result.failure(e)
}
