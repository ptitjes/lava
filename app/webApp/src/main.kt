package io.github.ptitjes.lava

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import io.github.ptitjes.lava.ui.App
import io.github.ptitjes.lava.ui.di.WasmJsAppGraphs
import kotlinx.coroutines.launch

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    ComposeViewport {
        val (coreGraph, appGraph) = remember {
            val (core, app) = WasmJsAppGraphs.createDefault()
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
}
