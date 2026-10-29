package io.github.ptitjes.lava.core.util

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

internal actual val defaultSqliteDispatcher: CoroutineDispatcher =
    Dispatchers.Default.limitedParallelism(1, "LavaSqlite")
