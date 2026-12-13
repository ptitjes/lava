package io.github.ptitjes.lava

import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.window.ComposeUIViewController
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.ui.App
import io.github.ptitjes.lava.ui.di.AppGraph
import io.github.ptitjes.lava.ui.di.IosAppGraphs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private val iosLifecycleScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

fun ViewController() = ComposeUIViewController {
    val graphs by
        produceState<Pair<CoreGraph, AppGraph>?>(initialValue = null) {
            val (coreGraph, appGraph) = IosAppGraphs.create()
            coreGraph.start()
            value = coreGraph to appGraph
            awaitDispose {
                appGraph.close()
                iosLifecycleScope.launch {
                    coreGraph.close()
                }
            }
        }
    val appGraph = graphs?.second
    if (appGraph != null) {
        App(circuit = appGraph.circuit)
    }
}
