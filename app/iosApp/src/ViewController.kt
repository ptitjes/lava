package io.github.ptitjes.lava

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.window.ComposeUIViewController
import io.github.ptitjes.lava.ui.App
import io.github.ptitjes.lava.ui.di.IosAppGraphs
import kotlinx.coroutines.launch

fun ViewController() = ComposeUIViewController {
    val (coreGraph, appGraph) = remember {
        val (core, app) = IosAppGraphs.create()
        core.start()
        core to app
    }
    val scope = rememberCoroutineScope()
    DisposableEffect(coreGraph, appGraph) {
        onDispose {
            appGraph.close()
            scope.launch {
                coreGraph.close()
            }
        }
    }
    App(circuit = appGraph.circuit)
}
