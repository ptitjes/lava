package io.github.ptitjes.lava.ui.workbench

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.foundation.CircuitContent
import com.slack.circuit.foundation.NavEvent
import com.slack.circuit.runtime.screen.Screen
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.ui.components.DrawerCard
import io.github.ptitjes.lava.ui.contracts.ActivityItem
import io.github.ptitjes.lava.ui.contracts.DefaultWorkbenchShellHost
import io.github.ptitjes.lava.ui.contracts.DevicePairingScreen
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen
import io.github.ptitjes.lava.ui.contracts.PeerKeyringScreen
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen
import io.github.ptitjes.lava.ui.contracts.SettingsScreen
import io.github.ptitjes.lava.ui.contracts.TreeNavigatorScreen
import io.github.ptitjes.lava.ui.contracts.WorkbenchOverlay
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.contracts.WorkbenchShellHost
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.workbench.DraggableSplitter
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.workbench.diagnostics.NetworkDiagnosticsScreen
import io.github.ptitjes.lava.ui.workbench.search.OmnisearchScreen

@CircuitInject(WorkbenchScreen::class, AppScope::class)
@Composable
public fun WorkbenchUi(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
) {
    WorkbenchUi(
        state = state,
        modifier = modifier,
        shellHost = DefaultWorkbenchShellHost,
        childContent = { screen, key, onNavEvent ->
            CircuitContent(
                screen = screen,
                key = key,
                onNavEvent = onNavEvent,
            )
        },
    )
}

