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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.circuit.InspectorTab
import io.github.ptitjes.lava.core.circuit.WorkbenchUiEvent
import io.github.ptitjes.lava.core.circuit.WorkbenchUiState
import io.github.ptitjes.lava.theme.LavaTheme

@Composable
public fun SecondaryInspectorPanel(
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
            .width(state.inspectorWidthDp.dp)
            .background(colors.surfaceSidebar)
    ) {
        // Draggable Splitter Handle on left edge
        DraggableSplitter(
            onDelta = { delta ->
                // Dragging left increases width, dragging right decreases width
                val newWidth = state.inspectorWidthDp - delta
                state.eventSink(WorkbenchUiEvent.SetInspectorWidth(newWidth))
            }
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
        ) {
            // Header with tabs and close button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .padding(horizontal = spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                // Tab selectors
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
                ) {
                    InspectorTabButton(
                        label = "Info",
                        isSelected = state.activeInspectorTab == InspectorTab.METADATA,
                        onClick = { state.eventSink(WorkbenchUiEvent.SelectInspectorTab(InspectorTab.METADATA)) }
                    )
                    InspectorTabButton(
                        label = "Outline",
                        isSelected = state.activeInspectorTab == InspectorTab.OUTLINE,
                        onClick = { state.eventSink(WorkbenchUiEvent.SelectInspectorTab(InspectorTab.OUTLINE)) }
                    )
                    InspectorTabButton(
                        label = "Peers",
                        isSelected = state.activeInspectorTab == InspectorTab.ROSTER,
                        onClick = { state.eventSink(WorkbenchUiEvent.SelectInspectorTab(InspectorTab.ROSTER)) }
                    )
                    InspectorTabButton(
                        label = "Links",
                        isSelected = state.activeInspectorTab == InspectorTab.BACKLINKS,
                        onClick = { state.eventSink(WorkbenchUiEvent.SelectInspectorTab(InspectorTab.BACKLINKS)) }
                    )
                }

                // Close Button
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { state.eventSink(WorkbenchUiEvent.ToggleInspector) }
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
                    DefaultInspectorContent(state = state)
                }
            }
        }
    }
}

@Composable
private fun InspectorTabButton(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (isSelected) colors.surfaceElevated else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = spacing.sm, vertical = spacing.xxs),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = typography.labelSmall.copy(
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
            ),
            color = if (isSelected) colors.textPrimary else colors.textMuted,
        )
    }
}

@Composable
private fun DefaultInspectorContent(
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
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        when (state.activeInspectorTab) {
            InspectorTab.METADATA -> {
                Text(
                    text = "DOCUMENT METADATA",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
                InspectorItem(label = "Root ID", value = state.activeRootId ?: "None")
                InspectorItem(label = "Document ID", value = state.activeDocId ?: "None")
                InspectorItem(label = "Lamport Epoch", value = "L: ${state.lamportEpoch}")
                InspectorItem(label = "Word Count", value = "${state.wordCount} words")
                state.cursorPosition?.let { cursor ->
                    InspectorItem(
                        label = "Cursor Offset",
                        value = "Ln ${cursor.line}, Col ${cursor.column} (${cursor.offset})"
                    )
                }
            }
            InspectorTab.OUTLINE -> {
                Text(
                    text = "DOCUMENT OUTLINE",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
                Text(
                    text = "No headings detected in current document.",
                    style = typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            InspectorTab.ROSTER -> {
                Text(
                    text = "ACTIVE COLLABORATORS (${state.collaboratorCount})",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.surfaceContainer)
                        .padding(spacing.sm),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(colors.syncConnected)
                    )
                    Text(
                        text = "Local User (You)",
                        style = typography.bodySmall,
                        color = colors.textPrimary,
                    )
                }
            }
            InspectorTab.BACKLINKS -> {
                Text(
                    text = "INCOMING BACKLINKS",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
                Text(
                    text = "No backlink references found.",
                    style = typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun InspectorItem(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = typography.bodySmall,
            color = colors.textSecondary,
        )
        Text(
            text = value,
            style = typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = colors.textPrimary,
        )
    }
}
