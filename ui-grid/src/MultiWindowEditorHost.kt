@file:Suppress("LongMethod", "CyclomaticComplexMethod", "TooManyFunctions", "LongParameterList")

package io.github.ptitjes.lava.ui.grid

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.contracts.DetachedWindow
import io.github.ptitjes.lava.ui.contracts.DockQuadrant
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen
import io.github.ptitjes.lava.ui.contracts.EditorTab
import io.github.ptitjes.lava.ui.contracts.PaneNode
import io.github.ptitjes.lava.ui.contracts.allLeaves
import io.github.ptitjes.lava.ui.contracts.findLeaf
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LocalLavaUiCapabilities
import io.github.ptitjes.lava.ui.screens.workbench.CloseIcon
import io.github.ptitjes.lava.ui.screens.workbench.TearOffIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.math.roundToInt

internal expect val supportsNativeDetachedWindows: Boolean

/** Top-level host for the multi-pane editor grid and detached floating windows. */
@Composable
internal fun MultiWindowEditorHost(
    state: EditorGridScreen.State,
    modifier: Modifier = Modifier,
    showFloatingWindows: Boolean = !supportsNativeDetachedWindows,
    editorContent: (@Composable (tab: EditorTab) -> Unit)? = null,
) {
    val capabilities = LocalLavaUiCapabilities.current

    Box(modifier = modifier.fillMaxSize()) {
        if (capabilities.isCompact) {
            val activeLeaf =
                state.activeLeafId?.let { state.rootPane.findLeaf(it) }
                    ?: state.rootPane.allLeaves().firstOrNull()
                    ?: PaneNode.Leaf()
            EditorPaneView(
                leaf = activeLeaf,
                draggedTab = null,
                hoveredLeafId = null,
                draggedTabQuadrant = null,
                eventSink = state.eventSink,
                editorContent = editorContent,
            )
        } else {
            // Main In-Workbench Editor Grid
            EditorGridView(
                node = state.rootPane,
                tabDrag = state.tabDrag,
                eventSink = state.eventSink,
                editorContent = editorContent,
            )

            // Detached Floating / Desktop Windows Overlay (only when native detached windows are
            // unsupported)
            if (showFloatingWindows) {
                for (window in state.detachedWindows) {
                    DetachedFloatingWindowView(
                        window = window,
                        targetLeafId = state.activeLeafId ?: "leaf-main",
                        eventSink = state.eventSink,
                        editorContent = editorContent,
                    )
                }
            }
        }
    }
}

@Composable
private fun DetachedFloatingWindowView(
    window: DetachedWindow,
    targetLeafId: String,
    eventSink: (EditorGridScreen.Event) -> Unit,
    modifier: Modifier = Modifier,
    editorContent: (@Composable (tab: EditorTab) -> Unit)? = null,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    var offsetX by remember { mutableStateOf(window.bounds.x.toFloat().coerceAtLeast(20f)) }
    var offsetY by remember { mutableStateOf(window.bounds.y.toFloat().coerceAtLeast(20f)) }

    val windowWidth = (window.bounds.width.dp).coerceAtLeast(320.dp).coerceAtMost(800.dp)
    val windowHeight = (window.bounds.height.dp).coerceAtLeast(240.dp).coerceAtMost(600.dp)

    Box(
        modifier =
            modifier
                .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
                .size(windowWidth, windowHeight)
                .shadow(16.dp, RoundedCornerShape(8.dp))
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surfaceContainer)
                .border(1.dp, colors.borderDefault, RoundedCornerShape(8.dp)),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Window Title & Drag Bar
            Row(
                modifier =
                    Modifier.fillMaxWidth()
                        .height(spacing.titleBarHeightDesktop)
                        .background(colors.surfaceElevated)
                        .pointerInput(window.windowId) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                offsetX += dragAmount.x
                                offsetY += dragAmount.y
                            }
                        }
                        .padding(horizontal = spacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LavaText(
                    text = window.title,
                    style = typography.titleSmall,
                    color = colors.textPrimary,
                    maxLines = 1,
                )

                Spacer(modifier = Modifier.weight(1f))

                // Re-dock into main grid button
                Box(
                    modifier =
                        Modifier.size(22.dp).clip(RoundedCornerShape(4.dp)).clickable {
                            eventSink(
                                EditorGridScreen.Event.DockDetachedWindow(
                                    windowId = window.windowId,
                                    targetLeafId = targetLeafId,
                                    quadrant = DockQuadrant.CENTER,
                                ),
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    TearOffIcon(tint = colors.textSecondary, size = 12.dp)
                }

                // Close detached window button
                Box(
                    modifier =
                        Modifier.padding(start = spacing.xs)
                            .size(22.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .clickable {
                                eventSink(
                                    EditorGridScreen.Event.CloseDetachedWindow(window.windowId),
                                )
                            },
                    contentAlignment = Alignment.Center,
                ) {
                    CloseIcon(tint = colors.textSecondary, size = 11.dp)
                }
            }

            // Window Inner Editor Grid
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                EditorGridView(
                    node = window.rootPane,
                    draggedTab = null,
                    hoveredLeafId = null,
                    draggedTabQuadrant = null,
                    eventSink = eventSink,
                    editorContent = editorContent,
                )
            }
        }
    }
}
