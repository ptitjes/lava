package io.github.ptitjes.lava.ui.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.circuit.SyncStatus
import io.github.ptitjes.lava.core.circuit.WorkbenchUiEvent
import io.github.ptitjes.lava.core.circuit.WorkbenchUiState
import io.github.ptitjes.lava.theme.LavaTheme

@Composable
public fun IntegratedTitleBar(
    state: WorkbenchUiState,
    modifier: Modifier = Modifier,
    height: Dp = LavaTheme.spacing.titleBarHeightDesktop,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(colors.surfaceTitleBar)
            .padding(horizontal = spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        // Leading section: Window decoration placeholder & Breadcrumb navigation
        Row(
            modifier = Modifier.weight(1f, fill = false),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            // Window Traffic Lights / Logo placeholder
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFFF5F56))
                )
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFFFBD2E))
                )
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF27C93F))
                )
            }

            Spacer(modifier = Modifier.width(spacing.sm))

            // Breadcrumb path
            if (state.breadcrumbs.isNotEmpty()) {
                state.breadcrumbs.forEachIndexed { index, segment ->
                    if (index > 0) {
                        ChevronRightIcon(tint = colors.textMuted, size = 12.dp)
                    }
                    Text(
                        text = segment,
                        style = typography.titleSmall,
                        color = if (index == state.breadcrumbs.lastIndex) colors.textPrimary else colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Text(
                    text = "Lava Workbench",
                    style = typography.titleSmall,
                    color = colors.textPrimary,
                )
            }
        }

        // Center section: Quick Switcher Omnibar Trigger
        Box(
            modifier = Modifier
                .weight(1.2f, fill = false)
                .clip(RoundedCornerShape(4.dp))
                .background(colors.surfaceContainer)
                .clickable { state.eventSink(WorkbenchUiEvent.TriggerQuickSwitcher) }
                .padding(horizontal = spacing.lg, vertical = spacing.xs),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                SearchIcon(tint = colors.textSecondary, size = 14.dp)
                Text(
                    text = "Search or type a command…",
                    style = typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(colors.borderSubtle)
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = "⌘P",
                        style = typography.labelSmall,
                        color = colors.textMuted,
                    )
                }
            }
        }

        // Trailing section: Sync Status Indicator & Panel Toggles
        Row(
            modifier = Modifier.weight(1f, fill = false),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            // Sync status badge
            val syncColor = when (state.syncStatus) {
                SyncStatus.CONNECTED, SyncStatus.SYNCED -> colors.syncConnected
                SyncStatus.CONNECTING -> colors.syncConnecting
                SyncStatus.OFFLINE -> colors.syncOffline
            }
            val syncLabel = when (state.syncStatus) {
                SyncStatus.SYNCED -> "In Sync"
                SyncStatus.CONNECTED -> "Connected"
                SyncStatus.CONNECTING -> "Syncing…"
                SyncStatus.OFFLINE -> "Offline"
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .padding(horizontal = spacing.sm, vertical = spacing.xs),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(syncColor)
                )
                Text(
                    text = syncLabel,
                    style = typography.labelSmall,
                    color = colors.textSecondary,
                )
            }

            Spacer(modifier = Modifier.width(spacing.sm))

            // Sidebar toggle button
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .clickable { state.eventSink(WorkbenchUiEvent.ToggleSidebar) }
                    .padding(4.dp),
                contentAlignment = Alignment.Center,
            ) {
                SidebarToggleIcon(
                    tint = if (state.isSidebarVisible) colors.accentPrimary else colors.textSecondary,
                    size = 16.dp,
                )
            }

            // Inspector toggle button
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .clickable { state.eventSink(WorkbenchUiEvent.ToggleInspector) }
                    .padding(4.dp),
                contentAlignment = Alignment.Center,
            ) {
                InspectorToggleIcon(
                    tint = if (state.isInspectorVisible) colors.accentPrimary else colors.textSecondary,
                    size = 16.dp,
                )
            }
        }
    }
}
