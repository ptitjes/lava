package io.github.ptitjes.lava

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.nucleusframework.application.nucleusApplication
import io.github.ptitjes.lava.ui.di.JvmAppGraphs
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

fun main(args: Array<String>) {
    val activeGraphsRef =
        AtomicReference<
            Pair<
                io.github.ptitjes.lava.core.runtime.CoreGraph,
                io.github.ptitjes.lava.ui.di.AppGraph,
            >?,
        >(
            null,
        )
    val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val focusTriggerRef = AtomicReference<(() -> Unit)?>(null)

    val multipleInstances = "--multiple-instances" in args

    nucleusApplication(
        args = args,
        enableSingleInstance = !multipleInstances,
    ) {
        val (coreGraph, appGraph) =
            remember {
                val (core, app) = JvmAppGraphs.create(args = args)
                activeGraphsRef.set(core to app)
                core to app
            }
        var focusTrigger by remember { mutableIntStateOf(0) }
        focusTriggerRef.set { focusTrigger++ }

        val scope = rememberCoroutineScope()
        DisposableEffect(coreGraph, appGraph) {
            onDispose {
                focusTriggerRef.set(null)
                activeGraphsRef.set(null)
                scope.launch {
                    appGraph.workbenchWindowCoordinator.flush()
                    appGraph.close()
                    coreGraph.close()
                }
            }
        }

        LavaDesktopApp(
            args = args,
            coreGraph = coreGraph,
            appGraph = appGraph,
            focusTrigger = focusTrigger,
            onExit = {
                scope.launch {
                    appGraph.workbenchWindowCoordinator.flush()
                    appGraph.close()
                    coreGraph.close()
                    exitApplication()
                }
            },
        )
    }
}
