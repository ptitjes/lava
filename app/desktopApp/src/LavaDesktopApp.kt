package io.github.ptitjes.lava

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.slack.circuit.foundation.CircuitCompositionLocals
import com.slack.circuit.foundation.CircuitContent
import com.slack.circuit.runtime.Navigator
import dev.nucleusframework.application.NucleusApplicationScope
import dev.nucleusframework.darkmodedetector.isSystemInDarkMode
import dev.nucleusframework.window.jewel.JewelDecoratedWindow
import dev.nucleusframework.window.jewel.JewelTitleBar
import dev.nucleusframework.window.jewel.rememberJewelTitleBarStyle
import io.github.ptitjes.lava.ui.di.AppGraph
import io.github.ptitjes.lava.ui.screens.grid.DetachedEditorWindowScreen
import io.github.ptitjes.lava.ui.screens.workbench.WorkbenchScreen
import io.github.ptitjes.lava.ui.screens.workbench.WorkbenchTopBarContent
import io.github.ptitjes.lava.ui.screens.workbench.WorkbenchUi
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.theme.ThemeMode
import io.github.ptitjes.lava.ui.workbench.DetachedWindow
import io.github.ptitjes.lava.ui.workbench.WorkbenchWindowCoordinator
import io.github.ptitjes.lava.ui.workbench.allTabs
import org.jetbrains.jewel.intui.standalone.theme.IntUiTheme
import org.jetbrains.jewel.ui.component.Text

@Composable
public fun NucleusApplicationScope.LavaDesktopApp(
    args: Array<String>,
    appGraph: AppGraph,
    focusTrigger: Int,
    onExit: () -> Unit,
) {
    val coordinator = appGraph.workbenchWindowCoordinator

    LaunchedEffect(coordinator) {
        coordinator.restoreGeometry()
        args.filter { it.startsWith("lava:") }.forEach { uri -> coordinator.enqueueDeepLink(uri) }
    }

    val geometry by coordinator.geometry.collectAsState()
    val systemDark = isSystemInDarkMode()
    val isDark =
        when (geometry.themeMode) {
            ThemeMode.SYSTEM -> systemDark
            ThemeMode.DARK -> true
            ThemeMode.LIGHT -> false
        }

    IntUiTheme(isDark = isDark) {
        LavaTheme(isDark = isDark) {
            MainWorkbenchWindow(
                appGraph = appGraph,
                coordinator = coordinator,
                focusTrigger = focusTrigger,
                onExit = onExit,
            )

            for (detachedWindow in geometry.detachedWindows) {
                key(detachedWindow.id) {
                    DetachedEditorWindowHost(
                        detachedWindow = detachedWindow,
                        coordinator = coordinator,
                        activeMainLeafId = geometry.activeLeafId ?: "leaf-main",
                    )
                }
            }
        }
    }
}

@Composable
private fun NucleusApplicationScope.MainWorkbenchWindow(
    appGraph: AppGraph,
    coordinator: WorkbenchWindowCoordinator,
    focusTrigger: Int,
    onExit: () -> Unit,
) {
    val geometry by coordinator.geometry.collectAsState()
    val windowState = rememberRestoredWindowState(initialBounds = geometry.mainWindowBounds)

    JewelDecoratedWindow(
        onCloseRequest = onExit,
        state = windowState,
        title = "Lava",
    ) {
        CircuitCompositionLocals(circuit = appGraph.circuit) {
            val presenter =
                remember(appGraph.circuit) {
                    appGraph.circuit.presenter(WorkbenchScreen(), Navigator.NoOp)
                }
            val workbenchState = presenter?.present() as? WorkbenchScreen.State

            JewelTitleBar(
                style = rememberJewelTitleBarStyle(),
            ) {
                if (workbenchState != null) {
                    WorkbenchTopBarContent(
                        state = workbenchState,
                        modifier = Modifier.fillMaxWidth(),
                        backgroundColor = Color.Transparent,
                    )
                }
            }

            SyncWindowBounds(
                windowState = windowState,
                onBoundsChanged = { bounds -> coordinator.updateMainWindowBounds(bounds) },
            )

            LaunchedEffect(focusTrigger) {
                if (focusTrigger > 0) {
                    runCatching {
                        nucleusWindow.toFront()
                        nucleusWindow.requestFocus()
                    }
                }
            }

            if (workbenchState != null) {
                val shellHost = remember(this@MainWorkbenchWindow) {
                    DesktopWorkbenchShellHost(this@MainWorkbenchWindow)
                }
                WorkbenchUi(
                    state = workbenchState,
                    shellHost = shellHost,
                    childContent = { screen, key, onNavEvent ->
                        CircuitContent(
                            screen = screen,
                            key = key,
                            onNavEvent = onNavEvent,
                        )
                    },
                )
            } else {
                CircuitContent(screen = WorkbenchScreen())
            }
        }
    }
}

@Composable
private fun NucleusApplicationScope.DetachedEditorWindowHost(
    detachedWindow: DetachedWindow,
    coordinator: WorkbenchWindowCoordinator,
    activeMainLeafId: String,
) {
    val windowState =
        rememberRestoredWindowState(
            initialBounds = detachedWindow.bounds,
            defaultWidth = 900,
            defaultHeight = 640,
            minWidth = 480,
            minHeight = 360,
        )
    val activeTab =
        remember(detachedWindow) {
            detachedWindow.rootPane.allTabs().firstOrNull()
        }
    val windowTitle = activeTab?.title ?: detachedWindow.title

    JewelDecoratedWindow(
        onCloseRequest = { coordinator.closeDetachedWindow(detachedWindow.id) },
        state = windowState,
        title = windowTitle,
    ) {
        JewelTitleBar(
            style = rememberJewelTitleBarStyle(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(windowTitle)
                Spacer(modifier = Modifier.weight(1f))
                Box(
                    modifier =
                        Modifier.clip(RoundedCornerShape(4.dp))
                            .background(LavaTheme.colors.surfaceElevated)
                            .clickable {
                                coordinator.dockDetachedWindow(
                                    windowId = detachedWindow.id,
                                    targetLeafId = activeMainLeafId,
                                )
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text("Re-dock")
                }
            }
        }

        SyncWindowBounds(
            windowState = windowState,
            onBoundsChanged = { bounds ->
                coordinator.updateDetachedWindowBounds(detachedWindow.id, bounds)
            },
        )

        Box(modifier = Modifier.fillMaxSize().background(LavaTheme.colors.surface)) {
            CircuitContent(screen = DetachedEditorWindowScreen(detachedWindow.id))
        }
    }
}
