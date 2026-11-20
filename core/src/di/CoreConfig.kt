package io.github.ptitjes.lava.core.di

import io.github.ptitjes.lava.core.document.LavaDocumentStore
import io.github.ptitjes.lava.core.util.defaultSqliteDispatcher
import kotlinx.coroutines.CoroutineDispatcher

/** Runtime configuration for [CoreGraph] with production defaults. */
public data class CoreConfig(
    public val documentEvictionTimeoutMs: Long = LavaDocumentStore.DEFAULT_EVICTION_TIMEOUT_MS,
    public val documentDebounceTimeoutMs: Long = LavaDocumentStore.DEFAULT_DEBOUNCE_TIMEOUT_MS,
    public val userId: String? = null,
    public val sqliteDispatcher: CoroutineDispatcher = defaultSqliteDispatcher,
)
