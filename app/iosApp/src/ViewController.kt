package io.github.ptitjes.lava

import androidx.compose.runtime.remember
import androidx.compose.ui.window.ComposeUIViewController
import io.github.ptitjes.lava.di.IosAppGraphs
import io.github.ptitjes.lava.ui.OldApp

fun ViewController() = ComposeUIViewController {
    val graph = remember { IosAppGraphs.create() }
    OldApp(graph = graph)
}
