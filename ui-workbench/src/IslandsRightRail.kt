package io.github.ptitjes.lava.ui.workbench

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.contracts.InspectorTab
import io.github.ptitjes.lava.ui.screens.tree.TreeDocumentIcon
import io.github.ptitjes.lava.ui.screens.workbench.BacklinksIcon
import io.github.ptitjes.lava.ui.screens.workbench.KeyringIcon
import io.github.ptitjes.lava.ui.screens.workbench.ToolWindowOutlineIcon

@Composable
internal fun IslandsRightRail(
    activeTab: InspectorTab,
    isRightIslandVisible: Boolean,
    onSelectTab: (InspectorTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    SideRail(modifier = modifier) {
        SideRailItem(
            selected = isRightIslandVisible && activeTab == InspectorTab.OUTLINE,
            onClick = { onSelectTab(InspectorTab.OUTLINE) },
            tooltip = "Outline",
        ) { tint ->
            ToolWindowOutlineIcon(tint = tint, size = 20.dp)
        }

        SideRailItem(
            selected = isRightIslandVisible && activeTab == InspectorTab.METADATA,
            onClick = { onSelectTab(InspectorTab.METADATA) },
            tooltip = "Metadata",
        ) { tint ->
            TreeDocumentIcon(tint = tint, size = 20.dp)
        }

        SideRailItem(
            selected = isRightIslandVisible && activeTab == InspectorTab.ROSTER,
            onClick = { onSelectTab(InspectorTab.ROSTER) },
            tooltip = "Roster",
        ) { tint ->
            KeyringIcon(tint = tint, size = 20.dp)
        }

        SideRailItem(
            selected = isRightIslandVisible && activeTab == InspectorTab.BACKLINKS,
            onClick = { onSelectTab(InspectorTab.BACKLINKS) },
            tooltip = "Backlinks",
        ) { tint ->
            BacklinksIcon(tint = tint, size = 20.dp)
        }
    }
}
