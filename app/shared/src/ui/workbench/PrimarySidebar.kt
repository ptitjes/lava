package io.github.ptitjes.lava.ui.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.circuit.ActivityItem
import io.github.ptitjes.lava.core.circuit.WorkbenchUiEvent
import io.github.ptitjes.lava.core.circuit.WorkbenchUiState
import io.github.ptitjes.lava.theme.LavaTheme

@Composable
public fun PrimarySidebar(
    state: WorkbenchUiState,
    modifier: Modifier = Modifier,
    content: (@Composable () -> Unit)? = null,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier = modifier
            .fillMaxHeight()
            .width(state.sidebarWidthDp.dp)
            .background(colors.surfaceSidebar)
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
        ) {
            // Header
            val title = when (state.activeActivity) {
                ActivityItem.EXPLORER -> "EXPLORER"
                ActivityItem.SEARCH -> "SEARCH"
                ActivityItem.KEYRING -> "KEYRING & PEERS"
                ActivityItem.BACKLINKS -> "BACKLINKS"
                ActivityItem.SETTINGS -> "SETTINGS"
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .padding(horizontal = spacing.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = title,
                    style = typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.textSecondary,
                )
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { state.eventSink(WorkbenchUiEvent.ToggleSidebar) }
                        .padding(2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CloseIcon(tint = colors.textMuted, size = 12.dp)
                }
            }

            // Body
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                if (content != null) {
                    content()
                } else {
                    DefaultSidebarContent(state = state)
                }
            }
        }

        // Draggable Splitter Handle on right edge
        DraggableSplitter(
            onDelta = { delta ->
                val newWidth = state.sidebarWidthDp + delta
                state.eventSink(WorkbenchUiEvent.SetSidebarWidth(newWidth))
            }
        )
    }
}

@Composable
private fun DefaultSidebarContent(
    state: WorkbenchUiState,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        when (state.activeActivity) {
            ActivityItem.EXPLORER -> {
                Text(
                    text = "WORKSPACE ROOTS",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.accentMuted)
                        .padding(horizontal = spacing.sm, vertical = spacing.xs),
                ) {
                    ExplorerIcon(tint = colors.accentPrimary, size = 14.dp)
                    Text(
                        text = state.activeRootId ?: "Default Workspace",
                        style = typography.bodySmall,
                        color = colors.textPrimary,
                    )
                }
                state.activeDocId?.let { docId ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = spacing.lg, top = spacing.xxs),
                    ) {
                        ChevronRightIcon(tint = colors.textMuted, size = 10.dp)
                        Text(
                            text = docId,
                            style = typography.bodySmall,
                            color = colors.accentPrimary,
                        )
                    }
                }
            }
            ActivityItem.SEARCH -> {
                Text(
                    text = "Find in Workspace",
                    style = typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            ActivityItem.KEYRING -> {
                Text(
                    text = "Local Peer & Trusted Keys",
                    style = typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            ActivityItem.BACKLINKS -> {
                Text(
                    text = "Linked References",
                    style = typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            ActivityItem.SETTINGS -> {
                Text(
                    text = "Workbench Preferences",
                    style = typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }
    }
}
