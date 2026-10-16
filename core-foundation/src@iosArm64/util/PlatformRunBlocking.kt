package io.github.ptitjes.lava.core.foundation.util

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking

public actual fun <T> runBlockingPlatform(
    dispatcher: CoroutineDispatcher,
    block: suspend CoroutineScope.() -> T,
): T = runBlocking(dispatcher, block)
