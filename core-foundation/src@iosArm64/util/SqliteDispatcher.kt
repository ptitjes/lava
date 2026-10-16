package io.github.ptitjes.lava.core.foundation.util

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

public actual val defaultSqliteDispatcher: CoroutineDispatcher =
    Dispatchers.IO.limitedParallelism(1, "LavaSqlite")
