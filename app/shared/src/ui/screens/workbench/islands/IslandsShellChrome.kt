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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.tree.TreeShareIcon
import io.github.ptitjes.lava.ui.screens.workbench.ChevronDownIcon
import io.github.ptitjes.lava.ui.screens.workbench.DeviceLaptopIcon
import io.github.ptitjes.lava.ui.screens.workbench.InspectorToggleIcon
import io.github.ptitjes.lava.ui.screens.workbench.NetworkIcon
import io.github.ptitjes.lava.ui.screens.workbench.SearchIcon
import io.github.ptitjes.lava.ui.screens.workbench.SettingsIcon
import io.github.ptitjes.lava.ui.screens.workbench.SidebarToggleIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme

private val ToolbarWorkspaceGradientWidth = 340.dp
private val TrafficLightSize = 10.dp
private val WorkspaceBadgeSize = 20.dp
private val SplitIconSize = 14.dp

@Composable
internal fun IslandsMainToolbar(
    state: IslandsMockupState,
    onToggleLeftIsland: () -> Unit,
    onToggleRightIsland: () -> Unit,
    onToggleSplit: () -> Unit,
    onSelectSearch: () -> Unit,
    onSelectSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LavaTheme.spacing

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(IslandsTokens.MainToolbarHeight)
                .background(IslandsTokens.OuterCanvas),
    ) {
        Box(
            modifier =
                Modifier.width(ToolbarWorkspaceGradientWidth)
                    .fillMaxHeight()
                    .background(
                        Brush.horizontalGradient(
                            colors =
                                listOf(
                                    IslandsTokens.ToolbarGradientStart,
                                    IslandsTokens.ToolbarGradientEnd,
                                ),
                        ),
                    ),
        )

        Row(
            modifier = Modifier.fillMaxWidth().fillMaxHeight().padding(horizontal = spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ToolbarLeadingGroup(onNavigateSearch = onSelectSearch)
            IslandsOmnibarTrigger(onClick = onSelectSearch)
            ToolbarTrailingGroup(
                state = state,
                onToggleLeftIsland = onToggleLeftIsland,
                onToggleRightIsland = onToggleRightIsland,
                onToggleSplit = onToggleSplit,
                onSelectSettings = onSelectSettings,
            )
        }
    }
}

@Composable
private fun ToolbarLeadingGroup(
    onNavigateSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LavaTheme.spacing

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        ToolbarTrafficLights()
        Spacer(modifier = Modifier.width(spacing.xs))
        IslandsToolbarPill(
            leading = { WorkspaceMonogramBadge() },
            label = "MainWorkspace",
            showChevron = true,
            emphasized = true,
            onClick = {},
        )
        IslandsToolbarPill(
            leading = { TreeShareIcon(tint = IslandsTokens.TextSecondary, size = 13.dp) },
            label = "DirectP2P",
            showChevron = true,
            onClick = onNavigateSearch,
        )
        ToolbarHistoryArrows()
    }
}

@Composable
private fun ToolbarTrafficLights() {
    val spacing = LavaTheme.spacing
    Row(
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(TrafficLightSize)
                .clip(CircleShape)
                .background(IslandsTokens.TrafficLightClose),
        )
        Box(
            Modifier.size(TrafficLightSize)
                .clip(CircleShape)
                .background(IslandsTokens.TrafficLightMinimize),
        )
        Box(
            Modifier.size(TrafficLightSize)
                .clip(CircleShape)
                .background(IslandsTokens.TrafficLightZoom),
        )
    }
}

