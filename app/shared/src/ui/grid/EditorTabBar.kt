package io.github.ptitjes.lava.ui.grid

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.circuit.EditorGridUiEvent
import io.github.ptitjes.lava.core.circuit.EditorTab
import io.github.ptitjes.lava.core.circuit.PaneNode
import io.github.ptitjes.lava.core.circuit.SplitOrientation
import io.github.ptitjes.lava.theme.LavaTheme
import io.github.ptitjes.lava.ui.workbench.CloseIcon
import io.github.ptitjes.lava.ui.workbench.PinIcon
import io.github.ptitjes.lava.ui.workbench.SplitHorizontalIcon
import io.github.ptitjes.lava.ui.workbench.SplitVerticalIcon
import io.github.ptitjes.lava.ui.workbench.TearOffIcon

/**
 * Tab header bar for a leaf editor pane.
 */
@Composable
public fun EditorTabBar(
    leaf: PaneNode.Leaf,
    activeTabId: String?,
    eventSink: (EditorGridUiEvent) -> Unit,
    modifier: Modifier = Modifier,
    onTabDragStart: ((EditorTab) -> Unit)? = null,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(spacing.titleBarHeightDesktop)
            .background(colors.surfaceTitleBar),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Tab items strip
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (tab in leaf.tabs) {
                val isActive = tab.id == activeTabId
                EditorTabItem(
                    tab = tab,
                    isActive = isActive,
                    onSelect = { eventSink(EditorGridUiEvent.SelectTab(leaf.id, tab.id)) },
                    onClose = { eventSink(EditorGridUiEvent.CloseTab(tab.id)) },
                    onPin = { eventSink(EditorGridUiEvent.PinTab(tab.id)) },
                    onUnpin = { eventSink(EditorGridUiEvent.UnpinTab(tab.id)) },
                    onDragStart = {
                        eventSink(EditorGridUiEvent.StartTabDrag(tab))
                        onTabDragStart?.invoke(tab)
                    },
                )
            }
        }

        // Action icons on trailing end: Split Horizontal, Split Vertical, Tear Off
        Row(
            modifier = Modifier
                .padding(horizontal = spacing.xs)
                .fillMaxHeight(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            val activeTab = leaf.activeTab
            if (activeTab != null) {
                // Tear off tab to detached desktop window
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { eventSink(EditorGridUiEvent.TearOffTab(activeTab.id)) },
                    contentAlignment = Alignment.Center,
                ) {
                    TearOffIcon(tint = colors.textSecondary, size = 13.dp)
                }
            }

            // Split pane horizontally (side-by-side)
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .clickable { eventSink(EditorGridUiEvent.SplitPane(leaf.id, SplitOrientation.HORIZONTAL)) },
                contentAlignment = Alignment.Center,
            ) {
                SplitHorizontalIcon(tint = colors.textSecondary, size = 13.dp)
            }

            // Split pane vertically (stacked)
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .clickable { eventSink(EditorGridUiEvent.SplitPane(leaf.id, SplitOrientation.VERTICAL)) },
                contentAlignment = Alignment.Center,
            ) {
                SplitVerticalIcon(tint = colors.textSecondary, size = 13.dp)
            }
        }
    }
}

@Composable
public fun EditorTabItem(
    tab: EditorTab,
    isActive: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    onPin: () -> Unit,
    onUnpin: () -> Unit,
    onDragStart: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val tabBackground = when {
        isActive -> colors.surface
        isHovered -> colors.surfaceContainer
        else -> colors.surfaceTitleBar
    }

    val textColor = when {
        isActive -> colors.textPrimary
        isHovered -> colors.textPrimary
        else -> colors.textSecondary
    }

    Box(
        modifier = modifier
            .fillMaxHeight()
            .background(tabBackground)
            .hoverable(interactionSource)
            .pointerInput(tab.id) {
                detectTapGestures(
                    onTap = { onSelect() },
                    onDoubleTap = {
                        if (tab.isPinned) onUnpin() else onPin()
                    },
                )
            }
            .pointerInput(tab.id) {
                detectDragGestures(
                    onDragStart = { onDragStart() },
                    onDrag = { _, _ -> },
                )
            }
            .padding(horizontal = spacing.md),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            // Pinned indicator
            if (tab.isPinned) {
                PinIcon(tint = colors.accentPrimary, size = 12.dp)
            }

            // Document Title
            Text(
                text = tab.title,
                style = typography.labelMedium.copy(
                    fontStyle = if (tab.isPreview) FontStyle.Italic else FontStyle.Normal,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                ),
                color = textColor,
                maxLines = 1,
            )

            // Close button (visible on hover or active when not pinned)
            if (!tab.isPinned) {
                Spacer(modifier = Modifier.width(spacing.xxs))
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .clickable { onClose() },
                    contentAlignment = Alignment.Center,
                ) {
                    CloseIcon(
                        tint = if (isHovered || isActive) colors.textSecondary else colors.textMuted,
                        size = 10.dp,
                    )
                }
            }
        }

        // Active indicator bar at top or bottom
        if (isActive) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(colors.accentPrimary)
            )
        }
    }
}
