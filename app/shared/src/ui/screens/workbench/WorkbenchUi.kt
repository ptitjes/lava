package io.github.ptitjes.lava.ui.screens.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.foundation.CircuitContent
import com.slack.circuit.foundation.NavEvent
import com.slack.circuit.runtime.screen.Screen
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.ui.components.DrawerCard
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyScreen
import io.github.ptitjes.lava.ui.screens.diagnostics.NetworkDiagnosticsScreen
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringScreen
import io.github.ptitjes.lava.ui.screens.pairing.DevicePairingScreen
import io.github.ptitjes.lava.ui.screens.search.OmnisearchScreen
import io.github.ptitjes.lava.ui.screens.tree.TreeNavigatorScreen
import io.github.ptitjes.lava.ui.theme.LavaTheme

@CircuitInject(WorkbenchScreen::class, AppScope::class)
@Composable
public fun WorkbenchUi(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
) {
    WorkbenchUi(
        state = state,
        modifier = modifier,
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
    childContent:
        @Composable
        (screen: Screen, key: String?, onNavEvent: (NavEvent) -> Unit) -> Unit,
) {
    val colors = LavaTheme.colors

    Box(
        modifier = modifier.fillMaxSize().background(colors.surface),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Integrated Title Bar (traffic lights, breadcrumbs, search pill, inspector toggle)
            IntegratedTitleBar(state = state)

            // Main Workspace Row (Activity Bar + Primary Sidebar + Editor Grid + Secondary
            // Inspector)
            Row(
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) {
                // Activity Bar on extreme left
                ActivityBar(state = state)

                // Primary Sidebar (mounted dynamically by active activity)
                if (state.isSidebarVisible) {
                    PrimarySidebar(state = state) {
                        when (state.activeActivity) {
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
                                SecondaryInspectorPanel(state = state)
                            }

                            ActivityItem.SETTINGS -> {
                                childContent(DevicePairingScreen(), null, {})
                            }
                        }
                    }
                }

                // Central Editor Grid (BSP Tab Management)
                Box(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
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

                // Secondary Inspector Panel on right edge
                if (state.isInspectorVisible) {
                    SecondaryInspectorPanel(state = state)
                }
            }

            // Status Bar on bottom
            StatusBar(state = state)
        }

        // Quick Switcher / Omnisearch Modal Overlay
        if (state.isQuickSwitcherOpen) {
            Box(
                modifier =
                    Modifier.fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.5f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {
                                state.eventSink(WorkbenchScreen.Event.DismissQuickSwitcher)
                            },
                        ),
                contentAlignment = Alignment.TopCenter,
            ) {
                Box(
                    modifier =
                        Modifier.padding(top = 80.dp)
                            .width(560.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .shadow(16.dp, RoundedCornerShape(8.dp))
                            .background(colors.surfaceElevated)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {}, // Consume clicks inside modal
                            ),
                ) {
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
                            state.eventSink(WorkbenchScreen.Event.DismissQuickSwitcher)
                        } else if (navEvent is NavEvent.Pop) {
                            state.eventSink(WorkbenchScreen.Event.DismissQuickSwitcher)
                        }
                    }
                }
            }
        }

        // Diagnostics Drawer Overlay
        if (state.isDiagnosticsDrawerOpen) {
            DrawerCard(
                onDismissRequest = {
                    state.eventSink(WorkbenchScreen.Event.SetDiagnosticsDrawerOpen(false))
                },
            ) {
                childContent(
                    NetworkDiagnosticsScreen(),
                    null,
                ) { navEvent ->
                    if (navEvent is NavEvent.Pop) {
                        state.eventSink(WorkbenchScreen.Event.ToggleDiagnosticsDrawer)
                    }
                }
            }
        }

        // Share Root Modal Overlay
        state.activeShareRootId?.let { rootId ->
            childContent(
                RootAccessPolicyScreen(rootId),
                null,
            ) { navEvent ->
                if (navEvent is NavEvent.Pop) {
                    state.eventSink(WorkbenchScreen.Event.DismissShareRoot)
                }
            }
        }
    }
}
