package io.github.ptitjes.lava.core.foundation.util

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

public expect fun <T> runBlockingPlatform(
    dispatcher: CoroutineDispatcher,
    block: suspend CoroutineScope.() -> T,
): T
