package io.github.ptitjes.lava.ui.editor.canvas

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.editor.controller.BaseEditorController
import io.github.ptitjes.lava.core.editor.model.ActiveEditorOverlay
import io.github.ptitjes.lava.core.editor.model.EditorSelection
import io.github.ptitjes.lava.core.text.TextRope
import io.github.ptitjes.lava.ui.contracts.VisibleBlockLayoutRegistry
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.math.roundToInt

private enum class SelectionHandleKind {
    Caret,
    Start,
    End,
}

/**
 * Touch-platform teardrop handles (Android-style) anchored to either a collapsed caret or the start
 * and end of a non-collapsed [EditorSelection]. Dragging a handle repositions the caret or adjusts
 * the selection range and displays the platform-native magnifier lens when supported.
 */
@Composable
internal fun EditorSelectionHandlesOverlay(
    controller: BaseEditorController<*, *, *, *>,
    rope: TextRope<*>,
    selection: EditorSelection,
    layoutRegistry: VisibleBlockLayoutRegistry,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val handleColor = colors.accentPrimary
    val revision = layoutRegistry.layoutRevision
    var magnifierSourceCenter by remember { mutableStateOf(Offset.Unspecified) }

    LaunchedEffect(selection.isCollapsed) {
        magnifierSourceCenter = Offset.Unspecified
    }

    Box(
        modifier = modifier.fillMaxSize().editorMagnifier(sourceCenter = { magnifierSourceCenter }),
    ) {
        if (selection.isCollapsed) {
            AnchoredSelectionHandle(
                kind = SelectionHandleKind.Caret,
                documentIndex = selection.focus.index,
                revision = revision,
                rope = rope,
                color = handleColor,
                controller = controller,
                layoutRegistry = layoutRegistry,
                onMagnifierSourceChange = { magnifierSourceCenter = it },
            )
        } else {
            AnchoredSelectionHandle(
                kind = SelectionHandleKind.Start,
                documentIndex = selection.minIndex,
                revision = revision,
                rope = rope,
                color = handleColor,
                controller = controller,
                layoutRegistry = layoutRegistry,
                onMagnifierSourceChange = { magnifierSourceCenter = it },
            )
            AnchoredSelectionHandle(
                kind = SelectionHandleKind.End,
                documentIndex = selection.maxIndex,
                revision = revision,
                rope = rope,
                color = handleColor,
                controller = controller,
                layoutRegistry = layoutRegistry,
                onMagnifierSourceChange = { magnifierSourceCenter = it },
            )
        }
    }
}

@Composable
private fun AnchoredSelectionHandle(
    kind: SelectionHandleKind,
    documentIndex: Int,
    revision: Int,
    rope: TextRope<*>,
    color: Color,
    controller: BaseEditorController<*, *, *, *>,
    layoutRegistry: VisibleBlockLayoutRegistry,
    onMagnifierSourceChange: (Offset) -> Unit,
) {
    val anchorRect =
        if (kind == SelectionHandleKind.Caret) {
            val density = LocalDensity.current
            val strokeWidthPx = with(density) { DEFAULT_CARET_WIDTH_DP.dp.toPx() }
            val minHeightPx = with(density) { DEFAULT_CARET_MIN_HEIGHT_DP.dp.toPx() }
            remember(revision, rope, documentIndex, strokeWidthPx, minHeightPx) {
                layoutRegistry.cursorRectInViewport(rope, documentIndex) { localRect, canvasWidth ->
                    val geometry =
                        computeCaretLineGeometry(
                            cursorRect = localRect,
                            strokeWidth = strokeWidthPx,
                            minHeight = minHeightPx,
                            maxX = canvasWidth,
                        )
                    Rect(geometry.x, geometry.top, geometry.x, geometry.bottom)
                }
            }
        } else {
            remember(revision, rope, documentIndex) {
                layoutRegistry.cursorRectInViewport(rope, documentIndex)
            }
        }
    if (anchorRect != null) {
        SelectionHandle(
            kind = kind,
            anchorRect = anchorRect,
            rope = rope,
            color = color,
            controller = controller,
            layoutRegistry = layoutRegistry,
            onMagnifierSourceChange = onMagnifierSourceChange,
        )
    }
}

private fun SelectionHandleKind.offsetX(anchorRect: Rect, touchTargetPx: Float): Int =
    when (this) {
        SelectionHandleKind.Caret -> (anchorRect.left - touchTargetPx / 2f).roundToInt()
        SelectionHandleKind.Start -> (anchorRect.left - touchTargetPx).roundToInt()
        SelectionHandleKind.End -> anchorRect.right.roundToInt()
    }

