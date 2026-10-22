package io.github.ptitjes.lava.ui.screens.tree

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.theme.LavaTheme

public val TREE_INDENTATION_STEP: Dp = 16.dp

@Composable
public fun TreeGuidelineCanvas(
    depth: Int,
    activeGuidelineDepths: Set<Int>,
    isLastSibling: Boolean,
    modifier: Modifier = Modifier,
    indentStep: Dp = TREE_INDENTATION_STEP,
    guidelineColor: Color = LavaTheme.colors.borderSubtle,
) {
    if (depth <= 0) return

    val totalWidth = indentStep * depth

    Canvas(
        modifier = modifier
            .fillMaxHeight()
            .width(totalWidth)
    ) {
        val stepPx = indentStep.toPx()
        val h = size.height
        val halfH = h / 2f
        val strokeWidth = 1.dp.toPx()

        // Draw continuing ancestor guidelines
        for (d in activeGuidelineDepths) {
            if (d < depth) {
                val x = (d + 0.5f) * stepPx
                drawLine(
                    color = guidelineColor,
                    start = Offset(x, 0f),
                    end = Offset(x, h),
                    strokeWidth = strokeWidth,
                )
            }
        }

        // Draw direct parent connection to this node
        val parentLevel = depth - 1
        val parentX = (parentLevel + 0.5f) * stepPx
        val nodeX = depth * stepPx

        // Vertical branch from top of row to center
        drawLine(
            color = guidelineColor,
            start = Offset(parentX, 0f),
            end = Offset(parentX, if (isLastSibling) halfH else h),
            strokeWidth = strokeWidth,
        )

        // Horizontal branch to node icon/content
        drawLine(
            color = guidelineColor,
            start = Offset(parentX, halfH),
            end = Offset(nodeX, halfH),
            strokeWidth = strokeWidth,
        )
    }
}
