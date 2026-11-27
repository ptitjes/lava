package io.github.ptitjes.lava.ui.screens.workbench

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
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
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
internal fun IslandsRightRail(
    activeTab: InspectorTab,
    isRightIslandVisible: Boolean,
    onSelectTab: (InspectorTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing

    Column(
        modifier =
            modifier
                .fillMaxHeight()
                .width(spacing.activityBarWidthDesktop)
                .background(colors.surfaceActivityBar)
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
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val bg =
        when {
            isSelected -> colors.accentPrimary
            isHovered -> colors.surfaceElevated
            else -> Color.Transparent
        }
    val tint = if (isSelected) colors.textOnAccent else colors.textSecondary

    Box(
        modifier =
            modifier
                .size(spacing.railButtonSize)
                .clip(RoundedCornerShape(spacing.smallCornerRadius))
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
