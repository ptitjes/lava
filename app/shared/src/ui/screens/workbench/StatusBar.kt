package io.github.ptitjes.lava.ui.screens.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaToggleableIconButton
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
public fun StatusBar(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
    height: Dp = LavaTheme.spacing.statusBarHeightDesktop,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = height)
                .background(colors.surfaceStatusBar)
                .padding(horizontal = spacing.md, vertical = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        // Left section: Breadcrumbs, Sync Status & Network Topology
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            if (state.breadcrumbSegments.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
                ) {
                    state.breadcrumbSegments.forEachIndexed { index, segment ->
                        BreadcrumbSegmentItem(
                            segment = segment,
                            isLast = index == state.breadcrumbSegments.lastIndex,
                            onSelect = {
                                state.eventSink(WorkbenchScreen.Event.NavigateToBreadcrumb(segment))
                            },
                            onSelectSibling = { sibling ->
                                state.eventSink(
                                    WorkbenchScreen.Event.SelectBreadcrumbSibling(sibling),
                                )
                            },
                        )
                        if (index < state.breadcrumbSegments.lastIndex) {
                            LavaText(
                                text = "/",
                                style = typography.labelSmall,
                                color = colors.textMuted.copy(alpha = 0.5f),
                            )
                        }
                    }
                }
            }

            // Sync status pill & Diagnostics drawer toggle
            Row(
                modifier =
                    Modifier.clip(RoundedCornerShape(3.dp))
                        .clickable {
                            state.eventSink(WorkbenchScreen.Event.ToggleDiagnosticsDrawer)
                        }
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                val syncColor =
                    when (state.syncStatus) {
                        SyncStatus.SYNCED,
                        SyncStatus.CONNECTED -> colors.syncConnected
                        SyncStatus.CONNECTING -> colors.syncConnecting
                        SyncStatus.OFFLINE -> colors.syncOffline
                    }
                Box(
                    modifier = Modifier.size(7.dp).clip(CircleShape).background(syncColor),
                )
                LavaText(
                    text = state.syncStatus.name.lowercase().replaceFirstChar { it.uppercase() },
                    style = typography.labelSmall,
                    color = colors.textSecondary,
                )
            }

            // Topology & Collaborators
            val peerSuffix = if (state.collaboratorCount != 1) "s" else ""
            LavaText(
                text = "${state.networkTopology} • ${state.collaboratorCount} peer$peerSuffix",
                style = typography.labelSmall,
                color = colors.textMuted,
            )
        }

        // Center / Right section: Lamport Epoch, Word Count, Cursor Position
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            // Lamport clock
            LavaText(
                text = "Epoch: ${state.lamportEpoch}",
                style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = colors.textMuted,
            )

            // Word count
            if (state.wordCount > 0) {
                LavaText(
                    text = "${state.wordCount} words",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
            }

            // Cursor offset / line-col
            state.cursorPosition?.let { cursor ->
                LavaText(
                    text = "Ln ${cursor.line}, Col ${cursor.column}",
                    style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = colors.textSecondary,
                )
            }

            // Diagnostics Button
            LavaToggleableIconButton(
                checked = state.isDiagnosticsDrawerOpen,
                onCheckedChange = {
                    state.eventSink(WorkbenchScreen.Event.ToggleDiagnosticsDrawer)
                },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    NetworkIcon(
                        tint =
                            if (state.isDiagnosticsDrawerOpen) colors.accentPrimary
                            else colors.textMuted,
                        size = 12.dp,
                    )
                    LavaText(
                        text = "Diagnostics",
                        style = typography.labelSmall,
                        color =
                            if (state.isDiagnosticsDrawerOpen) colors.accentPrimary
                            else colors.textMuted,
                    )
                }
            }
        }
    }
}
