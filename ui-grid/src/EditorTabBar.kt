@file:Suppress("LongMethod", "CyclomaticComplexMethod", "TooManyFunctions", "LongParameterList")

package io.github.ptitjes.lava.ui.grid

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.contracts.DockQuadrant
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen
import io.github.ptitjes.lava.ui.contracts.EditorTab
import io.github.ptitjes.lava.ui.contracts.PaneNode
import io.github.ptitjes.lava.ui.kit.LavaDropdownMenu
import io.github.ptitjes.lava.ui.kit.LavaIconButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.tree.TreeDocumentIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeMarkdownDocumentIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeMarkdownLdDocumentIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeTextDocumentIcon
import io.github.ptitjes.lava.ui.screens.workbench.CloseIcon
import io.github.ptitjes.lava.ui.screens.workbench.PinIcon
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
            modifier.fillMaxWidth().padding(spacing.xxs).height(spacing.editorTabBarHeightDesktop),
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

        // Action icons on trailing end: Tear Off
        val activeTab = leaf.activeTab
        if (activeTab != null) {
            Row(
                modifier = Modifier.padding(horizontal = spacing.xs).fillMaxHeight(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                // Tear off tab to detached desktop window
                LavaIconButton(
                    onClick = { eventSink(EditorGridScreen.Event.TearOffTab(activeTab.id)) },
                    modifier = Modifier.size(24.dp),
                ) {
                    TearOffIcon(tint = colors.textSecondary, size = 13.dp)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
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
    var showContextMenu by remember { mutableStateOf(false) }

    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val tabShape = RoundedCornerShape(6.dp)
    val background =
        when {
            isActive -> colors.accentSelected
            isHovered -> colors.surfaceElevated
            else -> Color.Transparent
        }
    val borderColor =
        when {
            isActive -> colors.accentPrimary.copy(alpha = 0.6f)
            else -> Color.Transparent
        }

    Box {
        Row(
            modifier =
                modifier
                    .padding(spacing.xs)
                    .fillMaxHeight()
                    .clip(tabShape)
                    .background(background, tabShape)
                    .border(1.dp, borderColor, tabShape)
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
                    .combinedClickable(
                        onClick = onSelect,
                        onLongClick = { showContextMenu = true },
                    )
                    .padding(start = spacing.sm, end = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            // File Type Icon
            val iconTint = if (isActive) colors.textPrimary else colors.textSecondary
            when {
                tab.title.endsWith(".mdld", ignoreCase = true) ->
                    TreeMarkdownLdDocumentIcon(tint = iconTint, size = 16.dp)
                tab.title.endsWith(".md", ignoreCase = true) ->
                    TreeMarkdownDocumentIcon(tint = iconTint, size = 16.dp)
                tab.title.endsWith(".txt", ignoreCase = true) ->
                    TreeTextDocumentIcon(tint = iconTint, size = 16.dp)
                else -> TreeDocumentIcon(tint = iconTint, size = 16.dp)
            }

            // Tab Title Text
            LavaText(
                text = tab.title,
                style =
                    typography.bodyMedium.copy(
                        lineHeight = typography.bodyMedium.fontSize,
                        fontStyle = if (tab.isPreview) FontStyle.Italic else FontStyle.Normal,
                    ),
                color = if (isActive) colors.textPrimary else colors.textSecondary,
                maxLines = 1,
            )

            // Pin Indicator (overrides Close Button when pinned) or Close Button (when hovered or
            // active)
            if (tab.isPinned) {
                LavaIconButton(
                    onClick = onUnpin,
                    modifier = Modifier.size(18.dp),
                ) {
                    PinIcon(tint = colors.textSecondary, size = 16.dp)
                }
            } else if (isHovered || isActive) {
                LavaIconButton(
                    onClick = onClose,
                    modifier = Modifier.size(18.dp),
                ) {
                    CloseIcon(tint = colors.textSecondary, size = 14.dp)
                }
            } else {
                Spacer(modifier = Modifier.width(18.dp))
            }
        }

        LavaDropdownMenu(
            expanded = showContextMenu,
            onDismissRequest = { showContextMenu = false },
        ) {
            item(
                onClick = {
                    showContextMenu = false
                    onClose()
                },
            ) {
                LavaText(text = "Close")
            }
            item(
                onClick = {
                    showContextMenu = false
                    eventSink(EditorGridScreen.Event.CloseOtherTabs(tab.id))
                },
            ) {
                LavaText(text = "Close Others")
            }
            item(
                onClick = {
                    showContextMenu = false
                    eventSink(EditorGridScreen.Event.CloseAllTabs)
                },
            ) {
                LavaText(text = "Close All")
            }
            separator()
            if (tab.isPinned) {
                item(
                    onClick = {
                        showContextMenu = false
                        eventSink(EditorGridScreen.Event.UnpinTab(tab.id))
                    },
                ) {
                    LavaText(text = "Unpin Tab")
                }
            } else {
                item(
                    onClick = {
                        showContextMenu = false
                        eventSink(EditorGridScreen.Event.PinTab(tab.id))
                    },
                ) {
                    LavaText(text = "Pin Tab")
                }
            }
        }
    }
}
