package io.github.ptitjes.lava.core.util

internal actual inline fun <R> lavaSynchronized(lock: Any, block: () -> R): R = block()
