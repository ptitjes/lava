package io.github.ptitjes.lava.ui.editor.canvas

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.editor.controller.BaseEditorController
import io.github.ptitjes.lava.core.editor.model.EditorSelection
import io.github.ptitjes.lava.core.text.TextRope
import io.github.ptitjes.lava.ui.contracts.VisibleBlockLayoutRegistry
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.math.roundToInt

/**
 * Touch-platform teardrop selection handles (Android-style) anchored to the start and end of a
 * non-collapsed [EditorSelection]. Dragging either handle adjusts the selection range smoothly.
 */
@Composable
public fun EditorSelectionHandlesOverlay(
    controller: BaseEditorController<*, *, *, *>,
    rope: TextRope<*>,
    selection: EditorSelection,
    layoutRegistry: VisibleBlockLayoutRegistry,
    modifier: Modifier = Modifier,
) {
    if (selection.isCollapsed) return

    val colors = LavaTheme.colors
    val handleColor = colors.accentPrimary
    val revision = layoutRegistry.layoutRevision

    val startRect =
        remember(revision, rope, selection.minIndex) {
            layoutRegistry.cursorRectInViewport(rope, selection.minIndex)
        }
    val endRect =
        remember(revision, rope, selection.maxIndex) {
            layoutRegistry.cursorRectInViewport(rope, selection.maxIndex)
        }

    Box(modifier = modifier.fillMaxSize()) {
        if (startRect != null) {
            SelectionHandle(
                isStart = true,
                anchorRect = startRect,
                color = handleColor,
                controller = controller,
                layoutRegistry = layoutRegistry,
                testTag = "editor_selection_handle_start",
            )
        }
        if (endRect != null) {
            SelectionHandle(
                isStart = false,
                anchorRect = endRect,
                color = handleColor,
                controller = controller,
                layoutRegistry = layoutRegistry,
                testTag = "editor_selection_handle_end",
            )
        }
    }
}

@Composable
private fun SelectionHandle(
    isStart: Boolean,
    anchorRect: Rect,
    color: Color,
    controller: BaseEditorController<*, *, *, *>,
    layoutRegistry: VisibleBlockLayoutRegistry,
    testTag: String,
) {
    val density = LocalDensity.current
    val hapticFeedback = LocalHapticFeedback.current
    val touchTargetSize = 44.dp
    val handleSize = 22.dp
    val touchTargetPx = with(density) { touchTargetSize.toPx() }
    val handlePx = with(density) { handleSize.toPx() }

    val latestAnchorRect by rememberUpdatedState(anchorRect)
    var dragOriginViewport by remember { mutableStateOf(Offset.Zero) }
    var dragAccumulated by remember { mutableStateOf(Offset.Zero) }
    var fixedOppositeIndex by remember { mutableStateOf(0) }

    // Position the touch target so the teardrop tip touches (anchorRect.left, anchorRect.bottom)
    // for the start handle, or (anchorRect.right, anchorRect.bottom) for the end handle.
    val tipX = if (isStart) anchorRect.left else anchorRect.right
    val tipY = anchorRect.bottom
    val offsetX =
        if (isStart) {
            (tipX - touchTargetPx).roundToInt()
        } else {
            tipX.roundToInt()
        }
    val offsetY = tipY.roundToInt()

    Box(
        modifier =
            Modifier.offset { IntOffset(offsetX, offsetY) }
                .size(touchTargetSize)
                .pointerInput(controller, layoutRegistry, isStart) {
                    detectDragGestures(
                        onDragStart = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val sel = controller.selection.value
                            fixedOppositeIndex = if (isStart) sel.maxIndex else sel.minIndex
                            dragOriginViewport =
                                Offset(
                                    x =
                                        if (isStart) latestAnchorRect.left
                                        else latestAnchorRect.right,
                                    y = latestAnchorRect.center.y,
                                )
                            dragAccumulated = Offset.Zero
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            dragAccumulated += dragAmount
                            val targetPos = dragOriginViewport + dragAccumulated
                            val hit = layoutRegistry.hitTestInViewport(targetPos)
                            if (hit != null && hit.documentIndex != fixedOppositeIndex) {
                                controller.setSelection(
                                    anchorIndex = fixedOppositeIndex,
                                    focusIndex = hit.documentIndex,
                                    triggerInlineBarSettle = false,
                                )
                            }
                        },
                    )
                }
                .testTag(testTag),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = handlePx / 2f
            val left = if (isStart) size.width - handlePx else 0f
            val top = 0f
            val roundRect =
                if (isStart) {
                    // Teardrop pointing to top-right
                    RoundRect(
                        left = left,
                        top = top,
                        right = left + handlePx,
                        bottom = top + handlePx,
                        topLeftCornerRadius = CornerRadius(radius, radius),
                        topRightCornerRadius = CornerRadius.Zero,
                        bottomRightCornerRadius = CornerRadius(radius, radius),
                        bottomLeftCornerRadius = CornerRadius(radius, radius),
                    )
                } else {
                    // Teardrop pointing to top-left
                    RoundRect(
                        left = left,
                        top = top,
                        right = left + handlePx,
                        bottom = top + handlePx,
                        topLeftCornerRadius = CornerRadius.Zero,
                        topRightCornerRadius = CornerRadius(radius, radius),
                        bottomRightCornerRadius = CornerRadius(radius, radius),
                        bottomLeftCornerRadius = CornerRadius(radius, radius),
                    )
                }
            val path = Path().apply { addRoundRect(roundRect) }
            drawPath(path = path, color = color)
        }
    }
}
