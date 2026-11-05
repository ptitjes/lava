package io.github.ptitjes.lava

import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import io.github.ptitjes.lava.ui.App
import io.github.ptitjes.lava.ui.di.WasmJsAppGraphs

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    ComposeViewport {
        val graph = remember { WasmJsAppGraphs.createDefault() }
        App(graph = graph)
    }
}
