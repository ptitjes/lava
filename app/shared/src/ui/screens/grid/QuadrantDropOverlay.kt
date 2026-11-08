package io.github.ptitjes.lava.ui.screens.grid

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.workspace.DockQuadrant
import io.github.ptitjes.lava.ui.theme.LavaTheme

/** Visual quadrant docking overlay displayed when a tab is being dragged over a leaf pane. */
@Composable
public fun QuadrantDropOverlay(
    activeQuadrant: DockQuadrant?,
    modifier: Modifier = Modifier,
) {
    if (activeQuadrant == null) return

    val colors = LavaTheme.colors
    val highlightColor = colors.accentPrimary.copy(alpha = 0.25f)
    val borderColor = colors.accentPrimary
    val shape = RoundedCornerShape(4.dp)

    Box(modifier = modifier.fillMaxSize()) {
        when (activeQuadrant) {
            DockQuadrant.CENTER -> {
                Box(
                    modifier =
                        Modifier.fillMaxSize()
                            .background(highlightColor, shape)
                            .border(2.dp, borderColor, shape),
                )
            }
            DockQuadrant.TOP -> {
                Box(
                    modifier =
                        Modifier.align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .fillMaxHeight(0.5f)
                            .background(highlightColor, shape)
                            .border(2.dp, borderColor, shape),
                )
            }
            DockQuadrant.BOTTOM -> {
                Box(
                    modifier =
                        Modifier.align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .fillMaxHeight(0.5f)
                            .background(highlightColor, shape)
                            .border(2.dp, borderColor, shape),
                )
            }
            DockQuadrant.LEFT -> {
                Box(
                    modifier =
                        Modifier.align(Alignment.CenterStart)
                            .fillMaxHeight()
                            .fillMaxWidth(0.5f)
                            .background(highlightColor, shape)
                            .border(2.dp, borderColor, shape),
                )
            }
            DockQuadrant.RIGHT -> {
                Box(
                    modifier =
                        Modifier.align(Alignment.CenterEnd)
                            .fillMaxHeight()
                            .fillMaxWidth(0.5f)
                            .background(highlightColor, shape)
                            .border(2.dp, borderColor, shape),
                )
            }
        }
    }
}
