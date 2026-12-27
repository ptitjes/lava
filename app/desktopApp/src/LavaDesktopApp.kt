package io.github.ptitjes.lava

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.slack.circuit.backstack.rememberSaveableBackStack
import com.slack.circuit.foundation.CircuitCompositionLocals
import com.slack.circuit.foundation.CircuitContent
import com.slack.circuit.foundation.NavigableCircuitContent
import com.slack.circuit.foundation.rememberCircuitNavigator
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.runtime.ui.ui
import dev.nucleusframework.application.DecoratedWindow
import dev.nucleusframework.application.NucleusApplicationScope
import dev.nucleusframework.darkmodedetector.isSystemInDarkMode
import dev.nucleusframework.window.NucleusDecoratedWindowTheme
import dev.nucleusframework.window.jewel.JewelDecoratedDialog
import dev.nucleusframework.window.jewel.JewelDecoratedWindow
import dev.nucleusframework.window.jewel.JewelDialogTitleBar
import dev.nucleusframework.window.jewel.JewelTitleBar
import dev.nucleusframework.window.jewel.rememberJewelTitleBarStyle
import dev.nucleusframework.window.jewel.rememberJewelWindowStyle
import dev.nucleusframework.window.styling.TitleBarStyle
import dev.nucleusframework.window.tao.v2.WindowBoundsProvider
import dev.nucleusframework.window.tao.v2.WindowPositionProvider
import dev.nucleusframework.window.tao.v2.WindowScreenProvider
import dev.nucleusframework.window.tao.v2.WindowSizeProvider
import dev.nucleusframework.window.tao.v2.rememberWindowState
import io.github.ptitjes.lava.core.foundation.ThemeMode
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.core.settings.AppearanceSettings
import io.github.ptitjes.lava.ui.contracts.DetachedEditorWindowScreen
import io.github.ptitjes.lava.ui.contracts.DetachedWindow
import io.github.ptitjes.lava.ui.contracts.WindowBounds
import io.github.ptitjes.lava.ui.contracts.WorkbenchGeometry
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.contracts.WorkbenchWindowCoordinator
import io.github.ptitjes.lava.ui.contracts.allTabs
import io.github.ptitjes.lava.ui.di.AppGraph
import io.github.ptitjes.lava.ui.identity.onboarding.OnboardingHubScreen
import io.github.ptitjes.lava.ui.identity.onboarding.SplashScreen
import io.github.ptitjes.lava.ui.identity.onboarding.SplashUi
import io.github.ptitjes.lava.ui.kit.LavaDialogHost
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LocalLavaDialogHost
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.workbench.WorkbenchTopBarLeading
import io.github.ptitjes.lava.ui.workbench.WorkbenchTopBarOmnibar
import io.github.ptitjes.lava.ui.workbench.WorkbenchTopBarTrailing
import io.github.ptitjes.lava.ui.workbench.WorkbenchUi
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import org.jetbrains.jewel.ui.component.Text

private enum class DesktopLaunchState {
    Checking,
    Onboarding,
    Workbench,
}

