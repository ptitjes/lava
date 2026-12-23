@file:Suppress("LongMethod", "MagicNumber")

// Shared chrome building blocks for the compact sidebar drawers.

package io.github.ptitjes.lava.ui.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.components.AvatarCircle
import io.github.ptitjes.lava.ui.contracts.ActivityItem
import io.github.ptitjes.lava.ui.contracts.InspectorTab
import io.github.ptitjes.lava.ui.contracts.SyncStatus
import io.github.ptitjes.lava.ui.kit.LavaIconButton
import io.github.ptitjes.lava.ui.kit.LavaIndicatorLed
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.tree.TreeDocumentIcon
import io.github.ptitjes.lava.ui.screens.workbench.BacklinksIcon
import io.github.ptitjes.lava.ui.screens.workbench.CloseIcon
import io.github.ptitjes.lava.ui.screens.workbench.ExplorerIcon
import io.github.ptitjes.lava.ui.screens.workbench.KeyringIcon
import io.github.ptitjes.lava.ui.screens.workbench.LocalToolWindowActionButtonSize
import io.github.ptitjes.lava.ui.screens.workbench.SearchIcon
import io.github.ptitjes.lava.ui.screens.workbench.SettingsIcon
import io.github.ptitjes.lava.ui.screens.workbench.ToolWindowHeaderActionsState
import io.github.ptitjes.lava.ui.screens.workbench.ToolWindowOutlineIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
internal fun ProfileAndSettingsRow(
    username: String,
    syncStatus: SyncStatus,
    onOpenSettings: () -> Unit,
    onOpenDevices: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val displayName = username.trim()

    Row(
        modifier = modifier.fillMaxWidth().height(CompactTopIslandButtonSize),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AvatarCircle(
            text = displayName.take(2),
            size = 36.dp,
            textColor = colors.accentPrimary,
            backgroundColor = colors.accentMuted,
        )

        Column(
            modifier = Modifier.weight(1f).clickable(onClick = onOpenDevices),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            LavaText(
                text = displayName,
                style = typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                LavaIndicatorLed(
                    color = syncStatusLedColor(syncStatus),
                )
                LavaText(
                    text = subtitle ?: syncStatusLabel(syncStatus),
                    style = typography.labelSmall,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        LavaIconButton(
            onClick = onOpenSettings,
            modifier =
                Modifier.size(CompactTopIslandButtonSize).semantics {
                    contentDescription = "Settings"
                },
        ) {
            SettingsIcon(tint = colors.textPrimary, size = 22.dp)
        }
    }
}

@Composable
internal fun BottomToolWindowActionBar(
    headerActionsState: ToolWindowHeaderActionsState,
    activeActivity: ActivityItem,
    onOpenQuickSwitcher: () -> Unit,
    onClose: () -> Unit,
    surfaceColor: Color = LavaTheme.colors.surfaceSidebar,
) {
    val colors = LavaTheme.colors
    val capturedActions = headerActionsState.actions

    Row(
        modifier =
            Modifier.fillMaxWidth()
                .height(60.dp)
                .background(surfaceColor)
                .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        CompositionLocalProvider(
            LocalToolWindowActionButtonSize provides CompactTouchActionSize,
        ) {
            if (capturedActions != null) {
                capturedActions()
            } else {
                FallbackActivityActions(
                    activeActivity = activeActivity,
                    onOpenQuickSwitcher = onOpenQuickSwitcher,
                )
            }
        }

        LavaIconButton(
            onClick = onClose,
            modifier =
                Modifier.size(CompactTouchActionSize).semantics {
                    contentDescription = "Close sidebar"
                },
        ) {
            CloseIcon(tint = colors.textMuted, size = 20.dp)
        }
    }
}

@Composable
private fun RowScope.FallbackActivityActions(
    activeActivity: ActivityItem,
    onOpenQuickSwitcher: () -> Unit,
) {
    val colors = LavaTheme.colors
    when (activeActivity) {
        ActivityItem.SEARCH -> {
            LavaIconButton(
                onClick = onOpenQuickSwitcher,
                modifier = Modifier.size(CompactTouchActionSize),
            ) {
                SearchIcon(tint = colors.textPrimary, size = 22.dp)
            }
        }
        else -> {
            Spacer(modifier = Modifier.width(8.dp))
        }
    }
}

private const val ACTIVE_TAB_BORDER_ALPHA = 0.6f

@Composable
internal fun LeftSidebarTabBar(
    active: ActivityItem,
    onSelect: (ActivityItem) -> Unit,
) {
    val spacing = LavaTheme.spacing
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .padding(horizontal = spacing.sm, vertical = spacing.xxs)
                .height(spacing.editorTabBarHeightDesktop),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        SidebarTabItem(
            label = "Files",
            selected = active == ActivityItem.EXPLORER,
            onClick = { onSelect(ActivityItem.EXPLORER) },
            icon = { tint -> ExplorerIcon(tint = tint, size = 16.dp) },
            modifier = Modifier.weight(1f),
        )
        SidebarTabItem(
            label = "Search",
            selected = active == ActivityItem.SEARCH,
            onClick = { onSelect(ActivityItem.SEARCH) },
            icon = { tint -> SearchIcon(tint = tint, size = 16.dp) },
            modifier = Modifier.weight(1f),
        )
        SidebarTabItem(
            label = "Peers",
            selected = active == ActivityItem.KEYRING,
            onClick = { onSelect(ActivityItem.KEYRING) },
            icon = { tint -> KeyringIcon(tint = tint, size = 16.dp) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun RightSidebarTabBar(
    active: InspectorTab,
    onSelect: (InspectorTab) -> Unit,
) {
    val spacing = LavaTheme.spacing
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .padding(horizontal = spacing.sm, vertical = spacing.xxs)
                .height(spacing.editorTabBarHeightDesktop),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        SidebarTabItem(
            label = "Info",
            selected = active == InspectorTab.METADATA,
            onClick = { onSelect(InspectorTab.METADATA) },
            icon = { tint -> TreeDocumentIcon(tint = tint, size = 14.dp) },
            modifier = Modifier.weight(1f),
        )
        SidebarTabItem(
            label = "Outline",
            selected = active == InspectorTab.OUTLINE,
            onClick = { onSelect(InspectorTab.OUTLINE) },
            icon = { tint -> ToolWindowOutlineIcon(tint = tint, size = 14.dp) },
            modifier = Modifier.weight(1f),
        )
        SidebarTabItem(
            label = "Peers",
            selected = active == InspectorTab.ROSTER,
            onClick = { onSelect(InspectorTab.ROSTER) },
            icon = { tint -> KeyringIcon(tint = tint, size = 14.dp) },
            modifier = Modifier.weight(1f),
        )
        SidebarTabItem(
            label = "Links",
            selected = active == InspectorTab.BACKLINKS,
            onClick = { onSelect(InspectorTab.BACKLINKS) },
            icon = { tint -> BacklinksIcon(tint = tint, size = 14.dp) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SidebarTabItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val tabShape = RoundedCornerShape(spacing.smallCornerRadius)
    val background =
        when {
            selected -> colors.accentSelected
            isHovered -> colors.surfaceElevated
            else -> Color.Transparent
        }
    val borderColor =
        when {
            selected -> colors.accentPrimary.copy(alpha = ACTIVE_TAB_BORDER_ALPHA)
            else -> Color.Transparent
        }
    val tint = if (selected) colors.textPrimary else colors.textSecondary

    Row(
        modifier =
            modifier
                .padding(vertical = spacing.xs)
                .fillMaxHeight()
                .clip(tabShape)
                .background(background, tabShape)
                .border(1.dp, borderColor, tabShape)
                .hoverable(interactionSource)
                .selectable(
                    selected = selected,
                    onClick = onClick,
                    role = Role.Tab,
                    interactionSource = interactionSource,
                    indication = null,
                )
                .padding(horizontal = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs, Alignment.CenterHorizontally),
    ) {
        icon(tint)
        LavaText(
            text = label,
            style =
                typography.labelMedium.copy(
                    lineHeight = typography.labelMedium.fontSize,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                ),
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun HairlineDivider() {
    Box(
        modifier = Modifier.fillMaxWidth().height(1.dp).background(LavaTheme.colors.borderSubtle),
    )
}
