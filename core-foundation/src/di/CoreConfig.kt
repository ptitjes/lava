package io.github.ptitjes.lava.core.foundation.di

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

public object PlatformPriority {
    public const val DESKTOP: Int = 100
    public const val MOBILE: Int = 50
    public const val WEB: Int = 10
    public const val DEFAULT: Int = DESKTOP
}

public data class CoreConfig(
    public val documentEvictionTimeoutMs: Long = 30_000L,
    public val documentDebounceTimeoutMs: Long = 150L,
    public val userId: String? = null,
    public val sqliteDispatcher: CoroutineDispatcher = Dispatchers.Default,
    public val storageFlushDelayMs: Long = 100L,
    public val syncDebounceDelayMs: Long = 50L,
    public val allowSelfInvite: Boolean = false,
    public val electionPriority: Int = PlatformPriority.DEFAULT,
    public val joinAttemptTimeoutMs: Long = 3_000L,
)