@Composable
internal fun NucleusApplicationScope.LavaDesktopApp(
    deepLinks: List<String>,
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
        deepLinks.forEach { uri -> coordinator.enqueueDeepLink(uri) }
        if (appGraph.bootstrap.isFirstLaunch()) {
            launchState = DesktopLaunchState.Onboarding
        } else {
            coreGraph.start()
            launchState = DesktopLaunchState.Workbench
        }
    }

    val geometry by coordinator.geometry.collectAsState()
    val appearanceSettingsSlice =
        remember(coreGraph) { coreGraph.settingsStore.slice(AppearanceSettings.Key) }
    val appearanceSettings by appearanceSettingsSlice.state.collectAsState()
    val systemDark = isSystemInDarkMode()
    val isDark =
        when (appearanceSettings.themeMode) {
            ThemeMode.SYSTEM -> systemDark
            ThemeMode.DARK -> true
            ThemeMode.LIGHT -> false
        }

    val dialogHost = remember(this) { DesktopLavaDialogHost(this) { geometry.mainWindowBounds } }

    LavaTheme(
        isDark = isDark,
        codeLigatures = appearanceSettings.codeLigatures,
    ) {
        CompositionLocalProvider(LocalLavaDialogHost provides dialogHost) {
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

private class DesktopLavaDialogHost(
    private val applicationScope: NucleusApplicationScope,
    private val mainWindowBounds: () -> WindowBounds,
) : LavaDialogHost {
    @Composable
    override fun Dialog(
        onDismissRequest: () -> Unit,
        title: String,
        subtitle: String?,
        width: Dp,
        modifier: Modifier,
        content: @Composable () -> Unit,
    ) {
        val parentBounds = mainWindowBounds()
        val dialogState =
            rememberCenteredDialogState(
                width = width,
                height = Dp.Unspecified,
                parentBounds = parentBounds,
            )
        val colors = LavaTheme.colors
        val typography = LavaTheme.typography
        val spacing = LavaTheme.spacing
        with(applicationScope) {
            JewelDecoratedDialog(
                onCloseRequest = onDismissRequest,
                state = dialogState,
                title = title,
            ) {
                JewelDialogTitleBar {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(title)
                    }
                }
                Column(
                    modifier =
                        modifier.fillMaxWidth().background(colors.surface).padding(spacing.xl),
                ) {
                    if (subtitle != null) {
                        LavaText(
                            text = subtitle,
                            style = typography.bodySmall,
                            color = colors.textSecondary,
                        )
                        Spacer(modifier = Modifier.height(spacing.md))
                    }
                    content()
                }
            }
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
    geometry: WorkbenchGeometry,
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

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun NucleusApplicationScope.SplashOnboardingWindow(
    appGraph: AppGraph,
    isOnboarding: Boolean,
    onOnboardingComplete: (WorkbenchScreen) -> Unit,
    onExit: () -> Unit,
) {
    val windowState =
        rememberWindowState(
            initialScreenProvider = WindowScreenProvider.Primary,
            initialBoundsProvider =
                WindowBoundsProvider(
                    sizeProvider = WindowSizeProvider.Fixed(580.dp, 480.dp),
                    positionProvider = WindowPositionProvider.CenteredInScreenBounds,
                ),
        )

    JewelWindowTheme {
        DecoratedWindow(
            state = windowState,
            onCloseRequest = onExit,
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

    val baseTitleBarStyle = rememberJewelTitleBarStyle()
    val titleBarBg = LavaTheme.colors.surfaceTitleBar
    val spacing = LavaTheme.spacing

    val titleBarStyle =
        remember(baseTitleBarStyle, titleBarBg) {
            baseTitleBarStyle.copy(
                colors =
                    baseTitleBarStyle.colors.copy(
                        background = titleBarBg,
                        inactiveBackground = titleBarBg,
                    ),
                metrics =
                    baseTitleBarStyle.metrics.copy(
                        height = spacing.titleBarHeightDesktop,
                    ),
            )
        }

    JewelWindowTheme(
        titleBarStyle = titleBarStyle,
    ) {
        DecoratedWindow(
            state = windowState,
            onCloseRequest = onExit,
            title = "Lava",
        ) {
            CircuitCompositionLocals(circuit = appGraph.circuit) {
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
                                        modifier =
                                            Modifier.align(Alignment.End).padding(end = 8.dp),
                                    )
                                }

                                val shellHost =
                                    remember(this@MainWorkbenchWindow) {
                                        DesktopWorkbenchShellHost(this@MainWorkbenchWindow) {
                                            geometry.mainWindowBounds
                                        }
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
            io.github.ptitjes.lava.ui.kit.LavaOutlinedButton(
                onClick = {
                    coordinator.dockDetachedWindow(
                        windowId = detachedWindow.id,
                        targetLeafId = activeMainLeafId,
                    )
                },
                compact = true,
                modifier = Modifier.align(Alignment.End).padding(end = 8.dp),
            ) {
                io.github.ptitjes.lava.ui.kit.LavaText("Re-dock")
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

private const val LUMINANCE_THRESHOLD = 0.5f

@Composable
private fun NucleusApplicationScope.JewelWindowTheme(
    titleBarStyle: TitleBarStyle = rememberJewelTitleBarStyle(),
    content: @Composable () -> Unit,
) {
    val windowStyle = rememberJewelWindowStyle()
    val titleBarIsDark = titleBarStyle.colors.background.luminance() < LUMINANCE_THRESHOLD

    NucleusDecoratedWindowTheme(
        isDark = titleBarIsDark,
        windowStyle = windowStyle,
        titleBarStyle = titleBarStyle,
    ) {
        content()
    }
}
