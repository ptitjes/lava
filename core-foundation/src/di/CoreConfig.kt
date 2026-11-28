package io.github.ptitjes.lava.core.foundation.di

public data class CoreConfig(
    public val storageFlushDelayMs: Long = 100L,
    public val syncDebounceDelayMs: Long = 50L,
    public val allowSelfInvite: Boolean = false,
)
