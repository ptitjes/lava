package io.github.ptitjes.lava

import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import dev.nucleusframework.application.nucleusApplication
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.ui.di.AppGraph
import io.github.ptitjes.lava.ui.di.JvmAppGraphs
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory

private val transferLogger = LoggerFactory.getLogger("LavaPersonalRootTransfer")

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

suspend fun main(args: Array<String>) {
    val options = DesktopCliOptions.parse(args)
    val dataDir = DesktopDataDir.resolve(explicitDataDir = options.dataDir)
    val exportTo = options.exportTo
    val importFrom = options.importFrom
    if (exportTo != null || importFrom != null) {
        runPersonalRootTransfer(
            dataDir = dataDir,
            exportTo = exportTo,
            importFrom = importFrom,
        )
        return
    }
    val lifecycleScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    nucleusApplication(
        args = args,
        enableSingleInstance = !options.multipleInstances,
    ) {
        val handle by
            produceState<DesktopGraphHandle?>(initialValue = null) {
                val (coreGraph, appGraph) = JvmAppGraphs.create(dataDir = dataDir)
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
                deepLinks = options.deepLinks,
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

private suspend fun runPersonalRootTransfer(
    dataDir: String,
    exportTo: String?,
    importFrom: String?,
) {
    val (coreGraph, appGraph) =
        JvmAppGraphs.create(
            dataDir = dataDir,
            loom = InMemoryMeshLoom(),
        )
    try {
        if (exportTo != null) {
            val targetDir = Path.of(exportTo)
            val summary =
                DesktopPersonalRootTransfer.exportPersonalRoot(
                    coreGraph = coreGraph,
                    targetDir = targetDir,
                )
            transferLogger.info(
                "Exported personal root to {} ({} folders, {} documents, {} aliases skipped).",
                targetDir,
                summary.folders,
                summary.documents,
                summary.skippedAliases,
            )
        } else if (importFrom != null) {
            val sourceDir = Path.of(importFrom)
            val summary =
                DesktopPersonalRootTransfer.importPersonalRoot(
                    coreGraph = coreGraph,
                    sourceDir = sourceDir,
                )
            transferLogger.info(
                "Imported personal root from {} ({} folders, {} documents, {} entries skipped).",
                sourceDir,
                summary.folders,
                summary.documents,
                summary.skippedFiles,
            )
        }
    } finally {
        withContext(NonCancellable) {
            try {
                appGraph.close()
            } finally {
                coreGraph.close()
            }
        }
    }
}
