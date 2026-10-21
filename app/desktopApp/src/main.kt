package io.github.ptitjes.lava

import androidx.compose.runtime.remember
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import io.github.ptitjes.lava.di.JvmAppGraphs
import io.github.ptitjes.lava.ui.OldApp

fun main(args: Array<String>) = application {
    val graph = remember { JvmAppGraphs.create(args = args) }
    Window(onCloseRequest = ::exitApplication, title = "lava") {
        OldApp(graph = graph)
    }
}