private val SelectionHandleKind.accessibilityLabel: String
    get() =
        when (this) {
            SelectionHandleKind.Caret -> "Caret handle"
            SelectionHandleKind.Start -> "Selection start handle"
            SelectionHandleKind.End -> "Selection end handle"
        }

private fun SelectionHandleKind.dragOrigin(anchorRect: Rect): Offset =
    Offset(
        x = if (this == SelectionHandleKind.End) anchorRect.right else anchorRect.left,
        y = anchorRect.center.y,
    )

private fun SelectionHandleKind.fixedOppositeIndex(selection: EditorSelection): Int =
    if (this == SelectionHandleKind.Start) selection.maxIndex else selection.minIndex

private fun updateSelectionFromHandleDrag(
    kind: SelectionHandleKind,
    hitIndex: Int,
    fixedOppositeIndex: Int,
    controller: BaseEditorController<*, *, *, *>,
) {
    if (kind == SelectionHandleKind.Caret) {
        controller.setSelection(
            anchorIndex = hitIndex,
            focusIndex = hitIndex,
            triggerInlineBarSettle = false,
        )
    } else if (hitIndex != fixedOppositeIndex) {
        controller.setSelection(
            anchorIndex = fixedOppositeIndex,
            focusIndex = hitIndex,
            triggerInlineBarSettle = false,
        )
    }
}

private fun magnifierPositionForDrag(
    targetPos: Offset,
    hitIndex: Int?,
    rope: TextRope<*>,
    layoutRegistry: VisibleBlockLayoutRegistry,
): Offset =
    hitIndex?.let { index ->
        layoutRegistry.cursorRectInViewport(rope, index)?.let { rect ->
            Offset(targetPos.x, rect.center.y)
        }
    } ?: targetPos

private fun forwardHandleTap(
    handleTopLeft: Offset,
    lastChange: PointerInputChange?,
    layoutRegistry: VisibleBlockLayoutRegistry,
    controller: BaseEditorController<*, *, *, *>,
) {
    if (lastChange == null || lastChange.pressed || lastChange.isConsumed) return
    val hit = layoutRegistry.hitTestInViewport(handleTopLeft + lastChange.position) ?: return
    controller.setCollapsedCaret(hit.documentIndex)
}

@Composable
private fun rememberSelectionHandleDragModifier(
    kind: SelectionHandleKind,
    anchorRect: Rect,
    handleTopLeft: Offset,
    rope: TextRope<*>,
    controller: BaseEditorController<*, *, *, *>,
    layoutRegistry: VisibleBlockLayoutRegistry,
    onMagnifierSourceChange: (Offset) -> Unit,
): Modifier {
    val hapticFeedback = LocalHapticFeedback.current
    val latestAnchorRect by rememberUpdatedState(anchorRect)
    val latestHandleTopLeft by rememberUpdatedState(handleTopLeft)
    val latestRope by rememberUpdatedState(rope)
    val latestOnMagnifierSourceChange by rememberUpdatedState(onMagnifierSourceChange)
    var dragOriginViewport by remember { mutableStateOf(Offset.Zero) }
    var dragAccumulated by remember { mutableStateOf(Offset.Zero) }
    var fixedOppositeIndex by remember { mutableStateOf(0) }

    return Modifier.pointerInput(controller, layoutRegistry, kind) {
        fun showInlineActionBarIfExpanded() {
            if (kind != SelectionHandleKind.Caret && !controller.selection.value.isCollapsed) {
                controller.showInlineActionBar()
            }
        }

        fun applyDragDelta(dragAmount: Offset) {
            dragAccumulated += dragAmount
            val targetPos = dragOriginViewport + dragAccumulated
            val hit = layoutRegistry.hitTestInViewport(targetPos)
            val magnifierPos =
                magnifierPositionForDrag(
                    targetPos,
                    hit?.documentIndex,
                    latestRope,
                    layoutRegistry,
                )
            latestOnMagnifierSourceChange(magnifierPos)
            if (hit != null) {
                updateSelectionFromHandleDrag(
                    kind = kind,
                    hitIndex = hit.documentIndex,
                    fixedOppositeIndex = fixedOppositeIndex,
                    controller = controller,
                )
            }
        }

        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true)
            var initialDragDelta: Offset? = null
            val dragChange =
                awaitTouchSlopOrCancellation(down.id) { change, over ->
                    change.consume()
                    initialDragDelta = over
                }
            val startDelta = initialDragDelta
            if (dragChange != null && startDelta != null) {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                if (
                    kind != SelectionHandleKind.Caret &&
                        controller.activeOverlay.value is ActiveEditorOverlay.InlineActionBar
                ) {
                    controller.dismissOverlay()
                }
                fixedOppositeIndex = kind.fixedOppositeIndex(controller.selection.value)
                dragOriginViewport = kind.dragOrigin(latestAnchorRect)
                dragAccumulated = Offset.Zero
                latestOnMagnifierSourceChange(dragOriginViewport)
                applyDragDelta(startDelta)

                drag(dragChange.id) { change ->
                    val delta = change.positionChange()
                    change.consume()
                    applyDragDelta(delta)
                }

                latestOnMagnifierSourceChange(Offset.Unspecified)
                showInlineActionBarIfExpanded()
            } else if (startDelta == null) {
                val lastChange = currentEvent.changes.firstOrNull { it.id == down.id }
                forwardHandleTap(latestHandleTopLeft, lastChange, layoutRegistry, controller)
            }
        }
    }
}

