package io.github.ptitjes.lava.ui.screens.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.kit.LavaSelectableIconButton
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
public fun ActivityBar(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
    width: Dp = LavaTheme.spacing.activityBarWidthDesktop,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing

    Column(
        modifier =
            modifier
                .fillMaxHeight()
                .width(width)
                .background(colors.surfaceActivityBar)
                .padding(vertical = spacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // Top section: Explorer, Search, Keyring, Backlinks
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            ActivityBarItem(
                isSelected =
                    state.activeActivity == ActivityItem.EXPLORER && state.isSidebarVisible,
                onClick = {
                    if (state.activeActivity == ActivityItem.EXPLORER && state.isSidebarVisible) {
                        state.eventSink(WorkbenchScreen.Event.ToggleSidebar)
                    } else {
                        state.eventSink(WorkbenchScreen.Event.SelectActivity(ActivityItem.EXPLORER))
                    }
                },
            ) { tint ->
                ExplorerIcon(tint = tint, size = 18.dp)
            }

            ActivityBarItem(
                isSelected = state.activeActivity == ActivityItem.SEARCH && state.isSidebarVisible,
                onClick = {
                    if (state.activeActivity == ActivityItem.SEARCH && state.isSidebarVisible) {
                        state.eventSink(WorkbenchScreen.Event.ToggleSidebar)
                    } else {
                        state.eventSink(WorkbenchScreen.Event.SelectActivity(ActivityItem.SEARCH))
                    }
                },
            ) { tint ->
                SearchIcon(tint = tint, size = 18.dp)
            }

            ActivityBarItem(
                isSelected = state.activeActivity == ActivityItem.KEYRING && state.isSidebarVisible,
                onClick = {
                    if (state.activeActivity == ActivityItem.KEYRING && state.isSidebarVisible) {
                        state.eventSink(WorkbenchScreen.Event.ToggleSidebar)
                    } else {
                        state.eventSink(WorkbenchScreen.Event.SelectActivity(ActivityItem.KEYRING))
                    }
                },
            ) { tint ->
                KeyringIcon(tint = tint, size = 18.dp)
            }

            ActivityBarItem(
                isSelected =
                    state.activeActivity == ActivityItem.BACKLINKS && state.isSidebarVisible,
                onClick = {
                    if (state.activeActivity == ActivityItem.BACKLINKS && state.isSidebarVisible) {
                        state.eventSink(WorkbenchScreen.Event.ToggleSidebar)
                    } else {
                        state.eventSink(
                            WorkbenchScreen.Event.SelectActivity(ActivityItem.BACKLINKS),
                        )
                    }
                },
            ) { tint ->
                BacklinksIcon(tint = tint, size = 18.dp)
            }
        }
    }
}

@Composable
private fun ActivityBarItem(
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable (tint: Color) -> Unit,
) {
    val colors = LavaTheme.colors

    LavaSelectableIconButton(
        selected = isSelected,
        onClick = onClick,
        modifier = modifier.size(LavaTheme.spacing.railButtonSize),
    ) {
        icon(if (isSelected) colors.textPrimary else colors.textSecondary)
    }
}
