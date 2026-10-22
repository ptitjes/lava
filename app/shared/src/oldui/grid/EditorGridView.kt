package io.github.ptitjes.lava.oldui.grid

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.ptitjes.lava.core.circuit.DockQuadrant
import io.github.ptitjes.lava.core.circuit.EditorGridUiEvent
import io.github.ptitjes.lava.core.circuit.EditorTab
import io.github.ptitjes.lava.core.circuit.PaneNode
import io.github.ptitjes.lava.core.circuit.SplitOrientation
import io.github.ptitjes.lava.oldui.workbench.DraggableSplitter

/**
 * Recursive Compose container rendering a Binary Space Partitioning (BSP) editor grid.
 */
@Composable
public fun EditorGridView(
    node: PaneNode,
    draggedTab: EditorTab?,
    hoveredLeafId: String?,
    draggedTabQuadrant: DockQuadrant?,
    eventSink: (EditorGridUiEvent) -> Unit,
    modifier: Modifier = Modifier,
    editorContent: (@Composable (tab: EditorTab) -> Unit)? = null,
) {
    when (node) {
        is PaneNode.Leaf -> {
            EditorPaneView(
                leaf = node,
                draggedTab = draggedTab,
                hoveredLeafId = hoveredLeafId,
                draggedTabQuadrant = draggedTabQuadrant,
                eventSink = eventSink,
                modifier = modifier,
                editorContent = editorContent,
            )
        }
        is PaneNode.Split -> {
            BoxWithConstraints(modifier = modifier.fillMaxSize()) {
                val totalWidth = maxWidth.value
                val totalHeight = maxHeight.value

                if (node.orientation == SplitOrientation.HORIZONTAL) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        // First / Left Subtree
                        Box(
                            modifier = Modifier
                                .weight(node.ratio)
                                .fillMaxHeight()
                        ) {
                            EditorGridView(
                                node = node.first,
                                draggedTab = draggedTab,
                                hoveredLeafId = hoveredLeafId,
                                draggedTabQuadrant = draggedTabQuadrant,
                                eventSink = eventSink,
                                editorContent = editorContent,
                            )
                        }

                        // Horizontal Divider Splitter
                        DraggableSplitter(
                            orientation = Orientation.Horizontal,
                            onDelta = { delta ->
                                if (totalWidth > 0f) {
                                    val currentWidth = totalWidth * node.ratio
                                    val newRatio = (currentWidth + delta) / totalWidth
                                    eventSink(EditorGridUiEvent.SetSplitRatio(node.id, newRatio))
                                }
                            },
                        )

                        // Second / Right Subtree
                        Box(
                            modifier = Modifier
                                .weight((1f - node.ratio).coerceAtLeast(0.01f))
                                .fillMaxHeight()
                        ) {
                            EditorGridView(
                                node = node.second,
                                draggedTab = draggedTab,
                                hoveredLeafId = hoveredLeafId,
                                draggedTabQuadrant = draggedTabQuadrant,
                                eventSink = eventSink,
                                editorContent = editorContent,
                            )
                        }
                    }
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        // First / Top Subtree
                        Box(
                            modifier = Modifier
                                .weight(node.ratio)
                                .fillMaxWidth()
                        ) {
                            EditorGridView(
                                node = node.first,
                                draggedTab = draggedTab,
                                hoveredLeafId = hoveredLeafId,
                                draggedTabQuadrant = draggedTabQuadrant,
                                eventSink = eventSink,
                                editorContent = editorContent,
                            )
                        }

                        // Vertical Divider Splitter
                        DraggableSplitter(
                            orientation = Orientation.Vertical,
                            onDelta = { delta ->
                                if (totalHeight > 0f) {
                                    val currentHeight = totalHeight * node.ratio
                                    val newRatio = (currentHeight + delta) / totalHeight
                                    eventSink(EditorGridUiEvent.SetSplitRatio(node.id, newRatio))
                                }
                            },
                        )

                        // Second / Bottom Subtree
                        Box(
                            modifier = Modifier
                                .weight((1f - node.ratio).coerceAtLeast(0.01f))
                                .fillMaxWidth()
                        ) {
                            EditorGridView(
                                node = node.second,
                                draggedTab = draggedTab,
                                hoveredLeafId = hoveredLeafId,
                                draggedTabQuadrant = draggedTabQuadrant,
                                eventSink = eventSink,
                                editorContent = editorContent,
                            )
                        }
                    }
                }
            }
        }
    }
}
