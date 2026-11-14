package io.github.ptitjes.lava.core.util

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

internal expect fun <T> runBlockingPlatform(
    dispatcher: CoroutineDispatcher,
    block: suspend CoroutineScope.() -> T,
): T
