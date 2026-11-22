package io.github.ptitjes.lava.ui.screens.grid

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import io.github.ptitjes.lava.ui.screens.workbench.DraggableSplitter
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.workbench.DockQuadrant
import io.github.ptitjes.lava.ui.workbench.EditorTab
import io.github.ptitjes.lava.ui.workbench.PaneNode
import io.github.ptitjes.lava.ui.workbench.SplitOrientation

@Composable
public fun EditorGridView(
    node: PaneNode,
    tabDrag: EditorGridScreen.TabDragState?,
    eventSink: (EditorGridScreen.Event) -> Unit,
    modifier: Modifier = Modifier,
    editorContent: (@Composable (tab: EditorTab) -> Unit)? = null,
) {
    val existingRegistry = LocalLeafBoundsRegistry.current
    val registry = existingRegistry ?: remember { LeafBoundsRegistry() }

    CompositionLocalProvider(LocalLeafBoundsRegistry provides registry) {
        EditorGridView(
            node = node,
            draggedTab = tabDrag?.tab,
            hoveredLeafId = tabDrag?.hoveredLeafId,
            draggedTabQuadrant = tabDrag?.quadrant,
            eventSink = eventSink,
            modifier = modifier,
            editorContent = editorContent,
        )
    }
}

/** Recursive Compose container rendering a Binary Space Partitioning (BSP) editor grid. */
@Composable
public fun EditorGridView(
    node: PaneNode,
    draggedTab: EditorTab?,
    hoveredLeafId: String?,
    draggedTabQuadrant: DockQuadrant?,
    eventSink: (EditorGridScreen.Event) -> Unit,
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
                                .fillMaxHeight(),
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
                            layoutWidth = LavaTheme.spacing.splitterHandleVisualWidth,
                            onDelta = { delta ->
                                if (totalWidth > 0f) {
                                    val currentWidth = totalWidth * node.ratio
                                    val newRatio = (currentWidth + delta) / totalWidth
                                    eventSink(
                                        EditorGridScreen.Event.SetSplitRatio(node.id, newRatio),
                                    )
                                }
                            },
                        )

                        // Second / Right Subtree
                        Box(
                            modifier =
                                Modifier
                                    .weight((1f - node.ratio).coerceAtLeast(0.01f))
                                    .fillMaxHeight(),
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
                                .fillMaxWidth(),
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
                            layoutWidth = LavaTheme.spacing.splitterHandleVisualWidth,
                            onDelta = { delta ->
                                if (totalHeight > 0f) {
                                    val currentHeight = totalHeight * node.ratio
                                    val newRatio = (currentHeight + delta) / totalHeight
                                    eventSink(
                                        EditorGridScreen.Event.SetSplitRatio(node.id, newRatio),
                                    )
                                }
                            },
                        )

                        // Second / Bottom Subtree
                        Box(
                            modifier =
                                Modifier
                                    .weight((1f - node.ratio).coerceAtLeast(0.01f))
                                    .fillMaxWidth(),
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
