package io.github.ptitjes.lava

import android.app.Application
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.ui.di.AndroidAppGraphs
import io.github.ptitjes.lava.ui.di.AppGraph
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
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val isTerminated = AtomicBoolean(false)
    private val _graphs = MutableStateFlow<Pair<CoreGraph, AppGraph>?>(null)
    private var bootstrapJob: Job? = null

    val graphs: StateFlow<Pair<CoreGraph, AppGraph>?> = _graphs.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        bootstrapJob =
            applicationScope.launch {
                val created =
                    AndroidAppGraphs.create(
                        context = applicationContext,
                        filesDir = filesDir.absolutePath,
                    )
                _graphs.value = created
                if (isTerminated.get()) {
                    val active = _graphs.getAndUpdate { null }
                    if (active != null) {
                        val (coreGraph, appGraph) = active
                        appGraph.close()
                        withContext(NonCancellable) {
                            coreGraph.close()
                        }
                    }
                }
            }
    }

    override fun onTerminate() {
        isTerminated.set(true)
        bootstrapJob?.cancel()
        bootstrapJob = null
        val active = _graphs.getAndUpdate { null }
        if (active != null) {
            val (coreGraph, appGraph) = active
            appGraph.close()
            applicationScope.launch {
                withContext(NonCancellable) {
                    coreGraph.close()
                }
                applicationScope.cancel()
            }
        } else {
            applicationScope.cancel()
        }
        super.onTerminate()
    }
}
