package io.github.ptitjes.lava.core.foundation.coalescing

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.produce
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive

/** Conflates an upstream flow into a frame-paced stream with a fixed minimum interval. */
@OptIn(ExperimentalCoroutinesApi::class)
public fun <T> Flow<T>.framePaced(frameDurationMs: Long = 16L): Flow<T> = flow {
    coroutineScope {
        val channel =
            produce(capacity = Channel.CONFLATED) {
                collect { send(it) }
            }
        while (isActive) {
            val result = channel.receiveCatching()
            if (result.isClosed) break
            val item = result.getOrNull() ?: break
            emit(item)
            if (frameDurationMs > 0) {
                delay(frameDurationMs)
            }
        }
    }
}

/** Debounces query inputs before executing downstream transformations. */
@OptIn(FlowPreview::class)
public fun <T, R> Flow<T>.debounceQuery(
    debounceMs: Long = 150L,
    transform: suspend (T) -> R,
): Flow<R> {
    return this.debounce(debounceMs).distinctUntilChanged().map { transform(it) }
}
