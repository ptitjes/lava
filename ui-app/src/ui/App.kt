package io.github.ptitjes.lava.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.slack.circuit.backstack.rememberSaveableBackStack
import com.slack.circuit.foundation.Circuit
import com.slack.circuit.foundation.CircuitCompositionLocals
import com.slack.circuit.foundation.NavigableCircuitContent
import com.slack.circuit.foundation.rememberCircuitNavigator
import com.slack.circuit.overlay.ContentWithOverlays
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.core.foundation.storage.PrefixedDurableStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.core.settings.ThemeMode
import io.github.ptitjes.lava.net.KtorHubInceptionLookup
import io.github.ptitjes.lava.ui.di.AppGraph
import io.github.ptitjes.lava.ui.identity.onboarding.SplashScreen
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.jetbrains.compose.reload.DevelopmentEntryPoint
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.store.InMemoryDurableStore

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
    val graphsState =
        produceState<Pair<CoreGraph, AppGraph>?>(initialValue = null) {
            val peerId = "peer-preview-1"
            val database = LavaDatabase.open(LavaDatabase.IN_MEMORY_PATH)
            val store = InMemoryDurableStore()
            val deviceKeyStore = InMemoryDeviceKeyStore()
            val personaStore = PersonaStore.open(PrefixedDurableStore(store), deviceKeyStore)
            val personaCache = PersonaCache.inMemory(bound = 1024, keys = deviceKeyStore)
            val coreGraph =
                createGraphFactory<CoreGraph.Factory>()
                    .create(
                        store = store,
                        database = database,
                        peerId = peerId,
                        loom = InMemoryMeshLoom(selfPeerId = PeerId(peerId)),
                        deviceKeyStore = deviceKeyStore,
                        personaStore = personaStore,
                        personaCache = personaCache,
                        dispatcher = Dispatchers.Default,
                        hubInceptionLookup = KtorHubInceptionLookup(),
                    )
            val appGraph = createGraphFactory<AppGraph.Factory>().create(coreGraph = coreGraph)
            coreGraph.start()
            value = coreGraph to appGraph
            awaitDispose {
                appGraph.close()
                CoroutineScope(Dispatchers.Default).launch { coreGraph.close() }
            }
        }
    val graphs = graphsState.value
    if (graphs != null) {
        App(circuit = graphs.second.circuit, modifier = modifier)
    }
}