@Composable
public fun WorkbenchUi(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
    shellHost: WorkbenchShellHost = DefaultWorkbenchShellHost,
    childContent:
        @Composable
        (screen: Screen, key: String?, onNavEvent: (NavEvent) -> Unit) -> Unit,
) {
    val colors = LavaTheme.colors

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
    ) {
        val isCompact = maxWidth < 600.dp

        if (isCompact) {
            CompactWorkbenchShell(
                state = state,
                shellHost = shellHost,
                childContent = childContent,
            )
        } else {
            ExpandedWorkbenchShell(
                state = state,
                shellHost = shellHost,
                childContent = childContent,
            )
        }

        if (state.isUsageTourPromptVisible) {
            UsageTourPromptCard(
                onStartTour = { state.eventSink(WorkbenchScreen.Event.StartUsageTour) },
                onSkip = { state.eventSink(WorkbenchScreen.Event.SkipUsageTour) },
                modifier = Modifier.align(Alignment.BottomEnd).padding(24.dp),
            )
        }

        // Unified Overlay Host (Desktop native dialogs vs Web/Mobile in-window scrims & sheets)
        shellHost.OverlayHost(
            overlay = state.overlay,
            onDismiss = { state.eventSink(WorkbenchScreen.Event.DismissOverlay) },
        ) { overlay ->
            when (overlay) {
                is WorkbenchOverlay.QuickSwitcher -> {
                    childContent(
                        OmnisearchScreen(),
                        null,
                    ) { navEvent ->
                        val targetScreen = (navEvent as? NavEvent.GoTo)?.screen
                        if (targetScreen is DocumentEditorScreen) {
                            state.eventSink(
                                WorkbenchScreen.Event.SelectDocument(
                                    rootId = targetScreen.rootId.value,
                                    docId = targetScreen.docId.value,
                                    initialFragment = targetScreen.initialFragment,
                                ),
                            )
                            state.eventSink(WorkbenchScreen.Event.DismissOverlay)
                        } else if (navEvent is NavEvent.Pop) {
                            state.eventSink(WorkbenchScreen.Event.DismissOverlay)
                        }
                    }
                }

                is WorkbenchOverlay.DiagnosticsDrawer -> {
                    childContent(
                        NetworkDiagnosticsScreen(),
                        null,
                    ) { navEvent ->
                        if (navEvent is NavEvent.Pop) {
                            state.eventSink(WorkbenchScreen.Event.DismissOverlay)
                        }
                    }
                }

                is WorkbenchOverlay.ShareRoot -> {
                    childContent(
                        RootAccessPolicyScreen(overlay.rootId),
                        null,
                    ) { navEvent ->
                        if (navEvent is NavEvent.Pop) {
                            state.eventSink(WorkbenchScreen.Event.DismissOverlay)
                        }
                    }
                }

                is WorkbenchOverlay.Settings -> {
                    childContent(
                        SettingsScreen(),
                        null,
                    ) { navEvent ->
                        if (navEvent is NavEvent.Pop) {
                            state.eventSink(WorkbenchScreen.Event.DismissOverlay)
                        }
                    }
                }

                is WorkbenchOverlay.DeviceManagement -> {
                    childContent(
                        DevicePairingScreen(
                            initialMode = DevicePairingScreen.Mode.DEVICE_MANAGEMENT,
                        ),
                        null,
                    ) { navEvent ->
                        if (navEvent is NavEvent.Pop) {
                            state.eventSink(WorkbenchScreen.Event.DismissOverlay)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UsageTourPromptCard(
    onStartTour: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier =
            modifier
                .widthIn(max = 360.dp)
                .clip(shape)
                .background(colors.surfaceElevated, shape)
                .border(BorderStroke(1.dp, colors.borderDefault), shape)
                .padding(16.dp),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LavaText(
                text = "Welcome to Lava",
                style = typography.titleSmall,
                color = colors.textPrimary,
            )
            LavaText(
                text = "Your personal workspace is ready. Take a quick tour of the main workbench?",
                style = typography.bodySmall,
                color = colors.textSecondary,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LavaButton(onClick = onSkip) {
                    LavaText(text = "Skip", style = typography.labelMedium)
                }
                Spacer(modifier = Modifier.width(8.dp))
                LavaButton(onClick = onStartTour) {
                    LavaText(text = "Start Usage Tour", style = typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun ExpandedWorkbenchShell(
    state: WorkbenchScreen.State,
    shellHost: WorkbenchShellHost,
    childContent:
        @Composable
        (screen: Screen, key: String?, onNavEvent: (NavEvent) -> Unit) -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val islandShape = RoundedCornerShape(spacing.islandCornerRadius)
    val islandBorderColor = colors.borderIsland

    Column(
        modifier = Modifier.fillMaxSize().background(colors.surfaceActivityBar),
    ) {
        if (shellHost.embedsTopBarInWindowContent) {
            WorkbenchTopBarContent(state = state)
        }

        if (state.personaAnomalies.isNotEmpty()) {
            PersonaSecurityAlertBanner(
                state = state,
                modifier = Modifier.padding(horizontal = spacing.md, vertical = spacing.xs),
            )
        }

        // Main Workspace Row (Activity Bar + Floating Islands)
        Row(
            modifier = Modifier.fillMaxWidth().weight(1f),
        ) {
            ActivityBar(state = state)

            if (state.isSidebarVisible) {
                PrimarySidebar(
                    state = state,
                    modifier =
                        Modifier.fillMaxHeight()
                            .clip(islandShape)
                            .background(colors.surfaceSidebar)
                            .border(1.dp, islandBorderColor, islandShape),
                ) {
                    ActivitySidebarContent(
                        activity = state.activeActivity,
                        state = state,
                        childContent = childContent,
                    )
                }

                var dragSidebarWidth by remember { mutableStateOf(state.sidebarWidthDp) }

                DraggableSplitter(
                    hitWidth = spacing.islandGap,
                    onDragStarted = {
                        dragSidebarWidth = state.sidebarWidthDp
                    },
                    onDelta = { delta ->
                        dragSidebarWidth += delta
                        state.eventSink(
                            WorkbenchScreen.Event.SetSidebarWidth(
                                dragSidebarWidth.coerceIn(160f, 600f),
                            ),
                        )
                    },
                )
            }

            // Central Editor Grid (BSP Tab Management)
            Box(
                modifier =
                    Modifier.weight(1f)
                        .fillMaxHeight()
                        .clip(islandShape)
                        .background(colors.surfaceSidebar)
                        .border(1.dp, islandBorderColor, islandShape),
            ) {
                EditorGridContent(state = state, childContent = childContent)
            }

            if (state.isInspectorVisible) {
                var dragInspectorWidth by remember { mutableStateOf(state.inspectorWidthDp) }

                DraggableSplitter(
                    hitWidth = spacing.islandGap,
                    onDragStarted = {
                        dragInspectorWidth = state.inspectorWidthDp
                    },
                    onDelta = { delta ->
                        dragInspectorWidth -= delta
                        state.eventSink(
                            WorkbenchScreen.Event.SetInspectorWidth(
                                dragInspectorWidth.coerceIn(200f, 600f),
                            ),
                        )
                    },
                )

                SecondaryInspectorPanel(
                    state = state,
                    modifier =
                        Modifier.fillMaxHeight()
                            .clip(islandShape)
                            .background(colors.surfaceSidebar)
                            .border(1.dp, islandBorderColor, islandShape),
                )
            }

            IslandsRightRail(
                activeTab = state.activeInspectorTab,
                isRightIslandVisible = state.isInspectorVisible,
                onSelectTab = { tab ->
                    if (state.isInspectorVisible && state.activeInspectorTab == tab) {
                        state.eventSink(WorkbenchScreen.Event.ToggleInspector)
                    } else {
                        state.eventSink(WorkbenchScreen.Event.SelectInspectorTab(tab))
                    }
                },
            )
        }

        StatusBar(state = state)
    }
}

@Composable
private fun CompactWorkbenchShell(
    state: WorkbenchScreen.State,
    shellHost: WorkbenchShellHost,
    childContent:
        @Composable
        (screen: Screen, key: String?, onNavEvent: (NavEvent) -> Unit) -> Unit,
) {
    var activeSheetActivity by remember { mutableStateOf<ActivityItem?>(null) }

    Box(
        modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (shellHost.embedsTopBarInWindowContent) {
                WorkbenchTopBarContent(state = state)
            }

            if (state.personaAnomalies.isNotEmpty()) {
                PersonaSecurityAlertBanner(
                    state = state,
                    modifier =
                        Modifier.padding(
                            horizontal = LavaTheme.spacing.sm,
                            vertical = LavaTheme.spacing.xs,
                        ),
                )
            }

            // Single-column Document editing
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) {
                EditorGridContent(state = state, childContent = childContent)
            }

            // Bottom Navigation Bar (EXPLORER, EDITOR, SEARCH, KEYRING, SETTINGS)
            CompactBottomNavigationBar(
                activeSheetActivity = activeSheetActivity,
                onSelectEditor = { activeSheetActivity = null },
                onSelectActivity = { activity ->
                    activeSheetActivity = if (activeSheetActivity == activity) null else activity
                },
            )
        }

        CompactWorkbenchSheets(
            activeSheetActivity = activeSheetActivity,
            onDismissActivitySheet = { activeSheetActivity = null },
            state = state,
            childContent = childContent,
        )
    }
}

@Composable
private fun CompactWorkbenchSheets(
    activeSheetActivity: ActivityItem?,
    onDismissActivitySheet: () -> Unit,
    state: WorkbenchScreen.State,
    childContent:
        @Composable
        (screen: Screen, key: String?, onNavEvent: (NavEvent) -> Unit) -> Unit,
) {
    activeSheetActivity?.let { activity ->
        DrawerCard(onDismissRequest = onDismissActivitySheet) {
            ActivitySidebarContent(
                activity = activity,
                state = state,
                childContent = childContent,
                onDocumentSelected = onDismissActivitySheet,
            )
        }
    }

    if (state.isInspectorVisible) {
        DrawerCard(
            onDismissRequest = { state.eventSink(WorkbenchScreen.Event.ToggleInspector) },
        ) {
            SecondaryInspectorPanel(state = state, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun CompactBottomNavigationBar(
    activeSheetActivity: ActivityItem?,
    onSelectEditor: () -> Unit,
    onSelectActivity: (ActivityItem) -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val items =
        listOf(
            "EXPLORER" to ActivityItem.EXPLORER,
            "EDITOR" to null,
            "SEARCH" to ActivityItem.SEARCH,
            "KEYRING" to ActivityItem.KEYRING,
        )

    Row(
        modifier =
            Modifier.fillMaxWidth()
                .height(52.dp)
                .background(colors.surfaceTitleBar)
                .padding(horizontal = spacing.sm),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { (label, activity) ->
            val isSelected =
                if (activity == null) activeSheetActivity == null
                else activeSheetActivity == activity
            Box(
                modifier =
                    Modifier.clip(RoundedCornerShape(6.dp))
                        .background(if (isSelected) colors.accentMuted else colors.surfaceTitleBar)
                        .clickable {
                            if (activity == null) {
                                onSelectEditor()
                            } else {
                                onSelectActivity(activity)
                            }
                        }
                        .padding(horizontal = spacing.sm, vertical = spacing.xs)
                        .semantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) {
                LavaText(
                    text = label,
                    style =
                        typography.labelSmall.copy(
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        ),
                    color = if (isSelected) colors.accentPrimary else colors.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun EditorGridContent(
    state: WorkbenchScreen.State,
    childContent:
        @Composable
        (screen: Screen, key: String?, onNavEvent: (NavEvent) -> Unit) -> Unit,
) {
    childContent(
        EditorGridScreen(
            initialRootId = state.activeRootId,
            initialDocId = state.activeDocId,
        ),
        "editor-grid",
    ) { navEvent ->
        val targetScreen = (navEvent as? NavEvent.GoTo)?.screen
        if (targetScreen is DocumentEditorScreen) {
            state.eventSink(
                WorkbenchScreen.Event.SelectDocument(
                    rootId = targetScreen.rootId.value.ifEmpty { null },
                    docId = targetScreen.docId.value.ifEmpty { null },
                    initialFragment = targetScreen.initialFragment,
                ),
            )
        }
    }
}

@Composable
private fun ActivitySidebarContent(
    activity: ActivityItem,
    state: WorkbenchScreen.State,
    childContent:
        @Composable
        (screen: Screen, key: String?, onNavEvent: (NavEvent) -> Unit) -> Unit,
    onDocumentSelected: () -> Unit = {},
) {
    when (activity) {
        ActivityItem.EXPLORER -> {
            childContent(
                TreeNavigatorScreen(),
                null,
            ) { navEvent ->
                val targetScreen = (navEvent as? NavEvent.GoTo)?.screen
                if (targetScreen is DocumentEditorScreen) {
                    state.eventSink(
                        WorkbenchScreen.Event.SelectDocument(
                            rootId = targetScreen.rootId.value,
                            docId = targetScreen.docId.value,
                            initialFragment = targetScreen.initialFragment,
                        ),
                    )
                    onDocumentSelected()
                } else if (targetScreen is RootAccessPolicyScreen) {
                    state.eventSink(
                        WorkbenchScreen.Event.OpenShareRoot(
                            targetScreen.rootId,
                        ),
                    )
                }
            }
        }

        ActivityItem.SEARCH -> {
            childContent(
                OmnisearchScreen(),
                null,
            ) { navEvent ->
                val targetScreen = (navEvent as? NavEvent.GoTo)?.screen
                if (targetScreen is DocumentEditorScreen) {
                    state.eventSink(
                        WorkbenchScreen.Event.SelectDocument(
                            rootId = targetScreen.rootId.value,
                            docId = targetScreen.docId.value,
                            initialFragment = targetScreen.initialFragment,
                        ),
                    )
                    onDocumentSelected()
                }
            }
        }

        ActivityItem.KEYRING -> {
            childContent(
                PeerKeyringScreen,
                null,
            ) { navEvent ->
                val targetScreen = (navEvent as? NavEvent.GoTo)?.screen
                if (targetScreen is DevicePairingScreen) {
                    // Handle pairing navigation
                }
            }
        }

        ActivityItem.BACKLINKS -> {
            childContent(DevicePairingScreen(), null, {})
        }
    }
}
