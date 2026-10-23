package io.github.ptitjes.lava.ui.screens.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
public fun DraggableSplitter(
    modifier: Modifier = Modifier,
    onDelta: (Float) -> Unit,
    orientation: Orientation = Orientation.Horizontal,
    hitWidth: Dp = LavaTheme.spacing.splitterHandleHitWidth,
    visualWidth: Dp = LavaTheme.spacing.splitterHandleVisualWidth,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isDragged by interactionSource.collectIsDraggedAsState()

    val colors = LavaTheme.colors
    val dividerColor = when {
        isDragged -> colors.splitterActive
        isHovered -> colors.splitterHover
        else -> colors.splitterDefault
    }

    if (orientation == Orientation.Horizontal) {
        Box(
            modifier = modifier
                .fillMaxHeight()
                .width(hitWidth)
                .hoverable(interactionSource)
                .draggable(
                    state = rememberDraggableState { delta -> onDelta(delta) },
                    orientation = Orientation.Horizontal,
                    interactionSource = interactionSource,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(visualWidth)
                    .background(dividerColor)
            )
        }
    } else {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(hitWidth)
                .hoverable(interactionSource)
                .draggable(
                    state = rememberDraggableState { delta -> onDelta(delta) },
                    orientation = Orientation.Vertical,
                    interactionSource = interactionSource,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(visualWidth)
                    .background(dividerColor)
            )
        }
    }
}
