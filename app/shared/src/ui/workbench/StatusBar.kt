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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.circuit.SyncStatus
import io.github.ptitjes.lava.core.circuit.WorkbenchUiEvent
import io.github.ptitjes.lava.core.circuit.WorkbenchUiState
import io.github.ptitjes.lava.theme.LavaTheme

@Composable
public fun StatusBar(
    state: WorkbenchUiState,
    modifier: Modifier = Modifier,
    height: Dp = LavaTheme.spacing.statusBarHeightDesktop,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(colors.surfaceStatusBar)
            .padding(horizontal = spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        // Left Section: Network Topology & Status Text
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            // Topology & Sync Indicator (Clickable Drawer Trigger)
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable { state.eventSink(WorkbenchUiEvent.ToggleDiagnosticsDrawer) }
                    .padding(horizontal = 4.dp, vertical = 2.dp)
                    .testTag("status_bar_sync_trigger"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                val dotColor = when (state.syncStatus) {
                    SyncStatus.CONNECTED, SyncStatus.SYNCED -> colors.syncConnected
                    SyncStatus.CONNECTING -> colors.syncConnecting
                    SyncStatus.OFFLINE -> colors.syncOffline
                }
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Text(
                    text = state.networkTopology,
                    style = typography.statusLabel,
                    color = colors.textSecondary,
                )
            }

            // General Status Text
            Text(
                text = state.statusText,
                style = typography.statusLabel,
                color = colors.textMuted,
            )
        }

        // Right Section: Metrics (Peers, Lamport Epoch, Cursor Position, Word Count)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.lg),
        ) {
            // Collaborator Count
            Text(
                text = "${state.collaboratorCount} peer${if (state.collaboratorCount == 1) "" else "s"}",
                style = typography.statusLabel,
                color = colors.textSecondary,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable { state.eventSink(WorkbenchUiEvent.ToggleDiagnosticsDrawer) }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )

            // Lamport Epoch
            Text(
                text = "L: ${state.lamportEpoch}",
                style = typography.statusLabel,
                color = colors.textSecondary,
            )

            // Cursor Position (if active)
            state.cursorPosition?.let { cursor ->
                Text(
                    text = "Ln ${cursor.line}, Col ${cursor.column}",
                    style = typography.statusLabel,
                    color = colors.textSecondary,
                )
            }

            // Total Word Count
            Text(
                text = "${state.wordCount} words",
                style = typography.statusLabel,
                color = colors.textSecondary,
            )
        }
    }
}
