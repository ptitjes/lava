package io.github.ptitjes.lava

import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import dev.nucleusframework.application.nucleusApplication
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.ui.di.AppGraph
import io.github.ptitjes.lava.ui.di.JvmAppGraphs
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class DesktopGraphHandle(
    val coreGraph: CoreGraph,
    val appGraph: AppGraph,
) {
    private val closeStarted = AtomicBoolean(false)
    private val closeDone = CompletableDeferred<Unit>()

    suspend fun closeOnce() {
        if (closeStarted.compareAndSet(false, true)) {
            withContext(NonCancellable) {
                try {
                    try {
                        appGraph.workbenchWindowCoordinator.flush()
                    } finally {
                        try {
                            appGraph.close()
                        } finally {
                            coreGraph.close()
                        }
                    }
                } finally {
                    closeDone.complete(Unit)
                }
            }
        } else {
            closeDone.await()
        }
    }
}

fun main(args: Array<String>) {
    val lifecycleScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val multipleInstances = "--multiple-instances" in args

    nucleusApplication(
        args = args,
        enableSingleInstance = !multipleInstances,
    ) {
        val handle by
            produceState<DesktopGraphHandle?>(initialValue = null) {
                val (coreGraph, appGraph) = JvmAppGraphs.create(args = args)
                val created = DesktopGraphHandle(coreGraph = coreGraph, appGraph = appGraph)
                value = created
                awaitDispose {
                    lifecycleScope.launch {
                        created.closeOnce()
                    }
                }
            }

        val activeHandle = handle
        if (activeHandle != null) {
            LavaDesktopApp(
                args = args,
                coreGraph = activeHandle.coreGraph,
                appGraph = activeHandle.appGraph,
                focusTrigger = 0,
                onExit = {
                    lifecycleScope.launch {
                        try {
                            activeHandle.closeOnce()
                        } finally {
                            withContext(NonCancellable + Dispatchers.Main) {
                                exitApplication()
                            }
                        }
                    }
                },
            )
        }
    }
}
