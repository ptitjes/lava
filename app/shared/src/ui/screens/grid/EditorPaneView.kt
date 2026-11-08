package io.github.ptitjes.lava.ui.screens.grid

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import com.slack.circuit.foundation.CircuitContent
import io.github.ptitjes.lava.core.workspace.DockQuadrant
import io.github.ptitjes.lava.core.workspace.EditorTab
import io.github.ptitjes.lava.core.workspace.PaneNode
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen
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

    var paneSize by remember { mutableStateOf(IntSize.Zero) }
    var localHoveredQuadrant by remember { mutableStateOf<DockQuadrant?>(null) }

    fun calculateQuadrant(offset: Offset, size: IntSize): DockQuadrant {
        if (size.width <= 0 || size.height <= 0) return DockQuadrant.CENTER
        val xRatio = offset.x / size.width.toFloat()
        val yRatio = offset.y / size.height.toFloat()

        return when {
            yRatio < 0.25f -> DockQuadrant.TOP
            yRatio > 0.75f -> DockQuadrant.BOTTOM
            xRatio < 0.25f -> DockQuadrant.LEFT
            xRatio > 0.75f -> DockQuadrant.RIGHT
            else -> DockQuadrant.CENTER
        }
    }

    val isThisLeafHovered =
        draggedTab != null && (hoveredLeafId == leaf.id || localHoveredQuadrant != null)
    val activeQuadrant =
        if (isThisLeafHovered) (draggedTabQuadrant ?: localHoveredQuadrant) else null

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(colors.surfaceContainer)
                .onSizeChanged { paneSize = it }
                .pointerInput(leaf.id, draggedTab) {
                    if (draggedTab != null) {
                        detectDragGestures(
                            onDrag = { change, _ ->
                                val quadrant = calculateQuadrant(change.position, paneSize)
                                localHoveredQuadrant = quadrant
                                eventSink(EditorGridScreen.Event.UpdateTabDrag(leaf.id, quadrant))
                            },
                            onDragEnd = {
                                eventSink(
                                    EditorGridScreen.Event.EndTabDrag(
                                        leaf.id,
                                        localHoveredQuadrant ?: DockQuadrant.CENTER,
                                    ),
                                )
                                localHoveredQuadrant = null
                            },
                            onDragCancel = {
                                eventSink(EditorGridScreen.Event.EndTabDrag(null, null))
                                localHoveredQuadrant = null
                            },
                        )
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
            modifier = Modifier.weight(1f).fillMaxSize().background(colors.surface),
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
            if (draggedTab != null) {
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
        Text(
            text = "No open documents in this pane",
            style = typography.bodyMedium,
            color = colors.textMuted,
        )
    }
}
