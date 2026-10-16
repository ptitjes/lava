package io.github.ptitjes.lava.ui.utils

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import com.slack.circuit.retained.rememberRetained
import kotlinx.coroutines.CoroutineScope

@Composable
public inline fun <T : Any> retain(crossinline init: () -> T): T = rememberRetained { init() }

@Composable
public inline fun <T : Any> retain(key: String, crossinline init: () -> T): T =
    rememberRetained(key) { init() }

@Composable
public inline fun <T : Any> retain(vararg keys: Any?, crossinline init: () -> T): T =
    rememberRetained(*keys) { init() }

@Composable public fun rememberStableCoroutineScope(): CoroutineScope = rememberCoroutineScope()
