package io.github.ptitjes.lava

import androidx.compose.runtime.remember
import androidx.compose.ui.window.ComposeUIViewController
import io.github.ptitjes.lava.ui.App
import io.github.ptitjes.lava.ui.di.IosAppGraphs

fun ViewController() = ComposeUIViewController {
    val graph = remember { IosAppGraphs.create() }
    App(graph = graph)
}
