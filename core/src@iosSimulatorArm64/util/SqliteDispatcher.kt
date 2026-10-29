package io.github.ptitjes.lava.core.util

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

internal actual val defaultSqliteDispatcher: CoroutineDispatcher =
    Dispatchers.IO.limitedParallelism(1, "LavaSqlite")
