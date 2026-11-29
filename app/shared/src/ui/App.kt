package io.github.ptitjes.lava.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.slack.circuit.backstack.rememberSaveableBackStack
import com.slack.circuit.foundation.Circuit
import com.slack.circuit.foundation.CircuitCompositionLocals
import com.slack.circuit.foundation.NavigableCircuitContent
import com.slack.circuit.foundation.rememberCircuitNavigator
import com.slack.circuit.overlay.ContentWithOverlays
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.core.settings.ThemeMode
import io.github.ptitjes.lava.ui.di.AppGraph
import io.github.ptitjes.lava.ui.identity.onboarding.SplashScreen
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.jetbrains.compose.reload.DevelopmentEntryPoint
import us.tractat.kuilt.core.PeerId

@Composable
public fun App(
    circuit: Circuit,
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    modifier: Modifier = Modifier,
) {
    LavaTheme(themeMode = themeMode) {
        CircuitCompositionLocals(circuit = circuit) {
            ContentWithOverlays(modifier = modifier) {
                val backStack = rememberSaveableBackStack(root = SplashScreen)
                val navigator = rememberCircuitNavigator(backStack) {}
                NavigableCircuitContent(
                    navigator = navigator,
                    backStack = backStack,
                )
            }
        }
    }
}

@Composable
@Preview
@DevelopmentEntryPoint
public fun AppPreview(
    modifier: Modifier = Modifier,
) {
    val (coreGraph, appGraph) =
        remember {
            val peerId = "peer-preview-1"
            val coreGraph =
                createGraphFactory<CoreGraph.Factory>()
                    .create(
                        store = InMemoryDurableStore(),
                        projectionDriver = null,
                        peerId = peerId,
                        loom = InMemoryMeshLoom(selfPeerId = PeerId(peerId)),
                        dispatcher = Dispatchers.Default,
                    )
            val appGraph = createGraphFactory<AppGraph.Factory>().create(coreGraph = coreGraph)
            coreGraph.start()
            coreGraph to appGraph
        }
    val scope = rememberCoroutineScope()
    DisposableEffect(coreGraph, appGraph) {
        onDispose {
            appGraph.close()
            scope.launch {
                coreGraph.close()
            }
        }
    }
    App(circuit = appGraph.circuit, modifier = modifier)
}
