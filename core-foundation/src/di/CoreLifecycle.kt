package io.github.ptitjes.lava.core.foundation.di

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

@OptIn(ExperimentalAtomicApi::class)
@SingleIn(CoreScope::class)
@Inject
public class CoreLifecycle {
    private val closed = AtomicBoolean(false)
    private val closeables = mutableListOf<suspend () -> Unit>()

    public fun registerCloseable(closeable: suspend () -> Unit) {
        if (!closed.load()) {
            closeables.add(closeable)
        }
    }

    public suspend fun close(block: suspend () -> Unit) {
        if (closed.compareAndSet(expectedValue = false, newValue = true)) {
            for (closeable in closeables.asReversed()) {
                val _ = runSuspendCatching { closeable() }
            }
            block()
        }
    }
}
