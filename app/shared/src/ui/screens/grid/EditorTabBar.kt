package io.github.ptitjes.lava.ui.screens.grid

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.workspace.DockQuadrant
import io.github.ptitjes.lava.core.workspace.EditorTab
import io.github.ptitjes.lava.core.workspace.PaneNode
import io.github.ptitjes.lava.core.workspace.SplitOrientation
import io.github.ptitjes.lava.ui.screens.workbench.CloseIcon
import io.github.ptitjes.lava.ui.screens.workbench.PinIcon
import io.github.ptitjes.lava.ui.screens.workbench.SplitHorizontalIcon
import io.github.ptitjes.lava.ui.screens.workbench.SplitVerticalIcon
import io.github.ptitjes.lava.ui.screens.workbench.TearOffIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme

/** Tab header bar for a leaf editor pane. */
@Composable
public fun EditorTabBar(
    leaf: PaneNode.Leaf,
    activeTabId: String?,
    eventSink: (EditorGridScreen.Event) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .height(spacing.titleBarHeightDesktop)
                .background(colors.surfaceTitleBar),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Tab items strip
        Row(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (tab in leaf.tabs) {
                val isActive = tab.id == activeTabId
                EditorTabItem(
                    tab = tab,
                    isActive = isActive,
                    onSelect = { eventSink(EditorGridScreen.Event.SelectTab(leaf.id, tab.id)) },
                    onClose = { eventSink(EditorGridScreen.Event.CloseTab(tab.id)) },
                    onUnpin = { eventSink(EditorGridScreen.Event.UnpinTab(tab.id)) },
                    eventSink = eventSink,
                )
            }
        }

        // Action icons on trailing end: Split Horizontal, Split Vertical, Tear Off
        Row(
            modifier = Modifier.padding(horizontal = spacing.xs).fillMaxHeight(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            val activeTab = leaf.activeTab
            if (activeTab != null) {
                // Tear off tab to detached desktop window
                Box(
                    modifier =
                        Modifier.size(24.dp).clip(RoundedCornerShape(4.dp)).clickable {
                            eventSink(EditorGridScreen.Event.TearOffTab(activeTab.id))
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    TearOffIcon(tint = colors.textSecondary, size = 13.dp)
                }
            }

            // Split pane horizontally (side-by-side)
            Box(
                modifier =
                    Modifier.size(24.dp).clip(RoundedCornerShape(4.dp)).clickable {
                        eventSink(
                            EditorGridScreen.Event.SplitPane(leaf.id, SplitOrientation.HORIZONTAL),
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                SplitHorizontalIcon(tint = colors.textSecondary, size = 13.dp)
            }

            // Split pane vertically (stacked)
            Box(
                modifier =
                    Modifier.size(24.dp).clip(RoundedCornerShape(4.dp)).clickable {
                        eventSink(
                            EditorGridScreen.Event.SplitPane(leaf.id, SplitOrientation.VERTICAL),
                        )
                    },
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
    onUnpin: () -> Unit,
    modifier: Modifier = Modifier,
    eventSink: (EditorGridScreen.Event) -> Unit = {},
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val boundsRegistry = LocalLeafBoundsRegistry.current
    var itemCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var isDragging by remember { mutableStateOf(false) }
    var lastHoveredLeafId by remember { mutableStateOf<String?>(null) }
    var lastHoveredQuadrant by remember { mutableStateOf<DockQuadrant?>(null) }

    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val background =
        when {
            isActive -> colors.surface
            isHovered -> colors.surfaceElevated
            else -> colors.surfaceTitleBar
        }

    Row(
        modifier =
            modifier
                .fillMaxHeight()
                .background(background)
                .hoverable(interactionSource)
                .onGloballyPositioned { itemCoordinates = it }
                .pointerInput(tab.id) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            isDragging = true
                            eventSink(EditorGridScreen.Event.StartTabDrag(tab))
                            val coords = itemCoordinates
                            if (coords != null && coords.isAttached) {
                                val rootPos = coords.localToRoot(offset)
                                val target = boundsRegistry?.findLeafAndQuadrant(rootPos)
                                lastHoveredLeafId = target?.first
                                lastHoveredQuadrant = target?.second
                                eventSink(
                                    EditorGridScreen.Event.UpdateTabDrag(
                                        target?.first,
                                        target?.second,
                                    ),
                                )
                            }
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            val coords = itemCoordinates
                            if (coords != null && coords.isAttached) {
                                val rootPos = coords.localToRoot(change.position)
                                val target = boundsRegistry?.findLeafAndQuadrant(rootPos)
                                if (
                                    target?.first != lastHoveredLeafId ||
                                        target?.second != lastHoveredQuadrant
                                ) {
                                    lastHoveredLeafId = target?.first
                                    lastHoveredQuadrant = target?.second
                                    eventSink(
                                        EditorGridScreen.Event.UpdateTabDrag(
                                            target?.first,
                                            target?.second,
                                        ),
                                    )
                                }
                            }
                        },
                        onDragEnd = {
                            if (isDragging) {
                                eventSink(
                                    EditorGridScreen.Event.EndTabDrag(
                                        lastHoveredLeafId,
                                        lastHoveredQuadrant,
                                    ),
                                )
                                isDragging = false
                                lastHoveredLeafId = null
                                lastHoveredQuadrant = null
                            }
                        },
                        onDragCancel = {
                            if (isDragging) {
                                eventSink(EditorGridScreen.Event.EndTabDrag(null, null))
                                isDragging = false
                                lastHoveredLeafId = null
                                lastHoveredQuadrant = null
                            }
                        },
                    )
                }
                .clickable { onSelect() }
                .padding(start = spacing.sm, end = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Tab Title Text
        Text(
            text = tab.title,
            style =
                typography.bodySmall.copy(
                    fontStyle = if (tab.isPreview) FontStyle.Italic else FontStyle.Normal,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                ),
            color = if (isActive) colors.textPrimary else colors.textSecondary,
            maxLines = 1,
            modifier = Modifier.padding(end = spacing.xs),
        )

        // Pin Indicator
        if (tab.isPinned) {
            Box(
                modifier =
                    Modifier.size(16.dp).clip(RoundedCornerShape(2.dp)).clickable { onUnpin() },
                contentAlignment = Alignment.Center,
            ) {
                PinIcon(tint = colors.accentPrimary, size = 11.dp)
            }
            Spacer(modifier = Modifier.width(2.dp))
        }

        // Close Button (visible when hovered or active)
        if (isHovered || isActive) {
            Box(
                modifier =
                    Modifier.size(18.dp).clip(RoundedCornerShape(3.dp)).clickable { onClose() },
                contentAlignment = Alignment.Center,
            ) {
                CloseIcon(tint = colors.textSecondary, size = 10.dp)
            }
        } else {
            Spacer(modifier = Modifier.width(18.dp))
        }
    }
}
