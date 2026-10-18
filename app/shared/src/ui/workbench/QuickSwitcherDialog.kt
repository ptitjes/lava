package io.github.ptitjes.lava.ui.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.circuit.WorkbenchUiEvent
import io.github.ptitjes.lava.core.circuit.WorkbenchUiState
import io.github.ptitjes.lava.theme.LavaTheme

@Composable
public fun QuickSwitcherDialog(
    state: WorkbenchUiState,
    modifier: Modifier = Modifier,
) {
    if (!state.isQuickSwitcherOpen) return

    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    var searchQuery by remember { mutableStateOf("") }

    // Scrim overlay
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable { state.eventSink(WorkbenchUiEvent.DismissQuickSwitcher) },
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = modifier
                .padding(top = 64.dp)
                .width(560.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surfaceElevated)
                .clickable(enabled = false) {} // Prevent click-through
                .padding(spacing.md),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            // Search input field
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.surfaceContainer)
                    .padding(horizontal = spacing.md, vertical = spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                SearchIcon(tint = colors.accentPrimary, size = 18.dp)
                TextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text(
                            text = "Search documents, actions, or type '>' for commands…",
                            style = typography.bodyMedium,
                            color = colors.textMuted,
                        )
                    },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        cursorColor = colors.accentPrimary,
                        focusedTextColor = colors.textPrimary,
                        unfocusedTextColor = colors.textPrimary,
                    ),
                    textStyle = typography.bodyMedium,
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }

            // Results / Suggestions placeholder list
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing.xxs),
            ) {
                QuickSwitcherItem(
                    title = "Toggle Primary Sidebar",
                    subtitle = "Command",
                    shortcut = "⌘B",
                    onClick = {
                        state.eventSink(WorkbenchUiEvent.ToggleSidebar)
                        state.eventSink(WorkbenchUiEvent.DismissQuickSwitcher)
                    }
                )
                QuickSwitcherItem(
                    title = "Toggle Secondary Inspector",
                    subtitle = "Command",
                    shortcut = "⌘⌥B",
                    onClick = {
                        state.eventSink(WorkbenchUiEvent.ToggleInspector)
                        state.eventSink(WorkbenchUiEvent.DismissQuickSwitcher)
                    }
                )
                state.activeDocId?.let { docId ->
                    QuickSwitcherItem(
                        title = docId,
                        subtitle = "Active Document (${state.activeRootId ?: "Workspace"})",
                        shortcut = "Current",
                        onClick = {
                            state.eventSink(WorkbenchUiEvent.DismissQuickSwitcher)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickSwitcherItem(
    title: String,
    subtitle: String,
    shortcut: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = spacing.md, vertical = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Text(
                text = title,
                style = typography.bodyMedium,
                color = colors.textPrimary,
            )
            Text(
                text = subtitle,
                style = typography.labelSmall,
                color = colors.textMuted,
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(3.dp))
                .background(colors.surfaceContainer)
                .padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
            Text(
                text = shortcut,
                style = typography.labelSmall,
                color = colors.textSecondary,
            )
        }
    }
}
