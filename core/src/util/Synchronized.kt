package io.github.ptitjes.lava.core.util

internal expect inline fun <R> lavaSynchronized(lock: Any, block: () -> R): R
