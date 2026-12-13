package io.github.ptitjes.lava.ui.workbench

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.contracts.ActivityItem
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.screens.workbench.BacklinksIcon
import io.github.ptitjes.lava.ui.screens.workbench.ExplorerIcon
import io.github.ptitjes.lava.ui.screens.workbench.KeyringIcon
import io.github.ptitjes.lava.ui.screens.workbench.SearchIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
public fun ActivityBar(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
    width: Dp = LavaTheme.spacing.activityBarWidthDesktop,
) {
    SideRail(modifier = modifier, width = width) {
        // Top section: Explorer, Search, Keyring, Backlinks
        SideRailItem(
            selected = state.activeActivity == ActivityItem.EXPLORER && state.isSidebarVisible,
            onClick = {
                if (state.activeActivity == ActivityItem.EXPLORER && state.isSidebarVisible) {
                    state.eventSink(WorkbenchScreen.Event.ToggleSidebar)
                } else {
                    state.eventSink(WorkbenchScreen.Event.SelectActivity(ActivityItem.EXPLORER))
                }
            },
            tooltip = "Explorer",
        ) { tint ->
            ExplorerIcon(tint = tint, size = 20.dp)
        }

        SideRailItem(
            selected = state.activeActivity == ActivityItem.SEARCH && state.isSidebarVisible,
            onClick = {
                if (state.activeActivity == ActivityItem.SEARCH && state.isSidebarVisible) {
                    state.eventSink(WorkbenchScreen.Event.ToggleSidebar)
                } else {
                    state.eventSink(WorkbenchScreen.Event.SelectActivity(ActivityItem.SEARCH))
                }
            },
            tooltip = "Search",
        ) { tint ->
            SearchIcon(tint = tint, size = 20.dp)
        }

        SideRailItem(
            selected = state.activeActivity == ActivityItem.KEYRING && state.isSidebarVisible,
            onClick = {
                if (state.activeActivity == ActivityItem.KEYRING && state.isSidebarVisible) {
                    state.eventSink(WorkbenchScreen.Event.ToggleSidebar)
                } else {
                    state.eventSink(WorkbenchScreen.Event.SelectActivity(ActivityItem.KEYRING))
                }
            },
            tooltip = "Keyring",
        ) { tint ->
            KeyringIcon(tint = tint, size = 20.dp)
        }

        SideRailItem(
            selected = state.activeActivity == ActivityItem.BACKLINKS && state.isSidebarVisible,
            onClick = {
                if (state.activeActivity == ActivityItem.BACKLINKS && state.isSidebarVisible) {
                    state.eventSink(WorkbenchScreen.Event.ToggleSidebar)
                } else {
                    state.eventSink(
                        WorkbenchScreen.Event.SelectActivity(ActivityItem.BACKLINKS),
                    )
                }
            },
            tooltip = "Backlinks",
        ) { tint ->
            BacklinksIcon(tint = tint, size = 20.dp)
        }
    }
}
