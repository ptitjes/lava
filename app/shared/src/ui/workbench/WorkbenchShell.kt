package io.github.ptitjes.lava.ui.workbench

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.circuit.ActivityItem
import io.github.ptitjes.lava.core.circuit.WorkbenchUiEvent
import io.github.ptitjes.lava.core.circuit.WorkbenchUiState
import io.github.ptitjes.lava.theme.LavaTheme

public enum class WorkbenchBreakpoint {
    COMPACT,
    MEDIUM,
    EXPANDED,
}

@Composable
public fun WorkbenchShell(
    state: WorkbenchUiState,
    modifier: Modifier = Modifier,
    sidebarContent: (@Composable () -> Unit)? = null,
    inspectorContent: (@Composable () -> Unit)? = null,
    editorContent: (@Composable (state: WorkbenchUiState) -> Unit)? = null,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(colors.surface)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val isCmdOrCtrl = event.isMetaPressed || event.isCtrlPressed
                val isAlt = event.isAltPressed

                when {
                    // Diagnostics Drawer Dismiss
                    event.key == Key.Escape && state.isDiagnosticsDrawerOpen -> {
                        state.eventSink(WorkbenchUiEvent.SetDiagnosticsDrawerOpen(false))
                        true
                    }
                    // Quick Switcher Dismiss
                    event.key == Key.Escape && state.isQuickSwitcherOpen -> {
                        state.eventSink(WorkbenchUiEvent.DismissQuickSwitcher)
                        true
                    }
                    // Quick Switcher Open (Cmd+P or Cmd+K or Cmd+E or Ctrl+Tab)
                    isCmdOrCtrl && (event.key == Key.P || event.key == Key.K || event.key == Key.E) || (event.isCtrlPressed && event.key == Key.Tab) -> {
                        state.eventSink(WorkbenchUiEvent.TriggerQuickSwitcher)
                        true
                    }
                    // Back and Forward Navigation (Cmd+[ and Cmd+])
                    isCmdOrCtrl && event.key == Key.LeftBracket -> {
                        state.eventSink(WorkbenchUiEvent.NavigateBack)
                        true
                    }
                    isCmdOrCtrl && event.key == Key.RightBracket -> {
                        state.eventSink(WorkbenchUiEvent.NavigateForward)
                        true
                    }
                    // Toggle Secondary Inspector (Cmd+Alt+B or Ctrl+Alt+B)
                    isCmdOrCtrl && isAlt && event.key == Key.B -> {
                        state.eventSink(WorkbenchUiEvent.ToggleInspector)
                        true
                    }
                    // Toggle Primary Sidebar (Cmd+B or Ctrl+B)
                    isCmdOrCtrl && event.key == Key.B -> {
                        state.eventSink(WorkbenchUiEvent.ToggleSidebar)
                        true
                    }
                    // Activity Bar Shortcuts (Cmd+1..5)
                    isCmdOrCtrl && event.key == Key.One -> {
                        state.eventSink(WorkbenchUiEvent.SelectActivity(ActivityItem.EXPLORER))
                        true
                    }
                    isCmdOrCtrl && event.key == Key.Two -> {
                        state.eventSink(WorkbenchUiEvent.SelectActivity(ActivityItem.SEARCH))
                        true
                    }
                    isCmdOrCtrl && event.key == Key.Three -> {
                        state.eventSink(WorkbenchUiEvent.SelectActivity(ActivityItem.KEYRING))
                        true
                    }
                    isCmdOrCtrl && event.key == Key.Four -> {
                        state.eventSink(WorkbenchUiEvent.SelectActivity(ActivityItem.BACKLINKS))
                        true
                    }
                    isCmdOrCtrl && event.key == Key.Five -> {
                        state.eventSink(WorkbenchUiEvent.SelectActivity(ActivityItem.SETTINGS))
                        true
                    }
                    else -> false
                }
            }
    ) {
        val breakpoint = when {
            maxWidth >= 1024.dp -> WorkbenchBreakpoint.EXPANDED
            maxWidth >= 600.dp -> WorkbenchBreakpoint.MEDIUM
            else -> WorkbenchBreakpoint.COMPACT
        }

        Column(modifier = Modifier.fillMaxSize()) {
            // Zone 1: Integrated Window Title Bar (Top)
            IntegratedTitleBar(
                state = state,
                height = if (breakpoint == WorkbenchBreakpoint.COMPACT) spacing.titleBarHeightTouch else spacing.titleBarHeightDesktop,
            )

            // Middle horizontal zone: Activity Bar + Sidebar + Central Area + Inspector
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                // Zone 2: Activity Bar (Leading Edge) - displayed in Medium and Expanded layouts
                if (breakpoint != WorkbenchBreakpoint.COMPACT) {
                    ActivityBar(
                        state = state,
                        width = spacing.activityBarWidthDesktop,
                    )
                }

                // Zone 3: Primary Sidebar
                AnimatedVisibility(
                    visible = state.isSidebarVisible,
                    enter = slideInHorizontally { -it } + fadeIn(),
                    exit = slideOutHorizontally { -it } + fadeOut(),
                ) {
                    PrimarySidebar(
                        state = state,
                        content = sidebarContent,
                    )
                }

                // Zone 4: Central Content / Editor Area
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(colors.surfaceContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    if (editorContent != null) {
                        editorContent(state)
                    } else {
                        DefaultEditorPlaceholder(state = state)
                    }
                }

                // Zone 5: Secondary Inspector Panel (Trailing Edge)
                AnimatedVisibility(
                    visible = state.isInspectorVisible,
                    enter = slideInHorizontally { it } + fadeIn(),
                    exit = slideOutHorizontally { it } + fadeOut(),
                ) {
                    SecondaryInspectorPanel(
                        state = state,
                        content = inspectorContent,
                    )
                }
            }

            // Zone 6: Status Bar (Bottom)
            StatusBar(
                state = state,
                height = if (breakpoint == WorkbenchBreakpoint.COMPACT) spacing.statusBarHeightTouch else spacing.statusBarHeightDesktop,
            )
        }

        // Modal Quick Switcher Dialog Overlay
        QuickSwitcherDialog(state = state)

        // Live Sync Room Network Diagnostics Drawer Overlay
        NetworkDiagnosticsDrawer(state = state)
    }
}

@Composable
private fun DefaultEditorPlaceholder(
    state: WorkbenchUiState,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier = modifier.padding(spacing.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = if (state.activeDocId != null) "Editing ${state.activeDocId}" else "Lava Collaborative Workspace",
            style = typography.titleLarge,
            color = colors.textPrimary,
        )
        Text(
            text = "Root: ${state.activeRootId ?: "Default"} • CRDT Document Session Active",
            style = typography.bodyMedium,
            color = colors.textSecondary,
            modifier = Modifier.padding(top = spacing.xs),
        )
    }
}
