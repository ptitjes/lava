package io.github.ptitjes.lava.core.util

internal actual inline fun <R> lavaSynchronized(lock: Any, block: () -> R): R = kotlin.synchronized(lock, block)
