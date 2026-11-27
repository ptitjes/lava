package io.github.ptitjes.lava.ui.screens.grid

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import com.slack.circuit.foundation.CircuitContent
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.workbench.DockQuadrant
import io.github.ptitjes.lava.ui.workbench.EditorTab
import io.github.ptitjes.lava.ui.workbench.PaneNode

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

    val isThisLeafHovered = draggedTab != null && hoveredLeafId == leaf.id
    val activeQuadrant = if (isThisLeafHovered) draggedTabQuadrant else null

    Column(
        modifier =
            modifier.fillMaxSize().background(colors.surfaceContainer).onGloballyPositioned {
                coordinates ->
                if (coordinates.isAttached) {
                    boundsRegistry?.updateBounds(leaf.id, coordinates.boundsInRoot())
                }
            },
    ) {
        // Tab Header Strip
        EditorTabBar(
            leaf = leaf,
            activeTabId = leaf.activeTabId,
            eventSink = eventSink,
        )

        // Main Document Editor Content Area
        Box(
            modifier =
                Modifier.weight(1f)
                    .fillMaxSize()
                    .background(
                        if (leaf.activeTab != null) colors.surface else colors.surfaceContainer,
                    ),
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

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        LavaText(
            text = "No open documents in this pane",
            style = typography.bodyMedium,
            color = colors.textMuted,
        )
    }
}
