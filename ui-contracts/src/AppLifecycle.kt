package io.github.ptitjes.lava.ui.contracts

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.foundation.storage.DurableStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

@SingleIn(AppScope::class)
@Inject
public class AppBootstrap(
    private val store: DurableStore,
) {
    public suspend fun isFirstLaunch(): Boolean = !IdentityStore.hasPersistedIdentity(store)

    public suspend fun hasPersistedIdentity(): Boolean = IdentityStore.hasPersistedIdentity(store)
}

@OptIn(ExperimentalAtomicApi::class)
@SingleIn(AppScope::class)
@Inject
public class AppLifecycle {
    private val closed = AtomicBoolean(false)
    private val closeables = mutableListOf<() -> Unit>()

    public fun registerCloseable(closeable: () -> Unit) {
        if (!closed.load()) {
            closeables.add(closeable)
        }
    }

    public fun close() {
        if (closed.compareAndSet(expectedValue = false, newValue = true)) {
            for (closeable in closeables.asReversed()) {
                val _ = runCatching { closeable() }
            }
        }
    }
}
