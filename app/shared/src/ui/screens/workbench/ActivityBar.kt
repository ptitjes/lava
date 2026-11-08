package io.github.ptitjes.lava.ui.screens.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
                .padding(vertical = spacing.md),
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
                ExplorerIcon(tint = tint, size = 20.dp)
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
                SearchIcon(tint = tint, size = 20.dp)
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
                KeyringIcon(tint = tint, size = 20.dp)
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
                BacklinksIcon(tint = tint, size = 20.dp)
            }
        }

        // Bottom section: Settings
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            ActivityBarItem(
                isSelected =
                    state.activeActivity == ActivityItem.SETTINGS && state.isSidebarVisible,
                onClick = {
                    if (state.activeActivity == ActivityItem.SETTINGS && state.isSidebarVisible) {
                        state.eventSink(WorkbenchScreen.Event.ToggleSidebar)
                    } else {
                        state.eventSink(WorkbenchScreen.Event.SelectActivity(ActivityItem.SETTINGS))
                    }
                },
            ) { tint ->
                SettingsIcon(tint = tint, size = 20.dp)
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

    Box(
        modifier =
            modifier
                .size(36.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (isSelected) colors.surfaceElevated else Color.Transparent)
                .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (isSelected) {
            // Active indicator pill on left edge
            Box(
                modifier =
                    Modifier.align(Alignment.CenterStart)
                        .width(3.dp)
                        .height(20.dp)
                        .clip(RoundedCornerShape(topEnd = 2.dp, bottomEnd = 2.dp))
                        .background(colors.accentPrimary),
            )
        }
        icon(if (isSelected) colors.textPrimary else colors.textSecondary)
    }
}
