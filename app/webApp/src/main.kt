package io.github.ptitjes.lava

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import io.github.ptitjes.lava.ui.App
import io.github.ptitjes.lava.ui.di.WasmJsAppGraphs
import io.github.ptitjes.lava.ui.resolveInitialScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    CoroutineScope(Dispatchers.Main).launch {
        val (coreGraph, appGraph) = WasmJsAppGraphs.createDefault()
        val initialScreen =
            resolveInitialScreen(coreGraph = coreGraph, appGraph = appGraph)
        ComposeViewport {
            val scope = rememberCoroutineScope()
            DisposableEffect(coreGraph, appGraph) {
                onDispose {
                    appGraph.close()
                    scope.launch {
                        coreGraph.close()
                    }
                }
            }
            App(circuit = appGraph.circuit, initialScreen = initialScreen)
        }
    }
}
