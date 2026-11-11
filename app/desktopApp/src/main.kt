package io.github.ptitjes.lava

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import io.github.ptitjes.lava.ui.App
import io.github.ptitjes.lava.ui.di.JvmAppGraphs

fun main(args: Array<String>) = application {
    val graph = remember { JvmAppGraphs.create(args = args) }
    Window(
        onCloseRequest = {
            graph.close()
            exitApplication()
        },
        title = "lava",
    ) {
        DisposableEffect(graph) {
            onDispose {
                graph.close()
            }
        }
        App(graph = graph)
    }
}
