package io.github.ptitjes.lava

import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.window.ComposeUIViewController
import com.slack.circuit.runtime.screen.Screen
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.ui.App
import io.github.ptitjes.lava.ui.di.AppGraph
import io.github.ptitjes.lava.ui.di.IosAppGraphs
import io.github.ptitjes.lava.ui.resolveInitialScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private val iosLifecycleScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

fun ViewController() = ComposeUIViewController {
    val launchState by
        produceState<Triple<CoreGraph, AppGraph, Screen>?>(initialValue = null) {
            val (coreGraph, appGraph) = IosAppGraphs.create()
            val initialScreen =
                resolveInitialScreen(coreGraph = coreGraph, appGraph = appGraph)
            value = Triple(coreGraph, appGraph, initialScreen)
            awaitDispose {
                appGraph.close()
                iosLifecycleScope.launch {
                    coreGraph.close()
                }
            }
        }
    val ready = launchState
    if (ready != null) {
        App(circuit = ready.second.circuit, initialScreen = ready.third)
    }
}
