package io.github.ptitjes.lava.core.foundation.util

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

public actual fun <T> runBlockingPlatform(
    dispatcher: CoroutineDispatcher,
    block: suspend CoroutineScope.() -> T,
): T {
    @Suppress("UNCHECKED_CAST")
    return Unit as T
}
