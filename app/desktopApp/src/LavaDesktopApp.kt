package io.github.ptitjes.lava

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.slack.circuit.backstack.rememberSaveableBackStack
import com.slack.circuit.foundation.CircuitCompositionLocals
import com.slack.circuit.foundation.CircuitContent
import com.slack.circuit.foundation.NavigableCircuitContent
import com.slack.circuit.foundation.rememberCircuitNavigator
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.runtime.ui.ui
import dev.nucleusframework.application.NucleusApplicationScope
import dev.nucleusframework.darkmodedetector.isSystemInDarkMode
import dev.nucleusframework.window.jewel.JewelDecoratedWindow
import dev.nucleusframework.window.jewel.JewelTitleBar
import dev.nucleusframework.window.jewel.rememberJewelTitleBarStyle
import io.github.ptitjes.lava.core.di.CoreGraph
import io.github.ptitjes.lava.ui.di.AppGraph
import io.github.ptitjes.lava.ui.screens.grid.DetachedEditorWindowScreen
import io.github.ptitjes.lava.ui.screens.onboarding.OnboardingHubScreen
import io.github.ptitjes.lava.ui.screens.onboarding.SplashScreen
import io.github.ptitjes.lava.ui.screens.onboarding.SplashUi
import io.github.ptitjes.lava.ui.screens.workbench.WorkbenchScreen
import io.github.ptitjes.lava.ui.screens.workbench.WorkbenchTopBarLeading
import io.github.ptitjes.lava.ui.screens.workbench.WorkbenchTopBarOmnibar
import io.github.ptitjes.lava.ui.screens.workbench.WorkbenchTopBarTrailing
import io.github.ptitjes.lava.ui.screens.workbench.WorkbenchUi
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.theme.ThemeMode
import io.github.ptitjes.lava.ui.workbench.DetachedWindow
import io.github.ptitjes.lava.ui.workbench.WorkbenchWindowCoordinator
import io.github.ptitjes.lava.ui.workbench.allTabs
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import org.jetbrains.jewel.intui.standalone.theme.IntUiTheme
import org.jetbrains.jewel.ui.component.Text

private enum class DesktopLaunchState {
    Checking,
    Onboarding,
    Workbench,
}

@Composable
public fun NucleusApplicationScope.LavaDesktopApp(
    args: Array<String>,
    coreGraph: CoreGraph,
    appGraph: AppGraph,
    focusTrigger: Int,
    onExit: () -> Unit,
) {
    val coordinator = appGraph.workbenchWindowCoordinator
    var launchState by remember { mutableStateOf(DesktopLaunchState.Checking) }
    var showSplashDuringCheck by remember { mutableStateOf(false) }
    var workbenchScreen by remember { mutableStateOf(WorkbenchScreen()) }

    LaunchedEffect(Unit) {
        delay(150.milliseconds)
        if (launchState == DesktopLaunchState.Checking) {
            showSplashDuringCheck = true
        }
    }

    LaunchedEffect(coordinator, coreGraph, appGraph) {
        coordinator.restoreGeometry()
        args.filter { it.startsWith("lava:") }.forEach { uri -> coordinator.enqueueDeepLink(uri) }
        if (appGraph.bootstrap.isFirstLaunch()) {
            launchState = DesktopLaunchState.Onboarding
        } else {
            coreGraph.start()
            launchState = DesktopLaunchState.Workbench
        }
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
            DesktopLaunchContent(
                launchState = launchState,
                showSplashDuringCheck = showSplashDuringCheck,
                workbenchScreen = workbenchScreen,
                appGraph = appGraph,
                coordinator = coordinator,
                geometry = geometry,
                focusTrigger = focusTrigger,
                onOnboardingComplete = { screen ->
                    workbenchScreen = screen
                    launchState = DesktopLaunchState.Workbench
                },
                onExit = onExit,
            )
        }
    }
}

