package io.github.ptitjes.lava.ui.screens.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.zIndex
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
public fun DraggableSplitter(
    modifier: Modifier = Modifier,
    onDelta: (Float) -> Unit,
    orientation: Orientation = Orientation.Horizontal,
    hitWidth: Dp = LavaTheme.spacing.splitterHandleHitWidth,
    visualWidth: Dp = LavaTheme.spacing.splitterHandleVisualWidth,
    layoutWidth: Dp = hitWidth,
) {
    val colors = LavaTheme.colors
    val dividerColor = colors.splitterDefault

    if (orientation == Orientation.Horizontal) {
        Box(
            modifier = modifier
                .fillMaxHeight()
                .width(layoutWidth)
                .zIndex(1f),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxHeight()
                        .requiredWidth(hitWidth)
                        .pointerHoverIcon(HorizontalResizePointerIcon)
                        .draggable(
                            state = rememberDraggableState { delta -> onDelta(delta) },
                            orientation = Orientation.Horizontal,
                        ),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(visualWidth)
                        .background(dividerColor),
                )
            }
        }
    } else {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(layoutWidth)
                .zIndex(1f),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .requiredHeight(hitWidth)
                        .pointerHoverIcon(VerticalResizePointerIcon)
                        .draggable(
                            state = rememberDraggableState { delta -> onDelta(delta) },
                            orientation = Orientation.Vertical,
                        ),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(visualWidth)
                        .background(dividerColor),
                )
            }
        }
    }
}
