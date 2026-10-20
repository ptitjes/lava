package io.github.ptitjes.lava

import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import io.github.ptitjes.lava.di.WasmJsAppGraphs

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    ComposeViewport {
        val graph = remember { WasmJsAppGraphs.create() }
        App(graph = graph)
    }
}