@Composable
private fun NucleusApplicationScope.DesktopLaunchContent(
    launchState: DesktopLaunchState,
    showSplashDuringCheck: Boolean,
    workbenchScreen: WorkbenchScreen,
    appGraph: AppGraph,
    coordinator: WorkbenchWindowCoordinator,
    geometry: io.github.ptitjes.lava.ui.workbench.WorkbenchGeometry,
    focusTrigger: Int,
    onOnboardingComplete: (WorkbenchScreen) -> Unit,
    onExit: () -> Unit,
) {
    when (launchState) {
        DesktopLaunchState.Checking -> {
            if (showSplashDuringCheck) {
                SplashOnboardingWindow(
                    appGraph = appGraph,
                    isOnboarding = false,
                    onOnboardingComplete = onOnboardingComplete,
                    onExit = onExit,
                )
            }
        }
        DesktopLaunchState.Onboarding -> {
            SplashOnboardingWindow(
                appGraph = appGraph,
                isOnboarding = true,
                onOnboardingComplete = onOnboardingComplete,
                onExit = onExit,
            )
        }
        DesktopLaunchState.Workbench -> {
            MainWorkbenchWindow(
                workbenchScreen = workbenchScreen,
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
private fun NucleusApplicationScope.SplashOnboardingWindow(
    appGraph: AppGraph,
    isOnboarding: Boolean,
    onOnboardingComplete: (WorkbenchScreen) -> Unit,
    onExit: () -> Unit,
) {
    val windowState =
        rememberWindowState(
            width = 580.dp,
            height = 480.dp,
            position = WindowPosition(Alignment.Center),
        )

    JewelDecoratedWindow(
        onCloseRequest = onExit,
        state = windowState,
        title = "Lava",
        resizable = false,
    ) {
        JewelTitleBar(
            style = rememberJewelTitleBarStyle(),
        ) {
            Text(
                text = "Lava",
                color = LavaTheme.colors.textPrimary,
            )
        }
        CircuitCompositionLocals(circuit = appGraph.circuit) {
            if (isOnboarding) {
                val backStack = rememberSaveableBackStack(root = OnboardingHubScreen)
                val navigator = rememberCircuitNavigator(backStack) {}
                val topScreen = backStack.topRecord?.screen
                LaunchedEffect(topScreen) {
                    if (topScreen is WorkbenchScreen) {
                        onOnboardingComplete(topScreen)
                    }
                }
                if (topScreen !is WorkbenchScreen) {
                    NavigableCircuitContent(
                        navigator = navigator,
                        backStack = backStack,
                    )
                }
            } else {
                SplashUi(state = SplashScreen.State(isChecking = true))
            }
        }
    }
}

@Composable
private fun NucleusApplicationScope.MainWorkbenchWindow(
    workbenchScreen: WorkbenchScreen,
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
            val baseTitleBarStyle = rememberJewelTitleBarStyle()
            val titleBarBg =
                if (LavaTheme.colors.isDark) Color(0xFF26282C) else LavaTheme.colors.surfaceTitleBar
            val titleBarStyle =
                remember(baseTitleBarStyle, titleBarBg) {
                    baseTitleBarStyle.copy(
                        colors =
                            baseTitleBarStyle.colors.copy(
                                background = titleBarBg,
                                inactiveBackground = titleBarBg,
                            ),
                    )
                }

            SyncWindowBounds(
                windowState = windowState,
                onBoundsChanged = { bounds -> coordinator.updateMainWindowBounds(bounds) },
            )

            LaunchedEffect(focusTrigger) {
                if (focusTrigger > 0) {
                    val _ = runCatching {
                        nucleusWindow.toFront()
                        nucleusWindow.requestFocus()
                    }
                }
            }

            @Suppress("UNCHECKED_CAST")
            val presenter =
                remember(appGraph.circuit, workbenchScreen) {
                    appGraph.circuit.presenter(workbenchScreen, Navigator.NoOp)
                        as? Presenter<WorkbenchScreen.State>
                }
            if (presenter != null) {
                CircuitContent(
                    screen = workbenchScreen,
                    presenter = presenter,
                    ui =
                        ui<WorkbenchScreen.State> { state, _ ->
                            JewelTitleBar(
                                style = titleBarStyle,
                            ) {
                                WorkbenchTopBarLeading(
                                    state = state,
                                    modifier =
                                        Modifier.align(Alignment.Start).padding(start = 8.dp),
                                )
                                WorkbenchTopBarOmnibar(
                                    state = state,
                                    modifier = Modifier.align(Alignment.CenterHorizontally),
                                )
                                WorkbenchTopBarTrailing(
                                    state = state,
                                    modifier = Modifier.align(Alignment.End).padding(end = 8.dp),
                                )
                            }

                            val shellHost =
                                remember(this@MainWorkbenchWindow) {
                                    DesktopWorkbenchShellHost(this@MainWorkbenchWindow)
                                }
                            Box(
                                modifier =
                                    Modifier.fillMaxSize()
                                        .desktopInputDiagnostics("MainWorkbenchWindow"),
                            ) {
                                WorkbenchUi(
                                    state = state,
                                    shellHost = shellHost,
                                    childContent = { screen, key, onNavEvent ->
                                        CircuitContent(
                                            screen = screen,
                                            key = key,
                                            onNavEvent = onNavEvent,
                                        )
                                    },
                                )
                            }
                        },
                )
            } else {
                CircuitContent(screen = workbenchScreen)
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
            Text(
                text = windowTitle,
                modifier = Modifier.align(Alignment.Start).padding(start = 12.dp),
            )
            Box(
                modifier =
                    Modifier.align(Alignment.End)
                        .padding(end = 8.dp)
                        .clip(RoundedCornerShape(4.dp))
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
