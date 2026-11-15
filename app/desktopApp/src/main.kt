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
    val graph = remember { JvmAppGraphs.create(args = args) }
    val scope = rememberCoroutineScope()
    Window(
        onCloseRequest = {
            scope.launch {
                graph.close()
                exitApplication()
            }
        },
        title = "lava",
    ) {
        DisposableEffect(graph) {
            onDispose {
                scope.launch {
                    graph.close()
                }
            }
        }
        App(graph = graph)
    }
}
