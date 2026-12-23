@file:Suppress("LongMethod", "MagicNumber")

// Shared chrome building blocks for the compact sidebar drawers.

package io.github.ptitjes.lava.ui.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
    val displayName = username.ifBlank { "Local User" }

    Row(
        modifier = modifier.fillMaxWidth().height(52.dp),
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
                Box(
                    modifier =
                        Modifier.size(7.dp)
                            .clip(CircleShape)
                            .background(syncStatusColor(syncStatus)),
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
                Modifier.size(CompactTouchActionSize).semantics {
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

@Composable
internal fun LeftUnderlineTabBar(
    active: ActivityItem,
    onSelect: (ActivityItem) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth().height(48.dp)) {
        UnderlineTabItem(
            label = "Files",
            selected = active == ActivityItem.EXPLORER,
            onClick = { onSelect(ActivityItem.EXPLORER) },
            icon = { tint -> ExplorerIcon(tint = tint, size = 18.dp) },
            modifier = Modifier.weight(1f),
        )
        UnderlineTabItem(
            label = "Search",
            selected = active == ActivityItem.SEARCH,
            onClick = { onSelect(ActivityItem.SEARCH) },
            icon = { tint -> SearchIcon(tint = tint, size = 18.dp) },
            modifier = Modifier.weight(1f),
        )
        UnderlineTabItem(
            label = "Peers",
            selected = active == ActivityItem.KEYRING,
            onClick = { onSelect(ActivityItem.KEYRING) },
            icon = { tint -> KeyringIcon(tint = tint, size = 18.dp) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun RightUnderlineTabBar(
    active: InspectorTab,
    onSelect: (InspectorTab) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth().height(48.dp)) {
        UnderlineTabItem(
            label = "Info",
            selected = active == InspectorTab.METADATA,
            onClick = { onSelect(InspectorTab.METADATA) },
            icon = { tint -> TreeDocumentIcon(tint = tint, size = 16.dp) },
            modifier = Modifier.weight(1f),
        )
        UnderlineTabItem(
            label = "Outline",
            selected = active == InspectorTab.OUTLINE,
            onClick = { onSelect(InspectorTab.OUTLINE) },
            icon = { tint -> ToolWindowOutlineIcon(tint = tint, size = 16.dp) },
            modifier = Modifier.weight(1f),
        )
        UnderlineTabItem(
            label = "Peers",
            selected = active == InspectorTab.ROSTER,
            onClick = { onSelect(InspectorTab.ROSTER) },
            icon = { tint -> KeyringIcon(tint = tint, size = 16.dp) },
            modifier = Modifier.weight(1f),
        )
        UnderlineTabItem(
            label = "Links",
            selected = active == InspectorTab.BACKLINKS,
            onClick = { onSelect(InspectorTab.BACKLINKS) },
            icon = { tint -> BacklinksIcon(tint = tint, size = 16.dp) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun UnderlineTabItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val tint = if (selected) colors.accentPrimary else colors.textSecondary

    Column(
        modifier = modifier.fillMaxHeight().clickable(role = Role.Tab, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Spacer(modifier = Modifier.weight(1f))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            icon(tint)
            LavaText(
                text = label,
                style =
                    LavaTheme.typography.labelMedium.copy(
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                color = tint,
                maxLines = 1,
            )
        }
        Spacer(modifier = Modifier.weight(1f))
        Box(
            modifier =
                Modifier.fillMaxWidth(0.75f)
                    .height(2.5.dp)
                    .clip(CircleShape)
                    .background(if (selected) colors.accentPrimary else Color.Transparent),
        )
    }
}

@Composable
internal fun HairlineDivider() {
    Box(
        modifier = Modifier.fillMaxWidth().height(1.dp).background(LavaTheme.colors.borderSubtle),
    )
}

@Composable
private fun syncStatusColor(status: SyncStatus): Color {
    val colors = LavaTheme.colors
    return when (status) {
        SyncStatus.CONNECTED,
        SyncStatus.SYNCED -> colors.syncConnected
        SyncStatus.CONNECTING -> colors.warning
        SyncStatus.OFFLINE -> colors.textMuted
    }
}

private fun syncStatusLabel(status: SyncStatus): String =
    when (status) {
        SyncStatus.CONNECTED -> "Connected"
        SyncStatus.SYNCED -> "Synced"
        SyncStatus.CONNECTING -> "Syncing…"
        SyncStatus.OFFLINE -> "Offline"
    }
