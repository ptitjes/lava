package io.github.ptitjes.lava.ui.grid

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import com.slack.circuit.foundation.CircuitContent
import io.github.ptitjes.lava.ui.contracts.DockQuadrant
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen
import io.github.ptitjes.lava.ui.contracts.EditorTab
import io.github.ptitjes.lava.ui.contracts.PaneNode
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LocalLavaUiCapabilities
import io.github.ptitjes.lava.ui.theme.LavaTheme

/**
 * An individual editor pane (a leaf node in the BSP grid) containing its tab strip, active document
 * viewport, and quadrant docking drop target.
 */
@Composable
public fun EditorPaneView(
    leaf: PaneNode.Leaf,
    draggedTab: EditorTab?,
    hoveredLeafId: String?,
    draggedTabQuadrant: DockQuadrant?,
    eventSink: (EditorGridScreen.Event) -> Unit,
    modifier: Modifier = Modifier,
    editorContent: (@Composable (tab: EditorTab) -> Unit)? = null,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    val boundsRegistry = LocalLeafBoundsRegistry.current

    DisposableEffect(leaf.id, boundsRegistry) {
        onDispose {
            boundsRegistry?.removeBounds(leaf.id)
        }
    }

    val capabilities = LocalLavaUiCapabilities.current

    val isThisLeafHovered = draggedTab != null && hoveredLeafId == leaf.id
    val activeQuadrant = if (isThisLeafHovered) draggedTabQuadrant else null

    val backgroundColor = if (capabilities.isCompact) colors.surface else colors.surfaceSidebar

    Column(
        modifier =
            modifier.fillMaxSize().background(backgroundColor).onGloballyPositioned { coordinates ->
                if (coordinates.isAttached && !capabilities.isCompact) {
                    boundsRegistry?.updateBounds(leaf.id, coordinates.boundsInRoot())
                }
            },
    ) {
        // Tab Header Strip (hidden on compact viewports)
        if (!capabilities.isCompact) {
            EditorTabBar(
                leaf = leaf,
                activeTabId = leaf.activeTabId,
                eventSink = eventSink,
            )
        }

        // Main Document Editor Content Area
        Box(
            modifier = Modifier.weight(1f).fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            val activeTab = leaf.activeTab
            if (activeTab != null) {
                if (editorContent != null) {
                    editorContent(activeTab)
                } else {
                    CircuitContent(
                        screen =
                            DocumentEditorScreen(
                                rootId = activeTab.rootId,
                                docId = activeTab.docId,
                            ),
                        key = activeTab.id,
                    )
                }
            } else {
                EmptyPanePlaceholder()
            }

            // Visual Quadrant Docking Overlay
            if (draggedTab != null && isThisLeafHovered) {
                QuadrantDropOverlay(activeQuadrant = activeQuadrant)
            }
        }
    }
}

@Composable
private fun EmptyPanePlaceholder(
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val capabilities = LocalLavaUiCapabilities.current

    Box(
        modifier = modifier.fillMaxSize().padding(spacing.md),
        contentAlignment = Alignment.Center,
    ) {
        if (capabilities.isCompact || capabilities.isTouchPlatform) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(spacing.md),
            ) {
                LavaText(
                    text = "No open document",
                    style = typography.titleSmall,
                    color = colors.textPrimary,
                )
                LavaText(
                    text = "Choose an action to start writing",
                    style = typography.bodySmall,
                    color = colors.textMuted,
                )
                Column(
                    verticalArrangement = Arrangement.spacedBy(spacing.sm),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    LavaButton(onClick = {}) {
                        LavaText("Open Explorer", style = typography.labelMedium)
                    }
                    LavaOutlinedButton(onClick = {}) {
                        LavaText("New Document", style = typography.labelMedium)
                    }
                    LavaOutlinedButton(onClick = {}) {
                        LavaText("Search", style = typography.labelMedium)
                    }
                }
            }
        } else {
            LavaText(
                text = "No open documents in this pane",
                style = typography.bodyMedium,
                color = colors.textMuted,
            )
        }
    }
}