@Composable
private fun SelectionHandle(
    kind: SelectionHandleKind,
    anchorRect: Rect,
    rope: TextRope<*>,
    color: Color,
    controller: BaseEditorController<*, *, *, *>,
    layoutRegistry: VisibleBlockLayoutRegistry,
    onMagnifierSourceChange: (Offset) -> Unit,
) {
    val density = LocalDensity.current
    val touchTargetSize = 44.dp
    val handleSize = 22.dp
    val touchTargetPx = with(density) { touchTargetSize.toPx() }
    val handlePx = with(density) { handleSize.toPx() }
    val offsetX = kind.offsetX(anchorRect, touchTargetPx)
    val offsetY = anchorRect.bottom.roundToInt()
    val dragModifier =
        rememberSelectionHandleDragModifier(
            kind = kind,
            anchorRect = anchorRect,
            handleTopLeft = Offset(offsetX.toFloat(), offsetY.toFloat()),
            rope = rope,
            controller = controller,
            layoutRegistry = layoutRegistry,
            onMagnifierSourceChange = onMagnifierSourceChange,
        )

    Box(
        modifier =
            Modifier.offset { IntOffset(offsetX, offsetY) }
                .size(touchTargetSize)
                .semantics { contentDescription = kind.accessibilityLabel }
                .then(dragModifier),
    ) {
        TeardropHandleCanvas(kind = kind, handlePx = handlePx, color = color)
    }
}

@Composable
private fun TeardropHandleCanvas(
    kind: SelectionHandleKind,
    handlePx: Float,
    color: Color,
) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        when (kind) {
            SelectionHandleKind.Caret -> {
                val radius = handlePx / 2f
                val centerX = size.width / 2f
                val roundRect =
                    RoundRect(
                        left = centerX,
                        top = 0f,
                        right = centerX + handlePx,
                        bottom = handlePx,
                        topLeftCornerRadius = CornerRadius.Zero,
                        topRightCornerRadius = CornerRadius(radius, radius),
                        bottomRightCornerRadius = CornerRadius(radius, radius),
                        bottomLeftCornerRadius = CornerRadius(radius, radius),
                    )
                val path = Path().apply { addRoundRect(roundRect) }
                rotate(degrees = 45f, pivot = Offset(centerX, 0f)) {
                    drawPath(path = path, color = color)
                }
            }
            SelectionHandleKind.Start,
            SelectionHandleKind.End -> {
                val isStart = kind == SelectionHandleKind.Start
                val radius = handlePx / 2f
                val left = if (isStart) size.width - handlePx else 0f
                val roundRect =
                    RoundRect(
                        left = left,
                        top = 0f,
                        right = left + handlePx,
                        bottom = handlePx,
                        topLeftCornerRadius =
                            if (isStart) CornerRadius(radius, radius) else CornerRadius.Zero,
                        topRightCornerRadius =
                            if (isStart) CornerRadius.Zero else CornerRadius(radius, radius),
                        bottomRightCornerRadius = CornerRadius(radius, radius),
                        bottomLeftCornerRadius = CornerRadius(radius, radius),
                    )
                val path = Path().apply { addRoundRect(roundRect) }
                drawPath(path = path, color = color)
            }
        }
    }
}
