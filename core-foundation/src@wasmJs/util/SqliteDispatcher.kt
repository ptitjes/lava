package io.github.ptitjes.lava.core.foundation.util

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

public actual val defaultSqliteDispatcher: CoroutineDispatcher =
    Dispatchers.Default.limitedParallelism(1, "LavaSqlite")
