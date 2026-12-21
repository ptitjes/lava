package io.github.ptitjes.lava

import android.app.Application
import com.slack.circuit.runtime.screen.Screen
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.net.hasLocalNetworkPermission
import io.github.ptitjes.lava.ui.di.AndroidAppGraphs
import io.github.ptitjes.lava.ui.di.AppGraph
import io.github.ptitjes.lava.ui.resolveInitialScreen
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LavaApplication : Application() {
    data class LaunchState(
        val coreGraph: CoreGraph,
        val appGraph: AppGraph,
        val initialScreen: Screen,
    )

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val isTerminated = AtomicBoolean(false)
    private val _launchState = MutableStateFlow<LaunchState?>(null)
    private val _localNetworkAccess = MutableStateFlow(false)
    private var bootstrapJob: Job? = null

    val launchState: StateFlow<LaunchState?> = _launchState.asStateFlow()
    val localNetworkAccess: StateFlow<Boolean> = _localNetworkAccess.asStateFlow()

    fun refreshLocalNetworkPermission() {
        _localNetworkAccess.value = hasLocalNetworkPermission(applicationContext)
    }

    override fun onCreate() {
        super.onCreate()
        refreshLocalNetworkPermission()
        bootstrapJob =
            applicationScope.launch {
                val (coreGraph, appGraph) =
                    AndroidAppGraphs.create(
                        context = applicationContext,
                        filesDir = filesDir.absolutePath,
                        localNetworkAccess = localNetworkAccess,
                    )
                if (isTerminated.get()) {
                    appGraph.close()
                    withContext(NonCancellable) {
                        coreGraph.close()
                    }
                    return@launch
                }
                val initialScreen =
                    resolveInitialScreen(coreGraph = coreGraph, appGraph = appGraph)
                _launchState.value = LaunchState(coreGraph, appGraph, initialScreen)
                if (isTerminated.get()) {
                    val active = _launchState.getAndUpdate { null }
                    if (active != null) {
                        active.appGraph.close()
                        withContext(NonCancellable) {
                            active.coreGraph.close()
                        }
                    }
                }
            }
    }

    override fun onTerminate() {
        isTerminated.set(true)
        bootstrapJob?.cancel()
        bootstrapJob = null
        val active = _launchState.getAndUpdate { null }
        if (active != null) {
            active.appGraph.close()
            applicationScope.launch {
                withContext(NonCancellable) {
                    active.coreGraph.close()
                }
                applicationScope.cancel()
            }
        } else {
            applicationScope.cancel()
        }
        super.onTerminate()
    }
}