@Composable
private fun ToolbarHistoryArrows() {
    val typography = LavaTheme.typography
    Row(
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LavaText(
            text = "‹",
            style = typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = IslandsTokens.TextSecondary,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        LavaText(
            text = "›",
            style = typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = IslandsTokens.TextMuted,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

@Composable
private fun WorkspaceMonogramBadge() {
    Box(
        modifier =
            Modifier.size(WorkspaceBadgeSize)
                .clip(RoundedCornerShape(5.dp))
                .background(
                    Brush.linearGradient(
                        listOf(
                            IslandsTokens.WorkspaceBadgeStart,
                            IslandsTokens.WorkspaceBadgeEnd,
                        ),
                    ),
                ),
        contentAlignment = Alignment.Center,
    ) {
        LavaText(
            text = "L",
            style =
                LavaTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                ),
            color = Color.White,
        )
    }
}

@Composable
private fun ToolbarTrailingGroup(
    state: IslandsMockupState,
    onToggleLeftIsland: () -> Unit,
    onToggleRightIsland: () -> Unit,
    onToggleSplit: () -> Unit,
    onSelectSettings: () -> Unit,
) {
    val spacing = LavaTheme.spacing
    val colors = LavaTheme.colors

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        IslandsToolbarPill(
            leading = {
                Box(
                    modifier =
                        Modifier.size(7.dp).clip(CircleShape).background(colors.syncConnected),
                )
                DeviceLaptopIcon(tint = IslandsTokens.TextSecondary, size = 13.dp)
            },
            label = "device-1",
            showChevron = true,
            onClick = {},
        )
        IslandsIconAction(isActive = state.isSplitView, onClick = onToggleSplit) { tint ->
            SplitEditorGlyph(tint = tint)
        }
        IslandsIconAction(isActive = state.isLeftIslandVisible, onClick = onToggleLeftIsland) { tint
            ->
            SidebarToggleIcon(tint = tint, size = 15.dp)
        }
        IslandsIconAction(isActive = state.isRightIslandVisible, onClick = onToggleRightIsland) {
            tint ->
            InspectorToggleIcon(tint = tint, size = 15.dp)
        }
        IslandsIconAction(isActive = false, onClick = onSelectSettings) { tint ->
            SettingsIcon(tint = tint, size = 15.dp)
        }
    }
}

@Composable
private fun IslandsToolbarPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leading: @Composable () -> Unit = {},
    showChevron: Boolean = false,
    emphasized: Boolean = false,
) {
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Row(
        modifier =
            modifier
                .height(26.dp)
                .clip(RoundedCornerShape(IslandsTokens.SmallCornerRadius))
                .background(if (isHovered) IslandsTokens.ToolbarPillSurface else Color.Transparent)
                .hoverable(interactionSource)
                .clickable(onClick = onClick)
                .padding(horizontal = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        leading()
        LavaText(
            text = label,
            style =
                typography.bodySmall.copy(
                    fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Medium,
                ),
            color = IslandsTokens.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (showChevron) {
            ChevronDownIcon(tint = IslandsTokens.TextSecondary, size = 10.dp)
        }
    }
}

@Composable
private fun IslandsOmnibarTrigger(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val shape = RoundedCornerShape(IslandsTokens.PillCornerRadius)

    Row(
        modifier =
            modifier
                .width(IslandsTokens.OmnibarWidth)
                .height(IslandsTokens.OmnibarHeight)
                .clip(shape)
                .background(IslandsTokens.OmnibarSurface)
                .border(1.dp, IslandsTokens.OmnibarBorder, shape)
                .clickable(onClick = onClick)
                .padding(horizontal = spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            SearchIcon(tint = IslandsTokens.TextMuted, size = 13.dp)
            LavaText(
                text = "Search or jump...",
                style = typography.labelMedium,
                color = IslandsTokens.TextMuted,
            )
        }
        Box(
            modifier =
                Modifier.clip(RoundedCornerShape(4.dp))
                    .background(IslandsTokens.ToolbarPillSurface)
                    .padding(horizontal = 5.dp, vertical = 1.dp),
        ) {
            LavaText(
                text = "⌘K",
                style =
                    typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 10.sp),
                color = IslandsTokens.TextSecondary,
            )
        }
    }
}

@Composable
internal fun IslandsStatusBar(
    activeDocTitle: String,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .height(IslandsTokens.StatusBarHeight)
                .background(IslandsTokens.OuterCanvas)
                .padding(horizontal = spacing.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            LavaText(
                text = "MainWorkspace  ›  docs  ›  $activeDocTitle",
                style = typography.statusLabel,
                color = IslandsTokens.TextSecondary,
            )
            LavaText(text = "•", style = typography.statusLabel, color = IslandsTokens.TextMuted)
            Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(colors.syncConnected))
            LavaText(
                text = "Synced · DirectP2P (2 peers)",
                style = typography.statusLabel,
                color = IslandsTokens.TextSecondary,
            )
        }

        StatusBarTrailingMetrics()
    }
}

@Composable
private fun StatusBarTrailingMetrics() {
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.lg),
    ) {
        LavaText(
            text = "Epoch: 1587",
            style = typography.statusLabel.copy(fontFamily = FontFamily.Monospace),
            color = IslandsTokens.TextMuted,
        )
        LavaText(
            text = "237 words",
            style = typography.statusLabel,
            color = IslandsTokens.TextMuted,
        )
        LavaText(
            text = "Ln 1, Col 1",
            style = typography.statusLabel.copy(fontFamily = FontFamily.Monospace),
            color = IslandsTokens.TextSecondary,
        )
        LavaText(text = "MD-LD", style = typography.statusLabel, color = IslandsTokens.TextMuted)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            NetworkIcon(tint = IslandsTokens.TextMuted, size = 12.dp)
            LavaText(
                text = "Diagnostics",
                style = typography.statusLabel,
                color = IslandsTokens.TextMuted,
            )
        }
    }
}

@Composable
private fun SplitEditorGlyph(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(SplitIconSize)) {
        val stroke = 1.4.dp.toPx()
        drawRoundRect(
            color = tint,
            topLeft = Offset(stroke / 2f, stroke / 2f),
            size = Size(size.width - stroke, size.height - stroke),
            cornerRadius = CornerRadius(2.dp.toPx()),
            style = Stroke(width = stroke),
        )
        drawLine(
            color = tint,
            start = Offset(size.width / 2f, stroke),
            end = Offset(size.width / 2f, size.height - stroke),
            strokeWidth = stroke,
        )
    }
}
