package io.github.ptitjes.lava

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import io.github.ptitjes.lava.ui.App
import io.github.ptitjes.lava.ui.di.JvmAppGraphs
import kotlinx.coroutines.launch

fun main(args: Array<String>) = application {
    val (coreGraph, appGraph) =
        remember {
            val (core, app) = JvmAppGraphs.create(args = args)
            core.start()
            core to app
        }
    val scope = rememberCoroutineScope()
    Window(
        onCloseRequest = {
            scope.launch {
                appGraph.close()
                coreGraph.close()
                exitApplication()
            }
        },
        title = "lava",
    ) {
        DisposableEffect(coreGraph, appGraph) {
            onDispose {
                scope.launch {
                    appGraph.close()
                    coreGraph.close()
                }
            }
        }
        App(circuit = appGraph.circuit)
    }
}
