package io.github.ptitjes.lava.ui.screens.workbench.islands

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.screens.tree.TreeDocumentIcon
import io.github.ptitjes.lava.ui.screens.workbench.ActivityItem
import io.github.ptitjes.lava.ui.screens.workbench.BacklinksIcon
import io.github.ptitjes.lava.ui.screens.workbench.ExplorerIcon
import io.github.ptitjes.lava.ui.screens.workbench.InspectorTab
import io.github.ptitjes.lava.ui.screens.workbench.KeyringIcon
import io.github.ptitjes.lava.ui.screens.workbench.NetworkIcon
import io.github.ptitjes.lava.ui.screens.workbench.SearchIcon
import io.github.ptitjes.lava.ui.screens.workbench.SettingsIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme

private val RailDividerWidth = 16.dp

@Composable
internal fun IslandContainer(
    modifier: Modifier = Modifier,
    backgroundColor: Color = IslandsTokens.IslandSurface,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(IslandsTokens.IslandCornerRadius)
    Column(
        modifier =
            modifier
                .clip(shape)
                .background(backgroundColor)
                .border(1.dp, IslandsTokens.IslandBezelBorder, shape),
        content = content,
    )
}

@Composable
internal fun IslandsLeftRail(
    activeActivity: ActivityItem,
    isLeftIslandVisible: Boolean,
    onSelectActivity: (ActivityItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LavaTheme.spacing

    Column(
        modifier =
            modifier
                .fillMaxHeight()
                .width(IslandsTokens.ToolRailWidth)
                .background(IslandsTokens.OuterCanvas)
                .padding(vertical = spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        LeftRailTopIcons(
            activeActivity = activeActivity,
            isLeftIslandVisible = isLeftIslandVisible,
            onSelectActivity = onSelectActivity,
        )

        IslandsRailButton(
            isSelected = isLeftIslandVisible && activeActivity == ActivityItem.SETTINGS,
            onClick = { onSelectActivity(ActivityItem.SETTINGS) },
        ) { tint ->
            SettingsIcon(tint = tint, size = 18.dp)
        }
    }
}

@Composable
private fun LeftRailTopIcons(
    activeActivity: ActivityItem,
    isLeftIslandVisible: Boolean,
    onSelectActivity: (ActivityItem) -> Unit,
) {
    val spacing = LavaTheme.spacing

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        IslandsRailButton(
            isSelected = isLeftIslandVisible && activeActivity == ActivityItem.EXPLORER,
            onClick = { onSelectActivity(ActivityItem.EXPLORER) },
        ) { tint ->
            ExplorerIcon(tint = tint, size = 18.dp)
        }

        IslandsRailButton(
            isSelected = isLeftIslandVisible && activeActivity == ActivityItem.SEARCH,
            onClick = { onSelectActivity(ActivityItem.SEARCH) },
        ) { tint ->
            SearchIcon(tint = tint, size = 18.dp)
        }

        IslandsRailButton(
            isSelected = isLeftIslandVisible && activeActivity == ActivityItem.KEYRING,
            onClick = { onSelectActivity(ActivityItem.KEYRING) },
        ) { tint ->
            KeyringIcon(tint = tint, size = 18.dp)
        }

        IslandsRailButton(
            isSelected = isLeftIslandVisible && activeActivity == ActivityItem.BACKLINKS,
            onClick = { onSelectActivity(ActivityItem.BACKLINKS) },
        ) { tint ->
            BacklinksIcon(tint = tint, size = 18.dp)
        }

        Spacer(modifier = Modifier.height(spacing.xs))
        Box(
            modifier =
                Modifier.width(RailDividerWidth)
                    .height(1.dp)
                    .background(IslandsTokens.OmnibarBorder),
        )
        Spacer(modifier = Modifier.height(spacing.xs))

        IslandsRailButton(
            isSelected = false,
            onClick = { onSelectActivity(ActivityItem.KEYRING) },
        ) { tint ->
            NetworkIcon(tint = tint, size = 18.dp)
        }
    }
}

@Composable
internal fun IslandsRightRail(
    activeTab: InspectorTab,
    isRightIslandVisible: Boolean,
    onSelectTab: (InspectorTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LavaTheme.spacing

    Column(
        modifier =
            modifier
                .fillMaxHeight()
                .width(IslandsTokens.ToolRailWidth)
                .background(IslandsTokens.OuterCanvas)
                .padding(vertical = spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            IslandsRailButton(
                isSelected = isRightIslandVisible && activeTab == InspectorTab.OUTLINE,
                onClick = { onSelectTab(InspectorTab.OUTLINE) },
            ) { tint ->
                OutlineGlyph(tint = tint)
            }

            IslandsRailButton(
                isSelected = isRightIslandVisible && activeTab == InspectorTab.METADATA,
                onClick = { onSelectTab(InspectorTab.METADATA) },
            ) { tint ->
                TreeDocumentIcon(tint = tint, size = 17.dp)
            }

            IslandsRailButton(
                isSelected = isRightIslandVisible && activeTab == InspectorTab.ROSTER,
                onClick = { onSelectTab(InspectorTab.ROSTER) },
            ) { tint ->
                KeyringIcon(tint = tint, size = 17.dp)
            }

            IslandsRailButton(
                isSelected = isRightIslandVisible && activeTab == InspectorTab.BACKLINKS,
                onClick = { onSelectTab(InspectorTab.BACKLINKS) },
            ) { tint ->
                BacklinksIcon(tint = tint, size = 17.dp)
            }
        }

        IslandsRailButton(
            isSelected = false,
            onClick = { onSelectTab(InspectorTab.METADATA) },
        ) { tint ->
            NetworkIcon(tint = tint, size = 17.dp)
        }
    }
}

@Composable
private fun IslandsRailButton(
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable (tint: Color) -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val bg =
        when {
            isSelected -> IslandsTokens.RailActivePill
            isHovered -> IslandsTokens.RailHoverPill
            else -> Color.Transparent
        }
    val tint = if (isSelected) Color.White else IslandsTokens.TextSecondary

    Box(
        modifier =
            modifier
                .size(IslandsTokens.RailButtonSize)
                .clip(RoundedCornerShape(IslandsTokens.SmallCornerRadius))
                .background(bg)
                .hoverable(interactionSource)
                .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        icon(tint)
    }
}

@Composable
internal fun IslandsIconAction(
    isActive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable (tint: Color) -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val bg =
        when {
            isActive -> IslandsTokens.ToolbarPillSurface
            isHovered -> IslandsTokens.RailHoverPill
            else -> Color.Transparent
        }
    val tint = if (isActive) IslandsTokens.TextPrimary else IslandsTokens.TextSecondary

    Box(
        modifier =
            modifier
                .size(26.dp)
                .clip(RoundedCornerShape(IslandsTokens.SmallCornerRadius))
                .background(bg)
                .hoverable(interactionSource)
                .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        icon(tint)
    }
}

@Composable
private fun OutlineGlyph(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(16.dp)) {
        val stroke = 1.6.dp.toPx()
        val ys = listOf(0.22f, 0.5f, 0.78f)
        val xs = listOf(0.15f, 0.30f, 0.30f)
        ys.forEachIndexed { idx, yFrac ->
            val y = size.height * yFrac
            drawLine(
                color = tint,
                start = Offset(size.width * xs[idx], y),
                end = Offset(size.width * 0.88f, y),
                strokeWidth = stroke,
            )
        }
    }
}
